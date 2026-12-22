from contextlib import nullcontext

import pytest
from rest_framework.exceptions import NotFound

from apps.relatorios import servicos


class CursorFalso:
    def __init__(self, *, ator=True, pdf=("atendimento-1", " Cliente@exemplo.com ", "11999990000")):
        self.ator = ator
        self.pdf = pdf
        self.envios = set()
        self.resultado = None

    def __enter__(self):
        return self

    def __exit__(self, *args):
        return False

    def execute(self, sql, params=None):
        if "current_setting('app.current_user_id'" in sql:
            self.resultado = ("42",) if self.ator else (None,)
        elif "from relatorio_pdf rp" in sql:
            self.resultado = self.pdf
        elif "select 1 from envio_comunicacao" in sql:
            pdf_id, canal, destinatario = params
            chave = (pdf_id, canal, destinatario.lower())
            self.resultado = (1,) if chave in self.envios else None
        elif "insert into envio_comunicacao" in sql:
            _, pdf_id, canal, destinatario = params
            self.envios.add((pdf_id, canal, destinatario.lower()))
            self.resultado = None
        else:
            self.resultado = None

    def fetchone(self):
        return self.resultado


@pytest.fixture
def cursor_falso(monkeypatch):
    cursor = CursorFalso()
    monkeypatch.setattr(servicos.connection, "cursor", lambda: cursor)
    monkeypatch.setattr(servicos.transaction, "atomic", nullcontext)
    return cursor


def test_agendar_cria_email_e_whatsapp_e_e_idempotente(cursor_falso):
    assert servicos.agendar_envio_relatorio(7) == 2
    assert servicos.agendar_envio_relatorio(7) == 0
    assert cursor_falso.envios == {
        (7, "email", "cliente@exemplo.com"),
        (7, "whatsapp", "11999990000"),
    }


def test_agendar_omite_canais_sem_contato(cursor_falso):
    cursor_falso.pdf = ("atendimento-1", None, " ")

    assert servicos.agendar_envio_relatorio(7) == 0


def test_agendar_exige_ator_para_respeitar_rls(cursor_falso):
    cursor_falso.ator = False

    with pytest.raises(RuntimeError, match="ator definido"):
        servicos.agendar_envio_relatorio(7)


def test_agendar_rejeita_pdf_inexistente(cursor_falso):
    cursor_falso.pdf = None

    with pytest.raises(NotFound, match="PDF de relatório não encontrado"):
        servicos.agendar_envio_relatorio(7)
