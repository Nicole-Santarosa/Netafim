"""Completa, no banco de um teste do módulo de acesso, as migrações que o modelo dele não aplica.

O ``_modelo`` de ``apps/contas/tests/conftest.py`` monta só a base e as migrações do acesso. Os
apps de agendamentos, notificações e satisfação reaproveitam essas fixtures, mas dependem também
da 008, 012, 013, 014, 015, 016, 019, 020, 021 e 022 (por exemplo, a regra de quem responde a
pesquisa é da 022). Aqui elas entram em ordem numérica, como no ``conftest.py`` da raiz.
"""

import re
from pathlib import Path

PASTA_MIGRACOES = Path(__file__).resolve().parents[4] / "infra" / "db" / "migracoes"
PADRAO_MIGRACAO = re.compile(r"^\d{3}_.+\.sql$")

# Já aplicadas pelo _modelo do acesso (a 001 entra por fixture própria quando o teste pede).
JA_NO_MODELO_DO_ACESSO = {"001", "004", "005", "007", "010", "011", "023", "024"}


def demais_migracoes() -> list[Path]:
    return sorted(
        p
        for p in PASTA_MIGRACOES.iterdir()
        if PADRAO_MIGRACAO.match(p.name) and p.name[:3] not in JA_NO_MODELO_DO_ACESSO
    )


def aplicar_demais_migracoes(banco_sql) -> None:
    # Trava de segurança: só o banco descartável de cada teste (netafim_t_...) recebe as migrações.
    nome = banco_sql.um("select current_database()")
    if not nome.startswith("netafim_t_"):
        raise RuntimeError(f"as migrações só entram no banco de teste, e não em {nome!r}")
    for arquivo in demais_migracoes():
        # Algumas migrações trocam o search_path da sessão (o SQL Editor começa cada script do
        # zero); aqui a conexão é a mesma, então ele volta ao padrão antes de cada arquivo.
        banco_sql.executar("reset search_path")
        banco_sql.executar(arquivo.read_text(encoding="utf-8"))
