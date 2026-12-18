"""
Tipos de treinamento do atendimento depois da finalização do relatório (migração 027).

O que está gravado em atendimento_tipo_treinamento quando o relatório é finalizado vale como o
treinamento ministrado. Por isso, com o relatório finalizado, só o Netafim Admin ou a ação do
sistema mexem nos tipos (RN15 / RF24), no mesmo critério da 026. Na abertura e com o relatório em
rascunho os tipos continuam livres.

Os comandos vão em SQL direto, como em test_relatorio_banco.py, de onde vêm o cenário e os
ajudantes: papel app_django, com o usuário como ator do RLS.
"""

import pytest
from django.db import DatabaseError, connection

from apps.contas import contexto

from .conftest import MIGRACOES
from .test_relatorio_banco import Cenario, bloqueado, executar

MIGRACAO_027 = MIGRACOES / "027_protege_tipos_treinamento_finalizado.sql"

MENSAGEM_INSERT = "somente o Administrador Netafim acrescenta tipo de treinamento"
MENSAGEM_UPDATE = "somente o Administrador Netafim altera os tipos de treinamento"

INCLUIR = (
    "insert into atendimento_tipo_treinamento (id_atendimento, id_tipo_treinamento) values (%s, %s)"
)
DESMARCAR = (
    "update atendimento_tipo_treinamento set deletado_em = now()"
    " where id_atendimento = %s and id_tipo_treinamento = %s"
)
REMARCAR = (
    "update atendimento_tipo_treinamento set deletado_em = null"
    " where id_atendimento = %s and id_tipo_treinamento = %s"
)


@pytest.fixture
def tipos(banco_sql):
    """Ids do catálogo em uso, do menor para o maior.

    Os ids não são fixos entre bancos (identity), então nada aqui usa número escrito à mão. O
    primeiro é o mesmo min(id_tipo_treinamento) que o Cenario grava ao preencher o relatório.
    """
    ids = [
        i
        for (i,) in banco_sql.todos(
            "select id_tipo_treinamento from tipo_treinamento"
            " where deletado_em is null order by id_tipo_treinamento"
        )
    ]
    assert len(ids) >= 3, "o catálogo de tipos de treinamento precisa de ao menos três itens"
    return ids


@pytest.fixture
def novo_cenario(banco_sql, cliente_usuario, netafim_usuario):
    """Atendimento de treinamento aberto pelo cliente, com um técnico da Netafim vinculado."""

    def _novo():
        return Cenario(banco_sql, "treinamento", cliente_usuario, netafim_usuario)

    return _novo


@pytest.fixture
def finalizado(novo_cenario, tipos):
    """Relatório de treinamento finalizado com dois tipos: o primeiro ativo (o que o Cenario
    grava) e o segundo já desmarcado, para o teste de remarcar ter o que remarcar."""
    cenario = novo_cenario().preencher()
    assert executar(cenario.tecnico, INCLUIR, cenario.atendimento, tipos[1]) == 1
    assert executar(cenario.tecnico, DESMARCAR, cenario.atendimento, tipos[1]) == 1
    assert cenario.finalizar() == 1
    return cenario


def erro_do_banco(excecao):
    """O erro original do PostgreSQL, que o Django guarda em __cause__."""
    return excecao.value.__cause__


# --------------------------------------------------------------------------- antes da finalização


def test_na_abertura_sem_relatorio_o_tecnico_grava_tipos(novo_cenario, tipos):
    cenario = novo_cenario()
    assert executar(cenario.tecnico, INCLUIR, cenario.atendimento, tipos[0]) == 1
    assert executar(cenario.tecnico, INCLUIR, cenario.atendimento, tipos[1]) == 1


def test_com_relatorio_em_rascunho_o_tecnico_grava_desmarca_e_remarca(novo_cenario, tipos):
    cenario = novo_cenario().preencher()
    assert executar(cenario.tecnico, INCLUIR, cenario.atendimento, tipos[1]) == 1
    assert executar(cenario.tecnico, DESMARCAR, cenario.atendimento, tipos[1]) == 1
    assert executar(cenario.tecnico, REMARCAR, cenario.atendimento, tipos[1]) == 1


# --------------------------------------------------------------------------- depois da finalização


def test_com_relatorio_finalizado_o_tecnico_nao_acrescenta_desmarca_nem_remarca(finalizado, tipos):
    tecnico, atendimento = finalizado.tecnico, finalizado.atendimento
    assert bloqueado(tecnico, INCLUIR, atendimento, tipos[2])
    assert bloqueado(tecnico, DESMARCAR, atendimento, tipos[0])
    assert bloqueado(tecnico, REMARCAR, atendimento, tipos[1])
    # Nada mudou: o tipo ativo continua ativo, o desmarcado continua desmarcado e não entrou outro.
    with contexto.como_ator(tecnico.pk), connection.cursor() as cursor:
        cursor.execute(
            "select id_tipo_treinamento, deletado_em is null from atendimento_tipo_treinamento"
            " where id_atendimento = %s order by id_tipo_treinamento",
            [atendimento],
        )
        assert cursor.fetchall() == [(tipos[0], True), (tipos[1], False)]


def test_mover_tipo_entre_finalizado_e_rascunho_e_recusado(finalizado, novo_cenario, tipos):
    # Outro atendimento com o relatório em rascunho e sem tipo nenhum, para não esbarrar na chave.
    rascunho = novo_cenario().preencher(sem="tipo_treinamento")
    tecnico = finalizado.tecnico

    # Do finalizado para o rascunho: tiraria o tipo do documento finalizado (vale a linha antiga).
    with pytest.raises(DatabaseError, match=MENSAGEM_UPDATE):
        executar(
            tecnico,
            "update atendimento_tipo_treinamento set id_atendimento = %s"
            " where id_atendimento = %s and id_tipo_treinamento = %s",
            rascunho.atendimento,
            finalizado.atendimento,
            tipos[0],
        )

    # Do rascunho para o finalizado: acrescentaria um tipo nele (confere a linha nova).
    assert executar(tecnico, INCLUIR, rascunho.atendimento, tipos[2]) == 1
    with pytest.raises(DatabaseError, match=MENSAGEM_UPDATE):
        executar(
            tecnico,
            "update atendimento_tipo_treinamento set id_atendimento = %s"
            " where id_atendimento = %s and id_tipo_treinamento = %s",
            finalizado.atendimento,
            rascunho.atendimento,
            tipos[2],
        )


def test_trocar_o_tipo_de_uma_linha_finalizada_e_recusado(finalizado, tipos):
    with pytest.raises(DatabaseError, match=MENSAGEM_UPDATE):
        executar(
            finalizado.tecnico,
            "update atendimento_tipo_treinamento set id_tipo_treinamento = %s"
            " where id_atendimento = %s and id_tipo_treinamento = %s",
            tipos[2],
            finalizado.atendimento,
            tipos[0],
        )


def test_netafim_admin_acrescenta_desmarca_e_remarca_com_relatorio_finalizado(
    finalizado, netafim_admin, tipos
):
    atendimento = finalizado.atendimento
    assert executar(netafim_admin, INCLUIR, atendimento, tipos[2]) == 1
    assert executar(netafim_admin, DESMARCAR, atendimento, tipos[0]) == 1
    assert executar(netafim_admin, REMARCAR, atendimento, tipos[1]) == 1


def test_acao_do_sistema_altera_com_relatorio_finalizado(finalizado, tipos):
    # O mesmo técnico, que sozinho é recusado, passa quando a transação é do processo automático.
    tecnico, atendimento = finalizado.tecnico, finalizado.atendimento
    assert bloqueado(tecnico, INCLUIR, atendimento, tipos[2])
    with contexto.como_ator(tecnico.pk), connection.cursor() as cursor:
        cursor.execute("select set_config('app.acao_sistema', 'on', true)")
        cursor.execute(INCLUIR, [atendimento, tipos[2]])
        assert cursor.rowcount == 1
        cursor.execute(DESMARCAR, [atendimento, tipos[0]])
        assert cursor.rowcount == 1


def test_update_so_de_metadados_passa_com_relatorio_finalizado(finalizado, tipos):
    # Atendimento, tipo e exclusão lógica iguais: só data_atualizacao e sync_seq mudam (trg_sync).
    alterados = executar(
        finalizado.tecnico,
        "update atendimento_tipo_treinamento set data_atualizacao = now()"
        " where id_atendimento = %s and id_tipo_treinamento = %s",
        finalizado.atendimento,
        tipos[0],
    )
    assert alterados == 1


def test_quem_nao_alcanca_o_atendimento_e_recusado_sem_saber_do_relatorio(
    finalizado, criar_usuario, outro_cliente, tipos
):
    de_fora = criar_usuario("cliente", "usuario", org=outro_cliente)
    # INSERT: a recusa é a do RLS (sqlstate 42501, insufficient_privilege) e a mensagem
    # não fala do relatório. Confiro o código e não o texto da mensagem, porque o texto
    # muda com o idioma do servidor e o código não.
    with pytest.raises(DatabaseError) as excecao:
        executar(de_fora, INCLUIR, finalizado.atendimento, tipos[2])
    assert erro_do_banco(excecao).sqlstate == "42501"
    assert "finalizado" not in str(excecao.value)
    # UPDATE: o RLS nem deixa a linha aparecer, então nada é alterado e nada é dito.
    assert executar(de_fora, DESMARCAR, finalizado.atendimento, tipos[0]) == 0


def test_mensagem_e_errcode_da_recusa(finalizado, tipos):
    with pytest.raises(DatabaseError, match=MENSAGEM_INSERT) as excecao:
        executar(finalizado.tecnico, INCLUIR, finalizado.atendimento, tipos[2])
    assert erro_do_banco(excecao).sqlstate == "23514"
    assert "relatório finalizado: " + MENSAGEM_INSERT in str(excecao.value)

    with pytest.raises(DatabaseError, match=MENSAGEM_UPDATE) as excecao:
        executar(finalizado.tecnico, DESMARCAR, finalizado.atendimento, tipos[0])
    assert erro_do_banco(excecao).sqlstate == "23514"
    assert "relatório finalizado: " + MENSAGEM_UPDATE in str(excecao.value)


# --------------------------------------------------------------------------- a própria 027


def test_gatilho_dispara_antes_do_trg_sync(banco_sql):
    # Gatilhos do mesmo momento disparam na ordem do nome; o collate "C" reproduz essa ordem.
    nomes = [
        nome
        for (nome,) in banco_sql.todos(
            "select tgname from pg_trigger"
            " where tgrelid = 'public.atendimento_tipo_treinamento'::regclass"
            ' and not tgisinternal order by tgname collate "C"'
        )
    ]
    assert "trg_atend_tipo_trein_final" in nomes
    assert "trg_sync" in nomes
    assert nomes.index("trg_atend_tipo_trein_final") < nomes.index("trg_sync")


def test_migracao_027_pode_ser_aplicada_de_novo(banco_sql, finalizado, tipos):
    banco_sql.executar(MIGRACAO_027.read_text(encoding="utf-8"))
    assert bloqueado(finalizado.tecnico, INCLUIR, finalizado.atendimento, tipos[2])


def test_desfazer_da_027_remove_so_o_que_ela_criou(banco_sql, finalizado, tipos):
    texto = MIGRACAO_027.read_text(encoding="utf-8")
    bloco = texto.split("COMO DESFAZER", 1)[1].splitlines()[1:]
    comandos = "\n".join(linha.removeprefix("-- ") for linha in bloco if linha.startswith("--"))
    banco_sql.executar(comandos)
    assert (
        banco_sql.um(
            "select count(*) from pg_proc where proname = 'fn_atend_tipo_trein_final_protege'"
        )
        == 0
    )
    assert (
        banco_sql.um("select count(*) from pg_trigger where tgname = 'trg_atend_tipo_trein_final'")
        == 0
    )
    # As funções da 026, que a 027 só usa, continuam no banco.
    assert (
        banco_sql.um(
            "select count(*) from pg_proc where proname in ('fn_pode_alterar_documento_final',"
            " 'fn_atendimento_com_relatorio_finalizado')"
        )
        == 2
    )
    # Sem a 027 o técnico volta a acrescentar tipo no relatório finalizado (o estado anterior).
    assert executar(finalizado.tecnico, INCLUIR, finalizado.atendimento, tipos[2]) == 1
