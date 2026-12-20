"""Catálogo oficial de tipos de treinamento (GET /api/v1/tipos-treinamento), contra o PostgreSQL
real (RLS e seed de infra/db/base/001_schema_inicial.sql).

O aplicativo usa esta lista na seleção múltipla do relatório de Treinamento. Os ids precisam ser
os do banco, nunca inventados, porque são eles que vão para atendimento_tipo_treinamento.
"""

import pytest

URL = "/api/v1/tipos-treinamento"

NOMES_OFICIAIS = [
    "Agronômico",
    "Digital Farming",
    "Manutenção Preventiva",
    "Operação/Manutenção",
    "Padronização de Instalação",
]


@pytest.mark.parametrize("pessoa", ["tecnico", "distrib_usuario", "cliente_usuario"])
def test_lista_os_cinco_tipos_oficiais_com_os_ids_do_banco(request, como, banco_sql, pessoa):
    resposta = como(request.getfixturevalue(pessoa)).get(URL)

    assert resposta.status_code == 200
    esperado = [
        {"id_tipo_treinamento": id_tipo, "nome": nome}
        for id_tipo, nome in banco_sql.todos(
            "select id_tipo_treinamento, nome from tipo_treinamento"
            " where deletado_em is null order by nome, id_tipo_treinamento"
        )
    ]
    assert resposta.json() == esperado
    assert [tipo["nome"] for tipo in resposta.json()] == NOMES_OFICIAIS


def test_tipo_excluido_logicamente_nao_aparece(como, tecnico, banco_sql):
    banco_sql.executar(
        "update tipo_treinamento set deletado_em = now() where nome = 'Digital Farming'"
    )

    resposta = como(tecnico).get(URL)

    assert resposta.status_code == 200
    nomes = [tipo["nome"] for tipo in resposta.json()]
    assert "Digital Farming" not in nomes
    assert len(nomes) == 4


def test_sem_token_responde_401(api):
    assert api.get(URL).status_code == 401
