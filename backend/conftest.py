"""Infraestrutura dos testes do módulo de atendimentos e do core.

O banco de teste é montado a partir dos scripts versionados em infra/db, na ordem oficial:
primeiro o retrato de infra/db/base/001_schema_inicial.sql e depois cada arquivo de
infra/db/migracoes, em ordem numérica. Nada depende de uma instância montada à mão: quem tiver um
PostgreSQL local com um superusuário (o DATABASE_URL) roda a suíte do zero.
"""

import os
import re
import uuid
from pathlib import Path

import psycopg
import pytest
from django.db import connection, connections
from psycopg import sql
from psycopg.conninfo import conninfo_to_dict, make_conninfo

# Pasta infra/db do repositório (este arquivo fica em backend/).
PASTA_DB = Path(__file__).resolve().parents[1] / "infra" / "db"
RETRATO = PASTA_DB / "base" / "001_schema_inicial.sql"
PASTA_MIGRACOES = PASTA_DB / "migracoes"

# Senhas dos papéis nos testes. Os mesmos valores que os testes do módulo de acesso usam, porque
# os papéis pertencem ao servidor PostgreSQL inteiro, e não a um banco só.
SENHA_APP_DJANGO = os.environ.get("TEST_APP_DJANGO_PASSWORD", "app_django_teste")
SENHA_APP_AUTH = os.environ.get("TEST_APP_AUTH_PASSWORD", "app_auth_teste")

# Só os scripts numerados entram na sequência (001_..., 004_..., etc.). Arquivos de desfazer ou de
# apoio, que não começam com número, ficam de fora.
PADRAO_MIGRACAO = re.compile(r"^\d{3}_.+\.sql$")


def _conninfo(nome_banco: str) -> str:
    """Monta a conexão do superusuário (DATABASE_URL) apontando para o banco informado."""
    dados = conninfo_to_dict(os.environ["DATABASE_URL"])
    dados["dbname"] = nome_banco
    return make_conninfo(**dados)


def _migracoes_em_ordem() -> list[Path]:
    """Lista as migrações numeradas de infra/db/migracoes, da menor para a maior numeração.

    A ordem do nome do arquivo é a ordem oficial de aplicação. Na prática isso coloca a 008 antes
    da 013 (a 013 refaz o bloco da 008 e nunca pode ser desfeita por ela) e a 012 depois da 011 e
    antes da 013. A 012 antiga, com pg_cron, não existe mais na pasta.
    """
    return sorted(
        arquivo
        for arquivo in PASTA_MIGRACOES.iterdir()
        if arquivo.is_file() and PADRAO_MIGRACAO.match(arquivo.name)
    )


@pytest.fixture(scope="session")
def banco_de_teste():
    """Cria um banco novo, aplica o retrato e as migrações e o apaga no fim da execução.

    O superusuário do DATABASE_URL só monta e derruba o banco. Os testes em si conectam como
    app_django, o mesmo papel da API, com RLS, gatilhos e funções reais.
    """
    host = conninfo_to_dict(os.environ["DATABASE_URL"]).get("host") or "localhost"
    if host not in ("127.0.0.1", "localhost"):
        raise pytest.UsageError(
            "O superusuário dos testes só pode apontar para um PostgreSQL local "
            f"(127.0.0.1 ou localhost), mas o host do DATABASE_URL é {host!r}."
        )

    nome = f"netafim_atend_{os.getpid()}_{uuid.uuid4().hex[:6]}"
    with psycopg.connect(_conninfo("postgres"), autocommit=True) as adm:
        adm.execute(sql.SQL("CREATE DATABASE {}").format(sql.Identifier(nome)))

    with psycopg.connect(_conninfo(nome), autocommit=True) as conn:
        # Retrato do banco (esquema, funções, gatilhos, RLS e dados iniciais).
        conn.execute(RETRATO.read_text(encoding="utf-8"))
        # Migrações, uma a uma, na ordem oficial.
        for migracao in _migracoes_em_ordem():
            conn.execute(migracao.read_text(encoding="utf-8"))
        # As senhas dos papéis não ficam nos scripts. Elas são definidas aqui, só para o teste.
        conn.execute(
            sql.SQL("ALTER ROLE app_django WITH PASSWORD {}").format(sql.Literal(SENHA_APP_DJANGO))
        )
        conn.execute(
            sql.SQL("ALTER ROLE app_auth WITH PASSWORD {}").format(sql.Literal(SENHA_APP_AUTH))
        )

    yield nome

    # Derruba o banco ao final, mesmo que algum teste tenha deixado conexão aberta.
    connections.close_all()
    with psycopg.connect(_conninfo("postgres"), autocommit=True) as adm:
        adm.execute(sql.SQL("DROP DATABASE IF EXISTS {} WITH (FORCE)").format(sql.Identifier(nome)))


@pytest.fixture(scope="session")
def django_db_setup(banco_de_teste, django_db_blocker):
    """Aponta a conexão padrão do Django para o banco montado acima, como app_django.

    O padrão do pytest-django seria criar um banco de teste e rodar migrations nele, o que não
    serve aqui: os models são managed = False e quem cria as tabelas são os scripts SQL.
    """
    base = conninfo_to_dict(os.environ["DATABASE_URL"])
    conexao = connections["default"]
    with django_db_blocker.unblock():
        conexao.close()
        originais = {
            k: conexao.settings_dict.get(k) for k in ("NAME", "USER", "PASSWORD", "HOST", "PORT")
        }
        conexao.settings_dict.update(
            NAME=banco_de_teste,
            USER="app_django",
            PASSWORD=SENHA_APP_DJANGO,
            HOST=base.get("host", "localhost"),
            PORT=base.get("port", "5432"),
        )
        yield
        connections.close_all()
        conexao.settings_dict.update(originais)


@pytest.fixture(scope="session")
def conexao_admin(banco_de_teste):
    """Conexão do superusuário no banco de teste, só para montar dados de apoio.

    Ela passa por cima do RLS, então só existe aqui, em banco local e descartável.
    """
    with psycopg.connect(_conninfo(banco_de_teste)) as conexao:
        yield conexao


@pytest.fixture(scope="session")
def mundo(conexao_admin):
    """Cria e confirma (commit) os dados mínimos que os testes precisam: um
    distribuidor, um cliente atendido por ele e um usuário ativo de cliente com
    o perfil Cliente Usuário. Devolve os ids em um dicionário.

    O sufixo aleatório evita colisão de e-mail e nome, então o mesmo banco pode
    ser reaproveitado entre execuções sem limpar nada.
    """
    sufixo = uuid.uuid4().hex[:8]
    with conexao_admin.cursor() as cur:
        cur.execute(
            "insert into distribuidor (nome, regiao) values (%s, %s) returning id_distribuidor",
            (f"Distribuidor Teste {sufixo}", "Regiao Teste"),
        )
        id_distribuidor = cur.fetchone()[0]

        cur.execute(
            "insert into cliente (nome, id_distribuidor) values (%s, %s) returning id_cliente",
            (f"Cliente Teste {sufixo}", id_distribuidor),
        )
        id_cliente = cur.fetchone()[0]

        # Senha começando com "!" é a senha inutilizada que o CHECK aceita: o
        # usuário existe, mas ninguém consegue fazer login com ele.
        cur.execute(
            """
            insert into usuario (nome, email, password, situacao, tipo_organizacao,
                                 id_perfil, id_cliente)
            select %s, %s, '!sem-login', 'ativo', 'cliente', p.id_perfil, %s
              from perfil p where p.nome_perfil = 'Cliente Usuário'
            returning id_usuario
            """,
            (f"Usuario Cliente {sufixo}", f"cliente-{sufixo}@exemplo.com", id_cliente),
        )
        id_usuario = cur.fetchone()[0]
    conexao_admin.commit()
    return {
        "id_distribuidor": id_distribuidor,
        "id_cliente": id_cliente,
        "id_usuario_cliente": id_usuario,
    }


@pytest.fixture
def entrar_como():
    """Devolve uma função que informa ao banco quem está agindo, como a API faz
    em cada requisição. O true do set_config vale só até o fim da transação (no
    teste, a transação que o pytest abre e desfaz), e o RLS usa esse valor.
    """

    def entrar(id_usuario):
        with connection.cursor() as cursor:
            cursor.execute("select set_config('app.current_user_id', %s, true)", [str(id_usuario)])

    return entrar


@pytest.fixture
def cultura_excluida(conexao_admin):
    """Cria uma cultura já excluída logicamente e devolve o id dela. Só o
    Netafim Admin cadastra cultura, por isso ela é gravada (e confirmada) pela
    conexão de administrador, com sufixo aleatório no nome.

    Depois do teste, passe ou falhe, a linha é apagada de verdade, para o banco
    de teste não acumular uma cultura nova a cada rodada. O rollback antes do
    delete limpa a conexão caso o teste tenha deixado uma transação quebrada
    nela. Ninguém se liga a essa cultura (a validação da abertura recusa), então
    o delete não esbarra em chave estrangeira.
    """
    sufixo = uuid.uuid4().hex[:8]
    with conexao_admin.cursor() as cur:
        cur.execute(
            "insert into cultura (nome, deletado_em, sync_seq) values (%s, now(), 0) "
            "returning id_cultura",
            (f"Excluida {sufixo}",),
        )
        id_cultura = cur.fetchone()[0]
    conexao_admin.commit()
    try:
        yield id_cultura
    finally:
        conexao_admin.rollback()
        with conexao_admin.cursor() as cur:
            cur.execute("delete from cultura where id_cultura = %s", (id_cultura,))
        conexao_admin.commit()
