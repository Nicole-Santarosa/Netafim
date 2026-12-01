from contextlib import contextmanager, nullcontext
from datetime import UTC, datetime
from types import SimpleNamespace
from unittest.mock import Mock
from uuid import uuid4

import pytest
from django.db import DatabaseError

from apps.agendamentos.servicos import agendamentos
from apps.notificacoes.models import TipoNotificacao


@pytest.fixture(autouse=True)
def banco():
    """Estes testes exercitam a orquestração sem abrir conexão com PostgreSQL."""
    yield None


def atomic_com_eventos(eventos):
    @contextmanager
    def atomic():
        eventos.append("begin")
        try:
            yield
        except Exception:
            eventos.append("rollback")
            raise
        else:
            eventos.append("commit")

    return atomic


def test_criar_muda_status_antes_de_notificar_solicitante(monkeypatch):
    id_atendimento = uuid4()
    id_solicitante = 42
    ordem = []
    agendamento = SimpleNamespace(id_atendimento=id_atendimento)
    notificacao = Mock(side_effect=lambda *args: ordem.append(("notificacao", args)))

    monkeypatch.setattr(agendamentos.transaction, "atomic", nullcontext)
    monkeypatch.setattr(agendamentos, "_pode_operar_atendimento", lambda _: True)
    monkeypatch.setattr(
        agendamentos,
        "_bloquear_atendimento",
        lambda _: (id_solicitante, "destinado"),
    )
    monkeypatch.setattr(
        agendamentos,
        "_criar_ativo",
        lambda *_: ordem.append(("insert",)) or agendamento,
    )
    monkeypatch.setattr(
        agendamentos,
        "_marcar_como_agendado",
        lambda _: ordem.append(("status",)),
    )
    monkeypatch.setattr(agendamentos.notificacoes, "criar_notificacao", notificacao)

    resultado = agendamentos.criar(
        id_atendimento,
        datetime(2030, 6, 15, 13, 30, tzinfo=UTC),
        7,
    )

    assert resultado is agendamento
    assert [acao[0] for acao in ordem] == ["insert", "status", "notificacao"]
    notificacao.assert_called_once_with(
        id_solicitante,
        TipoNotificacao.AGENDADO,
        id_atendimento,
    )


def test_reagendar_notifica_solicitante_sem_alterar_status(monkeypatch):
    id_atendimento = uuid4()
    id_solicitante = 42
    atual = SimpleNamespace(id_atendimento=id_atendimento)
    novo = SimpleNamespace(id_atendimento=id_atendimento)
    queryset_inicial = Mock()
    queryset_inicial.values_list.return_value.first.return_value = id_atendimento
    queryset_bloqueado = Mock()
    queryset_bloqueado.first.return_value = atual
    manager = Mock()
    manager.filter.side_effect = [queryset_inicial, queryset_bloqueado]
    ordem = []
    notificacao = Mock(side_effect=lambda *args: ordem.append(("notificacao", args)))

    monkeypatch.setattr(agendamentos.transaction, "atomic", nullcontext)
    monkeypatch.setattr(agendamentos.Agendamento, "objects", manager)
    monkeypatch.setattr(agendamentos, "_pode_operar_atendimento", lambda _: True)
    monkeypatch.setattr(
        agendamentos,
        "_bloquear_atendimento",
        lambda _: (id_solicitante, "agendado"),
    )
    monkeypatch.setattr(
        agendamentos,
        "_criar_ativo",
        lambda *_: ordem.append(("insert",)) or novo,
    )
    status = Mock()
    monkeypatch.setattr(agendamentos, "_marcar_como_agendado", status)
    monkeypatch.setattr(agendamentos.notificacoes, "criar_notificacao", notificacao)

    resultado = agendamentos.reagendar(10, datetime(2030, 6, 16, tzinfo=UTC), 7)

    assert resultado is novo
    assert [acao[0] for acao in ordem] == ["insert", "notificacao"]
    status.assert_not_called()
    notificacao.assert_called_once_with(
        id_solicitante,
        TipoNotificacao.AGENDADO,
        id_atendimento,
    )


def test_falha_sql_da_notificacao_nao_desfaz_agendamento(monkeypatch):
    id_atendimento = uuid4()
    agendamento = SimpleNamespace(id_atendimento=id_atendimento)
    transacoes = []

    @contextmanager
    def atomic():
        transacoes.append("begin")
        try:
            yield
        except Exception:
            transacoes.append("rollback")
            raise
        else:
            transacoes.append("commit")

    class Cursor:
        def __enter__(self):
            return self

        def __exit__(self, *_):
            return False

        def execute(self, *_):
            raise DatabaseError("função SQL ainda não aplicada")

    monkeypatch.setattr(agendamentos.transaction, "atomic", atomic)
    monkeypatch.setattr(agendamentos, "_pode_operar_atendimento", lambda _: True)
    monkeypatch.setattr(
        agendamentos,
        "_bloquear_atendimento",
        lambda _: (42, "destinado"),
    )
    monkeypatch.setattr(agendamentos, "_criar_ativo", lambda *_: agendamento)
    monkeypatch.setattr(agendamentos, "_marcar_como_agendado", lambda _: None)
    monkeypatch.setattr(
        agendamentos.notificacoes.connection,
        "cursor",
        lambda: Cursor(),
    )

    resultado = agendamentos.criar(
        id_atendimento,
        datetime(2030, 6, 15, 13, 30, tzinfo=UTC),
        7,
    )

    assert resultado is agendamento
    assert transacoes == ["begin", "begin", "rollback", "commit"]


def test_excecao_inesperada_na_notificacao_nao_desfaz_criacao(monkeypatch, caplog):
    id_atendimento = uuid4()
    agendamento = SimpleNamespace(id_atendimento=id_atendimento)
    transacoes = []
    notificacao = Mock(side_effect=RuntimeError("falha inesperada"))

    monkeypatch.setattr(agendamentos.transaction, "atomic", atomic_com_eventos(transacoes))
    monkeypatch.setattr(agendamentos, "_pode_operar_atendimento", lambda _: True)
    monkeypatch.setattr(agendamentos, "_bloquear_atendimento", lambda _: (42, "destinado"))
    monkeypatch.setattr(agendamentos, "_criar_ativo", lambda *_: agendamento)
    monkeypatch.setattr(agendamentos, "_marcar_como_agendado", lambda _: None)
    monkeypatch.setattr(agendamentos.notificacoes, "criar_notificacao", notificacao)

    resultado = agendamentos.criar(
        id_atendimento,
        datetime(2030, 6, 15, 13, 30, tzinfo=UTC),
        7,
    )

    assert resultado is agendamento
    assert transacoes == ["begin", "commit"]
    assert "falha inesperada" in caplog.text
    assert str(id_atendimento) in caplog.text


def test_excecao_inesperada_na_notificacao_nao_desfaz_reagendamento(
    monkeypatch, caplog
):
    id_atendimento = uuid4()
    atual = SimpleNamespace(id_atendimento=id_atendimento)
    novo = SimpleNamespace(id_atendimento=id_atendimento)
    transacoes = []
    queryset_inicial = Mock()
    queryset_inicial.values_list.return_value.first.return_value = id_atendimento
    queryset_bloqueado = Mock()
    queryset_bloqueado.first.return_value = atual
    manager = Mock()
    manager.filter.side_effect = [queryset_inicial, queryset_bloqueado]
    notificacao = Mock(side_effect=RuntimeError("falha inesperada"))

    monkeypatch.setattr(agendamentos.transaction, "atomic", atomic_com_eventos(transacoes))
    monkeypatch.setattr(agendamentos.Agendamento, "objects", manager)
    monkeypatch.setattr(agendamentos, "_pode_operar_atendimento", lambda _: True)
    monkeypatch.setattr(agendamentos, "_bloquear_atendimento", lambda _: (42, "agendado"))
    monkeypatch.setattr(agendamentos, "_criar_ativo", lambda *_: novo)
    monkeypatch.setattr(agendamentos.notificacoes, "criar_notificacao", notificacao)

    resultado = agendamentos.reagendar(10, datetime(2030, 6, 16, tzinfo=UTC), 7)

    assert resultado is novo
    assert transacoes == ["begin", "commit"]
    assert "falha inesperada" in caplog.text
    assert str(id_atendimento) in caplog.text
