from unittest.mock import Mock

import pytest

from apps.contas.tests.conftest import (
    _modelo,  # noqa: F401
    api,  # noqa: F401
    banco,  # noqa: F401
    banco_sql,  # noqa: F401
    como,  # noqa: F401
    criar_usuario,  # noqa: F401
    distribuidor,  # noqa: F401
    dominios,  # noqa: F401
    netafim_usuario,  # noqa: F401
    outro_distribuidor,  # noqa: F401
    perfil_id,  # noqa: F401
)


@pytest.fixture
def notificacao_mock(monkeypatch):
    from apps.agendamentos.servicos import agendamentos

    mock = Mock()
    monkeypatch.setattr(agendamentos.notificacoes, "criar_notificacao", mock)
    return mock
