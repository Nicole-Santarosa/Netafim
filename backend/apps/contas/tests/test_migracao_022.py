"""Migração 022: quem pode responder a pesquisa de satisfação é conferido pelo banco.

Cada teste usa um banco novo (fixture do conftest) e aplica nele a 013, a 012 e a 022, na ordem
em que seriam aplicadas. A função é chamada como ``app_django``, o papel da API.
"""

import itertools
import threading
import time
import uuid

import psycopg
import pytest
from psycopg.conninfo import make_conninfo

from .conftest import MIGRACOES, RETRATO, SENHA_APP_DJANGO, _conninfo

M013 = MIGRACOES / "013_trava_situacao_projeto.sql"
M012 = MIGRACOES / "012_prazo_avaliacao_30_dias.sql"
M022 = MIGRACOES / "022_resposta_pesquisa_validada.sql"

ASSINATURA = "public.fn_registrar_resposta_pesquisa(integer,text,smallint,jsonb)"
MD5_DA_FUNCAO = "select md5(replace(prosrc, chr(13), '')) from pg_proc where oid = %s::regprocedure"

_protocolo = itertools.count(1)


@pytest.fixture
def base_012(banco_sql):
    banco_sql.executar(M013.read_text(encoding="utf-8"))
    banco_sql.executar(M012.read_text(encoding="utf-8"))
    return banco_sql


@pytest.fixture
def com_022(base_012):
    base_012.executar(M022.read_text(encoding="utf-8"))
    return base_012


@pytest.fixture
def solicitante(criar_usuario):
    return criar_usuario()


@pytest.fixture
def pergunta(com_022):
    return com_022.um(
        "insert into pergunta_satisfacao (texto) values ('Atendimento') returning id_pergunta"
    )


def _pesquisa(sql, solicitante, *, status="resolvido", dias=1, excluido=False) -> int:
    """Atendimento já no estado pedido (gatilhos desligados só na montagem) e a pesquisa dele."""
    id_atendimento = uuid.uuid4()
    numero = next(_protocolo)
    sql.executar("set session_replication_role = replica")
    sql.executar(
        "insert into atendimento (id_atendimento, numero_protocolo, origem, motivo, status, "
        "area_setor, destinado_a, id_solicitante, contato_solicitante, data_conclusao, "
        "deletado_em, sync_seq) values (%s, %s, 'netafim', 'duvidas', %s, 'pos_venda', "
        "'netafim', %s, '11999990000', now() - make_interval(days => %s), "
        "case when %s then now() end, %s)",
        id_atendimento,
        f"OS-{numero:04d}",
        status,
        solicitante.pk,
        dias,
        excluido,
        numero,
    )
    sql.executar("set session_replication_role = origin")
    return sql.um(
        "insert into pesquisa_satisfacao (id_atendimento) values (%s) returning id_pesquisa",
        id_atendimento,
    )


def _como_app(banco, id_usuario, comando, *args):
    conninfo = make_conninfo(_conninfo(banco), user="app_django", password=SENHA_APP_DJANGO)
    with psycopg.connect(conninfo) as conn:  # confirma ao sair sem erro; desfaz se falhar
        if id_usuario is not None:
            conn.execute("select set_config('app.current_user_id', %s, true)", (str(id_usuario),))
        conn.execute(comando, args or None)


def _responder(banco, id_usuario, id_pesquisa, notas="[]"):
    _como_app(
        banco,
        id_usuario,
        "select fn_registrar_resposta_pesquisa(%s::integer, null::text, 9::smallint, %s::jsonb)",
        id_pesquisa,
        notas,
    )


def _estado(sql, id_pesquisa):
    return sql.um(
        "select a.status, p.data_resposta is not null, p.id_usuario_respondente, "
        "(select count(*) from resposta_satisfacao r where r.id_pesquisa = p.id_pesquisa) "
        "from pesquisa_satisfacao p join atendimento a using (id_atendimento) "
        "where p.id_pesquisa = %s",
        id_pesquisa,
    )


def test_solicitante_responde_no_prazo_e_o_atendimento_encerra(
    banco, com_022, solicitante, pergunta
):
    pesquisa = _pesquisa(com_022, solicitante, dias=29)

    _responder(banco, solicitante.pk, pesquisa, f'[{{"id_pergunta": {pergunta}, "nota": 8}}]')

    assert _estado(com_022, pesquisa) == ("encerrado", True, solicitante.pk, 1)


def _recusada(banco, sql, id_usuario, id_pesquisa, erro, trecho):
    antes = _estado(sql, id_pesquisa)
    with pytest.raises(erro, match=trecho):
        _responder(banco, id_usuario, id_pesquisa)
    assert _estado(sql, id_pesquisa) == antes


def test_sem_usuario_logado_e_recusada(banco, com_022, solicitante):
    pesquisa = _pesquisa(com_022, solicitante)

    _recusada(
        banco, com_022, None, pesquisa, psycopg.errors.InsufficientPrivilege, "usuário logado"
    )


def test_quem_nao_abriu_o_atendimento_e_recusado_mesmo_sendo_admin(
    banco, com_022, solicitante, netafim_admin
):
    pesquisa = _pesquisa(com_022, solicitante)

    _recusada(
        banco,
        com_022,
        netafim_admin.pk,
        pesquisa,
        psycopg.errors.InsufficientPrivilege,
        "somente quem abriu",
    )


def test_perfil_sem_a_permissao_e_recusado(banco, com_022, solicitante):
    pesquisa = _pesquisa(com_022, solicitante)
    com_022.executar(
        "delete from perfil_permissao where id_perfil = "
        "(select id_perfil from usuario where id_usuario = %s) and id_permissao = "
        "(select id_permissao from permissao where codigo = 'responder_atendimento')",
        solicitante.pk,
    )

    _recusada(
        banco,
        com_022,
        solicitante.pk,
        pesquisa,
        psycopg.errors.InsufficientPrivilege,
        "perfil não pode",
    )


def test_conta_inativa_e_recusada(banco, com_022, solicitante):
    pesquisa = _pesquisa(com_022, solicitante)
    com_022.executar(
        "update usuario set situacao = 'inativo' where id_usuario = %s", solicitante.pk
    )

    _recusada(
        banco,
        com_022,
        solicitante.pk,
        pesquisa,
        psycopg.errors.InsufficientPrivilege,
        "perfil não pode",
    )


@pytest.mark.parametrize(
    ("opcoes", "trecho"),
    [
        ({"dias": 31}, "prazo de 30 dias"),
        ({"dias": 30}, "prazo de 30 dias"),
        ({"status": "em_atendimento"}, "atendimento resolvido"),
        ({"excluido": True}, "foi excluído"),
    ],
)
def test_atendimento_que_nao_pode_ser_avaliado(banco, com_022, solicitante, opcoes, trecho):
    pesquisa = _pesquisa(com_022, solicitante, **opcoes)

    _recusada(banco, com_022, solicitante.pk, pesquisa, psycopg.errors.CheckViolation, trecho)


def test_nao_responde_duas_vezes(banco, com_022, solicitante):
    pesquisa = _pesquisa(com_022, solicitante)
    _responder(banco, solicitante.pk, pesquisa)

    _recusada(
        banco,
        com_022,
        solicitante.pk,
        pesquisa,
        psycopg.errors.CheckViolation,
        "já foi respondida",
    )


@pytest.mark.parametrize(
    "comando",
    [
        "insert into pesquisa_satisfacao (id_atendimento) values (gen_random_uuid())",
        "update pesquisa_satisfacao set nota_geral = 10, data_resposta = now()",
        "delete from pesquisa_satisfacao",
    ],
)
def test_api_nao_escreve_direto_na_pesquisa(banco, com_022, solicitante, comando):
    with pytest.raises(psycopg.errors.InsufficientPrivilege):
        _como_app(banco, solicitante.pk, comando)


def test_api_fica_so_com_a_leitura_da_pesquisa(com_022):
    # a recusa acima também poderia vir do RLS; aqui se confere o privilégio em si
    privilegios = {
        nome: com_022.um(
            "select has_table_privilege('app_django', 'public.pesquisa_satisfacao', %s)", nome
        )
        for nome in ("SELECT", "INSERT", "UPDATE", "DELETE", "TRUNCATE")
    }

    assert privilegios == {
        "SELECT": True,
        "INSERT": False,
        "UPDATE": False,
        "DELETE": False,
        "TRUNCATE": False,
    }


def test_respondente_so_com_data_de_resposta(com_022, solicitante):
    pesquisa = _pesquisa(com_022, solicitante)

    with pytest.raises(psycopg.errors.CheckViolation, match="ck_pesquisa_respondente"):
        com_022.executar(
            "update pesquisa_satisfacao set id_usuario_respondente = %s where id_pesquisa = %s",
            solicitante.pk,
            pesquisa,
        )
    # respondida sem respondente continua permitida (resposta por link)
    com_022.executar(
        "update pesquisa_satisfacao set nota_geral = 7, data_resposta = now() "
        "where id_pesquisa = %s",
        pesquisa,
    )


def test_exige_a_012_antes(banco_sql):
    banco_sql.executar(M013.read_text(encoding="utf-8"))
    antes = banco_sql.um(MD5_DA_FUNCAO, ASSINATURA)

    with pytest.raises(psycopg.errors.RaiseException, match="aplique a 012"):
        banco_sql.executar(M022.read_text(encoding="utf-8"))
    banco_sql.executar("rollback")

    assert banco_sql.um(MD5_DA_FUNCAO, ASSINATURA) == antes


def test_pode_repetir_e_o_desfazer_volta_a_funcao_da_base(base_012):
    original = base_012.um(MD5_DA_FUNCAO, ASSINATURA)
    base_012.executar(M022.read_text(encoding="utf-8"))
    base_012.executar(M022.read_text(encoding="utf-8"))
    assert base_012.um(MD5_DA_FUNCAO, ASSINATURA) != original

    # o roteiro do cabeçalho: função da base com "or replace", sem a restrição e com o INSERT
    base = RETRATO.read_text(encoding="utf-8")
    inicio = base.index("create function fn_registrar_resposta_pesquisa(")
    funcao = base[inicio : base.index("\n$$;", inicio) + 4]
    base_012.executar(funcao.replace("create function", "create or replace function", 1))
    base_012.executar(
        "alter table public.pesquisa_satisfacao drop constraint if exists ck_pesquisa_respondente"
    )
    base_012.executar("grant insert on public.pesquisa_satisfacao to app_django")
    base_012.executar("drop trigger if exists trg_atendimento_conclusao on public.atendimento")
    base_012.executar("drop function if exists public.fn_atendimento_protege_conclusao()")

    assert base_012.um(MD5_DA_FUNCAO, ASSINATURA) == original
    assert base_012.um(
        "select has_table_privilege('app_django', 'public.pesquisa_satisfacao', 'INSERT')"
    )
    base_012.executar(M022.read_text(encoding="utf-8"))  # reaplica depois de desfazer


# --------------------------------------------------------------------------- data_conclusao


def _data_conclusao(sql, id_pesquisa):
    return sql.um(
        "select a.data_conclusao from pesquisa_satisfacao p join atendimento a "
        "using (id_atendimento) where p.id_pesquisa = %s",
        id_pesquisa,
    )


@pytest.mark.parametrize(
    "novo_valor", ["now()", "data_conclusao + interval '20 days'", "null::timestamptz"]
)
def test_data_conclusao_nao_muda_depois_de_resolvido(
    banco, com_022, solicitante, netafim_admin, novo_valor
):
    pesquisa = _pesquisa(com_022, solicitante, dias=31)
    antes = _data_conclusao(com_022, pesquisa)

    with pytest.raises(psycopg.errors.CheckViolation, match="data_conclusao"):
        _como_app(
            banco,
            netafim_admin.pk,
            # o trecho interpolado vem da lista fixa do parametrize
            f"update atendimento set data_conclusao = {novo_valor} where id_atendimento = "  # noqa: S608
            "(select id_atendimento from pesquisa_satisfacao where id_pesquisa = %s)",
            pesquisa,
        )

    assert _data_conclusao(com_022, pesquisa) == antes
    # o prazo vencido continua vencido
    _recusada(
        banco, com_022, solicitante.pk, pesquisa, psycopg.errors.CheckViolation, "prazo de 30"
    )


def test_nem_o_dono_do_banco_muda_a_data_conclusao(com_022, solicitante):
    pesquisa = _pesquisa(com_022, solicitante)

    with pytest.raises(psycopg.errors.CheckViolation, match="data_conclusao"):
        com_022.executar(
            "update atendimento set data_conclusao = now() where id_atendimento = "
            "(select id_atendimento from pesquisa_satisfacao where id_pesquisa = %s)",
            pesquisa,
        )


def test_ao_resolver_vale_o_relogio_do_servidor(banco, com_022, solicitante, netafim_admin):
    pesquisa = _pesquisa(com_022, solicitante, status="em_atendimento")
    id_atendimento = com_022.um(
        "select id_atendimento from pesquisa_satisfacao where id_pesquisa = %s", pesquisa
    )
    # o banco só deixa resolver com o relatório finalizado
    com_022.executar("set session_replication_role = replica")
    com_022.executar(
        "update atendimento set data_conclusao = null where id_atendimento = %s", id_atendimento
    )
    com_022.executar(
        "insert into relatorio_atendimento (id_relatorio, id_atendimento, id_preenchido_por, "
        "status, data_finalizacao, sync_seq) values (%s, %s, %s, 'finalizado', now(), 1)",
        uuid.uuid4(),
        id_atendimento,
        netafim_admin.pk,
    )
    com_022.executar("set session_replication_role = origin")

    _como_app(
        banco,
        netafim_admin.pk,
        "update atendimento set status = 'resolvido', data_conclusao = '2099-01-01' "
        "where id_atendimento = %s",
        id_atendimento,
    )

    assert com_022.um(
        "select status = 'resolvido' and abs(extract(epoch from now() - data_conclusao)) < 60 "
        "from atendimento where id_atendimento = %s",
        id_atendimento,
    )


def test_outras_mudancas_no_atendimento_resolvido_continuam(
    banco, com_022, solicitante, netafim_admin
):
    pesquisa = _pesquisa(com_022, solicitante)
    antes = _data_conclusao(com_022, pesquisa)
    versao = (
        "select a.versao from pesquisa_satisfacao p join atendimento a "
        "using (id_atendimento) where p.id_pesquisa = %s"
    )
    versao_antes = com_022.um(versao, pesquisa)

    # regravar a mesma data (como faz um save() da API) não é mudança
    _como_app(
        banco,
        netafim_admin.pk,
        "update atendimento set data_conclusao = data_conclusao where id_atendimento = "
        "(select id_atendimento from pesquisa_satisfacao where id_pesquisa = %s)",
        pesquisa,
    )

    assert _data_conclusao(com_022, pesquisa) == antes
    assert com_022.um(versao, pesquisa) == versao_antes + 1


# --------------------------------------------------------------------------- casos de borda


def test_pesquisa_inexistente_e_recusada(banco, com_022, solicitante):
    with pytest.raises(psycopg.errors.CheckViolation, match="não existe"):
        _responder(banco, solicitante.pk, 999999)


def test_data_conclusao_nula_e_recusada(banco, com_022, solicitante):
    pesquisa = _pesquisa(com_022, solicitante)
    # o banco já impede "resolvido" sem data (ck_atend_conclusao); a restrição sai só neste
    # banco de teste, para exercitar a recusa da própria função
    com_022.executar("alter table atendimento drop constraint ck_atend_conclusao")
    com_022.executar("set session_replication_role = replica")
    com_022.executar(
        "update atendimento set data_conclusao = null where id_atendimento = "
        "(select id_atendimento from pesquisa_satisfacao where id_pesquisa = %s)",
        pesquisa,
    )
    com_022.executar("set session_replication_role = origin")

    _recusada(
        banco, com_022, solicitante.pk, pesquisa, psycopg.errors.CheckViolation, "prazo de 30"
    )


@pytest.mark.parametrize(
    ("nota_geral", "restricao"),
    [(-1, "ck_pesquisa_nota"), (11, "ck_pesquisa_nota"), (None, "ck_pesquisa_resposta")],
    ids=["abaixo-de-0", "acima-de-10", "sem-nota-geral"],
)
def test_nota_geral_invalida_desfaz_a_resposta_inteira(
    banco, com_022, solicitante, pergunta, nota_geral, restricao
):
    pesquisa = _pesquisa(com_022, solicitante)
    antes = _estado(com_022, pesquisa)

    with pytest.raises(psycopg.errors.CheckViolation, match=restricao):
        _como_app(
            banco,
            solicitante.pk,
            "select fn_registrar_resposta_pesquisa(%s::integer, null::text, %s::smallint, "
            "%s::jsonb)",
            pesquisa,
            nota_geral,
            f'[{{"id_pergunta": {pergunta}, "nota": 8}}]',
        )

    assert _estado(com_022, pesquisa) == antes  # nem a resposta por pergunta ficou


@pytest.mark.parametrize(
    ("notas", "erro"),
    [
        ('[{"id_pergunta": P, "nota": 11}]', psycopg.errors.CheckViolation),
        ('[{"id_pergunta": P, "nota": -1}]', psycopg.errors.CheckViolation),
        ('[{"id_pergunta": P}]', psycopg.errors.NotNullViolation),
        ('[{"id_pergunta": P, "nota": "dez"}]', psycopg.errors.InvalidTextRepresentation),
        ('[{"id_pergunta": 999999, "nota": 8}]', psycopg.errors.ForeignKeyViolation),
        (
            '[{"id_pergunta": P, "nota": 8}, {"id_pergunta": P, "nota": 9}]',
            psycopg.errors.UniqueViolation,
        ),
        ('{"id_pergunta": P, "nota": 8}', psycopg.errors.CheckViolation),
    ],
    ids=[
        "acima-de-10",
        "abaixo-de-0",
        "sem-nota",
        "texto",
        "pergunta-inexistente",
        "pergunta-repetida",
        "nao-e-lista",
    ],
)
def test_notas_invalidas_desfazem_a_resposta_inteira(
    banco, com_022, solicitante, pergunta, notas, erro
):
    pesquisa = _pesquisa(com_022, solicitante)
    antes = _estado(com_022, pesquisa)

    with pytest.raises(erro):
        _responder(banco, solicitante.pk, pesquisa, notas.replace("P", str(pergunta)))

    assert _estado(com_022, pesquisa) == antes


def test_respostas_simultaneas_so_uma_vale(banco, com_022, solicitante, pergunta):
    pesquisa = _pesquisa(com_022, solicitante)
    conninfo = make_conninfo(_conninfo(banco), user="app_django", password=SENHA_APP_DJANGO)
    chamada = (
        "select fn_registrar_resposta_pesquisa(%s::integer, null::text, 9::smallint, %s::jsonb)"
    )
    notas = f'[{{"id_pergunta": {pergunta}, "nota": 8}}]'
    erros: list[Exception] = []

    def segunda():
        try:
            _responder(banco, solicitante.pk, pesquisa, notas)
        except Exception as exc:  # conferido abaixo
            erros.append(exc)

    with psycopg.connect(conninfo) as primeira:
        primeira.execute(
            "select set_config('app.current_user_id', %s, true)", (str(solicitante.pk),)
        )
        primeira.execute(chamada, (pesquisa, notas))  # respondeu e ainda não confirmou
        outra = threading.Thread(target=segunda)
        outra.start()
        # a segunda precisa estar parada na trava, e não já resolvida
        esperando = (
            "select count(*) from pg_stat_activity where datname = %s and wait_event_type = 'Lock'"
        )
        limite = time.monotonic() + 15
        while not com_022.um(esperando, banco):
            assert time.monotonic() < limite, "a segunda resposta não ficou esperando"
            time.sleep(0.1)
        assert not erros
        primeira.commit()

    outra.join(timeout=30)
    assert not outra.is_alive()
    assert len(erros) == 1 and isinstance(erros[0], psycopg.errors.CheckViolation)
    assert "já foi respondida" in str(erros[0])
    assert _estado(com_022, pesquisa) == ("encerrado", True, solicitante.pk, 1)
