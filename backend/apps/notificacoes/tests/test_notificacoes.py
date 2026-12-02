import pytest
from django.db import DatabaseError, transaction
from django.utils import timezone

from apps.contas import contexto
from apps.contas.constantes import NivelPerfil
from apps.notificacoes.models import Notificacao, TipoNotificacao

URL_NOTIFICACOES = "/api/v1/notificacoes"


def inserir_notificacao(banco_sql, id_usuario, *, mensagem="AtualizaÃ§Ã£o do atendimento"):
    return banco_sql.um(
        """
        insert into notificacao (id_usuario, tipo, mensagem)
        values (%s, 'novo_atendimento', %s)
        returning id_notificacao
        """,
        id_usuario,
        mensagem,
    )


def test_listagem_retorna_somente_notificacoes_do_usuario(
    banco_sql, como, criar_usuario, netafim_usuario
):
    propria = inserir_notificacao(banco_sql, netafim_usuario.pk)
    outro_usuario = criar_usuario()
    alheia = inserir_notificacao(banco_sql, outro_usuario.pk)

    resposta = como(netafim_usuario).get(URL_NOTIFICACOES)

    assert resposta.status_code == 200
    ids_retornados = {item["id_notificacao"] for item in resposta.data["results"]}
    assert ids_retornados == {propria}
    assert alheia not in ids_retornados


def test_usuario_marca_a_propria_notificacao_como_lida(banco_sql, como, netafim_usuario):
    id_notificacao = inserir_notificacao(banco_sql, netafim_usuario.pk)

    resposta = como(netafim_usuario).patch(
        f"{URL_NOTIFICACOES}/{id_notificacao}/lida",
        {},
        format="json",
    )

    assert resposta.status_code == 200
    assert resposta.data["lida"] is True
    assert (
        banco_sql.um(
            "select lida from notificacao where id_notificacao = %s",
            id_notificacao,
        )
        is True
    )


def test_usuario_nao_marca_notificacao_de_outra_pessoa(
    banco_sql, como, criar_usuario, netafim_usuario
):
    outro_usuario = criar_usuario()
    id_notificacao = inserir_notificacao(banco_sql, outro_usuario.pk)

    resposta = como(netafim_usuario).patch(
        f"{URL_NOTIFICACOES}/{id_notificacao}/lida",
        {},
        format="json",
    )

    assert resposta.status_code == 404
    assert (
        banco_sql.um(
            "select lida from notificacao where id_notificacao = %s",
            id_notificacao,
        )
        is False
    )


def test_listagem_exige_autenticacao(api):
    resposta = api.get(URL_NOTIFICACOES)

    assert resposta.status_code == 401


def test_app_django_nao_pode_inserir_diretamente_notificacao(criar_usuario, netafim_usuario):
    admin = criar_usuario(nivel=NivelPerfil.ADMIN)

    with (
        contexto.como_ator(admin.pk),
        pytest.raises(DatabaseError) as erro,
        transaction.atomic(),
    ):
        Notificacao.objects.create(
            id_usuario=netafim_usuario.pk,
            tipo=TipoNotificacao.NOVO_ATENDIMENTO,
            mensagem="Novo atendimento disponÃ­vel",
            lida=False,
            data_criacao=timezone.now(),
        )

    assert erro.value.__cause__.sqlstate == "42501"
