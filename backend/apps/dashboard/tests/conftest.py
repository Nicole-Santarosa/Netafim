import pytest

from apps.contas.tests.conftest import (
    _modelo,  # noqa: F401
    api,  # noqa: F401
    banco,  # noqa: F401
    banco_sql,  # noqa: F401
    cliente,  # noqa: F401
    cliente_admin,  # noqa: F401
    cliente_usuario,  # noqa: F401
    como,  # noqa: F401
    criar_usuario,  # noqa: F401
    distrib_admin,  # noqa: F401
    distribuidor,  # noqa: F401
    dominios,  # noqa: F401
    netafim_admin,  # noqa: F401
    outro_cliente,  # noqa: F401
    outro_distribuidor,  # noqa: F401
    perfil_id,  # noqa: F401
)
from apps.core.tests.cadeia_completa import aplicar_demais_migracoes


@pytest.fixture(autouse=True)
def _cadeia_completa(request):
    """Completa as migrations somente no banco descartável usado pelos testes."""
    if "banco_sql" in request.fixturenames:
        aplicar_demais_migracoes(request.getfixturevalue("banco_sql"))
