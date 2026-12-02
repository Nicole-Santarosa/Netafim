from contextlib import contextmanager
from unittest.mock import MagicMock
from uuid import uuid4

import pytest
from django.db import DatabaseError, transaction

from apps.notificacoes.models import Notificacao, TipoNotificacao
from apps.notificacoes.servicos import notificacoes


@pytest.fixture(autouse=True)
def banco():
    """Evita abrir o banco: app_criar_notificacao ainda não foi aplicada."""
    yield None


@pytest.fixture
def dependencias_sql(monkeypatch):
    eventos_transacionais = []

    @contextmanager
    def atomic_simulado():
        eventos_transacionais.append("begin")
        try:
            yield
        except Exception:
            eventos_transacionais.append("rollback")
            raise
        else:
            eventos_transacionais.append("commit")

    cursor = MagicMock()
    cursor.__enter__.return_value = cursor
    cursor.__exit__.return_value = False
    cursor.fetchone.return_value = (123,)

    monkeypatch.setattr(notificacoes.transaction, "atomic", atomic_simulado)
    monkeypatch.setattr(notificacoes.connection, "cursor", lambda: cursor)
    return cursor, eventos_transacionais


def test_listar_notificacoes_ordena_por_data_e_id(monkeypatch):
    queryset = MagicMock()
    queryset_ordenado = MagicMock()
    queryset.order_by.return_value = queryset_ordenado
    manager = MagicMock()
    manager.filter.return_value = queryset
    monkeypatch.setattr(Notificacao, "objects", manager)

    resultado = notificacoes.listar_do_usuario(37)

    assert resultado is queryset_ordenado
    manager.filter.assert_called_once_with(id_usuario=37)
    queryset.order_by.assert_called_once_with("-data_criacao", "-id_notificacao")


@pytest.mark.parametrize(
    ("tipo", "id_atendimento"),
    [
        (TipoNotificacao.NOVO_ATENDIMENTO, uuid4()),
        (TipoNotificacao.ATRIBUIDO, uuid4()),
        (TipoNotificacao.AGENDADO, uuid4()),
        (TipoNotificacao.CADASTRO_APROVADO, None),
        (TipoNotificacao.AVALIACAO_PENDENTE, uuid4()),
    ],
)
def test_chama_funcao_postgresql_com_parametros_compativeis(
    dependencias_sql, tipo, id_atendimento
):
    cursor, _ = dependencias_sql

    resultado = notificacoes.criar_notificacao(37, tipo, id_atendimento)

    assert resultado is None
    cursor.execute.assert_called_once_with(
        "select public.app_criar_notificacao(%s, %s, %s)",
        [37, tipo.value, id_atendimento],
    )
    cursor.fetchone.assert_called_once_with()


@pytest.mark.parametrize(
    "tipo",
    ["tipo_invalido", TipoNotificacao.SINCRONIZADO],
)
def test_rejeita_tipo_fora_do_contrato_sql(dependencias_sql, tipo):
    cursor, _ = dependencias_sql

    with pytest.raises(ValueError, match="Tipo"):
        notificacoes.criar_notificacao(37, tipo)

    cursor.execute.assert_not_called()


def test_rejeita_uuid_invalido_antes_da_chamada(dependencias_sql):
    cursor, _ = dependencias_sql

    with pytest.raises(ValueError, match="atendimento"):
        notificacoes.criar_notificacao(
            37,
            TipoNotificacao.AGENDADO,
            "nao-e-uuid",
        )

    cursor.execute.assert_not_called()


def test_falha_sql_fica_no_savepoint_e_nao_interrompe_operacao_principal(
    dependencias_sql, monkeypatch
):
    cursor, eventos = dependencias_sql
    cursor.execute.side_effect = DatabaseError("falha simulada da função")
    log_falha = MagicMock()
    monkeypatch.setattr(notificacoes.logger, "exception", log_falha)
    operacao_principal_concluida = False

    with transaction.atomic():
        operacao_principal_concluida = True
        notificacoes.criar_notificacao(
            37,
            TipoNotificacao.AGENDADO,
            uuid4(),
        )

    assert operacao_principal_concluida is True
    assert eventos == ["begin", "begin", "rollback", "commit"]
    log_falha.assert_called_once()


def test_erro_python_inesperado_nao_e_silenciado(dependencias_sql):
    cursor, _ = dependencias_sql
    cursor.execute.side_effect = RuntimeError("erro inesperado")

    with pytest.raises(RuntimeError, match="inesperado"):
        notificacoes.criar_notificacao(
            37,
            TipoNotificacao.AGENDADO,
            uuid4(),
        )


