"""Regras da abertura que dependem do motivo: a lista problemas (categoria e
subitem do catálogo), a descrição do problema, a necessidade e o Nº do projeto
(BR). Cobre o POST /atendimentos e a operação criar do POST /sync/push, que
usam o mesmo serializer e o mesmo serviço, e a volta dos problemas no detalhe e
no pull.

Os testes que gravam usam só o catálogo da carga inicial. Os casos de
categoria ou subitem desligado usam a fixture catalogo_de_teste e só validam,
sem gravar atendimento, para o teardown dela conseguir apagar as linhas.
"""

import pytest

from apps.atendimentos.models import (
    AtendimentoProblema,
    ProblemaCategoria,
    ProblemaSubcategoria,
)
from apps.atendimentos.serializers import (
    LIMITE_DE_PROBLEMAS,
    MENSAGEM_BR_SO_EM_PROJETO,
    AberturaAtendimentoSerializer,
)
from apps.atendimentos.sincronizacao import pull_atendimentos
from apps.atendimentos.tests.test_rls_perfis import criar_usuario_do_perfil
from apps.atendimentos.tests.test_sincronizacao_pull import (  # noqa: F401
    criar_organizacao,
    org,
)
from apps.atendimentos.tests.test_sync_push import (
    como,
    enviar,
    operacao_criar,
    resultado_unico,
)
from apps.atendimentos.tests.test_view_abertura import URL, corpo_valido
from apps.atendimentos.tests.test_view_problemas import catalogo_de_teste  # noqa: F401

pytestmark = pytest.mark.django_db


def categoria(nome, motivo="pos_venda"):
    """Id de uma categoria da carga inicial, pelo nome. Precisa de usuário no
    contexto (o RLS do catálogo só libera a usuário ativo)."""
    return ProblemaCategoria.objects.get(
        nome=nome, aplicavel_a=motivo, deletado_em__isnull=True
    ).id_categoria


def subitem(id_categoria, descricao):
    """Id de um subitem da carga inicial, pela categoria e pela descrição."""
    return ProblemaSubcategoria.objects.get(
        id_categoria=id_categoria, descricao=descricao, deletado_em__isnull=True
    ).id_subcategoria


def problema(id_categoria, id_subcategoria=None):
    return {"id_categoria": id_categoria, "id_subcategoria": id_subcategoria}


def bombeamento_succao():
    """Um problema válido de pós-venda: categoria com subitens e um deles."""
    id_bombeamento = categoria("Bombeamento")
    return problema(id_bombeamento, subitem(id_bombeamento, "Sucção"))


def chave_de_partida():
    """Um problema válido de pós-venda numa categoria sem subitem."""
    return problema(categoria("Chave de partida"))


def postar(cliente, corpo):
    return cliente.post(URL, corpo, format="json")


def validar(corpo):
    serializer = AberturaAtendimentoSerializer(data=corpo)
    return serializer, serializer.is_valid()


def linhas_gravadas(id_atendimento):
    return set(
        AtendimentoProblema.objects.filter(
            id_atendimento=id_atendimento, deletado_em__isnull=True
        ).values_list("id_categoria", "id_subcategoria")
    )


# Gravação.


def test_post_grava_uma_linha_de_atendimento_problema_por_item(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    itens = [bombeamento_succao(), chave_de_partida()]
    corpo = corpo_valido(org, problemas=itens)

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 201, resposta.data
    assert linhas_gravadas(corpo["id_atendimento"]) == {
        (i["id_categoria"], i["id_subcategoria"]) for i in itens
    }
    # O gatilho preencheu o cursor de cada linha.
    assert not AtendimentoProblema.objects.filter(
        id_atendimento=corpo["id_atendimento"], sync_seq__isnull=True
    ).exists()


def test_push_criar_grava_os_problemas(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    itens = [bombeamento_succao()]
    payload = corpo_valido(org, problemas=itens)

    resultado = resultado_unico(enviar(cliente, operacao_criar(payload)))

    assert resultado["resultado"] == "criado", resultado
    assert linhas_gravadas(payload["id_atendimento"]) == {
        (itens[0]["id_categoria"], itens[0]["id_subcategoria"])
    }
    assert resultado["registro"]["problemas"] == [
        {
            "id_categoria": itens[0]["id_categoria"],
            "categoria": "Bombeamento",
            "id_subcategoria": itens[0]["id_subcategoria"],
            "subcategoria": "Sucção",
        }
    ]


def test_problema_sem_a_chave_id_subcategoria_vale_como_nulo(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, problemas=[{"id_categoria": categoria("Chave de partida")}])

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 201, resposta.data
    assert linhas_gravadas(corpo["id_atendimento"]) == {(categoria("Chave de partida"), None)}


def test_digital_farming_grava_problema_do_proprio_motivo(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    id_plataforma = categoria("Plataforma", "digital_farming")
    itens = [problema(id_plataforma, subitem(id_plataforma, "Erro no sistema"))]
    corpo = corpo_valido(org, motivo="digital_farming", problemas=itens)

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 201, resposta.data
    assert linhas_gravadas(corpo["id_atendimento"]) == {
        (id_plataforma, itens[0]["id_subcategoria"])
    }


# Gravação por perfil. Quem grava atendimento_problema é a conexão da API, sob o RLS de quem está
# abrindo, então um perfil sem permissão nessa tabela receberia 403 e o atendimento seria desfeito.
# Os usuários de distribuidor abrem com problemas em test_distribuidor_origem.py.


@pytest.mark.parametrize("perfil", ["Cliente Admin", "Cliente Usuário"])
def test_perfil_de_cliente_grava_os_problemas(org, conexao_admin, entrar_como, perfil):
    # Prova que o INSERT em atendimento_problema passa pelo RLS para os dois perfis de cliente.
    id_usuario = criar_usuario_do_perfil(
        conexao_admin, perfil, "cliente", id_cliente=org["id_cliente"]
    )
    cliente = como(entrar_como, id_usuario)
    corpo = corpo_valido(org)

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 201, resposta.data
    assert linhas_gravadas(corpo["id_atendimento"]) == {
        (p["id_categoria"], p["id_subcategoria"]) for p in corpo["problemas"]
    }


def test_netafim_admin_grava_os_problemas_na_origem_netafim(org, entrar_como):
    # Prova que o INSERT em atendimento_problema passa pelo RLS para o Netafim Admin, que abre sem
    # ser solicitante de nenhum cliente.
    cliente = como(entrar_como, org["admin"])
    corpo = corpo_valido(
        org, origem="netafim", area_setor="comercial", nome_produtor="João da Silva"
    )
    # O corpo padrão é de cliente final; na origem Netafim esses três campos não vão.
    for chave in ("id_cliente", "id_distribuidor_origem", "nome_fazenda_informado"):
        del corpo[chave]

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 201, resposta.data
    assert linhas_gravadas(corpo["id_atendimento"]) == {
        (p["id_categoria"], p["id_subcategoria"]) for p in corpo["problemas"]
    }


# Obrigatório em pós-venda e Digital Farming, recusado nos outros motivos.


@pytest.mark.parametrize("motivo", ["pos_venda", "digital_farming"])
@pytest.mark.parametrize("lista", ["ausente", "vazia"])
def test_problemas_obrigatorio_em_pos_venda_e_digital_farming(org, entrar_como, motivo, lista):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, motivo=motivo)
    if lista == "ausente":
        del corpo["problemas"]
    else:
        corpo["problemas"] = []

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert resposta.data["problemas"] == [
        f"Informe ao menos um problema quando o motivo é {motivo}."
    ]


@pytest.mark.parametrize("motivo", ["pos_venda", "digital_farming"])
def test_push_sem_problemas_em_motivo_que_exige_e_rejeitado(org, entrar_como, motivo):
    cliente = como(entrar_como, org["cliente"])
    payload = corpo_valido(org, motivo=motivo)
    del payload["problemas"]

    resultado = resultado_unico(enviar(cliente, operacao_criar(payload)))

    assert resultado["resultado"] == "rejeitado"
    assert resultado["status"] == 400
    assert "problemas" in resultado["erro"]["campos"]


@pytest.mark.parametrize("motivo", ["duvidas", "entrega_tecnica", "treinamento"])
def test_problemas_recusado_nos_outros_motivos(org, entrar_como, motivo):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, motivo=motivo, problemas=[bombeamento_succao()])

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert resposta.data["problemas"] == [
        "Problemas só se aplicam aos motivos pos_venda e digital_farming."
    ]


@pytest.mark.parametrize("motivo", ["duvidas", "entrega_tecnica", "treinamento"])
@pytest.mark.parametrize("lista", ["ausente", "vazia"])
def test_outros_motivos_aceitam_problemas_ausente_ou_vazio(org, entrar_como, motivo, lista):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, motivo=motivo)
    if lista == "vazia":
        corpo["problemas"] = []

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 201, resposta.data
    assert linhas_gravadas(corpo["id_atendimento"]) == set()


def test_push_rejeita_problemas_em_motivo_sem_catalogo(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    payload = corpo_valido(org, motivo="duvidas", problemas=[bombeamento_succao()])

    resultado = resultado_unico(enviar(cliente, operacao_criar(payload)))

    assert resultado["resultado"] == "rejeitado"
    assert resultado["status"] == 400
    assert "problemas" in resultado["erro"]["campos"]


# Conferência contra o catálogo.


def test_categoria_de_outro_motivo_e_recusada(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    id_bombeamento = categoria("Bombeamento")
    corpo = corpo_valido(
        org,
        motivo="digital_farming",
        problemas=[problema(id_bombeamento, subitem(id_bombeamento, "Sucção"))],
    )

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert resposta.data["problemas"] == [
        f"A categoria {id_bombeamento} (Bombeamento) não se aplica ao motivo digital_farming."
    ]


def test_categoria_inexistente_e_recusada(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, problemas=[problema(999_999)])

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert resposta.data["problemas"] == ["Categoria inexistente ou fora de uso: 999999."]


@pytest.mark.parametrize("chave", ["inativa", "excluida"])
def test_categoria_inativa_ou_excluida_e_recusada(
    org,
    entrar_como,
    catalogo_de_teste,
    chave,  # noqa: F811
):
    entrar_como(org["cliente"])
    id_categoria = catalogo_de_teste[chave]

    serializer, valido = validar(corpo_valido(org, problemas=[problema(id_categoria)]))

    assert not valido
    assert serializer.errors["problemas"] == [
        f"Categoria inexistente ou fora de uso: {id_categoria}."
    ]


def test_subitem_de_outra_categoria_e_recusado(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    id_bombeamento = categoria("Bombeamento")
    id_do_cavalete = subitem(categoria("Cavalete"), "Piloto drenando")
    corpo = corpo_valido(org, problemas=[problema(id_bombeamento, id_do_cavalete)])

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert resposta.data["problemas"] == [
        f"O subitem {id_do_cavalete} não pertence à categoria {id_bombeamento} ou está fora de uso."
    ]


@pytest.mark.parametrize("chave", ["sub_inativo", "sub_excluido"])
def test_subitem_inativo_ou_excluido_e_recusado(
    org,
    entrar_como,
    catalogo_de_teste,
    chave,  # noqa: F811
):
    entrar_como(org["cliente"])
    id_categoria = catalogo_de_teste["ativa"]
    id_subcategoria = catalogo_de_teste[chave]

    serializer, valido = validar(
        corpo_valido(org, problemas=[problema(id_categoria, id_subcategoria)])
    )

    assert not valido
    assert serializer.errors["problemas"] == [
        f"O subitem {id_subcategoria} não pertence à categoria {id_categoria} ou está fora de uso."
    ]


def test_subitem_ativo_de_categoria_nova_passa_na_validacao(
    org,
    entrar_como,
    catalogo_de_teste,  # noqa: F811
):
    entrar_como(org["cliente"])
    item = problema(catalogo_de_teste["ativa"], catalogo_de_teste["sub_primeiro"])

    serializer, valido = validar(corpo_valido(org, problemas=[item]))

    assert valido, serializer.errors


def test_subitem_obrigatorio_quando_a_categoria_tem_subitens(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    id_bombeamento = categoria("Bombeamento")
    corpo = corpo_valido(org, problemas=[problema(id_bombeamento)])

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert resposta.data["problemas"] == [
        f"Escolha o subitem da categoria {id_bombeamento} (Bombeamento)."
    ]


def test_nulo_aceito_quando_a_categoria_nao_tem_subitem(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, problemas=[chave_de_partida()])

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 201, resposta.data


def test_subitem_informado_em_categoria_sem_subitem_e_recusado(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    id_chave = categoria("Chave de partida")
    id_succao = bombeamento_succao()["id_subcategoria"]
    corpo = corpo_valido(org, problemas=[problema(id_chave, id_succao)])

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert resposta.data["problemas"] == [
        f"A categoria {id_chave} (Chave de partida) não tem subitens; envie id_subcategoria nulo."
    ]


def test_problema_repetido_e_recusado(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    item = bombeamento_succao()
    corpo = corpo_valido(org, problemas=[item, chave_de_partida(), dict(item)])

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert resposta.data["problemas"] == [
        f"Problema repetido na lista: categoria {item['id_categoria']}, "
        f"subitem {item['id_subcategoria']}."
    ]


def test_mesma_categoria_com_subitens_diferentes_nao_e_repeticao(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    id_bombeamento = categoria("Bombeamento")
    itens = [
        problema(id_bombeamento, subitem(id_bombeamento, "Sucção")),
        problema(id_bombeamento, subitem(id_bombeamento, "Falta de pressão")),
    ]

    resposta = postar(cliente, corpo_valido(org, problemas=itens))

    assert resposta.status_code == 201, resposta.data


def test_mais_de_30_problemas_e_recusado(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, problemas=[problema(i) for i in range(1, LIMITE_DE_PROBLEMAS + 2)])

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert resposta.data["problemas"] == [f"Informe no máximo {LIMITE_DE_PROBLEMAS} problemas."]


def test_item_sem_id_categoria_e_recusado(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, problemas=[{"id_subcategoria": None}])

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert "problemas" in resposta.data


# Descrição e necessidade por motivo.


@pytest.mark.parametrize("motivo", ["pos_venda", "digital_farming", "duvidas"])
@pytest.mark.parametrize("valor", ["ausente", None, "", "   "])
def test_descricao_obrigatoria_por_motivo(org, entrar_como, motivo, valor):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, motivo=motivo)
    if valor == "ausente":
        del corpo["descricao_problema"]
    else:
        corpo["descricao_problema"] = valor

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert resposta.data["descricao_problema"] == [f"Obrigatório quando o motivo é {motivo}."]


@pytest.mark.parametrize("motivo", ["entrega_tecnica", "treinamento"])
@pytest.mark.parametrize("valor", ["ausente", None, "", "   "])
def test_necessidade_obrigatoria_por_motivo(org, entrar_como, motivo, valor):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, motivo=motivo)
    if valor == "ausente":
        del corpo["necessidade"]
    else:
        corpo["necessidade"] = valor

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert resposta.data["necessidade"] == [f"Obrigatório quando o motivo é {motivo}."]


@pytest.mark.parametrize(
    ("motivo", "dispensado"),
    [
        ("pos_venda", "necessidade"),
        ("duvidas", "necessidade"),
        ("entrega_tecnica", "descricao_problema"),
        ("treinamento", "descricao_problema"),
    ],
)
def test_campo_de_texto_de_outro_motivo_nao_e_exigido(org, entrar_como, motivo, dispensado):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, motivo=motivo)
    corpo.pop(dispensado, None)

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 201, resposta.data


def test_push_sem_descricao_e_rejeitado(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    payload = corpo_valido(org)
    del payload["descricao_problema"]

    resultado = resultado_unico(enviar(cliente, operacao_criar(payload)))

    assert resultado["resultado"] == "rejeitado"
    assert resultado["erro"]["campos"]["descricao_problema"] == [
        "Obrigatório quando o motivo é pos_venda."
    ]


def test_erros_de_motivo_e_de_origem_vem_juntos(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, cidade="")
    del corpo["descricao_problema"]
    del corpo["problemas"]

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert {"cidade", "descricao_problema", "problemas"} <= set(resposta.data)


# Nº do projeto (BR).


def test_br_com_venda_regular_e_recusado(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, tipo_venda="venda_regular", numero_projeto_br="BR-12345")

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert resposta.data["numero_projeto_br"] == [MENSAGEM_BR_SO_EM_PROJETO]


def test_push_br_com_venda_regular_e_rejeitado(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    payload = corpo_valido(org, tipo_venda="venda_regular", numero_projeto_br="BR-12345")

    resultado = resultado_unico(enviar(cliente, operacao_criar(payload)))

    assert resultado["resultado"] == "rejeitado"
    assert resultado["erro"]["campos"]["numero_projeto_br"] == [MENSAGEM_BR_SO_EM_PROJETO]


def test_br_com_projeto_e_aceito_e_gravado(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, tipo_venda="projeto", numero_projeto_br="BR-12345")

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 201, resposta.data
    detalhe = cliente.get(f"{URL}/{corpo['id_atendimento']}")
    assert detalhe.data["numero_projeto_br"] == "BR-12345"


@pytest.mark.parametrize("tipo_venda", ["projeto", "venda_regular"])
@pytest.mark.parametrize("valor", ["ausente", None, ""])
def test_br_continua_opcional(org, entrar_como, tipo_venda, valor):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, tipo_venda=tipo_venda)
    if valor != "ausente":
        corpo["numero_projeto_br"] = valor

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 201, resposta.data


def test_br_com_mais_de_30_caracteres_e_recusado(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, numero_projeto_br="B" * 31)

    resposta = postar(cliente, corpo)

    assert resposta.status_code == 400
    assert "numero_projeto_br" in resposta.data


# Duplicado no push.


def test_reenvio_com_os_mesmos_problemas_em_outra_ordem_e_duplicado_igual(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    itens = [bombeamento_succao(), chave_de_partida()]
    payload = corpo_valido(org, problemas=itens)
    enviar(cliente, operacao_criar(payload))

    resultado = resultado_unico(
        enviar(cliente, operacao_criar({**payload, "problemas": list(reversed(itens))}))
    )

    assert resultado["resultado"] == "duplicado"
    assert resultado["comparacao"] == "igual"
    assert resultado["status"] == 200


def test_reenvio_com_outros_problemas_e_duplicado_diferente(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    payload = corpo_valido(org, problemas=[bombeamento_succao()])
    enviar(cliente, operacao_criar(payload))

    resultado = resultado_unico(
        enviar(cliente, operacao_criar({**payload, "problemas": [chave_de_partida()]}))
    )

    assert resultado["resultado"] == "duplicado"
    assert resultado["comparacao"] == "diferente"
    assert resultado["status"] == 409
    # O que volta é o que está gravado, não o que foi reenviado.
    assert [p["categoria"] for p in resultado["registro_servidor"]["problemas"]] == ["Bombeamento"]


def test_reenvio_com_um_problema_a_mais_e_duplicado_diferente(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    payload = corpo_valido(org, problemas=[bombeamento_succao()])
    enviar(cliente, operacao_criar(payload))

    resultado = resultado_unico(
        enviar(
            cliente,
            operacao_criar({**payload, "problemas": [bombeamento_succao(), chave_de_partida()]}),
        )
    )

    assert resultado["comparacao"] == "diferente"


# Detalhe e pull.


def test_detalhe_traz_os_problemas_na_ordem_do_catalogo(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    # Enviados fora da ordem: Chave de partida tem ordem 4 e Bombeamento 2, e
    # dentro de Bombeamento Falta de pressão (1) vem antes de Sucção (4).
    id_bombeamento = categoria("Bombeamento")
    itens = [
        chave_de_partida(),
        problema(id_bombeamento, subitem(id_bombeamento, "Sucção")),
        problema(id_bombeamento, subitem(id_bombeamento, "Falta de pressão")),
    ]
    corpo = corpo_valido(org, problemas=itens)
    assert postar(cliente, corpo).status_code == 201

    detalhe = cliente.get(f"{URL}/{corpo['id_atendimento']}")

    assert detalhe.status_code == 200
    assert [(p["categoria"], p["subcategoria"]) for p in detalhe.data["problemas"]] == [
        ("Bombeamento", "Falta de pressão"),
        ("Bombeamento", "Sucção"),
        ("Chave de partida", None),
    ]
    assert set(detalhe.data["problemas"][0]) == {
        "id_categoria",
        "categoria",
        "id_subcategoria",
        "subcategoria",
    }


def test_detalhe_sem_problema_traz_lista_vazia(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, motivo="duvidas")
    assert postar(cliente, corpo).status_code == 201

    detalhe = cliente.get(f"{URL}/{corpo['id_atendimento']}")

    assert detalhe.data["problemas"] == []


def test_detalhe_nao_traz_linha_excluida(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    corpo = corpo_valido(org, problemas=[bombeamento_succao(), chave_de_partida()])
    assert postar(cliente, corpo).status_code == 201
    # Exclusão lógica de uma das linhas, como faria uma reclassificação.
    AtendimentoProblema.objects.filter(
        id_atendimento=corpo["id_atendimento"], id_categoria=categoria("Chave de partida")
    ).update(deletado_em="2026-12-10T12:00:00Z")

    detalhe = cliente.get(f"{URL}/{corpo['id_atendimento']}")

    assert [p["categoria"] for p in detalhe.data["problemas"]] == ["Bombeamento"]


def test_pull_traz_os_problemas_de_cada_atendimento(org, entrar_como):
    cliente = como(entrar_como, org["cliente"])
    com_problema = corpo_valido(org, problemas=[bombeamento_succao()])
    sem_problema = corpo_valido(org, motivo="duvidas")
    for corpo in (com_problema, sem_problema):
        assert postar(cliente, corpo).status_code == 201

    resultado = pull_atendimentos(desde=org["marco"])

    por_id = {i["registro"]["id_atendimento"]: i["registro"] for i in resultado["itens"]}
    assert [p["subcategoria"] for p in por_id[com_problema["id_atendimento"]]["problemas"]] == [
        "Sucção"
    ]
    assert por_id[sem_problema["id_atendimento"]]["problemas"] == []
