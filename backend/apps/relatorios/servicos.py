"""Regras da API do relatório (contrato: docs/api/relatorios-openapi.yaml, versão 0.5.0).

O banco é a fonte da verdade: RLS decide quem vê e quem altera, e os gatilhos decidem versão,
hash da assinatura, finalização e a proteção do documento finalizado (migração 026). Este módulo
só faz o que o banco não faz: idempotência pelos UUIDs do aparelho, concorrência otimista pela
``versao``, geração da ``storage_key``, conferência do arquivo recebido (tamanho e SHA-256) e
geração do PDF do relatório finalizado.

As consultas são SQL direto porque as tabelas têm chave composta (relatorio_especialista) e
colunas calculadas por gatilho; o Django não cria nem altera nenhuma delas. Os nomes de coluna
montados com f-string vêm sempre das tuplas fixas deste arquivo, nunca da requisição; os valores vão
sempre como parâmetro (%s). Por isso o ``# noqa: S608``.
"""

import hashlib
import json
import logging
import re
import tempfile
from datetime import datetime
from decimal import Decimal

from django.core.files import File
from django.core.files.base import ContentFile
from django.db import connection, transaction
from django.utils import timezone
from rest_framework.exceptions import NotFound, ValidationError

from apps.contas.constantes import TipoOrganizacao
from apps.relatorios import armazenamento, pdf
from apps.relatorios.excecoes import (
    ArquivoDoRelatorioAusente,
    ArquivoGrandeDemais,
    ConflitoDeVersao,
    Duplicado,
    PdfEmGeracao,
    PdfIndisponivel,
    SemPermissao,
    TipoDeArquivoDiferente,
)
from apps.relatorios.sinais import pdf_do_relatorio_gerado

logger = logging.getLogger(__name__)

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
COLUNAS_PDF = (
    "id_relatorio_pdf",
    "id_relatorio",
    "versao",
    "storage_key",
    "hash_arquivo",
    "tamanho_bytes",
    "data_geracao",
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


def _json_como_dict(valor) -> dict:
    """Objeto JSON de uma coluna jsonb lida por cursor direto, sempre como ``dict``.

    O Django registra o jsonb como texto na conexão (quem desserializa é o JSONField do ORM), e
    as consultas deste módulo não passam pelo ORM: o cursor devolve o texto, e chamar ``.get``
    nele daria ``AttributeError``. Aqui o valor vira dict se já for dict ou se for o texto de um
    objeto JSON. Nulo, texto que não é JSON e JSON que não é objeto (lista, número, texto) viram
    ``{}``: quem lê só procura chaves, e a falta delas já tem outro caminho. O texto inválido
    deixa um aviso no log, sem o conteúdo, que pode ter dado pessoal.
    """
    if isinstance(valor, dict):
        return valor
    if isinstance(valor, str):
        try:
            lido = json.loads(valor)
        except ValueError:
            logger.warning("coluna jsonb com texto que não é JSON válido; usando vazio")
            return {}
        return lido if isinstance(lido, dict) else {}
    return {}


def _exigir_atendimento_visivel(id_atendimento) -> None:
    """404 quando o atendimento não existe ou o RLS não deixa ver (a API não revela qual)."""
    if not _uma(
        "select 1 as ok from atendimento where id_atendimento = %s and deletado_em is null",
        id_atendimento,
    ):
        raise NotFound("Atendimento não encontrado.")


def _travar_relatorio(id_atendimento, transacao: armazenamento.TransacaoComArquivos) -> None:
    """Faz as requisições que alteram o relatório ou geram o PDF dele esperarem a vez.

    A ordem das travas é a mesma em todos os fluxos, para duas requisições não esperarem uma pela
    outra: primeiro a do item enviado (a assinatura ou o arquivo da evidência, com a linha dela),
    depois esta, e só então a linha de relatorio_atendimento. Essa linha é travada pelo FOR UPDATE
    de quem salva ou finaliza e também, sem aparecer no código, pela chave estrangeira de quem
    insere em relatorio_pdf. Quem já tem a linha não pode pedir esta trava pela primeira vez.

    É uma trava consultiva porque quem só lê o PDF também passa por aqui: um FOR UPDATE exigiria a
    permissão de alterar o relatório, que o Cliente Admin não tem. Pedir de novo na mesma transação
    não espera.
    """
    transacao.travar(f"relatorio-do-atendimento:{id_atendimento}")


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


def salvar_relatorio(
    id_atendimento, dados: dict, usuario, transacao: armazenamento.TransacaoComArquivos
) -> tuple[dict, bool]:
    """Cria (``True`` no segundo valor) ou atualiza o rascunho. Idempotente pelo id_relatorio.

    Num relatório finalizado (só o Netafim Admin altera), mudar um texto sobe a versão. Qualquer
    mudança no que o PDF mostra, com ou sem versão nova, gera um PDF novo.
    """
    _exigir_atendimento_visivel(id_atendimento)
    _travar_relatorio(id_atendimento, transacao)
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
    if atual["status"] == "finalizado":
        gerar_pdf_se_pronto(id_atendimento, transacao)
    return _completo(_relatorio_do_atendimento(id_atendimento)), False


def finalizar_relatorio(id_atendimento, transacao: armazenamento.TransacaoComArquivos) -> dict:
    """Pede ao banco para finalizar. Se faltar algo, o gatilho responde 23514 (vira 422).

    Finalizado, gera o PDF se todos os arquivos das evidências já chegaram; senão, o PDF sai
    quando chegar o último (``receber_arquivo``).
    """
    _exigir_atendimento_visivel(id_atendimento)
    _travar_relatorio(id_atendimento, transacao)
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
    gerar_pdf_se_pronto(id_atendimento, transacao)
    return _completo(relatorio)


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
    # Arquivo que chega depois da finalização pode ser o último que faltava para o PDF. A trava do
    # relatório só é pedida aqui, e não no começo, para um envio demorado não segurar os outros.
    gerar_pdf_se_pronto(evidencia["id_atendimento"], transacao)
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

    Num relatório finalizado, a assinatura nova já gera o PDF que a inclui; uma falha na geração
    não muda o resultado do registro (veja ``gerar_pdf_se_pronto``).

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
    # Depois da imagem gravada, porque ela entra no PDF. Em rascunho a chamada não faz nada.
    gerar_pdf_se_pronto(id_atendimento, transacao)
    return _sem_id_atendimento(_assinatura(dados["id_assinatura"])), True


# --------------------------------------------------------------------------- PDF
# Decisão do grupo no #57: o PDF é gerado pelo servidor depois da finalização. Cada PDF é uma linha
# em relatorio_pdf, identificada pela versão do relatório e pela impressão do que ele mostra: a
# versão só sobe quando um texto muda, mas especialistas, assinaturas e tipos mudam sem ela subir.
# Nesse caso sai um PDF novo da mesma versão, e os anteriores ficam guardados. Quando o conteúdo
# volta a um estado que já teve PDF, sai outro, com um número no fim da chave: assim o PDF mais
# recente é sempre o do conteúdo atual, e quem envia ao cliente é avisado.
# O PDF só sai quando todos os arquivos das evidências chegaram, porque as fotos entram nele.
# Até lá, o GET do PDF responde 409 pdf_em_geracao.
#
# O formato da chave do PDF fica definido só aqui: chave_do_pdf monta, o padrão abaixo confere e
# _PDF_VALIDO lê a marca de anonimização dela. Quem mudar um precisa mudar os outros. O UUID vale
# só em minúsculas porque é assim que o Python o escreve.
_PADRAO_CHAVE_DO_PDF = re.compile(
    r"relatorios/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}"
    r"/v[0-9]+-[0-9a-f]{12}(-a[0-9a-f]{12})?(-([2-9]|[1-9][0-9]+))?\.pdf"
)


def chave_do_pdf(
    id_atendimento, versao: int, impressao: str, ordem: int = 1, marca: str | None = None
) -> str:
    """Chave do PDF. ``ordem`` conta os PDFs do mesmo conteúdo: só do segundo em diante aparece.

    ``marca`` resume as anonimizações que o PDF já respeita (veja ``_MARCA``). Sem nenhuma, a chave
    fica sem a marca.
    """
    da_marca = f"-a{marca}" if marca else ""
    da_ordem = "" if ordem == 1 else f"-{ordem}"
    return f"relatorios/{id_atendimento}/v{versao}-{impressao}{da_marca}{da_ordem}.pdf"


def chave_e_de_pdf_do_relatorio(chave: str) -> bool:
    """Diz se a chave é exatamente a de um PDF de relatório.

    O download pelo link não passa por login nem pelo banco, então esta conferência é o que
    impede a rota de entregar outro arquivo do armazenamento. Olhar só o começo da chave não
    basta: "relatorios/../evidencias/x" também começa com "relatorios/". O fullmatch exige que o
    texto inteiro siga o formato, sem sobra antes nem depois.
    """
    return re.fullmatch(_PADRAO_CHAVE_DO_PDF, chave) is not None


def nome_do_arquivo_pdf(protocolo: str, versao: int) -> str:
    return f"relatorio-{protocolo}-v{versao}.pdf"


def _pdfs_do_conteudo(id_atendimento, versao: int, impressao: str) -> list[str]:
    """Chaves dos PDFs já gravados com esta versão e esta impressão, com qualquer marca."""
    comeco = chave_do_pdf(id_atendimento, versao, impressao).removesuffix(".pdf")
    linhas = _linhas(
        "select storage_key from relatorio_pdf where starts_with(storage_key, %s)", comeco
    )
    return [linha["storage_key"] for linha in linhas]


# ------------------------------------------------------------------ anonimização (LGPD)
# PDF gerado antes de uma anonimização do cliente, de um especialista ou de um assinante está
# vencido: não é mais entregue por nenhum caminho, e no lugar sai um novo sem os dados do titular.
# O registro e o arquivo antigos ficam guardados. Quem informa as anonimizações é a função da
# migração 031, porque a API não lê log_auditoria.
#
# Cada PDF leva na chave a marca das anonimizações que ele já respeita, e só vale enquanto ela for
# igual à atual. Comparar datas não bastava: a data da anonimização é registrada antes do commit
# dela, e um PDF gerado nesse intervalo lia os nomes antigos e ficava com data posterior. Com a
# marca não importa quando a anonimização termina. A geração lê a marca antes de qualquer nome:
# - se a anonimização já tinha terminado, a marca a inclui e os nomes saem ocultos;
# - se terminar depois, no meio da geração ou depois dela, a marca atual passa a ser outra e o PDF
#   deixa de valer sozinho.
#
# A mesma expressão calcula a marca na geração e na conferência. O epoch não depende do fuso da
# sessão. Sem anonimização ela é nula e a chave não leva marca, como nos PDFs que já existiam.
_MARCA = (
    "left(encode(sha256(convert_to(string_agg("
    "z.entidade || ':' || z.id_entidade || ':' || extract(epoch from z.data_anonimizacao), ','"
    " order by z.entidade, z.id_entidade), 'UTF8')), 'hex'), 12)"
)
# Toda leitura de relatorio_pdf que serve para entregar o arquivo precisa desta condição. A função
# devolve zero linhas para quem não vê o atendimento, o que sozinho pareceria "nada foi
# anonimizado". Isso não libera o PDF porque o RLS de relatorio_pdf usa a mesma regra
# (app_atendimento_visivel) e esconde a linha. Os dois precisam estar no mesmo comando: em
# consultas separadas, o acesso poderia mudar entre uma e outra.
_PDF_VALIDO = (
    " substring(p.storage_key from '-a([0-9a-f]{12})') is not distinct from"  # noqa: S608
    f" (select {_MARCA} from fn_anonimizacoes_do_atendimento(r.id_atendimento) z)"
)
NOME_DO_CLIENTE_ANONIMIZADO = "Cliente anonimizado"
NOME_DA_FAZENDA_ANONIMIZADA = "Fazenda anonimizada"
NOME_DO_USUARIO_ANONIMIZADO = "Usuário anonimizado"


def pdf_pode_ser_baixado(chave: str) -> bool:
    """O ator atual vê o PDF desta ``storage_key`` e ele não está vencido?

    Sem ator, sem acesso ao atendimento ou sem registro a resposta é não.
    """
    return (
        _uma(
            "select 1 as ok from relatorio_pdf p"  # noqa: S608
            " join relatorio_atendimento r on r.id_relatorio = p.id_relatorio"
            f" where p.storage_key = %s and r.deletado_em is null and {_PDF_VALIDO}",
            chave,
        )
        is not None
    )


def _anonimizacoes(id_atendimento) -> dict:
    """O que ocultar no PDF e a marca que vai na chave, tirados de uma leitura só.

    ``marca`` é ``None`` se ninguém foi anonimizado, ``cliente`` diz se o cliente foi e ``usuarios``
    traz os ids dos especialistas e assinantes que foram.
    """
    return _uma(
        f"select {_MARCA} as marca,"  # noqa: S608
        " coalesce(bool_or(z.entidade = 'cliente'), false) as cliente,"
        " coalesce(array_agg(z.id_entidade) filter (where z.entidade = 'usuario'),"
        " array[]::integer[]) as usuarios"
        " from fn_anonimizacoes_do_atendimento(%s) z",
        id_atendimento,
    )


def _assinatura_no_pdf(assinatura: dict, anonimizacoes: dict) -> dict:
    """A assinatura como o PDF mostra: do titular anonimizado, sem o nome e sem o desenho.

    A linha do banco não muda. Com ``titular_anonimizado``, ``pdf.py`` não lê o desenho, e por isso
    a falta dele no armazenamento não impede a geração.
    """
    if assinatura["tipo_assinante"] == "cliente" and anonimizacoes["cliente"]:
        nome = NOME_DO_CLIENTE_ANONIMIZADO
    elif assinatura["id_usuario"] in anonimizacoes["usuarios"]:
        nome = NOME_DO_USUARIO_ANONIMIZADO
    else:
        return assinatura
    return {**assinatura, "nome_assinante": nome, "titular_anonimizado": True}


def _impressao_do_pdf(dados: dict) -> str:
    """Identifica o conteúdo que o PDF mostra: muda quando ele muda, e só então.

    Entra o que ``pdf.montar_pdf`` desenha. Ficam de fora a hora da geração e as colunas de
    controle, que mudam sem mudar o documento. Os arquivos entram pela storage_key.

    ``cliente`` e ``fazenda`` também ficam de fora: eles vêm de um join que o RLS filtra conforme
    quem lê, e a impressão não pode mudar conforme quem gera. Por isso corrigir o cadastro do
    cliente não gera PDF novo, como já não gerava. A anonimização do cliente gera, porque muda a
    marca que vai na chave ao lado da impressão.
    """

    def so(itens, *campos):
        return [{campo: item.get(campo) for campo in campos} for item in itens]

    mostrado = {
        campo: dados.get(campo)
        for campo in (
            "protocolo",
            "motivo",
            "tipo_atendimento",
            "cidade",
            "data_abertura",
            "data_finalizacao",
            "versao",
            "tipos_treinamento",
        )
    }
    mostrado["relatorio"] = {c: dados["relatorio"].get(c) for c in CAMPOS_DO_RELATORIO}
    mostrado["especialistas"] = so(dados["especialistas"], "nome", "papel")
    mostrado["evidencias"] = so(
        dados["evidencias"], "etapa", "tipo_arquivo", "data_captura", "storage_key"
    )
    mostrado["assinaturas"] = so(
        dados["assinaturas"],
        "tipo_assinante",
        "nome_assinante",
        "data_hora",
        "versao_relatorio_assinada",
        "forma_assinatura",
        "storage_key",
    )
    canonico = json.dumps(mostrado, sort_keys=True, default=str)
    return hashlib.sha256(canonico.encode()).hexdigest()[:12]


def _evidencias_pendentes(id_atendimento) -> bool:
    return bool(
        _uma(
            "select 1 as ok from evidencia where id_atendimento = %s and deletado_em is null"
            " and status_upload <> 'enviado' limit 1",
            id_atendimento,
        )
    )


def _dados_do_pdf(relatorio: dict, anonimizacoes: dict) -> dict:
    """Tudo o que o PDF mostra, lido com o ator da requisição (RLS).

    ``anonimizacoes`` precisa ter sido lido antes desta chamada (veja ``_MARCA``).
    """
    id_atendimento = relatorio["id_atendimento"]
    atendimento = _uma(
        "select a.numero_protocolo, a.motivo, a.tipo_atendimento, a.nome_produtor,"
        " a.nome_fazenda_informado, a.cidade, a.snapshot_cliente, a.snapshot_propriedade,"
        " a.data_abertura, c.nome as nome_cliente, p.nome_fazenda"
        " from atendimento a"
        " left join cliente c on c.id_cliente = a.id_cliente"
        " left join propriedade p on p.id_propriedade = a.id_propriedade"
        " where a.id_atendimento = %s",
        id_atendimento,
    )
    snapshot_cliente = _json_como_dict(atendimento["snapshot_cliente"])
    snapshot_propriedade = _json_como_dict(atendimento["snapshot_propriedade"])
    # Os nomes vêm da função fn_especialistas_do_relatorio (migração 028), que aplica a mesma regra
    # de visibilidade do atendimento e já devolve o responsável antes dos apoios, por nome. Um join
    # direto com usuario não serve: o RLS dessa tabela só mostra ao técnico a própria linha, e os
    # especialistas de apoio sumiriam do PDF. Sem a função no banco a geração falha e a rota
    # responde 409 pdf_em_geracao até a migração ser aplicada. O especialista anonimizado já vem com
    # o nome trocado, porque fn_anonimizar_usuario troca o nome na própria tabela usuario.
    especialistas = _linhas(
        "select nome, papel from fn_especialistas_do_relatorio(%s)", relatorio["id_relatorio"]
    )
    tipos = _linhas(
        "select t.nome from atendimento_tipo_treinamento a"
        " join tipo_treinamento t on t.id_tipo_treinamento = a.id_tipo_treinamento"
        " where a.id_atendimento = %s and a.deletado_em is null order by t.nome",
        id_atendimento,
    )
    return {
        "protocolo": atendimento["numero_protocolo"],
        "motivo": atendimento["motivo"],
        "tipo_atendimento": atendimento["tipo_atendimento"],
        "cliente": NOME_DO_CLIENTE_ANONIMIZADO
        if anonimizacoes["cliente"]
        else snapshot_cliente.get("nome")
        or atendimento["nome_cliente"]
        or atendimento["nome_produtor"],
        "fazenda": NOME_DA_FAZENDA_ANONIMIZADA
        if anonimizacoes["cliente"]
        else snapshot_propriedade.get("nome_fazenda")
        or atendimento["nome_fazenda"]
        or atendimento["nome_fazenda_informado"],
        "cidade": atendimento["cidade"],
        "data_abertura": atendimento["data_abertura"],
        "data_finalizacao": relatorio["data_finalizacao"],
        "versao": relatorio["versao"],
        "relatorio": relatorio,
        "especialistas": especialistas,
        "tipos_treinamento": [t["nome"] for t in tipos],
        "evidencias": _evidencias(id_atendimento),
        "assinaturas": [_assinatura_no_pdf(a, anonimizacoes) for a in _assinaturas(id_atendimento)],
        "gerado_em": timezone.now(),
    }


def _ler_arquivo_obrigatorio(chave: str) -> bytes:
    """Lê um arquivo que tem de estar no PDF; se ele não puder ser lido, interrompe a geração.

    O aviso no log leva a chave para dar para localizar o arquivo que sumiu. A exceção sai de
    dentro de ``pdf.montar_pdf`` e vai até ``gerar_pdf_se_pronto``, que explica por que o PDF não
    pode sair sem o arquivo.
    """
    try:
        return armazenamento.ler(chave)
    except OSError as erro:
        logger.warning("arquivo do relatório não encontrado no armazenamento: %s", chave)
        raise ArquivoDoRelatorioAusente() from erro


def gerar_pdf_se_pronto(
    id_atendimento, transacao: armazenamento.TransacaoComArquivos
) -> dict | None:
    """Gera o PDF do conteúdo atual do relatório finalizado, se ainda não existe e se pode.

    Só o PDF mais recente é reaproveitado, e só se for do conteúdo atual. Se o conteúdo voltou a
    um estado que já teve PDF (um apoio removido e incluído de novo, por exemplo), sai outro: o
    mais recente precisa ser o atual, e o sinal precisa avisar quem envia ao cliente. PDF vencido
    por uma anonimização também não é reaproveitado, mesmo que o conteúdo fosse igual.

    Devolve a linha de relatorio_pdf do conteúdo atual, ou ``None`` quando o relatório não está
    finalizado, quando falta arquivo de evidência ou quando a geração falhou (inclusive recusada
    pelo RLS, para quem vê o atendimento e não o opera). Os PDFs anteriores não são apagados nem
    alterados. A falha não derruba a operação que chamou (finalizar, assinar, enviar arquivo, ler
    o PDF): tudo roda num savepoint, é registrado no log e tentado de novo na próxima
    oportunidade. O receptor de ``pdf_do_relatorio_gerado`` roda dentro do mesmo savepoint (veja
    ``sinais.py``).

    Foto ou desenho de assinatura que sumiu do armazenamento também conta como falha. Se o PDF
    saísse sem a imagem, ele ficaria registrado para sempre, porque as leituras seguintes
    devolvem o que já existe e nunca o refazem, nem com o arquivo de volta. Sem registro,
    a próxima leitura tenta de novo. Já o arquivo que existe mas não abre como imagem não impede
    o PDF: tentar outra vez não mudaria nada, e no lugar dele entra um aviso (veja ``pdf.py``).
    """
    relatorio = _relatorio_do_atendimento(id_atendimento)
    if relatorio is None or relatorio["status"] != "finalizado":
        return None
    # Duas requisições ao mesmo tempo (finalizar e enviar o último arquivo) geram um PDF só. Quem
    # salva ou finaliza já tem esta trava; quem assina, envia arquivo ou lê o PDF a pega aqui.
    _travar_relatorio(id_atendimento, transacao)
    relatorio = _relatorio_do_atendimento(id_atendimento)

    # Só recebe a chave quando o arquivo vai ser gravado: descartar apaga o que estiver nela, e o
    # PDF que já existe não pode ser apagado por uma falha anterior a isso.
    a_descartar = None
    try:
        with transaction.atomic():
            # Uma leitura só, antes de qualquer nome ou assinatura: é a ordem que garante que um
            # PDF com dados antigos nunca leve a marca nova.
            anonimizacoes = _anonimizacoes(id_atendimento)
            dados = _dados_do_pdf(relatorio, anonimizacoes)
            conteudo_atual = (id_atendimento, relatorio["versao"], _impressao_do_pdf(dados))
            do_conteudo = _pdfs_do_conteudo(*conteudo_atual)
            recente = pdf_mais_recente(id_atendimento)
            if recente is not None and recente["storage_key"] in do_conteudo:
                return recente
            if _evidencias_pendentes(id_atendimento):
                return None
            chave = chave_do_pdf(
                *conteudo_atual, ordem=len(do_conteudo) + 1, marca=anonimizacoes["marca"]
            )
            conteudo = pdf.montar_pdf(dados, _ler_arquivo_obrigatorio)
            a_descartar = chave
            transacao.salvar(chave, ContentFile(conteudo))
            with connection.cursor() as cursor:
                cursor.execute(
                    "insert into relatorio_pdf (id_relatorio, versao, storage_key, hash_arquivo,"
                    " tamanho_bytes) values (%s, %s, %s, %s, %s) returning id_relatorio_pdf",
                    [
                        relatorio["id_relatorio"],
                        relatorio["versao"],
                        chave,
                        hashlib.sha256(conteudo).hexdigest(),
                        len(conteudo),
                    ],
                )
                id_relatorio_pdf = cursor.fetchone()[0]
            pdf_do_relatorio_gerado.send(
                sender=__name__,
                id_relatorio_pdf=id_relatorio_pdf,
                id_atendimento=id_atendimento,
                versao=relatorio["versao"],
            )
    except Exception:
        logger.exception("não foi possível gerar o PDF do relatório %s", relatorio["id_relatorio"])
        if a_descartar:
            transacao.descartar(a_descartar)
        return None
    # Se uma anonimização terminou durante a geração, o PDF recém-gravado já não vale e isto devolve
    # None. Na leitura do PDF a resposta é 409 e a gravação é desfeita; nas alterações o registro
    # fica, vencido. Nos dois casos a próxima leitura gera o certo.
    return pdf_mais_recente(id_atendimento)


def ler_arquivo_do_pdf(chave: str, hash_esperado: str) -> bytes:
    """Bytes do PDF guardado, conferidos com o SHA-256 gravado quando ele foi gerado.

    É a mesma conferência para quem pede o link e para quem baixa por ele. Se o arquivo sumiu ou
    não é o que foi gerado, levanta ``PdfIndisponivel`` (503) e nenhum byte sai.
    """
    try:
        conteudo = armazenamento.ler(chave)
    except OSError:
        logger.error("PDF registrado ausente no armazenamento: storage_key=%s", chave)
        raise PdfIndisponivel() from None
    if hashlib.sha256(conteudo).hexdigest() != hash_esperado:
        logger.error("PDF guardado não bate com o hash gravado: storage_key=%s", chave)
        raise PdfIndisponivel()
    return conteudo


def obter_pdf(id_atendimento, transacao: armazenamento.TransacaoComArquivos) -> tuple[dict, str]:
    """PDF do conteúdo atual e o nome do arquivo para download (rota GET .../relatorio/pdf).

    404 se o atendimento não é visível ou o relatório não existe ou não foi finalizado; 409
    ``pdf_em_geracao`` se o PDF do conteúdo atual não existe e não pôde ser gerado agora (falta
    arquivo de evidência, a geração falhou ou quem pede não opera o atendimento). O PDF anterior
    não é devolvido no lugar, nem quando venceu por uma anonimização. 503 ``pdf_indisponivel`` se
    o PDF está registrado mas o arquivo dele sumiu ou não bate com o hash gravado: um PDF já
    registrado não é refeito.
    """
    _exigir_atendimento_visivel(id_atendimento)
    relatorio = _relatorio_do_atendimento(id_atendimento)
    if relatorio is None or relatorio["status"] != "finalizado":
        raise NotFound("O relatório deste atendimento ainda não foi finalizado.")
    gerado = gerar_pdf_se_pronto(id_atendimento, transacao)
    if gerado is None:
        raise PdfEmGeracao()
    # O registro de relatorio_pdf fica no banco, mas o arquivo mora fora dele. Sem esta conferência
    # a rota responderia 200 com um link que depois daria erro.
    ler_arquivo_do_pdf(gerado["storage_key"], gerado["hash_arquivo"].strip())
    protocolo = _uma(
        "select numero_protocolo from atendimento where id_atendimento = %s", id_atendimento
    )["numero_protocolo"]
    return gerado, nome_do_arquivo_pdf(protocolo, gerado["versao"])


def pdf_mais_recente(id_atendimento) -> dict | None:
    """PDF mais recente do atendimento, para outros módulos (por exemplo, o envio ao cliente).

    Devolve ``id_relatorio_pdf`` (a FK de envio_comunicacao), ``id_relatorio``, ``versao``,
    ``storage_key``, ``hash_arquivo``, ``tamanho_bytes`` e ``data_geracao``, ou ``None`` se o
    atendimento ainda não tem PDF ou se todos venceram por uma anonimização. Só lê: não gera. A
    leitura passa pelo RLS do ator atual.

    É o último PDF gravado. Toda alteração feita pelas rotas do relatório gera o PDF na hora, então
    ele costuma ser o do conteúdo atual, mesmo quando o conteúdo volta a um estado anterior. Fica
    para trás se a geração falhou, se falta arquivo de evidência ou se o que mudou veio de fora do
    relatório (o nome de um especialista, por exemplo). Para garantir o do conteúdo atual, use
    ``obter_pdf`` ou ``gerar_pdf_se_pronto``.
    """
    return _uma(
        f"select {', '.join(f'p.{c}' for c in COLUNAS_PDF)} from relatorio_pdf p"  # noqa: S608
        " join relatorio_atendimento r on r.id_relatorio = p.id_relatorio"
        f" where r.id_atendimento = %s and r.deletado_em is null and {_PDF_VALIDO}"
        " order by p.versao desc, p.id_relatorio_pdf desc limit 1",
        id_atendimento,
    )


def ler_pdf(id_relatorio_pdf: int) -> bytes:
    """Bytes do PDF, para anexar no e-mail ou mandar como documento no WhatsApp.

    Confere o SHA-256 gravado; ``NotFound`` se o registro não existe, o RLS não deixa ver ou o PDF
    venceu por uma anonimização (use ``pdf_mais_recente`` para achar o que vale), e
    ``ValueError`` se o arquivo guardado não bate com o hash ou não está no armazenamento.
    """
    registro = _uma(
        "select p.storage_key, p.hash_arquivo from relatorio_pdf p"  # noqa: S608
        " join relatorio_atendimento r on r.id_relatorio = p.id_relatorio"
        f" where p.id_relatorio_pdf = %s and {_PDF_VALIDO}",
        id_relatorio_pdf,
    )
    if registro is None:
        raise NotFound("PDF do relatório não encontrado.")
    try:
        conteudo = armazenamento.ler(registro["storage_key"])
    except FileNotFoundError:
        raise ValueError(
            f"o arquivo do PDF {id_relatorio_pdf} não foi encontrado no armazenamento"
        ) from None
    if hashlib.sha256(conteudo).hexdigest() != registro["hash_arquivo"].strip():
        raise ValueError(f"o arquivo do PDF {id_relatorio_pdf} não bate com o hash gravado")
    return conteudo
