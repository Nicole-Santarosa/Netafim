"""Quem pode ser o especialista responsável e assinar como especialista (contrato v0.2.0).

É o técnico do atendimento; sem técnico, o próprio usuário autenticado de Netafim ou distribuidor.
"""

import uuid

import pytest

from apps.relatorios.tests.test_relatorio_api import (
    PNG,
    assinar,
    criar_relatorio,
    metadados_foto,
    trocar_tecnico,
    url_relatorio,
)


@pytest.fixture
def abrir(request, banco_sql):
    """Abre um atendimento de Dúvidas sem técnico, em nome de quem for passado."""

    def _abrir(solicitante):
        id_atendimento = uuid.uuid4()
        origem = {
            "netafim": "netafim",
            "distribuidor": "distribuidor",
            "cliente": "cliente_final",
        }[solicitante.tipo_organizacao]
        banco_sql.executar(
            "insert into atendimento (id_atendimento, origem, motivo, id_solicitante,"
            " area_setor, id_cliente, id_distribuidor_origem, contato_solicitante,"
            " tipo_atendimento)"
            " values (%s, %s, 'duvidas', %s, %s, %s, %s, '11999999999', 'online')",
            id_atendimento,
            origem,
            solicitante.pk,
            "pos_venda" if origem == "netafim" else None,
            solicitante.cliente_id,
            solicitante.distribuidor_id,
        )
        return id_atendimento

    return _abrir


def especialistas(*pares):
    return [{"id_usuario": pessoa.pk, "papel": papel} for pessoa, papel in pares]


def atualizar(api, id_atendimento, relatorio, **campos):
    corpo = {
        "id_relatorio": relatorio.data["id_relatorio"],
        "versao": relatorio.data["versao"],
        **campos,
    }
    return api.put(url_relatorio(id_atendimento), corpo, format="json")


def gravados(banco_sql):
    """(relatórios, especialistas ativos, assinaturas ativas) no banco."""
    return banco_sql.um(
        "select (select count(*) from relatorio_atendimento),"
        " (select count(*) from relatorio_especialista where deletado_em is null),"
        " (select count(*) from assinatura where deletado_em is null)"
    )


def recusado(resposta):
    assert resposta.status_code == 403, resposta.data
    assert resposta.data["codigo"] == "sem_permissao"


@pytest.mark.parametrize("com_tecnico", [True, False])
def test_cliente_solicitante_nao_se_indica_como_responsavel(
    como, abrir, cliente_usuario, tecnico, banco_sql, com_tecnico
):
    atendimento = abrir(cliente_usuario)
    if com_tecnico:
        trocar_tecnico(banco_sql, atendimento, tecnico)

    recusado(criar_relatorio(como(cliente_usuario), atendimento, cliente_usuario))

    assert gravados(banco_sql) == (0, 0, 0)


@pytest.mark.parametrize("autor", ["tecnico", "netafim_admin"])
def test_indicar_quem_nao_e_o_tecnico_e_recusado(
    request, como, atendimento, outro_tecnico, banco_sql, autor
):
    api = como(request.getfixturevalue(autor))

    recusado(criar_relatorio(api, atendimento, outro_tecnico))

    assert gravados(banco_sql) == (0, 0, 0)


@pytest.mark.parametrize("autor", ["tecnico", "netafim_admin"])
def test_indicar_o_tecnico_do_atendimento_passa(request, como, atendimento, tecnico, autor):
    api = como(request.getfixturevalue(autor))

    resposta = criar_relatorio(api, atendimento, tecnico)

    assert resposta.status_code == 201, resposta.data
    assert resposta.data["especialistas"] == especialistas((tecnico, "responsavel"))


@pytest.mark.parametrize("quem", ["netafim_usuario", "distrib_usuario"])
def test_sem_tecnico_netafim_ou_distribuidor_se_indica(request, como, abrir, netafim_admin, quem):
    pessoa = request.getfixturevalue(quem)
    atendimento = abrir(pessoa)

    recusado(criar_relatorio(como(pessoa), atendimento, netafim_admin))
    resposta = criar_relatorio(como(pessoa), atendimento, pessoa)

    assert resposta.status_code == 201, resposta.data


@pytest.mark.parametrize("papel", [None, "apoio"])
def test_responsavel_nao_pode_ser_removido(como, abrir, cliente_usuario, tecnico, banco_sql, papel):
    atendimento = abrir(cliente_usuario)
    trocar_tecnico(banco_sql, atendimento, tecnico)
    criado = criar_relatorio(como(tecnico), atendimento, tecnico)
    assert assinar(como(tecnico), atendimento, "especialista")[0].status_code == 201
    lista = especialistas((tecnico, papel)) if papel else []

    recusado(atualizar(como(cliente_usuario), atendimento, criado, especialistas=lista))

    assert gravados(banco_sql) == (1, 1, 1)


def test_reenviar_o_mesmo_responsavel_nao_e_uma_nova_escolha(
    como, abrir, netafim_usuario, netafim_admin
):
    atendimento = abrir(netafim_usuario)
    criado = criar_relatorio(como(netafim_usuario), atendimento, netafim_usuario)

    resposta = atualizar(
        como(netafim_admin),
        atendimento,
        criado,
        plano_acao="Trocar filtro",
        especialistas=especialistas((netafim_usuario, "responsavel"), (netafim_admin, "apoio")),
    )

    assert resposta.status_code == 200, resposta.data


def test_tecnico_trocado_sem_put_o_antigo_nao_assina(
    como, tecnico, outro_tecnico, atendimento, banco_sql, _armazenamento_temporario
):
    criado = criar_relatorio(como(tecnico), atendimento, tecnico)
    trocar_tecnico(banco_sql, atendimento, outro_tecnico)

    resposta, _ = assinar(como(tecnico), atendimento, "especialista", imagem=PNG, forma="desenho")

    recusado(resposta)
    assert gravados(banco_sql) == (1, 1, 0)
    assert not _armazenamento_temporario.exists()

    # O banco só aceita a assinatura de quem está gravado como responsável: o novo técnico
    # faz o PUT da troca e então assina.
    trocado = atualizar(
        como(outro_tecnico),
        atendimento,
        criado,
        especialistas=especialistas((tecnico, "apoio"), (outro_tecnico, "responsavel")),
    )
    assert trocado.status_code == 200, trocado.data
    assinatura, _ = assinar(
        como(outro_tecnico), atendimento, "especialista", imagem=PNG, forma="desenho"
    )
    assert assinatura.status_code == 201, assinatura.data
    assert assinatura.data["id_usuario"] == outro_tecnico.pk


def documento(banco_sql):
    """Texto, especialistas e assinaturas, para conferir que uma recusa não gravou nada."""
    return banco_sql.todos(
        "select 'r', coalesce(plano_acao, '') || ':' || status, sync_seq"
        " from relatorio_atendimento"
        " union all select 'p', id_usuario || ':' || papel || ':' || (deletado_em is null),"
        " sync_seq from relatorio_especialista"
        " union all select 'a', id_usuario || ':' || (deletado_em is null), sync_seq"
        " from assinatura"
        " order by 1, 2"
    )


@pytest.mark.parametrize("autor", ["tecnico", "netafim_admin"])
def test_tecnico_trocado_put_com_o_responsavel_antigo_e_recusado(
    request, como, tecnico, outro_tecnico, atendimento, banco_sql, autor
):
    criado = criar_relatorio(como(tecnico), atendimento, tecnico)
    assert assinar(como(tecnico), atendimento, "especialista")[0].status_code == 201
    trocar_tecnico(banco_sql, atendimento, outro_tecnico)
    antes = documento(banco_sql)

    resposta = atualizar(
        como(request.getfixturevalue(autor)),
        atendimento,
        criado,
        plano_acao="Trocar filtro",
        especialistas=especialistas((tecnico, "responsavel")),
    )

    recusado(resposta)
    assert documento(banco_sql) == antes

    trocado = atualizar(
        como(outro_tecnico),
        atendimento,
        criado,
        especialistas=especialistas((tecnico, "apoio"), (outro_tecnico, "responsavel")),
    )
    assert trocado.status_code == 200, trocado.data
    assert trocado.data["assinaturas"] == []
    recusado(assinar(como(tecnico), atendimento, "especialista")[0])


def test_put_sem_mudanca_com_o_mesmo_tecnico_continua_passando(como, tecnico, atendimento):
    api = como(tecnico)
    criado = criar_relatorio(api, atendimento, tecnico)

    resposta = atualizar(
        api, atendimento, criado, especialistas=especialistas((tecnico, "responsavel"))
    )

    assert resposta.status_code == 200, resposta.data


def test_sem_tecnico_e_sem_responsavel_a_lista_so_com_apoio_passa(como, abrir, netafim_usuario):
    atendimento = abrir(netafim_usuario)
    api = como(netafim_usuario)
    apoio = especialistas((netafim_usuario, "apoio"))
    criado = criar_relatorio(api, atendimento, netafim_usuario, especialistas=apoio)
    assert criado.status_code == 201, criado.data

    resposta = atualizar(api, atendimento, criado, especialistas=apoio)

    assert resposta.status_code == 200, resposta.data


@pytest.mark.parametrize("autor", ["tecnico", "netafim_admin"])
def test_tecnico_trocado_sem_put_nao_deixa_finalizar(
    request, como, tecnico, outro_tecnico, atendimento, banco_sql, autor
):
    api = como(tecnico)
    criar_relatorio(
        api, atendimento, tecnico, descricao_constatacoes="Entupido", conclusao_visita="Limpo"
    )
    url = f"/api/v1/atendimentos/{atendimento}/evidencias"
    assert api.post(url, metadados_foto(), format="json").status_code == 201
    assert assinar(api, atendimento, "especialista")[0].status_code == 201
    assert assinar(api, atendimento, "cliente")[0].status_code == 201
    trocar_tecnico(banco_sql, atendimento, outro_tecnico)
    antes = documento(banco_sql)

    resposta = como(request.getfixturevalue(autor)).post(f"{url_relatorio(atendimento)}/finalizar")

    recusado(resposta)
    assert documento(banco_sql) == antes
    assert banco_sql.um("select status from relatorio_atendimento") == "rascunho"


def test_netafim_admin_troca_o_responsavel_depois_de_finalizado(
    como, tecnico, outro_tecnico, netafim_admin, atendimento
):
    api = como(tecnico)
    criado = criar_relatorio(
        api, atendimento, tecnico, descricao_constatacoes="Entupido", conclusao_visita="Limpo"
    )
    meta = metadados_foto()
    url = f"/api/v1/atendimentos/{atendimento}/evidencias"
    assert api.post(url, meta, format="json").status_code == 201
    assert assinar(api, atendimento, "especialista")[0].status_code == 201
    assert assinar(api, atendimento, "cliente")[0].status_code == 201
    assert api.post(f"{url_relatorio(atendimento)}/finalizar").status_code == 200

    resposta = atualizar(
        como(netafim_admin),
        atendimento,
        criado,
        especialistas=especialistas((tecnico, "apoio"), (outro_tecnico, "responsavel")),
    )

    assert resposta.status_code == 200, resposta.data
    assert {"id_usuario": outro_tecnico.pk, "papel": "responsavel"} in resposta.data[
        "especialistas"
    ]
