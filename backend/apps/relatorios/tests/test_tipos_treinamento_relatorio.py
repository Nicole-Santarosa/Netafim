"""Tipos de treinamento gravados pelo PUT do relatório, contra o PostgreSQL real.

Decisão do grupo: atendimento_tipo_treinamento é um conjunto único por atendimento. A abertura
grava os tipos solicitados e o relatório ajusta; o que estiver gravado na finalização vale como o
treinamento ministrado. Os testes buscam os tipos pelo nome, porque os ids mudam entre bancos.
"""

import uuid

import pytest

from apps.relatorios.tests.test_relatorio_api import (
    assinar,
    enviar_arquivo,
    metadados_foto,
    url_relatorio,
)

FOTO = b"\xff\xd8\xff" + b"foto do treinamento" * 10


@pytest.fixture
def id_tipo(banco_sql):
    def _id(nome):
        return banco_sql.um(
            "select id_tipo_treinamento from tipo_treinamento"
            " where nome = %s and deletado_em is null",
            nome,
        )

    return _id


@pytest.fixture
def treinamento(banco_sql, tecnico):
    """Atendimento de Treinamento aberto pela Netafim, com o técnico já vinculado."""
    id_atendimento = uuid.uuid4()
    banco_sql.executar(
        "insert into atendimento (id_atendimento, origem, motivo, id_solicitante, area_setor,"
        " contato_solicitante)"
        " values (%s, 'netafim', 'treinamento', %s, 'pos_venda', '11999999999')",
        id_atendimento,
        tecnico.pk,
    )
    banco_sql.executar("begin")
    banco_sql.executar("set local app.acao_sistema = 'on'")
    banco_sql.executar(
        "update atendimento set id_tecnico_responsavel = %s where id_atendimento = %s",
        tecnico.pk,
        id_atendimento,
    )
    banco_sql.executar("commit")
    return id_atendimento


def put(api, id_atendimento, responsavel, *, versao=None, id_relatorio=None, **campos):
    corpo = {
        "id_relatorio": id_relatorio or str(uuid.uuid4()),
        "especialistas": [{"id_usuario": responsavel.pk, "papel": "responsavel"}],
        **campos,
    }
    if versao is not None:
        corpo["versao"] = versao
    return api.put(url_relatorio(id_atendimento), corpo, format="json")


def linhas(banco_sql, id_atendimento):
    return banco_sql.todos(
        "select id_tipo_treinamento, deletado_em is null from atendimento_tipo_treinamento"
        " where id_atendimento = %s order by id_tipo_treinamento",
        id_atendimento,
    )


def test_grava_e_devolve_os_tipos(como, tecnico, treinamento, id_tipo):
    agro, df = id_tipo("Agronômico"), id_tipo("Digital Farming")
    api = como(tecnico)

    criado = put(api, treinamento, tecnico, tipos_treinamento=[agro, df])

    assert criado.status_code == 201, criado.data
    assert criado.data["tipos_treinamento"] == sorted([agro, df])
    assert api.get(url_relatorio(treinamento)).data["tipos_treinamento"] == sorted([agro, df])


def test_substitui_o_conjunto_sem_duplicar_e_reativa_a_mesma_linha(
    como, tecnico, treinamento, id_tipo, banco_sql
):
    agro, prev = id_tipo("Agronômico"), id_tipo("Manutenção Preventiva")
    api = como(tecnico)
    criado = put(api, treinamento, tecnico, tipos_treinamento=[agro, prev])
    ident, versao = criado.data["id_relatorio"], criado.data["versao"]

    # Desmarcar: exclusão lógica, a linha continua lá.
    so_agro = put(
        api, treinamento, tecnico, id_relatorio=ident, versao=versao, tipos_treinamento=[agro]
    )
    assert so_agro.status_code == 200, so_agro.data
    assert so_agro.data["tipos_treinamento"] == [agro]
    assert dict(linhas(banco_sql, treinamento)) == {agro: True, prev: False}

    # Marcar de novo: a mesma linha volta, sem criar outra.
    de_volta = put(
        api, treinamento, tecnico, id_relatorio=ident, versao=versao, tipos_treinamento=[agro, prev]
    )
    assert de_volta.data["tipos_treinamento"] == sorted([agro, prev])
    assert dict(linhas(banco_sql, treinamento)) == {agro: True, prev: True}
    assert len(linhas(banco_sql, treinamento)) == 2

    # Repetir o mesmo conjunto não muda nada.
    igual = put(
        api, treinamento, tecnico, id_relatorio=ident, versao=versao, tipos_treinamento=[prev, agro]
    )
    assert igual.status_code == 200
    assert len(linhas(banco_sql, treinamento)) == 2


def test_campo_ausente_nao_mexe_nos_tipos(como, tecnico, treinamento, id_tipo):
    agro = id_tipo("Agronômico")
    api = como(tecnico)
    criado = put(api, treinamento, tecnico, tipos_treinamento=[agro])

    atualizado = put(
        api,
        treinamento,
        tecnico,
        id_relatorio=criado.data["id_relatorio"],
        versao=criado.data["versao"],
        local_treinamento="Fazenda Boa Vista",
    )

    assert atualizado.data["tipos_treinamento"] == [agro]


def test_lista_vazia_limpa_o_conjunto_no_rascunho(como, tecnico, treinamento, id_tipo):
    api = como(tecnico)
    criado = put(api, treinamento, tecnico, tipos_treinamento=[id_tipo("Agronômico")])

    vazio = put(
        api,
        treinamento,
        tecnico,
        id_relatorio=criado.data["id_relatorio"],
        versao=criado.data["versao"],
        tipos_treinamento=[],
    )

    assert vazio.status_code == 200
    assert vazio.data["tipos_treinamento"] == []


@pytest.mark.parametrize("tipos", [[999999], ["texto"], [0]], ids=["inexistente", "texto", "zero"])
def test_tipo_invalido_responde_400_e_nao_grava(como, tecnico, treinamento, banco_sql, tipos):
    resposta = put(como(tecnico), treinamento, tecnico, tipos_treinamento=tipos)

    assert resposta.status_code == 400
    assert "tipos_treinamento" in resposta.data
    assert linhas(banco_sql, treinamento) == []


def test_tipo_repetido_responde_400(como, tecnico, treinamento, id_tipo):
    agro = id_tipo("Agronômico")
    resposta = put(como(tecnico), treinamento, tecnico, tipos_treinamento=[agro, agro])
    assert resposta.status_code == 400
    assert "tipos_treinamento" in resposta.data


def test_tipo_excluido_do_catalogo_responde_400(como, tecnico, treinamento, id_tipo, banco_sql):
    df = id_tipo("Digital Farming")
    banco_sql.executar(
        "update tipo_treinamento set deletado_em = now() where id_tipo_treinamento = %s", df
    )
    resposta = put(como(tecnico), treinamento, tecnico, tipos_treinamento=[df])
    assert resposta.status_code == 400


def test_outro_motivo_recusa_tipos(como, tecnico, atendimento, id_tipo):
    # A fixture atendimento é de Dúvidas.
    resposta = put(como(tecnico), atendimento, tecnico, tipos_treinamento=[id_tipo("Agronômico")])
    assert resposta.status_code == 400
    assert "tipos_treinamento" in resposta.data


def test_outro_motivo_aceita_lista_vazia(como, tecnico, atendimento):
    resposta = put(como(tecnico), atendimento, tecnico, tipos_treinamento=[])
    assert resposta.status_code == 201
    assert resposta.data["tipos_treinamento"] == []


def _preparar_para_finalizar(api, id_atendimento):
    """Evidência geral, as duas assinaturas: o que falta além dos tipos no Treinamento."""
    meta = metadados_foto(FOTO, etapa="geral")
    assert (
        api.post(
            f"/api/v1/atendimentos/{id_atendimento}/evidencias", meta, format="json"
        ).status_code
        == 201
    )
    assert enviar_arquivo(api, meta["id_evidencia"], FOTO).status_code == 200
    assert assinar(api, id_atendimento, "especialista")[0].status_code == 201
    assert assinar(api, id_atendimento, "cliente")[0].status_code == 201


def test_finaliza_treinamento_pela_api_com_os_tipos(como, tecnico, treinamento, id_tipo):
    api = como(tecnico)
    criado = put(
        api,
        treinamento,
        tecnico,
        tipos_treinamento=[id_tipo("Operação/Manutenção")],
        local_treinamento="Fazenda Boa Vista",
        qtd_pessoas_treinadas=8,
        conclusao_visita="Treinamento realizado",
    )
    assert criado.status_code == 201, criado.data
    _preparar_para_finalizar(api, treinamento)

    finalizado = api.post(f"{url_relatorio(treinamento)}/finalizar")

    assert finalizado.status_code == 200, finalizado.data
    assert finalizado.data["status"] == "finalizado"
    assert finalizado.data["tipos_treinamento"] == [id_tipo("Operação/Manutenção")]


def test_finalizar_treinamento_sem_tipos_responde_422(como, tecnico, treinamento):
    api = como(tecnico)
    criado = put(
        api,
        treinamento,
        tecnico,
        local_treinamento="Fazenda Boa Vista",
        qtd_pessoas_treinadas=8,
        conclusao_visita="Treinamento realizado",
    )
    assert criado.status_code == 201, criado.data
    _preparar_para_finalizar(api, treinamento)

    resposta = api.post(f"{url_relatorio(treinamento)}/finalizar")

    assert resposta.status_code == 422
    assert "tipo de treinamento" in str(resposta.data)


def _finalizar_treinamento(api, treinamento, tecnico, tipos):
    campos = {
        "local_treinamento": "Fazenda Boa Vista",
        "qtd_pessoas_treinadas": 8,
        "conclusao_visita": "Treinamento realizado",
    }
    criado = put(api, treinamento, tecnico, tipos_treinamento=tipos, **campos)
    assert criado.status_code == 201, criado.data
    _preparar_para_finalizar(api, treinamento)
    finalizado = api.post(f"{url_relatorio(treinamento)}/finalizar")
    assert finalizado.status_code == 200, finalizado.data
    return finalizado.data, campos


def test_reenviar_os_mesmos_tipos_depois_de_finalizar_nao_e_alteracao(
    como, tecnico, treinamento, id_tipo, banco_sql
):
    """O aparelho pode repetir o último PUT (fila offline) depois da finalização. Com o mesmo
    conjunto nada muda, então a 027 não tem o que recusar."""
    api = como(tecnico)
    tipos = [id_tipo("Operação/Manutenção")]
    relatorio, campos = _finalizar_treinamento(api, treinamento, tecnico, tipos)

    resposta = put(
        api,
        treinamento,
        tecnico,
        versao=relatorio["versao"],
        id_relatorio=relatorio["id_relatorio"],
        tipos_treinamento=tipos,
        **campos,
    )

    assert resposta.status_code == 200, resposta.data
    assert resposta.data["tipos_treinamento"] == tipos
    assert linhas(banco_sql, treinamento) == [(tipos[0], True)]


# ------------------------------------------------------------ assinaturas e troca de tipos
# Os tipos fazem parte do que o especialista e o cliente assinaram, mas a fn_conteudo_hash do
# banco não os enxerga e a versão do relatório não sobe em rascunho. Por isso quem invalida as
# assinaturas quando o conjunto muda é a API (servicos._trocar_tipos_treinamento).
def assinaturas(banco_sql, id_atendimento):
    """Todas as assinaturas do atendimento, inclusive as excluídas: (tipo, está ativa?).

    A ordem é determinística: por tipo de assinante e, dentro do tipo, a excluída (False) antes
    da ativa (True). Não ordena por data de criação porque linhas gravadas na mesma transação
    empatam nela (o now() do banco não muda dentro da transação).
    """
    return banco_sql.todos(
        "select tipo_assinante, deletado_em is null from assinatura"
        " where id_atendimento = %s order by tipo_assinante, (deletado_em is null)",
        id_atendimento,
    )


def _assinado_com(api, treinamento, tecnico, tipos):
    """Relatório em rascunho com os tipos dados, a evidência e as duas assinaturas já feitas.

    Devolve o corpo do relatório e os campos de texto, para o PUT seguinte repetir o texto igual.
    """
    campos = {
        "local_treinamento": "Fazenda Boa Vista",
        "qtd_pessoas_treinadas": 8,
        "conclusao_visita": "Treinamento realizado",
    }
    criado = put(api, treinamento, tecnico, tipos_treinamento=tipos, **campos)
    assert criado.status_code == 201, criado.data
    _preparar_para_finalizar(api, treinamento)
    return criado.data, campos


def _trocar_tipos(api, treinamento, tecnico, relatorio, campos, tipos):
    return put(
        api,
        treinamento,
        tecnico,
        versao=relatorio["versao"],
        id_relatorio=relatorio["id_relatorio"],
        tipos_treinamento=tipos,
        **campos,
    )


def test_trocar_os_tipos_depois_de_assinar_invalida_as_assinaturas(
    como, tecnico, treinamento, id_tipo, banco_sql
):
    api = como(tecnico)
    agro, prev = id_tipo("Agronômico"), id_tipo("Manutenção Preventiva")
    relatorio, campos = _assinado_com(api, treinamento, tecnico, [agro])
    assert assinaturas(banco_sql, treinamento) == [("cliente", True), ("especialista", True)]

    trocado = _trocar_tipos(api, treinamento, tecnico, relatorio, campos, [agro, prev])
    assert trocado.status_code == 200, trocado.data
    # As duas continuam no banco (exclusão lógica), mas nenhuma vale mais nem aparece na resposta.
    assert assinaturas(banco_sql, treinamento) == [("cliente", False), ("especialista", False)]
    assert trocado.data["assinaturas"] == []
    assert api.get(url_relatorio(treinamento)).data["assinaturas"] == []

    finalizar = api.post(f"{url_relatorio(treinamento)}/finalizar")
    assert finalizar.status_code == 422
    assert finalizar.data["codigo"] == "regra_de_negocio"
    assert "assinatura do especialista (do conteúdo atual)" in finalizar.data["detail"]
    assert "assinatura do cliente (do conteúdo atual)" in finalizar.data["detail"]


def test_reenviar_o_mesmo_conjunto_depois_de_assinar_nao_invalida(
    como, tecnico, treinamento, id_tipo, banco_sql
):
    """É o que a fila offline faz ao repetir o último PUT: sem mudança, nada a refazer."""
    api = como(tecnico)
    agro, prev = id_tipo("Agronômico"), id_tipo("Manutenção Preventiva")
    relatorio, campos = _assinado_com(api, treinamento, tecnico, [agro, prev])

    # Mesma lista, em outra ordem: continua sendo o mesmo conjunto.
    repetido = _trocar_tipos(api, treinamento, tecnico, relatorio, campos, [prev, agro])

    assert repetido.status_code == 200, repetido.data
    assert assinaturas(banco_sql, treinamento) == [("cliente", True), ("especialista", True)]
    assert len(repetido.data["assinaturas"]) == 2
    assert api.post(f"{url_relatorio(treinamento)}/finalizar").status_code == 200


def test_refazer_as_assinaturas_depois_da_troca_permite_finalizar(
    como, tecnico, treinamento, id_tipo, banco_sql
):
    api = como(tecnico)
    agro, prev = id_tipo("Agronômico"), id_tipo("Manutenção Preventiva")
    relatorio, campos = _assinado_com(api, treinamento, tecnico, [agro])
    assert _trocar_tipos(api, treinamento, tecnico, relatorio, campos, [prev]).status_code == 200

    # Ids novos: as assinaturas antigas seguem no banco, só que excluídas.
    assert assinar(api, treinamento, "especialista")[0].status_code == 201
    assert assinar(api, treinamento, "cliente")[0].status_code == 201

    finalizado = api.post(f"{url_relatorio(treinamento)}/finalizar")
    assert finalizado.status_code == 200, finalizado.data
    assert finalizado.data["tipos_treinamento"] == [prev]
    assert len(finalizado.data["assinaturas"]) == 2
    assert assinaturas(banco_sql, treinamento) == [
        ("cliente", False),
        ("cliente", True),
        ("especialista", False),
        ("especialista", True),
    ]


def test_desmarcar_e_marcar_o_mesmo_tipo_depois_de_assinar_invalida_a_cada_mudanca(
    como, tecnico, treinamento, id_tipo, banco_sql
):
    api = como(tecnico)
    agro, prev = id_tipo("Agronômico"), id_tipo("Manutenção Preventiva")
    relatorio, campos = _assinado_com(api, treinamento, tecnico, [agro, prev])

    # Desmarcar o tipo já é uma mudança do conjunto.
    assert _trocar_tipos(api, treinamento, tecnico, relatorio, campos, [agro]).status_code == 200
    assert assinaturas(banco_sql, treinamento) == [("cliente", False), ("especialista", False)]

    # Assinando de novo e marcando o mesmo tipo outra vez, o conjunto muda mais uma vez.
    assert assinar(api, treinamento, "especialista")[0].status_code == 201
    assert assinar(api, treinamento, "cliente")[0].status_code == 201
    assert (
        _trocar_tipos(api, treinamento, tecnico, relatorio, campos, [agro, prev]).status_code == 200
    )
    assert [ativa for _, ativa in assinaturas(banco_sql, treinamento)] == [False] * 4

    assert api.post(f"{url_relatorio(treinamento)}/finalizar").status_code == 422


def test_trocar_os_tipos_depois_de_finalizar_continua_recusado_e_nao_toca_nas_assinaturas(
    como, tecnico, treinamento, id_tipo, banco_sql
):
    api = como(tecnico)
    agro, prev = id_tipo("Agronômico"), id_tipo("Manutenção Preventiva")
    relatorio, campos = _finalizar_treinamento(api, treinamento, tecnico, [agro])

    resposta = _trocar_tipos(api, treinamento, tecnico, relatorio, campos, [agro, prev])

    # A migração 027 recusa; a API não invalida nada de um documento finalizado.
    assert resposta.status_code == 422, resposta.data
    assert "somente o Administrador Netafim" in resposta.data["detail"]
    assert linhas(banco_sql, treinamento) == [(agro, True)]
    assert assinaturas(banco_sql, treinamento) == [("cliente", True), ("especialista", True)]
