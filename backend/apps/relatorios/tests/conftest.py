import uuid

import pytest

from apps.contas.constantes import NivelPerfil, TipoOrganizacao
from apps.contas.tests.conftest import (
    _modelo,  # noqa: F401
    api,  # noqa: F401
    banco,  # noqa: F401
    banco_sql,  # noqa: F401
    cliente,  # noqa: F401
    cliente_usuario,  # noqa: F401
    como,  # noqa: F401
    criar_usuario,  # noqa: F401
    distrib_usuario,  # noqa: F401
    distribuidor,  # noqa: F401
    dominios,  # noqa: F401
    netafim_admin,  # noqa: F401
    netafim_usuario,  # noqa: F401
    outro_distribuidor,  # noqa: F401
    perfil_id,  # noqa: F401
)
from apps.core.tests.cadeia_completa import aplicar_demais_migracoes


@pytest.fixture(autouse=True)
def _cadeia_completa(request):
    """Banco com todas as migrações, inclusive a 026 (documento finalizado e assinatura)."""
    aplicar_demais_migracoes(request.getfixturevalue("banco_sql"))


@pytest.fixture(autouse=True)
def _armazenamento_temporario(settings, tmp_path):
    """Cada teste grava os arquivos numa pasta própria, apagada no fim."""
    settings.ARMAZENAMENTO_ARQUIVOS_DIR = tmp_path / "armazenamento"
    return settings.ARMAZENAMENTO_ARQUIVOS_DIR


@pytest.fixture
def tecnico(request):
    return request.getfixturevalue("netafim_usuario")


@pytest.fixture
def outro_tecnico(request):
    return request.getfixturevalue("criar_usuario")(TipoOrganizacao.NETAFIM, NivelPerfil.USUARIO)


@pytest.fixture
def atendimento(request, tecnico):
    """Atendimento de Dúvidas (online) aberto pela Netafim, com o técnico já vinculado."""
    sql = request.getfixturevalue("banco_sql")
    id_atendimento = uuid.uuid4()
    sql.executar(
        "insert into atendimento (id_atendimento, origem, motivo, id_solicitante, area_setor,"
        " contato_solicitante, tipo_atendimento)"
        " values (%s, 'netafim', 'duvidas', %s, 'pos_venda', '11999999999', 'online')",
        id_atendimento,
        tecnico.pk,
    )
    sql.executar("begin")
    sql.executar("set local app.acao_sistema = 'on'")
    sql.executar(
        "update atendimento set id_tecnico_responsavel = %s where id_atendimento = %s",
        tecnico.pk,
        id_atendimento,
    )
    sql.executar("commit")
    return id_atendimento
