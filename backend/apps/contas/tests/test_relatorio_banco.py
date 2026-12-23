"""
Relatório do atendimento: o que o PostgreSQL garante, testado como a API rodaria (papel
``app_django``, com o usuário como ator).

Ainda não existe API de relatórios; por isso os comandos vão em SQL direto. A migração 026 fecha
as lacunas da RF24/RN15 (documento finalizado) e da assinatura do especialista; o banco-modelo já
a traz, com as demais migrações.
"""

import uuid

import pytest
from django.db import DatabaseError, connection

from apps.contas import contexto

from .conftest import MIGRACOES

MIGRACAO_026 = MIGRACOES / "026_protege_documento_finalizado_e_assinatura.sql"
MOTIVOS = (
    "digital_farming",
    "duvidas",
    "entrega_tecnica",
    "pos_venda",
    "programacao_feiras",
    "treinamento",
)
TEXTOS = (
    "descricao_constatacoes",
    "atividades_executadas",
    "plano_acao",
    "conclusao_visita",
    "local_treinamento",
)
ETAPA_DA_EVIDENCIA = {
    "evidencia_constatacao": "constatacao",
    "evidencia_atividade": "atividade",
    "evidencia_geral": "geral",
}


def executar(ator, comando: str, *args) -> int:
    """Um comando como app_django, com ``ator`` no contexto do RLS. Devolve as linhas afetadas."""
    with contexto.como_ator(ator.pk), connection.cursor() as cursor:
        cursor.execute(comando, args or None)
        return cursor.rowcount


def bloqueado(ator, comando: str, *args) -> bool:
    """O banco recusou o comando, por erro ou por não alcançar linha nenhuma."""
    try:
        return executar(ator, comando, *args) == 0
    except DatabaseError:
        return True


class Cenario:
    """Atendimento aberto por um cliente, com um técnico da Netafim vinculado."""

    def __init__(self, banco_sql, motivo, solicitante, tecnico):
        self.sql, self.motivo = banco_sql, motivo
        self.cliente, self.tecnico = solicitante, tecnico
        self.atendimento, self.relatorio = uuid.uuid4(), uuid.uuid4()
        tipo = "online" if motivo in ("digital_farming", "duvidas") else None
        banco_sql.executar(
            "insert into atendimento (id_atendimento, origem, motivo, id_solicitante, id_cliente,"
            " contato_solicitante, tipo_atendimento)"
            " values (%s, 'cliente_final', %s, %s, %s, '000', %s)",
            self.atendimento,
            motivo,
            solicitante.pk,
            solicitante.cliente_id,
            tipo,
        )
        banco_sql.executar("begin")
        banco_sql.executar("set local app.acao_sistema = 'on'")
        banco_sql.executar(
            "update atendimento set id_tecnico_responsavel = %s where id_atendimento = %s",
            tecnico.pk,
            self.atendimento,
        )
        banco_sql.executar("commit")

    @property
    def obrigatorios(self) -> set[str]:
        return {
            c
            for (c,) in self.sql.todos(
                "select campo from motivo_campo_relatorio"
                " where motivo = %s and obrigatorio and deletado_em is null",
                self.motivo,
            )
        }

    def evidencia(self, ator, etapa, *, tipo="foto", mime="image/jpeg", origem="camera_app"):
        ident = uuid.uuid4()
        executar(
            ator,
            "insert into evidencia (id_evidencia, id_atendimento, etapa, tipo_arquivo,"
            " storage_key, mime_type, tamanho_bytes, hash_arquivo, origem_captura, data_captura)"
            " values (%s, %s, %s, %s, %s, %s, 10, %s, %s, now())",
            ident,
            self.atendimento,
            etapa,
            tipo,
            f"teste/{ident}",
            mime,
            "a" * 64,
            origem,
        )
        return ident

    def comando_assinatura(self, tipo, id_usuario):
        """Comando e valores de uma assinatura; versão e hash quem calcula é o banco."""
        ident = uuid.uuid4()
        return ident, (
            "insert into assinatura (id_assinatura, id_atendimento, tipo_assinante, id_usuario,"
            " nome_assinante, forma_assinatura, data_hora, versao_relatorio_assinada,"
            " conteudo_hash) values (%s, %s, %s, %s, 'Teste', 'nome_digitado', now(), 1, %s)",
            ident,
            self.atendimento,
            tipo,
            id_usuario,
            "0" * 64,
        )

    def preencher(self, *, sem: str | None = None):
        """O técnico preenche tudo o que o motivo exige, menos o campo ``sem``."""
        campos = self.obrigatorios - {sem}
        executar(
            self.tecnico,
            "insert into relatorio_atendimento (id_relatorio, id_atendimento, id_preenchido_por)"
            " values (%s, %s, %s)",
            self.relatorio,
            self.atendimento,
            self.tecnico.pk,
        )
        executar(
            self.tecnico,
            "insert into relatorio_especialista (id_relatorio, id_usuario, papel)"
            " values (%s, %s, 'responsavel')",
            self.relatorio,
            self.tecnico.pk,
        )
        for campo in campos & set(TEXTOS):
            executar(
                self.tecnico,
                f"update relatorio_atendimento set {campo} = 'texto' where id_relatorio = %s",  # noqa: S608
                self.relatorio,
            )
        if "qtd_pessoas_treinadas" in campos:
            executar(
                self.tecnico,
                "update relatorio_atendimento set qtd_pessoas_treinadas = 3"
                " where id_relatorio = %s",
                self.relatorio,
            )
        if "tipo_treinamento" in campos:
            self.sql.executar(
                "insert into atendimento_tipo_treinamento (id_atendimento, id_tipo_treinamento)"
                " select %s, min(id_tipo_treinamento) from tipo_treinamento",
                self.atendimento,
            )
        if sem == "tipo_atendimento":
            self.sql.executar(
                "update atendimento set tipo_atendimento = null where id_atendimento = %s",
                self.atendimento,
            )
        self.evidencias = {
            etapa: self.evidencia(self.tecnico, etapa)
            for campo, etapa in ETAPA_DA_EVIDENCIA.items()
            if campo in campos
        }
        self.assinaturas = {}
        # assina depois do conteúdo: a assinatura vale para o hash do que está escrito
        for tipo, id_usuario in (("especialista", self.tecnico.pk), ("cliente", None)):
            if f"assinatura_{tipo}" in campos:
                ident, comando = self.comando_assinatura(tipo, id_usuario)
                executar(self.tecnico, *comando)
                self.assinaturas[tipo] = ident
        return self

    def finalizar(self, ator=None):
        return executar(
            ator or self.tecnico,
            "update relatorio_atendimento set status = 'finalizado' where id_relatorio = %s",
            self.relatorio,
        )


@pytest.fixture
def novo_cenario(banco_sql, cliente_usuario, netafim_usuario):
    def _novo(motivo="pos_venda"):
        return Cenario(banco_sql, motivo, cliente_usuario, netafim_usuario)

    return _novo


@pytest.fixture
def finalizado(novo_cenario):
    cenario = novo_cenario().preencher()
    assert cenario.finalizar() == 1
    return cenario


# --------------------------------------------------------------------------- finalização


@pytest.mark.parametrize("motivo", MOTIVOS)
def test_tecnico_finaliza_com_todos_os_obrigatorios_do_motivo(novo_cenario, motivo):
    assert novo_cenario(motivo).preencher().finalizar() == 1


CASOS_DE_FALTA = [
    ("digital_farming", "tipo_atendimento", "tipo do atendimento"),
    ("pos_venda", "descricao_constatacoes", "constatações"),
    ("pos_venda", "evidencia_constatacao", "foto/vídeo das constatações"),
    ("pos_venda", "atividades_executadas", "atividades executadas"),
    ("pos_venda", "evidencia_atividade", "foto/vídeo das atividades"),
    ("pos_venda", "plano_acao", "plano de ação"),
    ("pos_venda", "conclusao_visita", "conclusão da visita"),
    ("pos_venda", "assinatura_especialista", "assinatura do especialista"),
    ("pos_venda", "assinatura_cliente", "assinatura do cliente"),
    ("treinamento", "tipo_treinamento", "tipo de treinamento"),
    ("treinamento", "local_treinamento", "local do treinamento"),
    ("treinamento", "qtd_pessoas_treinadas", "número de pessoas"),
    ("programacao_feiras", "evidencia_geral", "foto/vídeo do atendimento"),
]


@pytest.mark.parametrize(("motivo", "campo", "mensagem"), CASOS_DE_FALTA)
def test_banco_recusa_finalizar_sem_um_obrigatorio(novo_cenario, motivo, campo, mensagem):
    cenario = novo_cenario(motivo).preencher(sem=campo)
    with pytest.raises(DatabaseError, match=mensagem):
        cenario.finalizar()


def test_pdf_anexo_nao_vale_como_evidencia_geral(novo_cenario):
    cenario = novo_cenario("programacao_feiras").preencher(sem="evidencia_geral")
    pdf = {"tipo": "documento", "mime": "application/pdf", "origem": "anexo"}
    with pytest.raises(DatabaseError, match="ck_evid_documento"):
        cenario.evidencia(cenario.tecnico, "geral", **pdf)
    cenario.evidencia(cenario.tecnico, "anexo_extra", **pdf)
    with pytest.raises(DatabaseError, match="foto/vídeo do atendimento"):
        cenario.finalizar()


def test_assinatura_deixa_de_valer_se_o_conteudo_mudar(novo_cenario):
    cenario = novo_cenario().preencher()
    executar(
        cenario.tecnico,
        "update relatorio_atendimento set plano_acao = 'outro' where id_relatorio = %s",
        cenario.relatorio,
    )
    with pytest.raises(DatabaseError, match="assinatura do especialista"):
        cenario.finalizar()


# --------------------------------------------------------------------------- o que já é protegido


def test_so_o_netafim_admin_edita_o_conteudo_finalizado(finalizado, netafim_admin, banco_sql):
    comando = "update relatorio_atendimento set plano_acao = 'novo' where id_relatorio = %s"
    assert bloqueado(finalizado.tecnico, comando, finalizado.relatorio)
    assert bloqueado(finalizado.cliente, comando, finalizado.relatorio)
    assert executar(netafim_admin, comando, finalizado.relatorio) == 1
    assert banco_sql.um("select count(*) from relatorio_versao") == 1


def test_cliente_de_outra_organizacao_nao_alcanca_o_relatorio(
    finalizado, criar_usuario, outro_cliente
):
    de_fora = criar_usuario("cliente", "usuario", org=outro_cliente)
    assert bloqueado(
        de_fora,
        "update relatorio_atendimento set deletado_em = now() where id_relatorio = %s",
        finalizado.relatorio,
    )
    with pytest.raises(DatabaseError, match="row-level security"):
        finalizado.evidencia(de_fora, "geral")


@pytest.mark.parametrize(
    "tabela", ["relatorio_atendimento", "relatorio_especialista", "evidencia", "assinatura"]
)
def test_a_api_nao_apaga_linha_do_relatorio(finalizado, tabela):
    with pytest.raises(DatabaseError, match="permission denied"):
        executar(finalizado.tecnico, f"delete from {tabela}")  # noqa: S608


# --------------------------------------------------------------------------- RF24 / RN15
# Depois da finalização, só o Netafim Admin altera o documento (migração 026).


@pytest.mark.parametrize("quem", ["cliente", "tecnico"])
def test_relatorio_finalizado_nao_pode_ser_excluido(finalizado, quem):
    assert bloqueado(
        getattr(finalizado, quem),
        "update relatorio_atendimento set deletado_em = now() where id_relatorio = %s",
        finalizado.relatorio,
    )


@pytest.mark.parametrize("mudanca", ["deletado_em = now()", "hash_arquivo = repeat('b', 64)"])
def test_evidencia_de_relatorio_finalizado_nao_muda(finalizado, mudanca):
    assert bloqueado(
        finalizado.cliente,
        f"update evidencia set {mudanca} where id_evidencia = %s",  # noqa: S608
        finalizado.evidencias["atividade"],
    )


CONTEUDO_DA_EVIDENCIA = {
    "storage_key": "'outra/chave'",
    "etapa": "'geral'",
    "tipo_arquivo": "'video'",
    "origem_captura": "'anexo'",
}


@pytest.mark.parametrize("campo", CONTEUDO_DA_EVIDENCIA)
def test_conteudo_da_evidencia_finalizada_so_o_netafim_admin_altera(
    finalizado, netafim_admin, campo
):
    comando = (
        f"update evidencia set {campo} = {CONTEUDO_DA_EVIDENCIA[campo]} where id_evidencia = %s"  # noqa: S608, E501
    )
    evidencia = finalizado.evidencias["atividade"]
    with pytest.raises(DatabaseError, match="somente o Administrador Netafim altera a evidência"):
        executar(finalizado.tecnico, comando, evidencia)
    # Para o admin, tipo e origem trocados sozinhos caem nos CHECKs da evidência (tipo x mime,
    # origem x tipo), que não são da 026; por isso a liberação do admin é conferida nos outros dois.
    if campo in ("storage_key", "etapa"):
        assert executar(netafim_admin, comando, evidencia) == 1


def test_upload_junto_com_mudanca_de_conteudo_e_recusado_inteiro(finalizado, banco_sql):
    evidencia = finalizado.evidencias["atividade"]
    with pytest.raises(DatabaseError, match="somente o Administrador Netafim altera a evidência"):
        executar(
            finalizado.tecnico,
            "update evidencia set status_upload = 'enviado', storage_key = 'outra/chave'"
            " where id_evidencia = %s",
            evidencia,
        )
    storage_key, status = banco_sql.todos(
        "select storage_key, status_upload from evidencia where id_evidencia = %s", evidencia
    )[0]
    assert storage_key == f"teste/{evidencia}"
    assert status != "enviado"


def test_nao_entra_evidencia_nova_depois_de_finalizado(finalizado):
    with pytest.raises(DatabaseError, match="somente o Administrador Netafim acrescenta"):
        finalizado.evidencia(finalizado.tecnico, "geral")


def test_acompanhamento_do_upload_continua_depois_de_finalizado(finalizado):
    alterados = executar(
        finalizado.tecnico,
        "update evidencia set status_upload = 'enviado', data_upload = now(),"
        " tentativas_upload = 1, varredura_status = 'limpo' where id_evidencia = %s",
        finalizado.evidencias["atividade"],
    )
    assert alterados == 1


def test_assinatura_de_relatorio_finalizado_nao_pode_ser_excluida_nem_acrescentada(finalizado):
    assert bloqueado(
        finalizado.tecnico,
        "update assinatura set deletado_em = now() where id_assinatura = %s",
        finalizado.assinaturas["especialista"],
    )
    _, comando = finalizado.comando_assinatura("cliente", None)
    assert bloqueado(finalizado.tecnico, *comando)


def test_especialistas_do_relatorio_finalizado_ja_eram_protegidos(finalizado):
    assert bloqueado(
        finalizado.tecnico,
        "update relatorio_especialista set papel = 'apoio' where id_relatorio = %s",
        finalizado.relatorio,
    )


def test_netafim_admin_ainda_altera_o_documento_finalizado(finalizado, netafim_admin):
    excluir_evidencia = "update evidencia set deletado_em = now() where id_evidencia = %s"
    excluir_assinatura = "update assinatura set deletado_em = now() where id_assinatura = %s"
    excluir_relatorio = (
        "update relatorio_atendimento set deletado_em = now() where id_relatorio = %s"
    )
    assert executar(netafim_admin, excluir_evidencia, finalizado.evidencias["atividade"]) == 1
    assert finalizado.evidencia(netafim_admin, "geral")
    assert executar(netafim_admin, excluir_assinatura, finalizado.assinaturas["cliente"]) == 1
    assert executar(netafim_admin, excluir_relatorio, finalizado.relatorio) == 1


def test_antes_de_finalizar_o_tecnico_ainda_corrige_evidencia_e_assinatura(novo_cenario):
    cenario = novo_cenario().preencher()
    excluir_evidencia = "update evidencia set deletado_em = now() where id_evidencia = %s"
    excluir_assinatura = "update assinatura set deletado_em = now() where id_assinatura = %s"
    assert executar(cenario.tecnico, excluir_evidencia, cenario.evidencias["atividade"]) == 1
    assert executar(cenario.tecnico, excluir_assinatura, cenario.assinaturas["cliente"]) == 1


# --------------------------------------------------------------------------- assinatura


def test_assinatura_de_especialista_so_pode_ser_gravada_pelo_proprio(novo_cenario):
    cenario = novo_cenario().preencher(sem="assinatura_especialista")
    _, comando = cenario.comando_assinatura("especialista", cenario.tecnico.pk)
    with pytest.raises(DatabaseError, match="só pode ser gravada por ele mesmo"):
        executar(cenario.cliente, *comando)
    _, comando = cenario.comando_assinatura("especialista", cenario.tecnico.pk)
    assert executar(cenario.tecnico, *comando) == 1


def test_assinatura_do_cliente_pode_ser_gravada_no_aparelho_do_tecnico(novo_cenario):
    cenario = novo_cenario().preencher(sem="assinatura_cliente")
    _, comando = cenario.comando_assinatura("cliente", None)
    assert executar(cenario.tecnico, *comando) == 1


# --------------------------------------------------------------------------- a própria 026


def test_migracao_026_pode_ser_aplicada_de_novo(banco_sql, finalizado):
    banco_sql.executar(MIGRACAO_026.read_text(encoding="utf-8"))
    assert bloqueado(
        finalizado.cliente,
        "update relatorio_atendimento set deletado_em = now() where id_relatorio = %s",
        finalizado.relatorio,
    )


def test_desfazer_da_026_remove_so_o_que_ela_criou(banco_sql, finalizado):
    texto = MIGRACAO_026.read_text(encoding="utf-8")
    bloco = texto.split("COMO DESFAZER", 1)[1].splitlines()[1:]
    comandos = "\n".join(linha.removeprefix("-- ") for linha in bloco if linha.startswith("--"))
    banco_sql.executar(comandos)
    restos = banco_sql.um(
        "select count(*) from pg_proc where proname in ('fn_pode_alterar_documento_final',"
        " 'fn_atendimento_com_relatorio_finalizado', 'fn_assinatura_final_protege',"
        " 'fn_evidencia_final_protege', 'fn_relatorio_final_protege_exclusao')"
    )
    assert restos == 0
    # sem a 026 a exclusão do relatório finalizado volta a passar (o estado anterior)
    assert not bloqueado(
        finalizado.cliente,
        "update relatorio_atendimento set deletado_em = now() where id_relatorio = %s",
        finalizado.relatorio,
    )


# --------------------------------------------------------------------------- 029

MIGRACAO_029 = MIGRACOES / "029_evidencia_nao_sai_de_atendimento_finalizado.sql"
MOVER_EVIDENCIA = "update evidencia set id_atendimento = %s where id_evidencia = %s"


def test_evidencia_nao_sai_de_atendimento_finalizado(finalizado, novo_cenario, banco_sql):
    rascunho = novo_cenario()  # mesmo técnico: ele opera os dois atendimentos
    evidencia = finalizado.evidencias["atividade"]
    with pytest.raises(DatabaseError, match="somente o Administrador Netafim altera a evidência"):
        executar(finalizado.tecnico, MOVER_EVIDENCIA, rascunho.atendimento, evidencia)
    assert (
        banco_sql.um("select id_atendimento from evidencia where id_evidencia = %s", evidencia)
        == finalizado.atendimento
    )


def test_netafim_admin_ainda_move_evidencia_de_atendimento_finalizado(
    finalizado, novo_cenario, netafim_admin
):
    rascunho = novo_cenario()
    evidencia = finalizado.evidencias["atividade"]
    assert executar(netafim_admin, MOVER_EVIDENCIA, rascunho.atendimento, evidencia) == 1


def test_evidencia_entre_atendimentos_em_rascunho_continua_livre(novo_cenario):
    origem, destino = novo_cenario().preencher(), novo_cenario()
    evidencia = origem.evidencias["atividade"]
    assert executar(origem.tecnico, MOVER_EVIDENCIA, destino.atendimento, evidencia) == 1


def test_migracao_029_pode_ser_aplicada_de_novo(banco_sql, finalizado, novo_cenario):
    banco_sql.executar(MIGRACAO_029.read_text(encoding="utf-8"))
    rascunho = novo_cenario()
    assert bloqueado(
        finalizado.tecnico,
        MOVER_EVIDENCIA,
        rascunho.atendimento,
        finalizado.evidencias["atividade"],
    )


def test_desfazer_da_029_volta_a_versao_da_026(banco_sql, finalizado, novo_cenario):
    texto = MIGRACAO_029.read_text(encoding="utf-8")
    bloco = texto.split("COMO DESFAZER", 1)[1].splitlines()[1:]
    comandos = "\n".join(
        linha.removeprefix("-- ").removeprefix("--") for linha in bloco if linha.startswith("--")
    )
    banco_sql.executar(comandos)
    rascunho = novo_cenario()
    evidencia = finalizado.evidencias["atividade"]
    # a versão da 026 só olha o atendimento novo: a troca volta a passar (o estado anterior)...
    assert executar(finalizado.tecnico, MOVER_EVIDENCIA, rascunho.atendimento, evidencia) == 1
    # ...e o resto da proteção da 026 continua
    with pytest.raises(DatabaseError, match="somente o Administrador Netafim acrescenta"):
        finalizado.evidencia(finalizado.tecnico, "geral")
