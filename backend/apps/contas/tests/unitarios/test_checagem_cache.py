"""``check --deploy`` recusa cache que não é compartilhado entre os workers (contas.E001)."""

import pytest
from django.core import checks
from django.core.management import call_command
from django.core.management.base import SystemCheckError

from apps.contas.apps import verificar_cache_compartilhado

MEMORIA = "django.core.cache.backends.locmem.LocMemCache"
NENHUM = "django.core.cache.backends.dummy.DummyCache"
ARQUIVO = "django.core.cache.backends.filebased.FileBasedCache"


def _caches(tmp_path, padrao, seguranca):
    return {
        "default": {"BACKEND": padrao, "LOCATION": str(tmp_path / "padrao")},
        "seguranca": {"BACKEND": seguranca, "LOCATION": str(tmp_path / "seguranca")},
    }


@pytest.mark.parametrize(
    ("padrao", "seguranca", "citados"),
    [
        (MEMORIA, MEMORIA, "default, seguranca"),
        (ARQUIVO, MEMORIA, "seguranca"),
        (MEMORIA, ARQUIVO, "default"),
        (ARQUIVO, NENHUM, "seguranca"),
    ],
)
def test_cache_do_processo_e_erro(settings, tmp_path, padrao, seguranca, citados):
    settings.CACHES = _caches(tmp_path, padrao, seguranca)

    [erro] = verificar_cache_compartilhado(None)

    assert erro.id == "contas.E001"
    assert erro.level == checks.ERROR
    assert f"({citados})" in erro.msg


def test_cache_compartilhado_passa(settings, tmp_path):
    settings.CACHES = _caches(tmp_path, ARQUIVO, ARQUIVO)

    assert verificar_cache_compartilhado(None) == []


def test_so_vale_na_checagem_de_implantacao(settings, tmp_path):
    settings.CACHES = _caches(tmp_path, MEMORIA, MEMORIA)

    comuns = {e.id for e in checks.run_checks()}
    implantacao = {e.id for e in checks.run_checks(include_deployment_checks=True)}

    assert "contas.E001" not in comuns
    assert "contas.E001" in implantacao


def test_check_deploy_falha_com_cache_em_memoria(settings, tmp_path):
    settings.CACHES = _caches(tmp_path, MEMORIA, MEMORIA)

    with pytest.raises(SystemCheckError, match="contas.E001"):
        call_command("check", deploy=True, fail_level="ERROR")
