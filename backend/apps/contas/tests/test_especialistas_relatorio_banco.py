"""
Migração 028: ``fn_especialistas_do_relatorio`` devolve o nome dos especialistas do relatório a quem
enxerga o atendimento (revisão da Nicole no PR #96).

O PDF lista os especialistas com um join em ``usuario``, e o RLS de ``usuario`` só mostra ao
técnico a própria linha: os especialistas de apoio sumiam do documento. A função é
``security definer`` e aplica ela mesma a regra da policy ``relatorio_especialista_select``.

Comandos em SQL direto como ``app_django``, no estilo dos testes da 026 e da 027.
"""

import uuid

import pytest
from django.db import connection

from apps.contas import contexto

from .conftest import MIGRACOES
from .test_relatorio_banco import Cenario, executar

MIGRACAO_028 = MIGRACOES / "028_especialistas_do_relatorio.sql"
CONSULTA = "select nome, papel from fn_especialistas_do_relatorio(%s)"
PELO_JOIN = (
    "select u.nome, e.papel from relatorio_especialista e"
    " join usuario u on u.id_usuario = e.id_usuario"
    " where e.id_relatorio = %s and e.deletado_em is null order by e.papel desc, u.nome"
)
ESPERADO = [("Ana Responsável", "responsavel"), ("Bruno Apoio", "apoio"), ("Carla Apoio", "apoio")]


def consultar(ator, comando: str, *args) -> list[tuple]:
    """Linhas devolvidas a ``ator`` (``None`` = conexão sem ator), como app_django."""
    with contexto.como_ator(None if ator is None else ator.pk), connection.cursor() as cursor:
        cursor.execute(comando, args or None)
        return cursor.fetchall()


def _renomear(banco_sql, pessoa, nome):
    banco_sql.executar("update usuario set nome = %s where id_usuario = %s", nome, pessoa.pk)


@pytest.fixture
def cenario(banco_sql, cliente_usuario, netafim_usuario, criar_usuario):
    """Relatório com o técnico como responsável e dois apoios (sem vínculo com o atendimento)."""
    c = Cenario(banco_sql, "pos_venda", cliente_usuario, netafim_usuario).preencher()
    c.apoios = [criar_usuario("netafim", "usuario"), criar_usuario("netafim", "usuario")]
    # nomes fora da ordem de criação, para a ordem do resultado vir do nome
    _renomear(banco_sql, c.tecnico, "Ana Responsável")
    _renomear(banco_sql, c.apoios[0], "Carla Apoio")
    _renomear(banco_sql, c.apoios[1], "Bruno Apoio")
    for apoio in c.apoios:
        executar(
            c.tecnico,
            "insert into relatorio_especialista (id_relatorio, id_usuario, papel)"
            " values (%s, %s, 'apoio')",
            c.relatorio,
            apoio.pk,
        )
    return c


# --------------------------------------------------------------------------- o problema


def test_pelo_join_o_tecnico_so_ve_a_propria_linha(cenario):
    assert consultar(cenario.tecnico, PELO_JOIN, cenario.relatorio) == [
        ("Ana Responsável", "responsavel")
    ]


# --------------------------------------------------------------------------- quem enxerga


@pytest.mark.parametrize("quem", ["tecnico", "cliente", "netafim_admin"])
def test_quem_enxerga_o_atendimento_recebe_todos_na_ordem_do_pdf(cenario, netafim_admin, quem):
    ator = netafim_admin if quem == "netafim_admin" else getattr(cenario, quem)
    assert consultar(ator, CONSULTA, cenario.relatorio) == ESPERADO


def test_so_nome_e_papel(cenario):
    with contexto.como_ator(cenario.tecnico.pk), connection.cursor() as cursor:
        cursor.execute("select * from fn_especialistas_do_relatorio(%s)", [cenario.relatorio])
        assert [coluna.name for coluna in cursor.description] == ["nome", "papel"]


def test_especialista_removido_nao_aparece(cenario):
    executar(
        cenario.tecnico,
        "update relatorio_especialista set deletado_em = now()"
        " where id_relatorio = %s and id_usuario = %s",
        cenario.relatorio,
        cenario.apoios[0].pk,
    )
    assert consultar(cenario.tecnico, CONSULTA, cenario.relatorio) == [
        ("Ana Responsável", "responsavel"),
        ("Bruno Apoio", "apoio"),
    ]


# --------------------------------------------------------------------------- quem não enxerga


def test_outro_tecnico_sem_vinculo_recebe_lista_vazia(cenario, criar_usuario):
    assert consultar(criar_usuario("netafim", "usuario"), CONSULTA, cenario.relatorio) == []


def test_apoio_sem_visao_do_atendimento_recebe_lista_vazia(cenario):
    # está no relatório como apoio, mas não é solicitante nem responsável do atendimento
    assert consultar(cenario.apoios[0], CONSULTA, cenario.relatorio) == []


def test_cliente_de_outra_organizacao_recebe_lista_vazia(cenario, criar_usuario, outro_cliente):
    de_fora = criar_usuario("cliente", "usuario", org=outro_cliente)
    assert consultar(de_fora, CONSULTA, cenario.relatorio) == []


def test_conexao_sem_ator_recebe_lista_vazia(cenario):
    assert consultar(None, CONSULTA, cenario.relatorio) == []


def test_conta_inativa_recebe_lista_vazia(cenario, banco_sql):
    banco_sql.executar(
        "update usuario set situacao = 'inativo' where id_usuario = %s", cenario.cliente.pk
    )
    assert consultar(cenario.cliente, CONSULTA, cenario.relatorio) == []


def test_relatorio_inexistente_recebe_lista_vazia(cenario):
    assert consultar(cenario.tecnico, CONSULTA, uuid.uuid4()) == []


# --------------------------------------------------------------------------- a própria 028


def test_funcao_stable_security_definer_com_search_path_fixo(banco_sql):
    volatil, definer, config = banco_sql.todos(
        "select provolatile, prosecdef, proconfig from pg_proc"
        " where proname = 'fn_especialistas_do_relatorio'"
    )[0]
    assert (volatil, definer) == ("s", True)
    assert config == ["search_path=public, pg_temp"]


def test_execute_so_para_app_django(banco_sql):
    assinatura = "public.fn_especialistas_do_relatorio(uuid)"
    assert banco_sql.um("select has_function_privilege('app_django', %s, 'EXECUTE')", assinatura)
    assert not banco_sql.um("select has_function_privilege('app_auth', %s, 'EXECUTE')", assinatura)
    # nada concedido a PUBLIC (grantee 0 no aclexplode)
    assert not banco_sql.um(
        "select exists (select 1 from pg_proc p, aclexplode(p.proacl) a"
        " where p.proname = 'fn_especialistas_do_relatorio' and a.grantee = 0)"
    )


def test_search_path_da_sessao_nao_desvia_a_funcao(cenario, banco_sql):
    banco_sql.executar("create schema desvio")
    banco_sql.executar(
        "create table desvio.usuario (id_usuario integer, nome varchar(150));"
        " insert into desvio.usuario select id_usuario, 'FALSO' from public.usuario;"
        " grant usage on schema desvio to app_django;"
        " grant select on desvio.usuario to app_django"
    )
    with contexto.como_ator(cenario.tecnico.pk), connection.cursor() as cursor:
        cursor.execute("set local search_path = desvio, public")
        cursor.execute(CONSULTA, [cenario.relatorio])
        assert cursor.fetchall() == ESPERADO


def test_migracao_028_pode_ser_aplicada_de_novo(cenario, banco_sql):
    banco_sql.executar(MIGRACAO_028.read_text(encoding="utf-8"))
    assert consultar(cenario.tecnico, CONSULTA, cenario.relatorio) == ESPERADO


def test_desfazer_da_028_remove_so_a_funcao(banco_sql):
    texto = MIGRACAO_028.read_text(encoding="utf-8")
    bloco = texto.split("COMO DESFAZER", 1)[1].splitlines()[1:]
    comandos = "\n".join(linha.removeprefix("-- ") for linha in bloco if linha.startswith("--"))
    banco_sql.executar(comandos)
    assert not banco_sql.um(
        "select count(*) from pg_proc where proname = 'fn_especialistas_do_relatorio'"
    )
    # os helpers da base que ela usa continuam
    assert (
        banco_sql.um(
            "select count(*) from pg_proc"
            " where proname in ('app_atendimento_visivel', 'app_atendimento_do_relatorio')"
        )
        == 2
    )
