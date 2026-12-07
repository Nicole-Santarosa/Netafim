"""Migração 024: o banco não deixa o sistema sem um Netafim Admin ativo."""

import threading

import psycopg
import pytest
from psycopg.conninfo import make_conninfo

from apps.contas import contexto
from apps.contas.constantes import SituacaoUsuario
from apps.contas.excecoes import ErroNegocio
from apps.contas.models import Usuario
from apps.contas.servicos import banco as servico_banco

from .conftest import MIGRACAO_ULTIMO_ADMIN, SENHA_APP_DJANGO, _conninfo

ATIVOS = (
    "select count(*) from usuario u join perfil p on p.id_perfil = u.id_perfil "
    "where u.situacao = 'ativo' and u.deletado_em is null "
    "and p.tipo_organizacao = 'netafim' and p.nivel = 'admin'"
)
INATIVAR = "update usuario set situacao = 'inativo' where id_usuario = %s"


@pytest.mark.parametrize(
    "comando",
    [
        INATIVAR,
        "update usuario set situacao = 'bloqueado' where id_usuario = %s",
        "update usuario set deletado_em = now() where id_usuario = %s",
        "update usuario set id_perfil = (select id_perfil from perfil "
        "where tipo_organizacao = 'netafim' and nivel = 'usuario') where id_usuario = %s",
        "delete from usuario where id_usuario = %s",
    ],
)
def test_banco_recusa_retirar_o_ultimo_netafim_admin(banco_sql, netafim_admin, comando):
    # Superusuário, direto no banco: nem fora da API a regra pode ser contornada.
    with pytest.raises(psycopg.errors.CheckViolation, match="sem um Netafim Admin ativo"):
        banco_sql.executar(comando, netafim_admin.pk)
    assert banco_sql.um(ATIVOS) == 1


def test_acao_do_sistema_tambem_nao_retira_o_ultimo(banco, banco_sql, netafim_admin):
    with psycopg.connect(_conninfo(banco)) as conn:
        conn.execute("select set_config('app.acao_sistema', 'on', true)")
        with pytest.raises(psycopg.errors.CheckViolation):
            conn.execute(INATIVAR, [netafim_admin.pk])


def test_com_outro_admin_ativo_a_retirada_passa(banco_sql, netafim_admin, criar_usuario):
    criar_usuario("netafim", "admin")
    banco_sql.executar(INATIVAR, netafim_admin.pk)
    assert banco_sql.um(ATIVOS) == 1


def test_um_comando_so_nao_retira_todos(banco_sql, netafim_admin, criar_usuario):
    outro = criar_usuario("netafim", "admin")
    with pytest.raises(psycopg.errors.CheckViolation):
        banco_sql.executar(
            "update usuario set situacao = 'inativo' where id_usuario in (%s, %s)",
            netafim_admin.pk,
            outro.pk,
        )
    assert banco_sql.um(ATIVOS) == 2


def test_outras_mudancas_no_ultimo_admin_continuam(banco_sql, netafim_admin, cliente_usuario):
    banco_sql.executar(
        "update usuario set nome = 'Outro Nome', last_login = now() where id_usuario = %s",
        netafim_admin.pk,
    )
    banco_sql.executar(INATIVAR, cliente_usuario.pk)
    assert banco_sql.um(ATIVOS) == 1


def test_duas_retiradas_ao_mesmo_tempo_nao_zeram_os_admins(
    banco, banco_sql, netafim_admin, criar_usuario
):
    outro = criar_usuario("netafim", "admin")
    erros: list[BaseException] = []

    def retirar_o_segundo():
        try:
            with psycopg.connect(_conninfo(banco)) as conn:
                conn.execute(INATIVAR, [outro.pk])
        except BaseException as exc:
            erros.append(exc)

    with psycopg.connect(_conninfo(banco)) as primeira:
        primeira.execute(INATIVAR, [netafim_admin.pk])  # ainda sem commit
        segunda = threading.Thread(target=retirar_o_segundo)
        segunda.start()
        segunda.join(timeout=1.5)
        assert segunda.is_alive(), "a segunda retirada deveria esperar a primeira"
        primeira.commit()
    segunda.join(timeout=10)
    assert not segunda.is_alive()
    assert [type(e) for e in erros] == [psycopg.errors.CheckViolation]
    assert banco_sql.um(ATIVOS) == 1


def test_recusa_do_banco_vira_ultimo_admin_na_api(banco, netafim_admin):
    # A API confere antes; esta é a resposta quando só o banco percebe (corrida).
    with contexto.como_ator(netafim_admin.pk):
        alvo = Usuario.objects.get(pk=netafim_admin.pk)
        alvo.situacao = SituacaoUsuario.INATIVO
        with pytest.raises(ErroNegocio) as erro:
            servico_banco.salvar(alvo, update_fields=["situacao"])
    assert erro.value.codigo == "ultimo_admin"


def test_migracao_024_e_idempotente(banco_sql):
    banco_sql.executar(MIGRACAO_ULTIMO_ADMIN.read_text(encoding="utf-8"))
    banco_sql.executar(MIGRACAO_ULTIMO_ADMIN.read_text(encoding="utf-8"))


# --------------------------------------------------------------------------- anonimização


def _anonimizar_como(banco, id_ator, id_alvo, conn=None):
    """Chama fn_anonimizar_usuario como app_django com o ator informado (o caminho da API)."""
    conninfo = make_conninfo(_conninfo(banco), user="app_django", password=SENHA_APP_DJANGO)
    proprio = conn is None
    conn = conn or psycopg.connect(conninfo)
    try:
        conn.execute("select set_config('app.current_user_id', %s, true)", (str(id_ator),))
        conn.execute("select fn_anonimizar_usuario(%s)", (id_alvo,))
        if proprio:
            conn.commit()
    finally:
        if proprio:
            conn.close()


def test_anonimizar_outro_admin_passa_e_o_ator_continua_ativo(
    banco, banco_sql, netafim_admin, criar_usuario
):
    outro = criar_usuario("netafim", "admin")

    _anonimizar_como(banco, netafim_admin.pk, outro.pk)

    assert banco_sql.um(ATIVOS) == 1
    assert banco_sql.um("select situacao from usuario where id_usuario = %s", outro.pk) == "inativo"


def test_ninguem_anonimiza_a_propria_conta_nem_assim_zera_os_admins(
    banco, banco_sql, netafim_admin
):
    # a 023 recusa antes de a 024 precisar agir
    with pytest.raises(psycopg.errors.InsufficientPrivilege):
        _anonimizar_como(banco, netafim_admin.pk, netafim_admin.pk)

    assert banco_sql.um(ATIVOS) == 1


def test_dois_admins_se_anonimizando_ao_mesmo_tempo_nao_zeram_os_admins(
    banco, banco_sql, netafim_admin, criar_usuario
):
    outro = criar_usuario("netafim", "admin")
    erros: list[BaseException] = []

    def anonimizar_o_primeiro():
        try:
            _anonimizar_como(banco, outro.pk, netafim_admin.pk)
        except BaseException as exc:
            erros.append(exc)

    conninfo = make_conninfo(_conninfo(banco), user="app_django", password=SENHA_APP_DJANGO)
    with psycopg.connect(conninfo) as primeira:
        _anonimizar_como(banco, netafim_admin.pk, outro.pk, conn=primeira)  # sem commit
        segunda = threading.Thread(target=anonimizar_o_primeiro)
        segunda.start()
        segunda.join(timeout=1.5)
        assert segunda.is_alive(), "a segunda anonimização deveria esperar a primeira"
        primeira.commit()
    segunda.join(timeout=10)

    assert not segunda.is_alive()
    assert [type(e) for e in erros] == [psycopg.errors.CheckViolation]
    assert banco_sql.um(ATIVOS) == 1
