"""A edição de nome e telefone de outra pessoa fica na trilha do banco (revisão do PR #20)."""

import json

from django.urls import reverse

CONSULTA = (
    "select {} from log_auditoria where acao = 'configuracao_alterada' "
    "and detalhes->>'operacao' = 'editar_usuario'"
)


def _editar(como, ator, alvo, dados):
    return como(ator).patch(reverse("usuario-detail", args=[alvo.pk]), dados, format="json")


def test_edicao_grava_quem_fez_quem_foi_editado_e_os_campos(
    como, banco_sql, netafim_admin, netafim_usuario
):
    r = _editar(
        como, netafim_admin, netafim_usuario, {"nome": "Nome Novo", "telefone": "11999990000"}
    )

    assert r.status_code == 200, r.data
    assert banco_sql.um(CONSULTA.format("count(*)")) == 1
    assert banco_sql.um(CONSULTA.format("id_usuario")) == netafim_admin.pk
    assert banco_sql.um(CONSULTA.format("entidade_tipo")) == "usuario"
    assert banco_sql.um(CONSULTA.format("entidade_id")) == str(netafim_usuario.pk)
    detalhes = json.loads(banco_sql.um(CONSULTA.format("detalhes::text")))
    assert detalhes == {"operacao": "editar_usuario", "campos": ["nome", "telefone"]}


def test_trilha_cita_so_o_campo_que_mudou_e_nao_o_valor(
    como, banco_sql, netafim_admin, netafim_usuario
):
    r = _editar(como, netafim_admin, netafim_usuario, {"nome": "Outro Nome"})

    assert r.status_code == 200, r.data
    texto = banco_sql.um(CONSULTA.format("detalhes::text"))
    assert json.loads(texto)["campos"] == ["nome"]
    assert "Outro Nome" not in texto


def test_edicao_sem_mudanca_nao_gera_evento(como, banco_sql, netafim_admin, netafim_usuario):
    nome = banco_sql.um("select nome from usuario where id_usuario = %s", netafim_usuario.pk)

    r = _editar(como, netafim_admin, netafim_usuario, {"nome": nome})

    assert r.status_code == 200, r.data
    assert banco_sql.um(CONSULTA.format("count(*)")) == 0


def test_edicao_recusada_nao_gera_evento(como, banco_sql, netafim_admin, netafim_usuario):
    r = _editar(como, netafim_usuario, netafim_admin, {"nome": "Sem Permissao"})

    assert r.status_code in (403, 404), r.data
    assert banco_sql.um(CONSULTA.format("count(*)")) == 0


def test_edicao_so_do_telefone_cita_so_o_telefone(como, banco_sql, netafim_admin, netafim_usuario):
    r = _editar(como, netafim_admin, netafim_usuario, {"telefone": "11988887777"})

    assert r.status_code == 200, r.data
    assert banco_sql.um(CONSULTA.format("count(*)")) == 1
    texto = banco_sql.um(CONSULTA.format("detalhes::text"))
    assert json.loads(texto) == {"operacao": "editar_usuario", "campos": ["telefone"]}
    assert "11988887777" not in texto
