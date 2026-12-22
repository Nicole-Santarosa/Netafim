import re
import uuid
from contextlib import nullcontext
from types import SimpleNamespace

import pytest
from django.db import IntegrityError, transaction

from apps.atendimentos import servicos
from apps.atendimentos.models import Atendimento, Status
from apps.atendimentos.servicos import abrir_atendimento
from apps.notificacoes.models import TipoNotificacao


def dados_basicos(mundo, **extras):
    """Monta os dados mínimos de um pedido de cliente final, com UUID novo.
    Os extras entram por cima, para cada teste acrescentar o que precisa."""
    dados = {
        "id_atendimento": uuid.uuid4(),
        "origem": "cliente_final",
        "motivo": "pos_venda",
        "id_cliente": mundo["id_cliente"],
        "contato_solicitante": "11999990000",
    }
    dados.update(extras)
    return dados


@pytest.mark.django_db
def test_abre_atendimento_com_o_que_o_banco_preenche(mundo, entrar_como):
    # O banco precisa saber quem está agindo antes de qualquer consulta.
    entrar_como(mundo["id_usuario_cliente"])

    atendimento = abrir_atendimento(mundo["id_usuario_cliente"], dados_basicos(mundo))

    assert re.fullmatch(r"OS-\d{4,}", atendimento.numero_protocolo)
    assert atendimento.status == "aberto"
    assert atendimento.versao == 1
    assert atendimento.sync_seq is not None
    assert atendimento.id_solicitante == mundo["id_usuario_cliente"]


@pytest.mark.django_db
def test_ignora_status_e_protocolo_enviados(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])

    # Se o status "concluido" chegasse ao banco, o gatilho recusaria o INSERT.
    # Como o serviço descarta a chave, o atendimento nasce aberto.
    atendimento = abrir_atendimento(
        mundo["id_usuario_cliente"],
        dados_basicos(mundo, status="concluido", numero_protocolo="X"),
    )

    assert atendimento.status == "aberto"
    assert atendimento.numero_protocolo != "X"
    assert re.fullmatch(r"OS-\d{4,}", atendimento.numero_protocolo)


@pytest.mark.django_db
def test_solicitante_e_sempre_o_do_argumento(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])

    # Um id diferente do usuário logado chega escondido nos dados, como se
    # alguém quisesse abrir o atendimento em nome de outra pessoa.
    outro_id = mundo["id_usuario_cliente"] + 1
    atendimento = abrir_atendimento(
        mundo["id_usuario_cliente"], dados_basicos(mundo, id_solicitante=outro_id)
    )

    # O serviço ignora o valor dos dados e usa o id do argumento.
    assert atendimento.id_solicitante == mundo["id_usuario_cliente"]


@pytest.mark.django_db
def test_grava_o_distribuidor_de_origem_informado(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])

    atendimento = abrir_atendimento(
        mundo["id_usuario_cliente"],
        dados_basicos(mundo, id_distribuidor_origem=mundo["id_distribuidor"]),
    )

    assert atendimento.id_distribuidor_origem == mundo["id_distribuidor"]


@pytest.mark.django_db
def test_id_repetido_levanta_erro_do_banco(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])
    dados = dados_basicos(mundo)
    abrir_atendimento(mundo["id_usuario_cliente"], dados)

    # O atomic isola o erro num savepoint, para a transação do teste continuar
    # utilizável depois da falha.
    with pytest.raises(IntegrityError), transaction.atomic():
        abrir_atendimento(mundo["id_usuario_cliente"], dados)


@pytest.mark.django_db
def test_falha_no_vinculo_de_cultura_desfaz_o_atendimento(mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])
    # Chama o serviço direto, sem o serializer, com um id de cultura que não
    # existe: o INSERT do vínculo falha na chave estrangeira.
    dados = dados_basicos(mundo, culturas=[2_000_000_000])

    with pytest.raises(IntegrityError):
        abrir_atendimento(mundo["id_usuario_cliente"], dados)

    # O atomic do serviço desfez também o INSERT do atendimento.
    assert not Atendimento.objects.filter(id_atendimento=dados["id_atendimento"]).exists()


def test_resolucao_notifica_avaliacao_pendente(monkeypatch):
    anterior = type("AtendimentoAnterior", (), {"status": "em_atendimento", "id_solicitante": 73})()
    atualizado = object()
    consulta = type(
        "Consulta",
        (),
        {
            "first": lambda self: anterior,
            "filter": lambda self, **kwargs: self,
            "update": lambda self, **kwargs: 1,
        },
    )()
    manager = type(
        "Manager",
        (),
        {
            "filter": lambda self, **kwargs: consulta,
            "get": lambda self, **kwargs: atualizado,
        },
    )()
    chamadas = []

    def envio(*args):
        chamadas.append(args)

    monkeypatch.setattr(servicos.Atendimento, "objects", manager)
    monkeypatch.setattr(servicos.notificacoes, "criar_notificacao", envio)

    resultado = servicos.atualizar_atendimento("id", 4, {"status": Status.RESOLVIDO})

    assert resultado is atualizado
    assert chamadas == [(73, TipoNotificacao.AVALIACAO_PENDENTE, "id")]


def test_falha_ao_notificar_nao_impede_resolucao(monkeypatch):
    anterior = type("AtendimentoAnterior", (), {"status": "em_atendimento", "id_solicitante": 73})()
    atualizado = object()
    consulta = type(
        "Consulta",
        (),
        {
            "first": lambda self: anterior,
            "filter": lambda self, **kwargs: self,
            "update": lambda self, **kwargs: 1,
        },
    )()
    manager = type(
        "Manager",
        (),
        {
            "filter": lambda self, **kwargs: consulta,
            "get": lambda self, **kwargs: atualizado,
        },
    )()
    monkeypatch.setattr(servicos.Atendimento, "objects", manager)
    monkeypatch.setattr(
        servicos.notificacoes,
        "criar_notificacao",
        lambda *args: (_ for _ in ()).throw(RuntimeError("indisponível")),
    )

    assert servicos.atualizar_atendimento("id", 4, {"status": Status.RESOLVIDO}) is atualizado


def test_atribuicao_notifica_novo_tecnico(monkeypatch):
    anterior = SimpleNamespace(status="destinado", id_solicitante=73, id_tecnico_responsavel=None)
    atualizado = object()
    consulta = type(
        "Consulta",
        (),
        {
            "first": lambda self: anterior,
            "filter": lambda self, **kwargs: self,
            "update": lambda self, **kwargs: 1,
        },
    )()
    manager = type(
        "Manager",
        (),
        {
            "filter": lambda self, **kwargs: consulta,
            "get": lambda self, **kwargs: atualizado,
        },
    )()
    chamadas = []
    monkeypatch.setattr(servicos.Atendimento, "objects", manager)
    monkeypatch.setattr(
        servicos.notificacoes, "criar_notificacao", lambda *args: chamadas.append(args)
    )

    servicos.atualizar_atendimento("id", 4, {"id_tecnico_responsavel": 81})

    assert chamadas == [(81, TipoNotificacao.ATRIBUIDO, "id")]


def test_abertura_notifica_administradores(monkeypatch):
    atendimento = SimpleNamespace(id_atendimento="id", refresh_from_db=lambda: None)
    manager = type("Manager", (), {"create": lambda self, **kwargs: atendimento})()
    cursor = type(
        "Cursor",
        (),
        {
            "__enter__": lambda self: self,
            "__exit__": lambda self, *args: None,
            "execute": lambda self, *args: None,
            "fetchall": lambda self: [(14,), (15,)],
        },
    )()
    chamadas = []
    monkeypatch.setattr(servicos.transaction, "atomic", nullcontext)
    monkeypatch.setattr(servicos.Atendimento, "objects", manager)
    monkeypatch.setattr(servicos.connection, "cursor", lambda: cursor)
    monkeypatch.setattr(
        servicos.notificacoes, "criar_notificacao", lambda *args: chamadas.append(args)
    )

    resultado = servicos.abrir_atendimento(73, {"id_atendimento": "id"})

    assert resultado is atendimento
    assert chamadas == [
        (14, TipoNotificacao.NOVO_ATENDIMENTO, "id"),
        (15, TipoNotificacao.NOVO_ATENDIMENTO, "id"),
    ]


@pytest.mark.django_db
def test_falha_consulta_administradores_nao_aborta_abertura(monkeypatch, mundo, entrar_como):
    entrar_como(mundo["id_usuario_cliente"])
    dados = dados_basicos(mundo)
    cursor_original = servicos.connection.cursor

    class CursorComFalhaNaConsulta:
        def __init__(self, cursor):
            self.cursor = cursor

        def __enter__(self):
            self.cursor.__enter__()
            return self

        def __exit__(self, *args):
            return self.cursor.__exit__(*args)

        def execute(self, sql, params=None):
            if "public.app_admins_netafim_ativos()" in sql:
                return self.cursor.execute("select 1 / 0")
            return self.cursor.execute(sql, params)

        def __getattr__(self, nome):
            return getattr(self.cursor, nome)

    monkeypatch.setattr(
        servicos.connection,
        "cursor",
        lambda *args, **kwargs: CursorComFalhaNaConsulta(cursor_original(*args, **kwargs)),
    )

    atendimento = abrir_atendimento(mundo["id_usuario_cliente"], dados)

    assert atendimento.id_atendimento == dados["id_atendimento"]
    assert Atendimento.objects.filter(id_atendimento=dados["id_atendimento"]).exists()
