import uuid
from datetime import datetime, timedelta
from zoneinfo import ZoneInfo

import pytest
from rest_framework.test import APIClient

from apps.atendimentos.models import Status
from apps.dashboard.services import CATEGORIAS_DASHBOARD, _periodo_ano_atual

URL = "/api/v1/dashboard/gerencial/"
FUSO = ZoneInfo("America/Sao_Paulo")


def test_dashboard_exige_autenticacao():
    assert APIClient().get(URL).status_code == 401


def test_dashboard_exige_permissao_dashboard_gerencial(como, cliente_usuario):
    assert como(cliente_usuario).get(URL).status_code == 403


def _criar_atendimento(
    banco_sql,
    solicitante,
    cliente,
    *,
    data_abertura=None,
    motivo="duvidas",
    status=Status.ABERTO,
    data_conclusao=None,
    deletado_em=None,
    id_distribuidor_origem=None,
):
    data_abertura = data_abertura or datetime.now(FUSO)
    id_atendimento = uuid.uuid4()
    banco_sql.executar("begin")
    try:
        banco_sql.executar("select set_config('app.acao_sistema', 'on', true)")
        banco_sql.executar(
            """
            insert into atendimento (
                id_atendimento, origem, motivo, id_solicitante, id_cliente,
                id_distribuidor_origem, contato_solicitante, data_abertura, deletado_em
            ) values (%s, 'cliente_final', %s, %s, %s, %s, '11999990000', %s, %s)
            """,
            id_atendimento,
            motivo,
            solicitante.pk,
            cliente.pk,
            id_distribuidor_origem,
            data_abertura,
            deletado_em,
        )
        banco_sql.executar("commit")
    except Exception:
        banco_sql.executar("rollback")
        raise

    if status != Status.ABERTO:
        conclusao = data_conclusao or datetime.now(FUSO)
        encerramento = (
            conclusao if status in (Status.ENCERRADO, Status.ENCERRADO_SEM_AVALIACAO) else None
        )
        destino = None if status == Status.CANCELADO else "netafim"
        banco_sql.executar("alter table atendimento disable trigger user")
        try:
            banco_sql.executar(
                """
                update atendimento
                   set status = %s, data_conclusao = %s, data_encerramento = %s,
                       destinado_a = %s
                 where id_atendimento = %s
                """,
                status,
                conclusao
                if status in (Status.RESOLVIDO, Status.ENCERRADO, Status.ENCERRADO_SEM_AVALIACAO)
                else None,
                encerramento,
                destino,
                id_atendimento,
            )
        finally:
            banco_sql.executar("alter table atendimento enable trigger user")
    return id_atendimento


def _adicionar_categoria(banco_sql, id_atendimento, nome, *, subcategoria=None, deletado_em=None):
    id_categoria = banco_sql.um(
        "select id_categoria from problema_categoria "
        "where nome = %s and aplicavel_a = 'pos_venda' and deletado_em is null",
        nome,
    )
    banco_sql.executar("begin")
    try:
        banco_sql.executar("select set_config('app.acao_sistema', 'on', true)")
        banco_sql.executar(
            """
            insert into atendimento_problema (
                id_atendimento, id_categoria, id_subcategoria, deletado_em
            )
            values (%s, %s, %s, %s)
            """,
            id_atendimento,
            id_categoria,
            subcategoria,
            deletado_em,
        )
        banco_sql.executar("commit")
    except Exception:
        banco_sql.executar("rollback")
        raise
    return id_categoria


def _subcategoria(banco_sql, id_categoria, ordem):
    return banco_sql.um(
        "select id_subcategoria from problema_subcategoria "
        "where id_categoria = %s order by ordem limit 1 offset %s",
        id_categoria,
        ordem,
    )


def test_contrato_inclui_metricas_e_os_quatro_grupos(como, netafim_admin):
    resposta = como(netafim_admin).get(URL)

    assert resposta.status_code == 200
    assert set(resposta.data) == {
        "ano_referencia",
        "atendimentos_ano",
        "sla_medio",
        "satisfacao_media",
        "nps",
        "motivo_mais_recorrente",
        "frequencia_categorias",
        "em_aberto",
        "resolvidos",
        "encerrados",
        "cancelados",
    }
    assert resposta.data["ano_referencia"] == _periodo_ano_atual()[0]
    assert all(
        isinstance(resposta.data[k], int)
        for k in ("atendimentos_ano", "em_aberto", "resolvidos", "encerrados", "cancelados")
    )
    assert [c["categoria"] for c in resposta.data["frequencia_categorias"]] == list(
        CATEGORIAS_DASHBOARD
    )


def test_ano_sao_paulo_exclui_fronteiras_e_deletados(
    banco_sql, como, cliente, cliente_admin, cliente_usuario
):
    ano, inicio, fim = _periodo_ano_atual()
    _criar_atendimento(banco_sql, cliente_usuario, cliente, data_abertura=inicio)
    _criar_atendimento(
        banco_sql, cliente_usuario, cliente, data_abertura=inicio - timedelta(microseconds=1)
    )
    _criar_atendimento(banco_sql, cliente_usuario, cliente, data_abertura=fim)
    _criar_atendimento(
        banco_sql,
        cliente_usuario,
        cliente,
        data_abertura=inicio + timedelta(days=1),
        deletado_em=inicio + timedelta(days=2),
    )

    resposta = como(cliente_admin).get(URL)

    assert resposta.data["ano_referencia"] == ano
    assert resposta.data["atendimentos_ano"] == 1


def test_total_anual_inclui_cancelados_e_os_quatro_grupos_sao_exclusivos(
    banco_sql, como, cliente, cliente_admin, cliente_usuario
):
    status = (
        Status.ABERTO,
        Status.DESTINADO,
        Status.AGENDADO,
        Status.EM_ATENDIMENTO,
        Status.RESOLVIDO,
        Status.ENCERRADO,
        Status.ENCERRADO_SEM_AVALIACAO,
        Status.CANCELADO,
    )
    for valor in status:
        _criar_atendimento(banco_sql, cliente_usuario, cliente, status=valor)

    dados = como(cliente_admin).get(URL).data

    assert dados["atendimentos_ano"] == 8
    assert dados["em_aberto"] == 4
    assert dados["resolvidos"] == 1
    assert dados["encerrados"] == 2
    assert dados["cancelados"] == 1
    assert (
        sum(dados[k] for k in ("em_aberto", "resolvidos", "encerrados", "cancelados"))
        == dados["atendimentos_ano"]
    )


def test_sla_medio_usa_intervalo_abertura_conclusao_e_status_finais(
    banco_sql, como, cliente, cliente_admin, cliente_usuario
):
    _, inicio, _ = _periodo_ano_atual()
    for horas, status in (
        (2, Status.RESOLVIDO),
        (4, Status.ENCERRADO),
        (6, Status.ENCERRADO_SEM_AVALIACAO),
        (30, Status.CANCELADO),
        (40, Status.ABERTO),
    ):
        abertura = inicio + timedelta(days=1)
        _criar_atendimento(
            banco_sql,
            cliente_usuario,
            cliente,
            data_abertura=abertura,
            data_conclusao=abertura + timedelta(hours=horas),
            status=status,
        )

    assert como(cliente_admin).get(URL).data["sla_medio"] == pytest.approx(4.0)


def test_media_e_nps_consideram_respostas_do_ano_e_nps_ignora_pesquisas_pendentes(
    banco_sql, como, cliente, cliente_admin, cliente_usuario
):
    _, inicio, _ = _periodo_ano_atual()
    id_atendimentos = [_criar_atendimento(banco_sql, cliente_usuario, cliente) for _ in range(7)]
    notas = (10, 9, 8, 7, 6, 0, None)
    for id_atendimento, nota in zip(id_atendimentos, notas, strict=True):
        banco_sql.executar(
            "insert into pesquisa_satisfacao "
            "(id_atendimento, nota_geral, data_resposta) values (%s, %s, %s)",
            id_atendimento,
            nota,
            None if nota is None else inicio + timedelta(days=2),
        )
    fora_do_ano = _criar_atendimento(banco_sql, cliente_usuario, cliente)
    banco_sql.executar(
        "insert into pesquisa_satisfacao "
        "(id_atendimento, nota_geral, data_resposta) values (%s, 10, %s)",
        fora_do_ano,
        inicio - timedelta(microseconds=1),
    )

    dados = como(cliente_admin).get(URL).data

    assert dados["satisfacao_media"] == pytest.approx(40 / 6)
    assert dados["nps"] == 0


def test_pesquisa_de_atendimento_excluido_nao_altera_satisfacao_nem_nps(
    banco_sql, como, cliente, cliente_admin, cliente_usuario
):
    _, inicio, _ = _periodo_ano_atual()
    data_abertura = inicio + timedelta(days=1)
    data_resposta = inicio + timedelta(days=3)
    atendimentos = [
        _criar_atendimento(banco_sql, cliente_usuario, cliente, data_abertura=data_abertura),
        _criar_atendimento(banco_sql, cliente_usuario, cliente, data_abertura=data_abertura),
        _criar_atendimento(
            banco_sql,
            cliente_usuario,
            cliente,
            data_abertura=data_abertura,
            deletado_em=inicio + timedelta(days=2),
        ),
    ]
    for id_atendimento, nota in zip(atendimentos, (10, 6, 0), strict=True):
        banco_sql.executar(
            "insert into pesquisa_satisfacao "
            "(id_atendimento, nota_geral, data_resposta) values (%s, %s, %s)",
            id_atendimento,
            nota,
            data_resposta,
        )

    dados = como(cliente_admin).get(URL).data

    assert dados["satisfacao_media"] == pytest.approx(8)
    assert dados["nps"] == 0


def test_motivo_mais_recorrente_exclui_cancelados_deletados_e_empates_sao_nulos(
    banco_sql, como, cliente, cliente_admin, cliente_usuario
):
    _criar_atendimento(banco_sql, cliente_usuario, cliente, motivo="duvidas")
    _criar_atendimento(banco_sql, cliente_usuario, cliente, motivo="duvidas")
    _criar_atendimento(banco_sql, cliente_usuario, cliente, motivo="treinamento")
    for _ in range(3):
        _criar_atendimento(
            banco_sql,
            cliente_usuario,
            cliente,
            motivo="treinamento",
            deletado_em=datetime.now(FUSO),
        )
    _criar_atendimento(
        banco_sql, cliente_usuario, cliente, motivo="treinamento", status=Status.CANCELADO
    )
    dados = como(cliente_admin).get(URL).data
    assert dados["motivo_mais_recorrente"] == "duvidas"

    _criar_atendimento(banco_sql, cliente_usuario, cliente, motivo="treinamento")
    dados = como(cliente_admin).get(URL).data
    assert dados["motivo_mais_recorrente"] is None


def test_frequencia_categoria_conta_atendimentos_distintos_e_ignora_vinculos_deletados(
    banco_sql, como, cliente, cliente_admin, cliente_usuario
):
    _, inicio, _ = _periodo_ano_atual()
    atendimento = _criar_atendimento(
        banco_sql,
        cliente_usuario,
        cliente,
        data_abertura=inicio,
        motivo="pos_venda",
    )
    bombeamento = banco_sql.um(
        "select id_categoria from problema_categoria "
        "where nome = 'Bombeamento' and deletado_em is null"
    )
    _adicionar_categoria(
        banco_sql, atendimento, "Bombeamento", subcategoria=_subcategoria(banco_sql, bombeamento, 0)
    )
    _adicionar_categoria(
        banco_sql, atendimento, "Bombeamento", subcategoria=_subcategoria(banco_sql, bombeamento, 1)
    )
    _adicionar_categoria(banco_sql, atendimento, "Automação")
    _adicionar_categoria(
        banco_sql,
        atendimento,
        "Filtragem",
        deletado_em=inicio + timedelta(days=1),
    )
    cancelado = _criar_atendimento(
        banco_sql,
        cliente_usuario,
        cliente,
        data_abertura=inicio,
        motivo="pos_venda",
        status=Status.CANCELADO,
    )
    _adicionar_categoria(banco_sql, cancelado, "Bombeamento")

    frequencias = {
        item["categoria"]: item["quantidade"]
        for item in como(cliente_admin).get(URL).data["frequencia_categorias"]
    }
    assert frequencias == {
        "Bombeamento": 1,
        "Automação": 1,
        "Filtragem": 0,
        "Emissores": 0,
        "Cavalete": 0,
    }


def test_escopo_rls_netafim_distribuidor_e_cliente_admin(
    banco_sql,
    como,
    cliente,
    cliente_admin,
    cliente_usuario,
    distrib_admin,
    distribuidor,
    netafim_admin,
    outro_cliente,
    criar_usuario,
):
    outro_cliente_admin = criar_usuario("cliente", "admin", org=outro_cliente)
    _, inicio, _ = _periodo_ano_atual()
    do_cliente_proprio = _criar_atendimento(
        banco_sql,
        cliente_usuario,
        cliente,
        motivo="pos_venda",
        id_distribuidor_origem=distribuidor.pk,
    )
    do_outro_cliente = _criar_atendimento(
        banco_sql,
        outro_cliente_admin,
        outro_cliente,
        motivo="pos_venda",
    )
    _adicionar_categoria(banco_sql, do_cliente_proprio, "Bombeamento")
    _adicionar_categoria(banco_sql, do_outro_cliente, "Filtragem")
    for id_atendimento, nota in ((do_cliente_proprio, 10), (do_outro_cliente, 0)):
        banco_sql.executar(
            "insert into pesquisa_satisfacao "
            "(id_atendimento, nota_geral, data_resposta) values (%s, %s, %s)",
            id_atendimento,
            nota,
            inicio + timedelta(days=1),
        )

    dados_cliente = como(cliente_admin).get(URL).data
    dados_distribuidor = como(distrib_admin).get(URL).data
    dados_outro_cliente = como(outro_cliente_admin).get(URL).data
    dados_netafim = como(netafim_admin).get(URL).data
    assert dados_cliente["atendimentos_ano"] == 1
    assert dados_cliente["satisfacao_media"] == 10
    assert dados_cliente["frequencia_categorias"][0]["quantidade"] == 1
    assert dados_cliente["frequencia_categorias"][2]["quantidade"] == 0
    assert dados_distribuidor["atendimentos_ano"] == 1
    assert dados_distribuidor["satisfacao_media"] == 10
    assert dados_outro_cliente["atendimentos_ano"] == 1
    assert dados_outro_cliente["satisfacao_media"] == 0
    assert dados_outro_cliente["frequencia_categorias"][0]["quantidade"] == 0
    assert dados_outro_cliente["frequencia_categorias"][2]["quantidade"] == 1
    assert dados_netafim["atendimentos_ano"] == 2
    assert dados_netafim["satisfacao_media"] == 5
    assert dados_netafim["frequencia_categorias"][0]["quantidade"] == 1
    assert dados_netafim["frequencia_categorias"][2]["quantidade"] == 1
