"""Regras da API do relatório (contrato: docs/api/relatorios-openapi.yaml, versão 0.4.0).

O banco é a fonte da verdade: RLS decide quem vê e quem altera, e os gatilhos decidem versão,
hash da assinatura, finalização e a proteção do documento finalizado (migração 026). Este módulo
só faz o que o banco não faz: idempotência pelos UUIDs do aparelho, concorrência otimista pela
``versao``, geração da ``storage_key`` e conferência do arquivo recebido (tamanho e SHA-256).

As consultas são SQL direto porque as tabelas têm chave composta (relatorio_especialista) e
colunas calculadas por gatilho; o Django não cria nem altera nenhuma delas. Os nomes de coluna
montados com f-string vêm sempre das tuplas fixas deste arquivo, nunca da requisição; os valores vão
sempre como parâmetro (%s). Por isso o ``# noqa: S608``.
"""

import hashlib
import tempfile
from datetime import datetime
from decimal import Decimal

from django.core.files import File
from django.db import connection, transaction
from rest_framework.exceptions import NotFound, ValidationError

from apps.contas.constantes import TipoOrganizacao
from apps.relatorios import armazenamento
from apps.relatorios.excecoes import (
    ArquivoGrandeDemais,
    ConflitoDeVersao,
    Duplicado,
    SemPermissao,
    TipoDeArquivoDiferente,
)

MB = 1024 * 1024
# Limites do contrato (x-decisoes): conferidos no registro dos metadados e no envio do arquivo.
LIMITE_POR_TIPO = {"foto": 20 * MB, "documento": 20 * MB, "video": 500 * MB}
LIMITE_IMAGEM_ASSINATURA = 2 * MB
ASSINATURA_PNG = b"\x89PNG\r\n\x1a\n"
TAMANHO_DO_BLOCO = 1024 * 1024

# Textos do relatório que o aparelho pode enviar. Campo ausente no PUT não é alterado.
CAMPOS_DO_RELATORIO = (
    "descricao_constatacoes",
    "atividades_executadas",
    "plano_acao",
    "conclusao_visita",
    "local_treinamento",
    "qtd_pessoas_treinadas",
    "estacao_funcionando",
)
COLUNAS_RELATORIO = (
    "id_relatorio",
    "id_atendimento",
    "status",
    "versao",
    "id_preenchido_por",
    "data_finalizacao",
    *CAMPOS_DO_RELATORIO,
    "data_criacao",
    "data_atualizacao",
)
CAMPOS_DA_EVIDENCIA = (
    "id_evidencia",
    "etapa",
    "tipo_arquivo",
    "mime_type",
    "tamanho_bytes",
    "hash_arquivo",
    "origem_captura",
    "data_captura",
    "latitude",
    "longitude",
)
COLUNAS_EVIDENCIA = (
    *CAMPOS_DA_EVIDENCIA,
    "id_atendimento",
    "storage_key",
    "status_upload",
    "varredura_status",
    "tentativas_upload",
    "data_upload",
)
CAMPOS_DA_ASSINATURA = (
    "id_assinatura",
    "tipo_assinante",
    "nome_assinante",
    "forma_assinatura",
    "data_hora",
)
COLUNAS_ASSINATURA = (
    *CAMPOS_DA_ASSINATURA,
    "id_usuario",
    "versao_relatorio_assinada",
    "conteudo_hash",
    "storage_key",
)


# --------------------------------------------------------------------------- leitura
def _linhas(comando: str, *args) -> list[dict]:
    with connection.cursor() as cursor:
        cursor.execute(comando, args or None)
        nomes = [coluna.name for coluna in cursor.description]
        return [dict(zip(nomes, linha, strict=True)) for linha in cursor.fetchall()]


def _uma(comando: str, *args) -> dict | None:
    linhas = _linhas(comando, *args)
    return linhas[0] if linhas else None


def _exigir_atendimento_visivel(id_atendimento) -> None:
    """404 quando o atendimento não existe ou o RLS não deixa ver (a API não revela qual)."""
    if not _uma(
        "select 1 as ok from atendimento where id_atendimento = %s and deletado_em is null",
        id_atendimento,
    ):
        raise NotFound("Atendimento não encontrado.")


def _relatorio_do_atendimento(id_atendimento, *, bloquear=False) -> dict | None:
    trava = " for update" if bloquear else ""
    return _uma(
        f"select {', '.join(COLUNAS_RELATORIO)} from relatorio_atendimento"  # noqa: S608
        f" where id_atendimento = %s and deletado_em is null{trava}",
        id_atendimento,
    )


def _especialistas(id_relatorio) -> list[dict]:
    return _linhas(
        "select id_usuario, papel from relatorio_especialista"
        " where id_relatorio = %s and deletado_em is null order by papel desc, id_usuario",
        id_relatorio,
    )


def _evidencias(id_atendimento) -> list[dict]:
    return _linhas(
        f"select {', '.join(COLUNAS_EVIDENCIA)} from evidencia"  # noqa: S608
        " where id_atendimento = %s and deletado_em is null order by data_captura, id_evidencia",
        id_atendimento,
    )


def _assinaturas(id_atendimento) -> list[dict]:
    return _linhas(
        f"select {', '.join(COLUNAS_ASSINATURA)} from assinatura"  # noqa: S608
        " where id_atendimento = %s and deletado_em is null order by data_hora, id_assinatura",
        id_atendimento,
    )


def _completo(relatorio: dict) -> dict:
    """O relatório com as listas do contrato (sem os excluídos)."""
    return {
        **relatorio,
        "especialistas": _especialistas(relatorio["id_relatorio"]),
        "tipos_treinamento": _tipos_treinamento(relatorio["id_atendimento"]),
        "evidencias": _evidencias(relatorio["id_atendimento"]),
        "assinaturas": _assinaturas(relatorio["id_atendimento"]),
    }


def obter_relatorio(id_atendimento) -> dict:
    _exigir_atendimento_visivel(id_atendimento)
    relatorio = _relatorio_do_atendimento(id_atendimento)
    if relatorio is None:
        raise NotFound("Este atendimento ainda não tem relatório.")
    return _completo(relatorio)


# ------------------------------------------------------------------ tipos de treinamento
def listar_tipos_treinamento() -> list[dict]:
    """Catálogo oficial de tipos de treinamento (tabela ``tipo_treinamento``).

    Só os tipos em uso, em ordem de nome, com o id para desempatar. Os ids são os do banco
    (identity), e é com eles que o aplicativo marca os tipos no relatório. O RLS libera a
    leitura para todo usuário ativo, mas não esconde os excluídos logicamente.
    """
    return _linhas(
        "select id_tipo_treinamento, nome from tipo_treinamento"
        " where deletado_em is null order by nome, id_tipo_treinamento"
    )


def _tipos_treinamento(id_atendimento) -> list[int]:
    """Ids dos tipos de treinamento ativos do atendimento (atendimento_tipo_treinamento)."""
    return [
        linha["id_tipo_treinamento"]
        for linha in _linhas(
            "select id_tipo_treinamento from atendimento_tipo_treinamento"
            " where id_atendimento = %s and deletado_em is null order by id_tipo_treinamento",
            id_atendimento,
        )
    ]


def _trocar_tipos_treinamento(id_atendimento, ids: list[int], status_relatorio: str) -> None:
    """Grava o conjunto de tipos de treinamento do atendimento, como o especialista confirmou.

    O conjunto é único por atendimento (decisão do grupo, migração 027): a abertura grava os
    tipos solicitados e o relatório ajusta. O que estiver gravado na finalização vale como o
    treinamento ministrado. Tipo desmarcado recebe exclusão lógica; marcar de novo reativa a
    mesma linha, sem duplicar a chave (id_atendimento, id_tipo_treinamento). Quem pode gravar
    é o RLS (app_atendimento_operavel); depois da finalização, a 027 recusa a mudança.

    ``status_relatorio`` é o status do relatório que está sendo salvo: só em rascunho a troca do
    conjunto invalida as assinaturas (veja o comentário no ponto em que isso acontece).
    """
    if ids:
        motivo = _uma("select motivo from atendimento where id_atendimento = %s", id_atendimento)
        if motivo["motivo"] != "treinamento":
            raise ValidationError(
                {"tipos_treinamento": ["Tipos de treinamento só valem no motivo treinamento."]}
            )
        existentes = {t["id_tipo_treinamento"] for t in listar_tipos_treinamento()}
        inexistentes = sorted(set(ids) - existentes)
        if inexistentes:
            raise ValidationError(
                {
                    "tipos_treinamento": [
                        f"Tipo de treinamento inexistente: {', '.join(map(str, inexistentes))}."
                    ]
                }
            )
    # Só grava o que mudou. Reenviar o mesmo conjunto não toca na tabela: depois da finalização,
    # o gatilho da 027 roda antes do ON CONFLICT e recusaria até um tipo que já está gravado.
    ativos = set(_tipos_treinamento(id_atendimento))
    desmarcados = sorted(ativos - set(ids))
    novos = [id_tipo for id_tipo in ids if id_tipo not in ativos]
    if not desmarcados and not novos:
        return
    with connection.cursor() as cursor:
        # Os tipos fazem parte do que foi assinado: quem assina atesta o treinamento que está no
        # relatório, e o tipo ministrado é um dos pontos desse treinamento. Só que a
        # fn_conteudo_hash do banco calcula o hash apenas com os campos de texto do relatório,
        # e a versão não sobe enquanto ele é rascunho. Sem este passo, daria para assinar, trocar
        # só os tipos e finalizar com assinaturas que não cobrem mais o conteúdo. Por isso a
        # troca real do conjunto exclui (logicamente) as assinaturas ativas do atendimento, as
        # do especialista e as do cliente, e elas precisam ser refeitas. Chegar aqui já quer
        # dizer que o conjunto mudou: reenviar o mesmo (o aparelho repete o último PUT da fila
        # offline) sai pelo retorno de cima e não invalida nada. Depois de finalizado não agimos:
        # o documento é protegido pela 026 e pela 027, e a edição passa só pelo Netafim Admin.
        if status_relatorio != "finalizado":
            cursor.execute(
                "update assinatura set deletado_em = now()"
                " where id_atendimento = %s and deletado_em is null",
                [id_atendimento],
            )
        if desmarcados:
            cursor.execute(
                "update atendimento_tipo_treinamento set deletado_em = now()"
                " where id_atendimento = %s and deletado_em is null"
                " and id_tipo_treinamento = any(%s)",
                [id_atendimento, desmarcados],
            )
        for id_tipo in novos:
            # O sync_seq é preenchido pelo gatilho trg_sync; o 0 só satisfaz o NOT NULL.
            cursor.execute(
                "insert into atendimento_tipo_treinamento"
                " (id_atendimento, id_tipo_treinamento, sync_seq) values (%s, %s, 0)"
                " on conflict (id_atendimento, id_tipo_treinamento) do update"
                " set deletado_em = null"
                " where atendimento_tipo_treinamento.deletado_em is not null",
                [id_atendimento, id_tipo],
            )


# --------------------------------------------------------------------------- relatório
def _tecnico_do_atendimento(id_atendimento) -> int | None:
    return _uma(
        "select id_tecnico_responsavel from atendimento where id_atendimento = %s",
        id_atendimento,
    )["id_tecnico_responsavel"]


def _conferir_responsavel(id_atendimento, gravado: int | None, pedido: int | None, usuario) -> None:
    """Regra do contrato (seção Especialista responsável) para a lista enviada no rascunho.

    Com técnico no atendimento, o responsável é ele, mesmo que a lista só repita o que já estava
    gravado. Sem técnico, é o próprio usuário autenticado, e só de Netafim ou distribuidor; outra
    pessoa editando o rascunho pode repetir o responsável gravado, que já passou por esta regra
    (o RLS não deixa reler a organização de outro usuário). O banco não confere nada disso.
    """
    if pedido is None:
        if gravado is not None:
            raise SemPermissao("O especialista responsável pode ser trocado, mas não removido.")
        return
    tecnico = _tecnico_do_atendimento(id_atendimento)
    if tecnico is not None:
        if pedido != tecnico:
            raise SemPermissao("O responsável precisa ser o técnico do atendimento.")
        return
    if pedido == usuario.pk:
        permitido = usuario.tipo_organizacao in (
            TipoOrganizacao.NETAFIM,
            TipoOrganizacao.DISTRIBUIDOR,
        )
    else:
        permitido = pedido == gravado
    if not permitido:
        raise SemPermissao(
            "Sem técnico no atendimento, o responsável é você mesmo, se for da Netafim ou de"
            " um distribuidor."
        )


def _trocar_especialistas(relatorio: dict, novos: list[dict], usuario) -> None:
    """Substitui a lista de especialistas (o PUT manda a lista inteira).

    Primeiro tira quem saiu e rebaixa o responsável antigo, depois grava a lista nova: o índice
    único parcial do banco não aceita dois responsáveis nem por um instante. Quando o
    responsável muda e o antigo já assinou como especialista, essa assinatura é excluída
    (exclusão lógica) para o novo responsável assinar (regra de troca de técnico, 12/12/2026).
    """
    id_relatorio = relatorio["id_relatorio"]
    atuais = {e["id_usuario"]: e["papel"] for e in _especialistas(id_relatorio)}
    desejados = {e["id_usuario"]: e["papel"] for e in novos}
    responsavel_antigo = next((u for u, p in atuais.items() if p == "responsavel"), None)
    responsavel_novo = next((u for u, p in desejados.items() if p == "responsavel"), None)
    # Confere mesmo com a lista igual à gravada, porque o técnico do atendimento pode ter mudado.
    # Depois de finalizado quem decide são os gatilhos do banco (só o Netafim Admin altera).
    if relatorio["status"] != "finalizado":
        _conferir_responsavel(
            relatorio["id_atendimento"], responsavel_antigo, responsavel_novo, usuario
        )
    if atuais == desejados:
        return

    with connection.cursor() as cursor:
        for id_usuario, papel in atuais.items():
            if id_usuario not in desejados:
                cursor.execute(
                    "update relatorio_especialista set deletado_em = now()"
                    " where id_relatorio = %s and id_usuario = %s",
                    [id_relatorio, id_usuario],
                )
            elif papel == "responsavel" and desejados[id_usuario] != "responsavel":
                cursor.execute(
                    "update relatorio_especialista set papel = 'apoio'"
                    " where id_relatorio = %s and id_usuario = %s",
                    [id_relatorio, id_usuario],
                )
        for id_usuario, papel in desejados.items():
            cursor.execute(
                "insert into relatorio_especialista (id_relatorio, id_usuario, papel, sync_seq)"
                " values (%s, %s, %s, 0)"
                " on conflict (id_relatorio, id_usuario)"
                " do update set papel = excluded.papel, deletado_em = null",
                [id_relatorio, id_usuario, papel],
            )
        if responsavel_antigo is not None and responsavel_antigo != responsavel_novo:
            cursor.execute(
                "update assinatura set deletado_em = now()"
                " where id_atendimento = %s and tipo_assinante = 'especialista'"
                " and id_usuario = %s and deletado_em is null",
                [relatorio["id_atendimento"], responsavel_antigo],
            )


def salvar_relatorio(id_atendimento, dados: dict, usuario) -> tuple[dict, bool]:
    """Cria (``True`` no segundo valor) ou atualiza o rascunho. Idempotente pelo id_relatorio."""
    _exigir_atendimento_visivel(id_atendimento)
    atual = _relatorio_do_atendimento(id_atendimento, bloquear=True)
    campos = {c: dados[c] for c in CAMPOS_DO_RELATORIO if c in dados}

    if atual is None:
        colunas = ["id_relatorio", "id_atendimento", "id_preenchido_por", "sync_seq", *campos]
        valores = [dados["id_relatorio"], id_atendimento, usuario.pk, 0, *campos.values()]
        with connection.cursor() as cursor:
            # Um id_relatorio que já é de outro atendimento cai no 23505 da chave primária, que
            # o tratador central (apps/core/erros.py) responde como 409 duplicado.
            cursor.execute(
                f"insert into relatorio_atendimento ({', '.join(colunas)})"  # noqa: S608
                f" values ({', '.join(['%s'] * len(valores))})",
                valores,
            )
        criado = _relatorio_do_atendimento(id_atendimento)
        if "especialistas" in dados:
            _trocar_especialistas(criado, dados["especialistas"], usuario)
        if "tipos_treinamento" in dados:
            _trocar_tipos_treinamento(id_atendimento, dados["tipos_treinamento"], criado["status"])
        return _completo(criado), True

    if str(atual["id_relatorio"]) != str(dados["id_relatorio"]):
        raise Duplicado("Este atendimento já tem um relatório com outro id_relatorio.")
    if "versao" not in dados:
        raise ValidationError({"versao": ["Informe a versão para atualizar o relatório."]})
    if dados["versao"] != atual["versao"]:
        raise ConflitoDeVersao(atual["versao"])

    mudou = {c: v for c, v in campos.items() if atual[c] != v}
    if mudou:
        with connection.cursor() as cursor:
            cursor.execute(
                f"update relatorio_atendimento set {', '.join(f'{c} = %s' for c in mudou)}"  # noqa: S608
                " where id_relatorio = %s",
                [*mudou.values(), atual["id_relatorio"]],
            )
    if "especialistas" in dados:
        _trocar_especialistas(atual, dados["especialistas"], usuario)
    if "tipos_treinamento" in dados:
        _trocar_tipos_treinamento(id_atendimento, dados["tipos_treinamento"], atual["status"])
    return _completo(_relatorio_do_atendimento(id_atendimento)), False


def finalizar_relatorio(id_atendimento) -> dict:
    """Pede ao banco para finalizar. Se faltar algo, o gatilho responde 23514 (vira 422)."""
    _exigir_atendimento_visivel(id_atendimento)
    relatorio = _relatorio_do_atendimento(id_atendimento, bloquear=True)
    if relatorio is None:
        raise NotFound("Este atendimento ainda não tem relatório.")
    if relatorio["status"] != "finalizado":
        # O técnico pode ter mudado depois da assinatura, sem o relatório ser atualizado. Sem
        # responsável gravado, o banco responde o que falta.
        tecnico = _tecnico_do_atendimento(id_atendimento)
        responsavel = next(
            (
                e["id_usuario"]
                for e in _especialistas(relatorio["id_relatorio"])
                if e["papel"] == "responsavel"
            ),
            None,
        )
        if tecnico is not None and responsavel not in (None, tecnico):
            raise SemPermissao(
                "O responsável do relatório não é mais o técnico do atendimento. Atualize o"
                " relatório antes de finalizar."
            )
        with connection.cursor() as cursor:
            cursor.execute(
                "update relatorio_atendimento set status = 'finalizado' where id_relatorio = %s",
                [relatorio["id_relatorio"]],
            )
        relatorio = _relatorio_do_atendimento(id_atendimento)
    return _completo(relatorio)


def agendar_envio_relatorio(id_relatorio_pdf) -> int:
    """Registra os canais disponíveis do solicitante para um PDF já persistido.

    O chamador precisa estar dentro de uma transação com ``app.current_user_id`` definido.
    A trava consultiva serializa chamadas concorrentes para o mesmo PDF; a checagem abaixo
    mantém a operação idempotente sem exigir alteração do esquema.
    """
    with transaction.atomic(), connection.cursor() as cursor:
        cursor.execute("select nullif(current_setting('app.current_user_id', true), '')")
        if cursor.fetchone()[0] is None:
            raise RuntimeError("O agendamento exige uma transação com ator definido para o RLS.")

        cursor.execute(
            "select pg_advisory_xact_lock(hashtextextended(%s, 0))",
            [f"envio-relatorio:{id_relatorio_pdf}"],
        )
        cursor.execute(
            "select r.id_atendimento, u.email, a.contato_solicitante "
            "from relatorio_pdf rp "
            "join relatorio_atendimento r on r.id_relatorio = rp.id_relatorio "
            "join atendimento a on a.id_atendimento = r.id_atendimento "
            "join usuario u on u.id_usuario = a.id_solicitante "
            "where rp.id_relatorio_pdf = %s and a.deletado_em is null",
            [id_relatorio_pdf],
        )
        registro = cursor.fetchone()
        if registro is None:
            raise NotFound("PDF de relatório não encontrado.")

        id_atendimento, email, telefone = registro
        destinatarios = []
        if email and email.strip():
            destinatarios.append(("email", email.strip().lower()))
        if telefone and telefone.strip():
            destinatarios.append(("whatsapp", telefone.strip()))

        criados = 0
        for canal, destinatario in destinatarios:
            cursor.execute(
                "select 1 from envio_comunicacao "
                "where tipo_comunicacao = 'relatorio' and id_relatorio_pdf = %s "
                "and canal = %s and lower(destinatario) = lower(%s) limit 1",
                [id_relatorio_pdf, canal, destinatario],
            )
            if cursor.fetchone() is not None:
                continue
            cursor.execute(
                "insert into envio_comunicacao "
                "(id_atendimento, tipo_comunicacao, id_relatorio_pdf, canal, destinatario) "
                "values (%s, 'relatorio', %s, %s, %s)",
                [id_atendimento, id_relatorio_pdf, canal, destinatario],
            )
            criados += 1
        return criados


# --------------------------------------------------------------------------- evidências
def chave_da_evidencia(id_atendimento, id_evidencia) -> str:
    return f"evidencias/{id_atendimento}/{id_evidencia}"


def _evidencia(id_evidencia, *, bloquear=False) -> dict | None:
    trava = " for update" if bloquear else ""
    return _uma(
        f"select {', '.join(COLUNAS_EVIDENCIA)} from evidencia"  # noqa: S608
        f" where id_evidencia = %s and deletado_em is null{trava}",
        id_evidencia,
    )


def _igual(gravado, enviado) -> bool:
    """Compara o valor do banco com o enviado sem cair em diferenças só de formato: datas com
    fuso diferente, Decimal do numeric(9,6) contra float, UUID contra texto."""
    if gravado is None or enviado is None:
        return gravado is None and enviado is None
    if isinstance(gravado, datetime) and isinstance(enviado, datetime):
        return gravado == enviado
    if isinstance(gravado, Decimal | float | int) and isinstance(enviado, Decimal | float | int):
        return round(float(gravado), 6) == round(float(enviado), 6)
    return str(gravado) == str(enviado)


def _mesmos_dados(registro: dict, dados: dict, campos) -> bool:
    return all(_igual(registro.get(c), dados.get(c)) for c in campos)


def registrar_evidencia(id_atendimento, dados: dict) -> tuple[dict, bool]:
    """Grava os metadados e define a storage_key. Repetir igual devolve o registro (200)."""
    _exigir_atendimento_visivel(id_atendimento)
    # Dois envios simultâneos do mesmo id: o segundo espera o primeiro confirmar e então cai no
    # "já existe" (200 ou 409), em vez de esbarrar na chave primária.
    with connection.cursor() as cursor:
        cursor.execute(
            "select pg_advisory_xact_lock(hashtextextended(%s, 0))",
            [f"evidencia:{dados['id_evidencia']}"],
        )
    existente = _evidencia(dados["id_evidencia"])
    if existente is not None:
        if str(existente["id_atendimento"]) == str(id_atendimento) and _mesmos_dados(
            existente, dados, CAMPOS_DA_EVIDENCIA
        ):
            return existente, False
        raise Duplicado("Já existe uma evidência com este id_evidencia e dados diferentes.")

    colunas = [*CAMPOS_DA_EVIDENCIA, "id_atendimento", "storage_key", "sync_seq"]
    valores = [
        *(dados.get(c) for c in CAMPOS_DA_EVIDENCIA),
        id_atendimento,
        chave_da_evidencia(id_atendimento, dados["id_evidencia"]),
        0,
    ]
    with connection.cursor() as cursor:
        cursor.execute(
            f"insert into evidencia ({', '.join(colunas)})"  # noqa: S608
            f" values ({', '.join(['%s'] * len(valores))})",
            valores,
        )
    return _evidencia(dados["id_evidencia"]), True


def _copiar_conferindo(fluxo, destino, limite: int) -> tuple[int, str]:
    """Copia o corpo da requisição para ``destino`` em blocos, somando tamanho e SHA-256."""
    soma = hashlib.sha256()
    tamanho = 0
    while bloco := fluxo.read(TAMANHO_DO_BLOCO):
        tamanho += len(bloco)
        if tamanho > limite:
            raise ArquivoGrandeDemais(limite)
        soma.update(bloco)
        destino.write(bloco)
    return tamanho, soma.hexdigest()


def receber_arquivo(
    id_evidencia, fluxo, content_type: str, transacao: armazenamento.TransacaoComArquivos
) -> tuple[dict, bool]:
    """Confere e grava o arquivo. O segundo valor diz se ele bateu com os metadados.

    Quando não bate, a evidência fica com ``status_upload = erro`` e ``tentativas_upload`` + 1,
    e quem chama responde 422 SEM levantar exceção, para essa marcação ser gravada (com
    ATOMIC_REQUESTS, uma exceção desfaria a transação inteira).
    """
    transacao.travar(f"arquivo-da-evidencia:{id_evidencia}")
    evidencia = _evidencia(id_evidencia, bloquear=True)
    if evidencia is None:
        raise NotFound("Evidência não encontrada.")
    if (content_type or "").split(";")[0].strip().lower() != evidencia["mime_type"]:
        raise TipoDeArquivoDiferente(evidencia["mime_type"])

    limite = LIMITE_POR_TIPO[evidencia["tipo_arquivo"]]
    with tempfile.TemporaryFile() as temporario:
        tamanho, hash_recebido = _copiar_conferindo(fluxo, temporario, limite)
        if tamanho != evidencia["tamanho_bytes"] or hash_recebido != evidencia["hash_arquivo"]:
            # Evidência já enviada: o arquivo bom continua gravado, então um reenvio que não bate
            # (por exemplo, cortado no meio) responde 422 sem mexer no estado nem nas tentativas.
            if evidencia["status_upload"] == "enviado":
                return evidencia, False
            with connection.cursor() as cursor:
                cursor.execute(
                    "update evidencia set status_upload = 'erro',"
                    " tentativas_upload = tentativas_upload + 1 where id_evidencia = %s",
                    [id_evidencia],
                )
            return _evidencia(id_evidencia), False

        # Já enviado com o mesmo hash: responde 200 sem regravar (reenvio seguro).
        if evidencia["status_upload"] == "enviado" and armazenamento.existe(
            evidencia["storage_key"]
        ):
            return evidencia, True

        temporario.seek(0)
        transacao.salvar(evidencia["storage_key"], File(temporario))
    with connection.cursor() as cursor:
        cursor.execute(
            "update evidencia set status_upload = 'enviado', data_upload = now()"
            " where id_evidencia = %s",
            [id_evidencia],
        )
    return _evidencia(id_evidencia), True


# --------------------------------------------------------------------------- assinaturas
def chave_da_assinatura(id_atendimento, id_assinatura) -> str:
    return f"assinaturas/{id_atendimento}/{id_assinatura}.png"


def _assinatura(id_assinatura) -> dict | None:
    return _uma(
        f"select id_atendimento, {', '.join(COLUNAS_ASSINATURA)} from assinatura"  # noqa: S608
        " where id_assinatura = %s and deletado_em is null",
        id_assinatura,
    )


def _sem_id_atendimento(registro: dict) -> dict:
    return {c: registro[c] for c in COLUNAS_ASSINATURA}


def registrar_assinatura(
    id_atendimento,
    dados: dict,
    imagem,
    id_usuario: int,
    transacao: armazenamento.TransacaoComArquivos,
) -> tuple[dict, bool]:
    """Grava a assinatura e, no desenho, a imagem PNG, na mesma operação.

    A imagem só é gravada depois que o banco aceitou a assinatura; se o banco recusar, nada vai
    para o armazenamento, e se a transação não for confirmada a imagem é apagada.
    Versão e hash do conteúdo assinado são do banco (o valor enviado é ignorado pelo gatilho).
    """
    _exigir_atendimento_visivel(id_atendimento)
    transacao.travar(f"assinatura:{dados['id_assinatura']}")
    existente = _assinatura(dados["id_assinatura"])
    if existente is not None:
        if str(existente["id_atendimento"]) == str(id_atendimento) and _mesmos_dados(
            existente, dados, CAMPOS_DA_ASSINATURA
        ):
            return _sem_id_atendimento(existente), False
        raise Duplicado("Já existe uma assinatura com este id_assinatura e dados diferentes.")

    # O técnico pode ter mudado sem o relatório ser atualizado: o responsável antigo, ainda
    # gravado, não assina mais. Sem técnico, o gatilho do banco confere o responsável gravado.
    if dados["tipo_assinante"] == "especialista":
        tecnico = _tecnico_do_atendimento(id_atendimento)
        if tecnico is not None and tecnico != id_usuario:
            raise SemPermissao("Só o técnico do atendimento assina como especialista.")

    desenho = dados["forma_assinatura"] == "desenho"
    if desenho:
        if imagem is None:
            raise ValidationError({"imagem": ["Envie o PNG do desenho da assinatura."]})
        if imagem.size > LIMITE_IMAGEM_ASSINATURA:
            raise ValidationError({"imagem": ["A imagem passa de 2 MB."]})
        if imagem.read(len(ASSINATURA_PNG)) != ASSINATURA_PNG:
            raise ValidationError({"imagem": ["A imagem precisa ser PNG."]})
        imagem.seek(0)

    chave = chave_da_assinatura(id_atendimento, dados["id_assinatura"]) if desenho else None
    # O especialista é sempre quem está autenticado; o cliente pode não ter conta.
    assinante = id_usuario if dados["tipo_assinante"] == "especialista" else None
    with connection.cursor() as cursor:
        cursor.execute(
            "insert into assinatura (id_assinatura, id_atendimento, tipo_assinante, id_usuario,"
            " nome_assinante, forma_assinatura, storage_key, data_hora,"
            " versao_relatorio_assinada, conteudo_hash, sync_seq)"
            " values (%s, %s, %s, %s, %s, %s, %s, %s, 1, %s, 0)",
            [
                dados["id_assinatura"],
                id_atendimento,
                dados["tipo_assinante"],
                assinante,
                dados["nome_assinante"],
                dados["forma_assinatura"],
                chave,
                dados["data_hora"],
                "0" * 64,
            ],
        )
    if desenho:
        transacao.salvar(chave, imagem)
    return _sem_id_atendimento(_assinatura(dados["id_assinatura"])), True
