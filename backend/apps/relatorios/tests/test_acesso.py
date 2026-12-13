"""Acesso indevido às rotas do relatório e escrita em relatório finalizado.

``como`` usa um AccessToken assinado de verdade; ``logar`` passa pelo login da API (app contas).
"""

import uuid

import pytest

from apps.contas.tests.test_autenticacao import logar
from apps.relatorios.tests.test_relatorio_api import (
    FOTO,
    PNG,
    assinar,
    criar_relatorio,
    enviar_arquivo,
    metadados_foto,
    url_relatorio,
)


def chamar_todas_as_rotas(api, id_atendimento, id_evidencia):
    base = f"/api/v1/atendimentos/{id_atendimento}"
    return {
        "ler": api.get(url_relatorio(id_atendimento)),
        "salvar": api.put(
            url_relatorio(id_atendimento), {"id_relatorio": str(uuid.uuid4())}, format="json"
        ),
        "finalizar": api.post(f"{url_relatorio(id_atendimento)}/finalizar"),
        "evidencia": api.post(f"{base}/evidencias", metadados_foto(), format="json"),
        "arquivo": enviar_arquivo(api, id_evidencia, FOTO),
        "assinatura": assinar(api, id_atendimento, "cliente", imagem=PNG, forma="desenho")[0],
    }


def retrato(banco_sql):
    """O que existe do documento no banco, para conferir que nada mudou."""
    return banco_sql.todos(
        "select 'r', id_relatorio::text, sync_seq from relatorio_atendimento"
        " union all select 'p', id_usuario::text, sync_seq from relatorio_especialista"
        " union all select 'e', id_evidencia::text, sync_seq from evidencia"
        " union all select 'a', id_assinatura::text, sync_seq from assinatura"
        " order by 1, 2"
    )


def registrar_foto(api, id_atendimento):
    meta = metadados_foto()
    url = f"/api/v1/atendimentos/{id_atendimento}/evidencias"
    assert api.post(url, meta, format="json").status_code == 201
    return meta["id_evidencia"]


@pytest.mark.parametrize("cabecalho", [None, "Bearer token-invalido"])
def test_sem_token_valido_todas_as_rotas_respondem_401(api, atendimento, cabecalho):
    if cabecalho:
        api.credentials(HTTP_AUTHORIZATION=cabecalho)

    respostas = chamar_todas_as_rotas(api, atendimento, uuid.uuid4())

    assert {rota: r.status_code for rota, r in respostas.items()} == dict.fromkeys(respostas, 401)


def test_token_do_login_acessa_so_o_que_o_usuario_ve(
    api, tecnico, outro_tecnico, atendimento, banco_sql
):
    entrada = logar(api, tecnico)
    assert entrada.status_code == 200, entrada.data
    api.credentials(HTTP_AUTHORIZATION=f"Bearer {entrada.data['access']}")
    assert criar_relatorio(api, atendimento, tecnico).status_code == 201
    assert api.get(url_relatorio(atendimento)).status_code == 200

    api.credentials()
    entrada = logar(api, outro_tecnico)
    assert entrada.status_code == 200, entrada.data
    api.credentials(HTTP_AUTHORIZATION=f"Bearer {entrada.data['access']}")
    assert api.get(url_relatorio(atendimento)).status_code == 404


@pytest.mark.parametrize("intruso", ["outro_tecnico", "distrib_usuario", "cliente_usuario"])
def test_usuario_sem_vinculo_recebe_404_e_nao_grava_nada(
    request, como, tecnico, atendimento, banco_sql, _armazenamento_temporario, intruso
):
    dono = como(tecnico)
    assert criar_relatorio(dono, atendimento, tecnico).status_code == 201
    id_evidencia = registrar_foto(dono, atendimento)
    antes = retrato(banco_sql)

    api = como(request.getfixturevalue(intruso))
    respostas = chamar_todas_as_rotas(api, atendimento, id_evidencia)

    assert {rota: r.status_code for rota, r in respostas.items()} == dict.fromkeys(respostas, 404)
    assert retrato(banco_sql) == antes
    assert not _armazenamento_temporario.exists()


def test_relatorio_finalizado_so_muda_pelo_netafim_admin(
    como, tecnico, outro_tecnico, netafim_admin, atendimento, banco_sql, _armazenamento_temporario
):
    api = como(tecnico)
    criado = criar_relatorio(
        api, atendimento, tecnico, descricao_constatacoes="Entupido", conclusao_visita="Limpo"
    )
    enviada = registrar_foto(api, atendimento)
    assert enviar_arquivo(api, enviada, FOTO).status_code == 200
    pendente = registrar_foto(api, atendimento)
    assert assinar(api, atendimento, "especialista")[0].status_code == 201
    assert assinar(api, atendimento, "cliente")[0].status_code == 201
    assert api.post(f"{url_relatorio(atendimento)}/finalizar").status_code == 200
    antes = retrato(banco_sql)
    identificacao = {"id_relatorio": criado.data["id_relatorio"], "versao": criado.data["versao"]}

    recusadas = {
        "texto": api.put(
            url_relatorio(atendimento), {**identificacao, "plano_acao": "Outro"}, format="json"
        ),
        "especialistas": api.put(
            url_relatorio(atendimento),
            {
                **identificacao,
                "especialistas": [
                    {"id_usuario": tecnico.pk, "papel": "responsavel"},
                    {"id_usuario": outro_tecnico.pk, "papel": "apoio"},
                ],
            },
            format="json",
        ),
        "evidencia": api.post(
            f"/api/v1/atendimentos/{atendimento}/evidencias", metadados_foto(), format="json"
        ),
        "assinatura": assinar(api, atendimento, "cliente", imagem=PNG, forma="desenho")[0],
    }

    assert {k: r.status_code for k, r in recusadas.items()} == dict.fromkeys(recusadas, 422)
    assert retrato(banco_sql) == antes
    assert not (_armazenamento_temporario / "assinaturas").exists()

    # O acompanhamento do upload continua liberado para o que já estava registrado.
    assert enviar_arquivo(api, pendente, FOTO).status_code == 200

    do_admin = como(netafim_admin).put(
        url_relatorio(atendimento), {**identificacao, "plano_acao": "Outro"}, format="json"
    )
    assert do_admin.status_code == 200, do_admin.data
    assert do_admin.data["versao"] == criado.data["versao"] + 1
