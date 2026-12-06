import uuid
from datetime import UTC, datetime

URL_AGENDAMENTOS = "/api/v1/agendamentos"


def criar_atendimento_de_teste(banco_sql, usuario):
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
    banco_sql.executar("select set_config('app.acao_sistema', 'on', false)")
    banco_sql.executar(
        "update atendimento set status = 'destinado', destinado_a = 'netafim' "
        "where id_atendimento = %s",
        id_atendimento,
    )
    banco_sql.executar("select set_config('app.acao_sistema', '', false)")
    banco_sql.executar("select set_config('app.current_user_id', '', false)")
    return id_atendimento


def horario_teste():
    return datetime(2030, 6, 15, 13, 30, tzinfo=UTC).isoformat()


def test_cria_e_consulta_agendamento(banco_sql, como, netafim_usuario, notificacao_mock):
    id_atendimento = criar_atendimento_de_teste(banco_sql, netafim_usuario)

    resposta = como(netafim_usuario).post(
        URL_AGENDAMENTOS,
        {"id_atendimento": str(id_atendimento), "data_hora_agendada": horario_teste()},
        format="json",
    )

    assert resposta.status_code == 201
    assert resposta.data["status"] == "ativo"
    assert resposta.data["id_criado_por"] == netafim_usuario.pk
    assert (
        banco_sql.um("select status from atendimento where id_atendimento = %s", id_atendimento)
        == "agendado"
    )
    notificacao_mock.assert_called_once_with(
        netafim_usuario.pk,
        "agendado",
        id_atendimento,
    )

    lista = como(netafim_usuario).get(URL_AGENDAMENTOS, {"id_atendimento": id_atendimento})
    assert lista.status_code == 200
    assert [item["id_agendamento"] for item in lista.data["results"]] == [
        resposta.data["id_agendamento"]
    ]


def test_criacao_respeita_unicidade_e_trigger_cancela_agendamento_anterior(
    banco_sql, como, netafim_usuario, notificacao_mock
):
    id_atendimento = criar_atendimento_de_teste(banco_sql, netafim_usuario)
    cliente_api = como(netafim_usuario)
    payload = {"id_atendimento": str(id_atendimento), "data_hora_agendada": horario_teste()}

    primeiro = cliente_api.post(URL_AGENDAMENTOS, payload, format="json")
    segundo = cliente_api.post(URL_AGENDAMENTOS, payload, format="json")

    assert primeiro.status_code == segundo.status_code == 201
    linhas = banco_sql.todos(
        "select status from agendamento where id_atendimento = %s and deletado_em is null",
        id_atendimento,
    )
    assert sorted(status for (status,) in linhas) == ["ativo", "cancelado"]
    assert sum(status == "ativo" for (status,) in linhas) == 1
    assert notificacao_mock.call_count == 2


def test_nao_cria_agendamento_em_atendimento_fora_do_escopo(
    banco_sql, como, netafim_usuario, criar_usuario
):
    id_atendimento = criar_atendimento_de_teste(banco_sql, netafim_usuario)
    outro_usuario = criar_usuario()

    resposta = como(outro_usuario).post(
        URL_AGENDAMENTOS,
        {"id_atendimento": str(id_atendimento), "data_hora_agendada": horario_teste()},
        format="json",
    )

    assert resposta.status_code == 404
    assert (
        banco_sql.um("select count(*) from agendamento where id_atendimento = %s", id_atendimento)
        == 0
    )


def test_reagendar_cancela_anterior_e_cria_ativo_na_mesma_operacao(
    banco_sql, como, netafim_usuario, notificacao_mock
):
    id_atendimento = criar_atendimento_de_teste(banco_sql, netafim_usuario)
    cliente_api = como(netafim_usuario)
    criado = cliente_api.post(
        URL_AGENDAMENTOS,
        {"id_atendimento": str(id_atendimento), "data_hora_agendada": horario_teste()},
        format="json",
    )

    resposta = cliente_api.post(
        f"{URL_AGENDAMENTOS}/{criado.data['id_agendamento']}/reagendar",
        {"data_hora_agendada": "2030-06-16T13:30:00Z"},
        format="json",
    )

    assert resposta.status_code == 201
    assert resposta.data["status"] == "ativo"
    assert resposta.data["id_agendamento"] != criado.data["id_agendamento"]
    status_agendamentos = banco_sql.todos(
        "select status from agendamento where id_atendimento = %s and deletado_em is null",
        id_atendimento,
    )
    assert sorted(status for (status,) in status_agendamentos) == ["ativo", "cancelado"]
    assert (
        banco_sql.um("select status from atendimento where id_atendimento = %s", id_atendimento)
        == "agendado"
    )
    assert notificacao_mock.call_count == 2


def test_cancelamento_marca_agendamento_ativo_como_cancelado(banco_sql, como, netafim_usuario):
    id_atendimento = criar_atendimento_de_teste(banco_sql, netafim_usuario)
    criado = como(netafim_usuario).post(
        URL_AGENDAMENTOS,
        {"id_atendimento": str(id_atendimento), "data_hora_agendada": horario_teste()},
        format="json",
    )

    resposta = como(netafim_usuario).post(
        f"{URL_AGENDAMENTOS}/{criado.data['id_agendamento']}/cancelar"
    )

    assert resposta.status_code == 204
    assert (
        banco_sql.um(
            "select status from agendamento where id_agendamento = %s",
            criado.data["id_agendamento"],
        )
        == "cancelado"
    )


def test_usuario_nao_acessa_atendimento_fora_do_escopo(
    banco_sql, como, netafim_usuario, criar_usuario
):
    id_atendimento = criar_atendimento_de_teste(banco_sql, netafim_usuario)
    outro_usuario = criar_usuario()
    criado = como(netafim_usuario).post(
        URL_AGENDAMENTOS,
        {"id_atendimento": str(id_atendimento), "data_hora_agendada": horario_teste()},
        format="json",
    )

    resposta = como(outro_usuario).get(f"{URL_AGENDAMENTOS}/{criado.data['id_agendamento']}")

    assert resposta.status_code == 404


def test_usuario_fora_do_escopo_nao_cancela_agendamento(
    banco_sql, como, netafim_usuario, criar_usuario
):
    id_atendimento = criar_atendimento_de_teste(banco_sql, netafim_usuario)
    outro_usuario = criar_usuario()
    criado = como(netafim_usuario).post(
        URL_AGENDAMENTOS,
        {"id_atendimento": str(id_atendimento), "data_hora_agendada": horario_teste()},
        format="json",
    )

    resposta = como(outro_usuario).post(
        f"{URL_AGENDAMENTOS}/{criado.data['id_agendamento']}/cancelar"
    )

    assert resposta.status_code == 404
    assert (
        banco_sql.um(
            "select status from agendamento where id_agendamento = %s",
            criado.data["id_agendamento"],
        )
        == "ativo"
    )


def test_cancelar_confere_o_escopo_mesmo_sem_depender_do_rls(
    banco_sql, como, netafim_usuario, monkeypatch
):
    # Simula um usuário que enxerga o agendamento mas não pode operar o
    # atendimento: a recusa tem de vir da verificação explícita do serviço.
    from apps.agendamentos.servicos import agendamentos as servico

    id_atendimento = criar_atendimento_de_teste(banco_sql, netafim_usuario)
    criado = como(netafim_usuario).post(
        URL_AGENDAMENTOS,
        {"id_atendimento": str(id_atendimento), "data_hora_agendada": horario_teste()},
        format="json",
    )
    consultados = []

    def sem_permissao(id_consultado):
        consultados.append(id_consultado)
        return False

    monkeypatch.setattr(servico, "_pode_operar_atendimento", sem_permissao)

    resposta = como(netafim_usuario).post(
        f"{URL_AGENDAMENTOS}/{criado.data['id_agendamento']}/cancelar"
    )

    assert resposta.status_code == 404
    assert [str(i) for i in consultados] == [str(id_atendimento)]
    assert (
        banco_sql.um(
            "select status from agendamento where id_agendamento = %s",
            criado.data["id_agendamento"],
        )
        == "ativo"
    )
