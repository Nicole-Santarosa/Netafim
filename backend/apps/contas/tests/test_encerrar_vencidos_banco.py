"""
Migração 025: a API (papel ``app_django``) não executa mais ``fn_encerrar_atendimentos_vencidos()``.

O encerramento automático foi dispensado pelo grupo (PR #13) e nenhum código chama a função.
"""

import pytest
from django.db import DatabaseError, connection

from apps.contas import contexto

from .conftest import MIGRACOES

MIGRACAO_025 = MIGRACOES / "025_revoga_encerrar_atendimentos_vencidos.sql"
CHAMADA = "select fn_encerrar_atendimentos_vencidos()"


def _chamar_como_api(ator):
    with contexto.como_ator(ator.pk), connection.cursor() as cursor:
        cursor.execute(CHAMADA)
        return cursor.fetchone()[0]


def _pode_executar(banco_sql) -> bool:
    return banco_sql.um(
        "select has_function_privilege('app_django',"
        " 'public.fn_encerrar_atendimentos_vencidos()', 'EXECUTE')"
    )


def test_api_nao_executa_o_encerramento_em_lote(banco_sql, netafim_admin):
    assert not _pode_executar(banco_sql)
    with pytest.raises(DatabaseError) as erro:
        _chamar_como_api(netafim_admin)
    assert erro.value.__cause__.sqlstate == "42501"


def test_migracao_025_pode_ser_aplicada_de_novo(banco_sql):
    banco_sql.executar(MIGRACAO_025.read_text(encoding="utf-8"))
    assert not _pode_executar(banco_sql)


def test_desfazer_da_025_devolve_o_privilegio(banco_sql, netafim_admin):
    texto = MIGRACAO_025.read_text(encoding="utf-8")
    bloco = texto.split("COMO DESFAZER", 1)[1].splitlines()[1:]
    comandos = "\n".join(linha.removeprefix("-- ") for linha in bloco if linha.startswith("--"))
    banco_sql.executar(comandos)
    assert _pode_executar(banco_sql)
    assert _chamar_como_api(netafim_admin) == 0
