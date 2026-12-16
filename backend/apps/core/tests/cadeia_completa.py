"""Migrações de infra/db/migracoes, na ordem oficial, para montar os bancos de teste.

O ``_modelo`` de ``apps/contas/tests/conftest.py`` aplica a base e TODAS as migrações. Os apps de
agendamentos, notificações, relatórios e satisfação reaproveitam esse modelo.
"""

import re
from pathlib import Path

PASTA_MIGRACOES = Path(__file__).resolve().parents[4] / "infra" / "db" / "migracoes"
PADRAO_MIGRACAO = re.compile(r"^\d{3}_.+\.sql$")


def migracoes_em_ordem() -> list[Path]:
    return sorted(p for p in PASTA_MIGRACOES.iterdir() if PADRAO_MIGRACAO.match(p.name))


def aplicar_demais_migracoes(banco_sql) -> None:
    """Não faz mais nada: o modelo já vem completo, e reaplicar a 008 desfaria a 013.

    Continua aqui porque os ``conftest.py`` dos outros apps ainda a chamam.
    """
