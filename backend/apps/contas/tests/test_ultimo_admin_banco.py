"""Migração 024: o banco não deixa o sistema sem um Netafim Admin ativo."""

import threading

import psycopg
import pytest

from apps.contas import contexto
from apps.contas.constantes import SituacaoUsuario
from apps.contas.excecoes import ErroNegocio
from apps.contas.models import Usuario
from apps.contas.servicos import banco as servico_banco

from .conftest import MIGRACAO_ULTIMO_ADMIN, _conninfo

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
