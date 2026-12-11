"""Testes de GET /api/v1/problemas, o catálogo de problemas do formulário de
abertura, contra o banco real.

O catálogo da carga inicial (infra/db/base/001_schema_inicial.sql) fica como
está. Os casos de categoria e subitem desligados ou excluídos usam linhas
próprias, gravadas pela fixture catalogo_de_teste e apagadas no fim de cada
teste.
"""

import uuid

import pytest
from django.db import connection
from django.test.utils import CaptureQueriesContext
from rest_framework.test import APIClient

from apps.atendimentos.tests.test_view_abertura import cliente_autenticado

URL = "/api/v1/problemas"

pytestmark = pytest.mark.django_db


@pytest.fixture
def catalogo_de_teste(conexao_admin):
    """Grava, pela conexão de administrador (só o Netafim Admin cadastra
    catálogo, e o RLS barraria a conexão da API), um pedaço de catálogo de
    pós-venda com todos os casos que a rota precisa esconder ou ordenar:

    - ativa: categoria em uso com dois subitens ativos (cadastrados fora de
      ordem, para provar a ordenação), um desligado e um excluído;
    - sem_subitem: categoria em uso sem nenhum subitem;
    - inativa: categoria desligada, com um subitem ativo que também não pode
      aparecer;
    - excluida: categoria excluída logicamente.

    As ordens começam em 900 para estas linhas nunca ficarem antes das da
    carga inicial: outros testes usam a primeira categoria de cada motivo. O
    sufixo aleatório evita colisão com o índice único de nome. Devolve um
    dicionário com os ids.

    Depois do teste, passe ou falhe, as linhas são apagadas de verdade. O
    rollback antes do delete limpa a conexão caso o teste a tenha deixado com
    uma transação quebrada. Nenhum atendimento se liga a estas linhas (os
    testes que usam a fixture só validam, não gravam), então o delete não
    esbarra em chave estrangeira.
    """
    sufixo = uuid.uuid4().hex[:8]
    ids = {}
    with conexao_admin.cursor() as cur:

        def categoria(chave, ordem, ativa=True, excluida=False):
            cur.execute(
                "insert into problema_categoria (nome, aplicavel_a, ordem, ativa, deletado_em, "
                "sync_seq) values (%s, 'pos_venda', %s, %s, "
                "case when %s then now() end, 0) returning id_categoria",
                (f"Teste {chave} {sufixo}", ordem, ativa, excluida),
            )
            ids[chave] = cur.fetchone()[0]

        def subitem(chave, id_categoria, descricao, ordem, ativa=True, excluido=False):
            cur.execute(
                "insert into problema_subcategoria (id_categoria, descricao, ordem, ativa, "
                "deletado_em, sync_seq) values (%s, %s, %s, %s, "
                "case when %s then now() end, 0) returning id_subcategoria",
                (id_categoria, descricao, ordem, ativa, excluido),
            )
            ids[chave] = cur.fetchone()[0]

        categoria("ativa", 900)
        categoria("sem_subitem", 901)
        categoria("inativa", 902, ativa=False)
        categoria("excluida", 903, excluida=True)
        subitem("sub_segundo", ids["ativa"], "Segundo subitem", 2)
        subitem("sub_primeiro", ids["ativa"], "Primeiro subitem", 1)
        subitem("sub_inativo", ids["ativa"], "Subitem desligado", 3, ativa=False)
        subitem("sub_excluido", ids["ativa"], "Subitem excluído", 4, excluido=True)
        subitem("sub_da_inativa", ids["inativa"], "Subitem de categoria desligada", 1)
    conexao_admin.commit()
    try:
        yield ids
    finally:
        conexao_admin.rollback()
        with conexao_admin.cursor() as cur:
            cur.execute(
                "delete from problema_subcategoria where id_categoria = any(%s)",
                ([ids["ativa"], ids["sem_subitem"], ids["inativa"], ids["excluida"]],),
            )
            cur.execute(
                "delete from problema_categoria where id_categoria = any(%s)",
                ([ids["ativa"], ids["sem_subitem"], ids["inativa"], ids["excluida"]],),
            )
        conexao_admin.commit()


def buscar(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])
    resposta = cliente_autenticado(mundo["id_usuario_cliente"]).get(URL)
    assert resposta.status_code == 200
    return resposta.json()


def test_sem_autenticacao_nao_devolve_o_catalogo():
    resposta = APIClient().get(URL)

    # Mesmo critério do teste das culturas: 401 ou 403, conforme a
    # configuração de autenticação, os dois significam "não entra".
    assert resposta.status_code in (401, 403)


def test_formato_de_cada_categoria_e_subitem(mundo, entrar_como):
    catalogo = buscar(mundo, entrar_como)

    assert catalogo, "a carga inicial tem categorias"
    for categoria in catalogo:
        assert set(categoria) == {"id_categoria", "nome", "aplicavel_a", "ordem", "subcategorias"}
        assert categoria["aplicavel_a"] in ("pos_venda", "digital_farming")
        for subitem in categoria["subcategorias"]:
            assert set(subitem) == {"id_subcategoria", "descricao", "ordem"}


def test_traz_a_carga_inicial_com_os_subitens(mundo, entrar_como):
    por_nome = {(c["aplicavel_a"], c["nome"]): c for c in buscar(mundo, entrar_como)}

    bombeamento = por_nome[("pos_venda", "Bombeamento")]
    assert [s["descricao"] for s in bombeamento["subcategorias"]] == [
        "Falta de pressão",
        "Ligação de pressão",
        "Regulagem da antecipadora de onda",
        "Sucção",
        "Válvula de ar",
    ]
    assert por_nome[("digital_farming", "GS One")]["subcategorias"]


def test_categoria_sem_subitem_vem_com_lista_vazia(mundo, entrar_como, catalogo_de_teste):
    por_id = {c["id_categoria"]: c for c in buscar(mundo, entrar_como)}

    assert por_id[catalogo_de_teste["sem_subitem"]]["subcategorias"] == []


def test_categoria_da_carga_sem_subitem_vem_com_lista_vazia(mundo, entrar_como):
    por_nome = {(c["aplicavel_a"], c["nome"]): c for c in buscar(mundo, entrar_como)}

    assert por_nome[("pos_venda", "Chave de partida")]["subcategorias"] == []


def test_nao_traz_categoria_inativa_nem_excluida(mundo, entrar_como, catalogo_de_teste):
    ids = {c["id_categoria"] for c in buscar(mundo, entrar_como)}

    assert catalogo_de_teste["ativa"] in ids
    assert catalogo_de_teste["inativa"] not in ids
    assert catalogo_de_teste["excluida"] not in ids


def test_nao_traz_subitem_inativo_nem_excluido(mundo, entrar_como, catalogo_de_teste):
    por_id = {c["id_categoria"]: c for c in buscar(mundo, entrar_como)}
    subitens = [s["id_subcategoria"] for s in por_id[catalogo_de_teste["ativa"]]["subcategorias"]]

    # Só os dois ativos, na ordem da coluna ordem (o primeiro foi gravado
    # depois do segundo).
    assert subitens == [catalogo_de_teste["sub_primeiro"], catalogo_de_teste["sub_segundo"]]


def test_ordem_por_motivo_ordem_e_nome(mundo, entrar_como, catalogo_de_teste):
    catalogo = buscar(mundo, entrar_como)

    chaves = [(c["aplicavel_a"], c["ordem"], c["nome"]) for c in catalogo]
    assert chaves == sorted(chaves)
    # As categorias de teste (ordem 900 e 901) vêm depois de todas as da carga
    # de pós-venda e antes das de Digital Farming.
    pos_venda = [c["id_categoria"] for c in catalogo if c["aplicavel_a"] == "pos_venda"]
    assert pos_venda[-2:] == [catalogo_de_teste["ativa"], catalogo_de_teste["sem_subitem"]]
    assert catalogo[0]["aplicavel_a"] == "digital_farming"


def test_subitens_em_ordem_dentro_de_cada_categoria(mundo, entrar_como):
    for categoria in buscar(mundo, entrar_como):
        chaves = [(s["ordem"], s["descricao"]) for s in categoria["subcategorias"]]
        assert chaves == sorted(chaves)


def test_duas_consultas_qualquer_que_seja_o_catalogo(mundo, entrar_como, catalogo_de_teste):
    entrar_como(mundo["id_usuario_cliente"])
    cliente = cliente_autenticado(mundo["id_usuario_cliente"])

    with CaptureQueriesContext(connection) as consultas:
        resposta = cliente.get(URL)
    assert resposta.status_code == 200

    # Só as leituras contam: a requisição roda dentro de uma transação
    # (ATOMIC_REQUESTS), que no teste vira SAVEPOINT e RELEASE SAVEPOINT. Uma
    # leitura para as categorias e outra para todos os subitens, sem consulta
    # por categoria, mesmo com dezenas de categorias no catálogo.
    leituras = [c["sql"] for c in consultas.captured_queries if c["sql"].startswith("SELECT")]
    assert len(leituras) == 2
