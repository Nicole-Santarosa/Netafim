"""
Relatório do atendimento: o que o PostgreSQL garante hoje, testado como a API rodaria
(papel ``app_django``, com o usuário como ator).

Ainda não existe API de relatórios; por isso os comandos vão em SQL direto. Os testes marcados com
``xfail(strict=True)`` descrevem regras escritas que o banco ainda NÃO impõe. Quando uma migração
fechar a lacuna, o teste passa, o ``strict`` acusa e a marca deve ser removida.
"""

import uuid

import pytest
from django.db import DatabaseError, connection

from apps.contas import contexto

from .conftest import MIGRACOES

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


@pytest.fixture(autouse=True)
def migracoes_do_atendimento(banco_sql):
    """008 e 013 mudam as regras do atendimento e não fazem parte do banco-modelo dos testes."""
    for nome in ("008_agendado_para_em_atendimento.sql", "013_trava_situacao_projeto.sql"):
        banco_sql.executar((MIGRACOES / nome).read_text(encoding="utf-8"))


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


# --------------------------------------------------------------------------- lacunas: RN03
# "Após a finalização de um atendimento, alterações no documento ficarão restritas ao
# Administrador Netafim." O gatilho protege o TEXTO do relatório, não o resto do documento.

LACUNA_RN03 = pytest.mark.xfail(strict=True, reason="lacuna RN03: falta migração")


@LACUNA_RN03
@pytest.mark.parametrize("quem", ["cliente", "tecnico"])
def test_rn03_relatorio_finalizado_nao_pode_ser_excluido(finalizado, quem):
    assert bloqueado(
        getattr(finalizado, quem),
        "update relatorio_atendimento set deletado_em = now() where id_relatorio = %s",
        finalizado.relatorio,
    )


@LACUNA_RN03
@pytest.mark.parametrize("mudanca", ["deletado_em = now()", "hash_arquivo = repeat('b', 64)"])
def test_rn03_evidencia_de_relatorio_finalizado_nao_muda(finalizado, mudanca):
    assert bloqueado(
        finalizado.cliente,
        f"update evidencia set {mudanca} where id_evidencia = %s",  # noqa: S608
        finalizado.evidencias["atividade"],
    )


@LACUNA_RN03
def test_rn03_nao_entra_evidencia_nova_depois_de_finalizado(finalizado):
    with pytest.raises(DatabaseError):
        finalizado.evidencia(finalizado.cliente, "geral")


@LACUNA_RN03
def test_rn03_assinatura_de_relatorio_finalizado_nao_pode_ser_excluida(finalizado):
    assert bloqueado(
        finalizado.cliente,
        "update assinatura set deletado_em = now() where id_assinatura = %s",
        finalizado.assinaturas["especialista"],
    )


# --------------------------------------------------------------------------- lacunas: assinatura


@pytest.mark.xfail(strict=True, reason="lacuna: o banco não confere quem grava a assinatura")
def test_assinatura_de_especialista_so_pode_ser_gravada_pelo_proprio(novo_cenario):
    cenario = novo_cenario().preencher(sem="assinatura_especialista")
    _, comando = cenario.comando_assinatura("especialista", cenario.tecnico.pk)
    assert bloqueado(cenario.cliente, *comando)
