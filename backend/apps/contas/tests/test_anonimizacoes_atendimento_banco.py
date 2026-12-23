"""
Migração 031: ``fn_anonimizacoes_do_atendimento`` diz quem do atendimento foi anonimizado, e quando
(regra de LGPD do PR #96: PDF gerado antes da anonimização não é mais entregue).

A API (``app_django``) não lê ``log_auditoria``; a função é ``security definer`` e aplica ela mesma
a regra de visibilidade do atendimento, como a 028. Comandos em SQL direto como ``app_django``.
"""

import uuid

import pytest
from django.db import connection

from apps.contas import contexto

from .conftest import MIGRACOES
from .test_relatorio_banco import Cenario, executar

MIGRACAO_031 = MIGRACOES / "031_anonimizacoes_do_atendimento.sql"
CONSULTA = "select entidade, id_entidade from fn_anonimizacoes_do_atendimento(%s)"


def consultar(ator, comando: str, *args) -> list[tuple]:
    """Linhas devolvidas a ``ator`` (``None`` = conexão sem ator), como app_django."""
    with contexto.como_ator(None if ator is None else ator.pk), connection.cursor() as cursor:
        cursor.execute(comando, args or None)
        return cursor.fetchall()


def anonimizar_usuario(admin, pessoa):
    executar(admin, "select fn_anonimizar_usuario(%s)", pessoa.pk)


def anonimizar_cliente(admin, id_cliente):
    executar(admin, "select fn_anonimizar_cliente(%s)", id_cliente)


def ultimo_evento(banco_sql, tipo, ident):
    return banco_sql.um(
        "select max(data_evento) from log_auditoria where acao = 'dados_anonimizados'"
        " and entidade_tipo = %s and entidade_id = %s",
        tipo,
        str(ident),
    )


@pytest.fixture
def cenario(banco_sql, cliente_usuario, netafim_usuario, criar_usuario):
    """Relatório finalizado (técnico responsável e assinante) com um especialista de apoio."""
    c = Cenario(banco_sql, "pos_venda", cliente_usuario, netafim_usuario).preencher()
    c.apoio = criar_usuario("netafim", "usuario")
    executar(
        c.tecnico,
        "insert into relatorio_especialista (id_relatorio, id_usuario, papel)"
        " values (%s, %s, 'apoio')",
        c.relatorio,
        c.apoio.pk,
    )
    return c


# --------------------------------------------------------------------------- o que devolve


def test_sem_anonimizacao_lista_vazia(cenario, netafim_admin):
    assert consultar(netafim_admin, CONSULTA, cenario.atendimento) == []


def test_cliente_anonimizado(cenario, netafim_admin, banco_sql):
    anonimizar_cliente(netafim_admin, cenario.cliente.cliente_id)
    linhas = consultar(
        cenario.tecnico,
        "select * from fn_anonimizacoes_do_atendimento(%s)",
        cenario.atendimento,
    )
    assert linhas == [
        (
            "cliente",
            cenario.cliente.cliente_id,
            ultimo_evento(banco_sql, "cliente", cenario.cliente.cliente_id),
        )
    ]


def test_especialista_de_apoio_anonimizado(cenario, netafim_admin):
    anonimizar_usuario(netafim_admin, cenario.apoio)
    assert consultar(cenario.tecnico, CONSULTA, cenario.atendimento) == [
        ("usuario", cenario.apoio.pk)
    ]


def test_especialista_removido_do_relatorio_continua_contando(cenario, netafim_admin):
    executar(
        cenario.tecnico,
        "update relatorio_especialista set deletado_em = now()"
        " where id_relatorio = %s and id_usuario = %s",
        cenario.relatorio,
        cenario.apoio.pk,
    )
    anonimizar_usuario(netafim_admin, cenario.apoio)
    assert consultar(cenario.tecnico, CONSULTA, cenario.atendimento) == [
        ("usuario", cenario.apoio.pk)
    ]


def test_assinante_anonimizado_mesmo_com_assinatura_excluida(cenario, netafim_admin):
    # o técnico é o responsável e o especialista que assinou; a assinatura excluída ainda conta
    executar(
        cenario.tecnico,
        "update assinatura set deletado_em = now() where id_assinatura = %s",
        cenario.assinaturas["especialista"],
    )
    anonimizar_usuario(netafim_admin, cenario.tecnico)
    assert consultar(netafim_admin, CONSULTA, cenario.atendimento) == [
        ("usuario", cenario.tecnico.pk)
    ]


def test_cliente_e_usuarios_juntos_em_ordem(cenario, netafim_admin):
    anonimizar_usuario(netafim_admin, cenario.apoio)
    anonimizar_usuario(netafim_admin, cenario.tecnico)
    anonimizar_cliente(netafim_admin, cenario.cliente.cliente_id)
    assert consultar(netafim_admin, CONSULTA, cenario.atendimento) == [
        ("cliente", cenario.cliente.cliente_id),
        *sorted(("usuario", p.pk) for p in (cenario.tecnico, cenario.apoio)),
    ]


def test_usuario_anonimizado_fora_do_relatorio_nao_aparece(cenario, netafim_admin, criar_usuario):
    anonimizar_usuario(netafim_admin, criar_usuario("netafim", "usuario"))
    assert consultar(netafim_admin, CONSULTA, cenario.atendimento) == []


def test_data_e_a_da_anonimizacao_mais_recente(cenario, netafim_admin, banco_sql):
    anonimizar_usuario(netafim_admin, cenario.apoio)
    anonimizar_usuario(netafim_admin, cenario.apoio)
    assert (
        banco_sql.um(
            "select count(*) from log_auditoria where acao = 'dados_anonimizados'"
            " and entidade_tipo = 'usuario' and entidade_id = %s",
            str(cenario.apoio.pk),
        )
        == 2
    )
    (data,) = [
        d
        for (_, _, d) in consultar(
            netafim_admin,
            "select * from fn_anonimizacoes_do_atendimento(%s)",
            cenario.atendimento,
        )
    ]
    assert data == ultimo_evento(banco_sql, "usuario", cenario.apoio.pk)


# --------------------------------------------------------------------------- quem não enxerga


def test_outro_cliente_recebe_lista_vazia(cenario, netafim_admin, criar_usuario, outro_cliente):
    anonimizar_usuario(netafim_admin, cenario.apoio)
    de_fora = criar_usuario("cliente", "usuario", org=outro_cliente)
    assert consultar(de_fora, CONSULTA, cenario.atendimento) == []


def test_conexao_sem_ator_recebe_lista_vazia(cenario, netafim_admin):
    anonimizar_usuario(netafim_admin, cenario.apoio)
    assert consultar(None, CONSULTA, cenario.atendimento) == []


def test_apoio_sem_visao_do_atendimento_recebe_lista_vazia(cenario, netafim_admin, criar_usuario):
    outro_apoio = criar_usuario("netafim", "usuario")
    executar(
        cenario.tecnico,
        "insert into relatorio_especialista (id_relatorio, id_usuario, papel)"
        " values (%s, %s, 'apoio')",
        cenario.relatorio,
        outro_apoio.pk,
    )
    anonimizar_usuario(netafim_admin, cenario.apoio)
    assert consultar(outro_apoio, CONSULTA, cenario.atendimento) == []


def test_atendimento_inexistente_recebe_lista_vazia(netafim_admin):
    assert consultar(netafim_admin, CONSULTA, uuid.uuid4()) == []


# --------------------------------------------------------------------------- a própria 031


def test_funcao_stable_security_definer_com_search_path_fixo(banco_sql):
    volatil, definer, config = banco_sql.todos(
        "select provolatile, prosecdef, proconfig from pg_proc"
        " where proname = 'fn_anonimizacoes_do_atendimento'"
    )[0]
    assert (volatil, definer) == ("s", True)
    assert config == ["search_path=public, pg_temp"]


def test_execute_so_para_app_django(banco_sql):
    assinatura = "public.fn_anonimizacoes_do_atendimento(uuid)"
    assert banco_sql.um("select has_function_privilege('app_django', %s, 'EXECUTE')", assinatura)
    assert not banco_sql.um("select has_function_privilege('app_auth', %s, 'EXECUTE')", assinatura)
    assert not banco_sql.um(
        "select exists (select 1 from pg_proc p, aclexplode(p.proacl) a"
        " where p.proname = 'fn_anonimizacoes_do_atendimento' and a.grantee = 0)"
    )


def test_api_continua_sem_ler_a_auditoria(banco_sql):
    # a função não abre log_auditoria: app_django segue sem SELECT na tabela (migração 005)
    assert not banco_sql.um("select has_table_privilege('app_django', 'log_auditoria', 'SELECT')")


def test_search_path_da_sessao_nao_desvia_a_funcao(cenario, netafim_admin, banco_sql):
    anonimizar_usuario(netafim_admin, cenario.apoio)
    banco_sql.executar(
        "create schema desvio;"
        " create table desvio.log_auditoria (acao text, resultado text, entidade_tipo text,"
        " entidade_id text, data_evento timestamptz);"
        " grant usage on schema desvio to app_django;"
        " grant select on desvio.log_auditoria to app_django"
    )
    with contexto.como_ator(netafim_admin.pk), connection.cursor() as cursor:
        cursor.execute("set local search_path = desvio, public")
        cursor.execute(CONSULTA, [cenario.atendimento])
        assert cursor.fetchall() == [("usuario", cenario.apoio.pk)]


def test_migracao_031_pode_ser_aplicada_de_novo(cenario, netafim_admin, banco_sql):
    banco_sql.executar(MIGRACAO_031.read_text(encoding="utf-8"))
    anonimizar_usuario(netafim_admin, cenario.apoio)
    assert consultar(netafim_admin, CONSULTA, cenario.atendimento) == [
        ("usuario", cenario.apoio.pk)
    ]


def test_desfazer_da_031_remove_so_a_funcao(banco_sql):
    texto = MIGRACAO_031.read_text(encoding="utf-8")
    bloco = texto.split("COMO DESFAZER", 1)[1].splitlines()[1:]
    comandos = "\n".join(linha.removeprefix("-- ") for linha in bloco if linha.startswith("--"))
    banco_sql.executar(comandos)
    assert not banco_sql.um(
        "select count(*) from pg_proc where proname = 'fn_anonimizacoes_do_atendimento'"
    )
    assert (
        banco_sql.um(
            "select count(*) from pg_proc where proname in ('fn_anonimizar_usuario',"
            " 'fn_anonimizar_cliente', 'app_atendimento_visivel')"
        )
        == 3
    )
