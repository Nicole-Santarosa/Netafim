import re
import uuid

import pytest
from rest_framework.test import APIClient

from apps.atendimentos.models import (
    Atendimento,
    AtendimentoCultura,
    Cultura,
    ProblemaCategoria,
    ProblemaSubcategoria,
)

URL = "/api/v1/atendimentos"


class UsuarioDeTeste:
    """Usuário autenticado fictício para o force_authenticate. O usuário real
    virá do módulo de acesso, que ainda não está nesta branch; a view só usa
    pk e is_authenticated, então isto basta."""

    is_authenticated = True

    def __init__(self, pk):
        self.pk = pk


def cliente_autenticado(id_usuario):
    cliente = APIClient()
    cliente.force_authenticate(user=UsuarioDeTeste(id_usuario))
    return cliente


def campos_do_motivo(motivo):
    """Campos que o formulário exige por motivo, já válidos: em pós-venda e
    Digital Farming, um problema do catálogo do próprio motivo e a descrição;
    em dúvidas, a descrição; em entrega técnica e treinamento, a necessidade.

    O problema é a primeira categoria ativa do motivo na carga do banco, com o
    primeiro subitem ativo dela (ou nulo, se ela não tiver). Como a cultura, é
    lido pela conexão da API, então quem chama precisa ter feito o entrar_como
    antes. Para motivo sem regra (ou inválido) devolve um dicionário vazio,
    para o teste que manda motivo errado continuar recebendo o erro do motivo.
    """
    if motivo in ("pos_venda", "digital_farming"):
        categoria = (
            ProblemaCategoria.objects.filter(
                aplicavel_a=motivo, ativa=True, deletado_em__isnull=True
            )
            .order_by("ordem", "id_categoria")
            .first()
        )
        assert categoria is not None, f"o banco de teste precisa de categoria de {motivo}"
        id_subcategoria = (
            ProblemaSubcategoria.objects.filter(
                id_categoria=categoria.id_categoria, ativa=True, deletado_em__isnull=True
            )
            .order_by("ordem", "id_subcategoria")
            .values_list("id_subcategoria", flat=True)
            .first()
        )
        return {
            "descricao_problema": "O equipamento parou de funcionar.",
            "problemas": [
                {"id_categoria": categoria.id_categoria, "id_subcategoria": id_subcategoria}
            ],
        }
    if motivo == "duvidas":
        return {"descricao_problema": "Como programar a irrigação noturna?"}
    if motivo in ("entrega_tecnica", "treinamento"):
        return {"necessidade": "Treinar a equipe da fazenda no novo sistema."}
    return {}


def corpo_valido(mundo, **extras):
    """Corpo mínimo de um pedido de cliente final, com UUID novo. Traz os
    campos que o formulário exige nessa origem (distribuidor, cidade, fazenda,
    tipo de venda e uma cultura) e os do motivo (campos_do_motivo; o motivo
    padrão é pos_venda, ou o que vier nos extras). A cultura e o problema são
    lidos do banco, então quem chama precisa ter feito o entrar_como antes."""
    corpo = {
        "id_atendimento": str(uuid.uuid4()),
        "origem": "cliente_final",
        "motivo": "pos_venda",
        "id_cliente": mundo["id_cliente"],
        "id_distribuidor_origem": mundo["id_distribuidor"],
        "cidade": "Ribeirão Preto",
        "nome_fazenda_informado": "Fazenda Santa Rita",
        # Obrigatório em todo atendimento (decisão da Netafim de 18/11/2026).
        "tipo_venda": "projeto",
        "culturas": [duas_culturas_ativas()[0][0]],
        "contato_solicitante": "11999990000",
    }
    corpo.update(campos_do_motivo(extras.get("motivo", corpo["motivo"])))
    corpo.update(extras)
    return corpo


@pytest.mark.django_db
def test_pedido_valido_devolve_201_com_protocolo(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])

    resposta = cliente_autenticado(mundo["id_usuario_cliente"]).post(
        URL, corpo_valido(mundo), format="json"
    )

    assert resposta.status_code == 201
    assert re.fullmatch(r"OS-\d{4,}", resposta.data["numero_protocolo"])
    assert resposta.data["status"] == "aberto"
    assert resposta.data["versao"] == 1


@pytest.mark.django_db
def test_origem_fora_da_lista_devolve_400_no_campo(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])

    resposta = cliente_autenticado(mundo["id_usuario_cliente"]).post(
        URL, corpo_valido(mundo, origem="invalida"), format="json"
    )

    assert resposta.status_code == 400
    assert "origem" in resposta.data


@pytest.mark.django_db
def test_sem_autenticacao_nao_grava(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])
    corpo = corpo_valido(mundo)

    resposta = APIClient().post(URL, corpo, format="json")

    assert resposta.status_code in (401, 403)
    assert not Atendimento.objects.filter(id_atendimento=corpo["id_atendimento"]).exists()


@pytest.mark.django_db
def test_id_solicitante_forjado_no_corpo_e_ignorado(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])
    corpo = corpo_valido(mundo, id_solicitante=mundo["id_usuario_cliente"] + 1)

    resposta = cliente_autenticado(mundo["id_usuario_cliente"]).post(URL, corpo, format="json")

    assert resposta.status_code == 201
    atendimento = Atendimento.objects.get(id_atendimento=corpo["id_atendimento"])
    assert atendimento.id_solicitante == mundo["id_usuario_cliente"]


@pytest.mark.django_db
def test_id_repetido_devolve_409_duplicado(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])
    cliente = cliente_autenticado(mundo["id_usuario_cliente"])
    corpo = corpo_valido(mundo)
    assert cliente.post(URL, corpo, format="json").status_code == 201

    resposta = cliente.post(URL, corpo, format="json")

    assert resposta.status_code == 409
    assert resposta.data["codigo"] == "duplicado"


@pytest.mark.django_db
def test_cliente_de_outra_empresa_devolve_403(mundo, conexao_admin, entrar_como):
    # Cria uma segunda empresa pela conexão de administrador, com sufixo
    # aleatório para não colidir com execuções anteriores.
    sufixo = uuid.uuid4().hex[:8]
    with conexao_admin.cursor() as cur:
        cur.execute(
            "insert into cliente (nome, id_distribuidor) values (%s, %s) returning id_cliente",
            (f"Outro Cliente {sufixo}", mundo["id_distribuidor"]),
        )
        id_outro_cliente = cur.fetchone()[0]
    conexao_admin.commit()

    entrar_como(mundo["id_usuario_cliente"])

    resposta = cliente_autenticado(mundo["id_usuario_cliente"]).post(
        URL, corpo_valido(mundo, id_cliente=id_outro_cliente), format="json"
    )

    assert resposta.status_code == 403
    assert resposta.data["codigo"] == "sem_permissao"


@pytest.mark.django_db
def test_distribuidor_de_origem_inexistente_devolve_422(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])
    # Id muito acima de qualquer distribuidor real: o banco recusa pela chave
    # estrangeira e o tradutor responde 422.
    corpo = corpo_valido(mundo, id_distribuidor_origem=2_000_000_000)

    resposta = cliente_autenticado(mundo["id_usuario_cliente"]).post(URL, corpo, format="json")

    assert resposta.status_code == 422
    assert resposta.data["codigo"] == "referencia_invalida"
    assert not Atendimento.objects.filter(id_atendimento=corpo["id_atendimento"]).exists()


def duas_culturas_ativas():
    """Duas culturas dos dados iniciais do banco, como lista de (id, nome).
    Lidas pela conexão da API, que enxerga o catálogo inteiro para usuário
    ativo (por isso o entrar_como vem antes)."""
    culturas = list(
        Cultura.objects.filter(deletado_em__isnull=True)
        .order_by("id_cultura")
        .values_list("id_cultura", "nome")[:2]
    )
    assert len(culturas) == 2, "o banco de teste precisa ter ao menos duas culturas"
    return culturas


@pytest.mark.django_db
def test_abre_com_duas_culturas_que_aparecem_no_detalhe(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])
    culturas = duas_culturas_ativas()
    cliente = cliente_autenticado(mundo["id_usuario_cliente"])
    # Enviadas em ordem decrescente de id, para mostrar que a ordem do detalhe
    # é a do nome e não a do envio.
    corpo = corpo_valido(mundo, culturas=[i for i, _ in reversed(culturas)])

    resposta = cliente.post(URL, corpo, format="json")
    detalhe = cliente.get(f"{URL}/{corpo['id_atendimento']}")

    assert resposta.status_code == 201
    assert detalhe.status_code == 200
    assert detalhe.data["culturas"] == [
        {"id_cultura": i, "nome": n} for i, n in sorted(culturas, key=lambda c: c[1])
    ]


@pytest.mark.django_db
def test_cultura_repetida_devolve_400_no_campo_culturas(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])
    (id_cultura, _), _ = duas_culturas_ativas()
    corpo = corpo_valido(mundo, culturas=[id_cultura, id_cultura])

    resposta = cliente_autenticado(mundo["id_usuario_cliente"]).post(URL, corpo, format="json")

    assert resposta.status_code == 400
    assert "culturas" in resposta.data
    assert not Atendimento.objects.filter(id_atendimento=corpo["id_atendimento"]).exists()


@pytest.mark.django_db
def test_cultura_inexistente_ou_excluida_devolve_400_no_campo_culturas(
    mundo, cultura_excluida, entrar_como
):
    # A cultura excluída vem da fixture cultura_excluida (conftest.py), que a
    # grava pela conexão de administrador e a apaga no fim, mesmo se o teste
    # falhar, para não acumular linhas no banco de teste.
    id_excluida = cultura_excluida

    entrar_como(mundo["id_usuario_cliente"])
    cliente = cliente_autenticado(mundo["id_usuario_cliente"])

    # Id muito acima de qualquer cultura real e o id da cultura excluída.
    for id_cultura in (2_000_000_000, id_excluida):
        corpo = corpo_valido(mundo, culturas=[id_cultura])
        resposta = cliente.post(URL, corpo, format="json")

        assert resposta.status_code == 400
        assert "culturas" in resposta.data
        assert not Atendimento.objects.filter(id_atendimento=corpo["id_atendimento"]).exists()


@pytest.mark.django_db
def test_abertura_com_uma_cultura_devolve_a_resposta_de_sempre(mundo, entrar_como):
    # Antes este teste abria sem cultura. Agora a cultura é obrigatória (o caso
    # sem cultura está em test_abertura_obrigatorios.py), então ele confere que,
    # com uma cultura só, a resposta segue com os mesmos campos e grava um vínculo.
    entrar_como(mundo["id_usuario_cliente"])
    cliente = cliente_autenticado(mundo["id_usuario_cliente"])
    corpo = corpo_valido(mundo)

    resposta = cliente.post(URL, corpo, format="json")

    # Os campos do AtendimentoCriadoSerializer, sem nada a mais.
    assert resposta.status_code == 201
    assert set(resposta.data) == {
        "id_atendimento",
        "numero_protocolo",
        "status",
        "prioridade",
        "versao",
        "sync_seq",
        "data_abertura",
    }
    assert AtendimentoCultura.objects.filter(id_atendimento=corpo["id_atendimento"]).count() == 1
    assert [
        c["id_cultura"] for c in cliente.get(f"{URL}/{corpo['id_atendimento']}").data["culturas"]
    ] == corpo["culturas"]


@pytest.mark.django_db
@pytest.mark.parametrize(
    "campo",
    ["situacao_projeto", "estado_projeto", "tipo_venda", "tipo_atendimento", "area_setor"],
)
def test_texto_vazio_em_campo_de_lista_devolve_400_no_campo(mundo, entrar_como, campo):
    entrar_como(mundo["id_usuario_cliente"])

    corpo = corpo_valido(mundo, **{campo: ""})

    resposta = cliente_autenticado(mundo["id_usuario_cliente"]).post(URL, corpo, format="json")

    # 400 de validação apontando o campo, e não o 422 do CHECK do banco.
    assert resposta.status_code == 400
    assert campo in resposta.data
    assert not Atendimento.objects.filter(id_atendimento=corpo["id_atendimento"]).exists()
