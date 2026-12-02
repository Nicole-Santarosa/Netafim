import uuid

import pytest

URL_PESQUISAS = "/api/v1/pesquisas-satisfacao"


def criar_pesquisa_teste(banco_sql, usuario, *, status="resolvido", dias_desde_conclusao=0):
    """Atendimento aberto por ``usuario`` e já resolvido, com a pesquisa pendente.

    Monta o estado direto no banco (como dono, com os gatilhos de atendimento desligados só
    durante o UPDATE), porque resolver pelo fluxo normal exige o relatório finalizado. Pela 022,
    só o solicitante responde, com o atendimento resolvido e dentro do prazo.
    """
    id_atendimento = uuid.uuid4()
    banco_sql.executar("select set_config('app.current_user_id', %s, false)", str(usuario.pk))
    banco_sql.executar(
        """
        insert into atendimento (
            id_atendimento, numero_protocolo, origem, motivo, id_solicitante,
            area_setor, contato_solicitante
        ) values (%s, 'OS-0001', 'netafim', 'duvidas', %s, 'pos_venda', '11999999999')
        """,
        id_atendimento,
        usuario.pk,
    )
    banco_sql.executar("select set_config('app.current_user_id', '', false)")
    banco_sql.executar("alter table atendimento disable trigger user")
    try:
        banco_sql.executar(
            """
            update atendimento
               set status = %s, destinado_a = 'netafim',
                   data_conclusao = case when %s = 'resolvido'
                                         then now() - make_interval(days => %s) end
             where id_atendimento = %s
            """,
            status,
            status,
            dias_desde_conclusao,
            id_atendimento,
        )
    finally:
        banco_sql.executar("alter table atendimento enable trigger user")
    id_pesquisa = banco_sql.um(
        "insert into pesquisa_satisfacao (id_atendimento) values (%s) returning id_pesquisa",
        id_atendimento,
    )
    id_pergunta = banco_sql.um(
        """
        insert into pergunta_satisfacao (texto, ordem, ativa)
        values ('Como você avalia o atendimento?', 1, true)
        returning id_pergunta
        """
    )
    return id_atendimento, id_pesquisa, id_pergunta


def test_consulta_pesquisa_perguntas_ativas_e_respostas(banco_sql, como, netafim_usuario):
    id_atendimento, id_pesquisa, id_pergunta = criar_pesquisa_teste(banco_sql, netafim_usuario)

    resposta = como(netafim_usuario).get(f"{URL_PESQUISAS}/{id_pesquisa}")

    assert resposta.status_code == 200
    assert resposta.data["id_atendimento"] == str(id_atendimento)
    assert [item["id_pergunta"] for item in resposta.data["perguntas"]] == [id_pergunta]
    assert resposta.data["respostas"] == []


def test_registra_nota_geral_e_respostas_dentro_de_zero_a_dez(banco_sql, como, netafim_usuario):
    _, id_pesquisa, id_pergunta = criar_pesquisa_teste(banco_sql, netafim_usuario)

    resposta = como(netafim_usuario).post(
        f"{URL_PESQUISAS}/{id_pesquisa}/respostas",
        {"nota_geral": 0, "respostas": [{"id_pergunta": id_pergunta, "nota": 10}]},
        format="json",
    )

    assert resposta.status_code == 200
    assert resposta.data["nota_geral"] == 0
    assert resposta.data["data_resposta"] is not None
    assert len(resposta.data["respostas"]) == 1
    assert resposta.data["respostas"][0]["id_pergunta"] == id_pergunta
    assert resposta.data["respostas"][0]["nota"] == 10
    assert (
        banco_sql.um(
            "select id_usuario_respondente from pesquisa_satisfacao where id_pesquisa = %s",
            id_pesquisa,
        )
        == netafim_usuario.pk
    )


def test_rejeita_notas_fora_do_intervalo_permitido(banco_sql, como, netafim_usuario):
    _, id_pesquisa, id_pergunta = criar_pesquisa_teste(banco_sql, netafim_usuario)

    resposta = como(netafim_usuario).post(
        f"{URL_PESQUISAS}/{id_pesquisa}/respostas",
        {"nota_geral": 11, "respostas": [{"id_pergunta": id_pergunta, "nota": 8}]},
        format="json",
    )

    assert resposta.status_code == 400
    assert (
        banco_sql.um(
            "select data_resposta from pesquisa_satisfacao where id_pesquisa = %s",
            id_pesquisa,
        )
        is None
    )


def test_rejeita_pergunta_duplicada_na_mesma_submissao(banco_sql, como, netafim_usuario):
    _, id_pesquisa, id_pergunta = criar_pesquisa_teste(banco_sql, netafim_usuario)
    item = {"id_pergunta": id_pergunta, "nota": 7}

    resposta = como(netafim_usuario).post(
        f"{URL_PESQUISAS}/{id_pesquisa}/respostas",
        {"nota_geral": 7, "respostas": [item, item]},
        format="json",
    )

    assert resposta.status_code == 400
    assert (
        banco_sql.um(
            "select count(*) from resposta_satisfacao where id_pesquisa = %s",
            id_pesquisa,
        )
        == 0
    )


def test_rejeita_pergunta_que_nao_existe(banco_sql, como, netafim_usuario):
    _, id_pesquisa, _ = criar_pesquisa_teste(banco_sql, netafim_usuario)

    resposta = como(netafim_usuario).post(
        f"{URL_PESQUISAS}/{id_pesquisa}/respostas",
        {"nota_geral": 7, "respostas": [{"id_pergunta": 999999, "nota": 8}]},
        format="json",
    )

    assert resposta.status_code == 400
    assert (
        banco_sql.um(
            "select data_resposta from pesquisa_satisfacao where id_pesquisa = %s",
            id_pesquisa,
        )
        is None
    )


def test_impede_segundo_envio_da_pesquisa(banco_sql, como, netafim_usuario):
    _, id_pesquisa, id_pergunta = criar_pesquisa_teste(banco_sql, netafim_usuario)
    payload = {"nota_geral": 8, "respostas": [{"id_pergunta": id_pergunta, "nota": 9}]}
    cliente_api = como(netafim_usuario)

    primeira = cliente_api.post(f"{URL_PESQUISAS}/{id_pesquisa}/respostas", payload, format="json")
    segunda = cliente_api.post(f"{URL_PESQUISAS}/{id_pesquisa}/respostas", payload, format="json")

    assert primeira.status_code == 200
    assert segunda.status_code == 409
    assert (
        banco_sql.um(
            "select count(*) from resposta_satisfacao where id_pesquisa = %s",
            id_pesquisa,
        )
        == 1
    )


def test_nao_permite_consultar_ou_responder_pesquisa_de_outro_atendimento(
    banco_sql, como, netafim_usuario, criar_usuario
):
    _, id_pesquisa, id_pergunta = criar_pesquisa_teste(banco_sql, netafim_usuario)
    outro_usuario = criar_usuario()
    cliente_api = como(outro_usuario)

    consulta = cliente_api.get(f"{URL_PESQUISAS}/{id_pesquisa}")
    envio = cliente_api.post(
        f"{URL_PESQUISAS}/{id_pesquisa}/respostas",
        {"nota_geral": 8, "respostas": [{"id_pergunta": id_pergunta, "nota": 9}]},
        format="json",
    )

    assert consulta.status_code == 404
    assert envio.status_code == 404
    assert (
        banco_sql.um(
            "select data_resposta from pesquisa_satisfacao where id_pesquisa = %s",
            id_pesquisa,
        )
        is None
    )


def test_lista_pesquisas_por_atendimento_exige_autenticacao(api):
    resposta = api.get(URL_PESQUISAS)

    assert resposta.status_code == 401


def test_quem_nao_e_o_solicitante_nao_responde(banco_sql, como, netafim_usuario, criar_usuario):
    """O Netafim Admin vê o atendimento, mas pela 022 só o solicitante responde (403)."""
    from apps.contas.constantes import NivelPerfil, TipoOrganizacao

    _, id_pesquisa, id_pergunta = criar_pesquisa_teste(banco_sql, netafim_usuario)
    admin = criar_usuario(TipoOrganizacao.NETAFIM, NivelPerfil.ADMIN)

    resposta = como(admin).post(
        f"{URL_PESQUISAS}/{id_pesquisa}/respostas",
        {"nota_geral": 8, "respostas": [{"id_pergunta": id_pergunta, "nota": 9}]},
        format="json",
    )

    assert resposta.status_code == 403
    assert resposta.data["codigo"] == "sem_permissao"
    assert (
        banco_sql.um(
            "select data_resposta from pesquisa_satisfacao where id_pesquisa = %s", id_pesquisa
        )
        is None
    )


@pytest.mark.parametrize(
    ("status", "dias", "trecho"),
    [
        ("em_atendimento", 0, "atendimento resolvido"),
        ("resolvido", 31, "prazo de 30 dias"),
    ],
)
def test_fora_das_regras_da_022_devolve_422(banco_sql, como, netafim_usuario, status, dias, trecho):
    _, id_pesquisa, id_pergunta = criar_pesquisa_teste(
        banco_sql, netafim_usuario, status=status, dias_desde_conclusao=dias
    )

    resposta = como(netafim_usuario).post(
        f"{URL_PESQUISAS}/{id_pesquisa}/respostas",
        {"nota_geral": 8, "respostas": [{"id_pergunta": id_pergunta, "nota": 9}]},
        format="json",
    )

    assert resposta.status_code == 422
    assert resposta.data["codigo"] == "regra_de_negocio"
    assert trecho in resposta.data["detail"]
    assert (
        banco_sql.um(
            "select data_resposta from pesquisa_satisfacao where id_pesquisa = %s", id_pesquisa
        )
        is None
    )
