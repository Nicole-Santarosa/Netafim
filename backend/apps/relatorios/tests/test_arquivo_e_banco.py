"""Arquivo e banco não podem divergir: falha na gravação, no banco ou no commit."""

from pathlib import Path

import pytest
from django.core.files.storage import FileSystemStorage
from django.db import DatabaseError

from apps.relatorios.tests.test_relatorio_api import (
    FOTO,
    PNG,
    assinar,
    criar_relatorio,
    enviar_arquivo,
    metadados_foto,
)

# Gatilhos só do teste, para o banco falhar DEPOIS que o arquivo já foi gravado.
FUNCAO_QUE_FALHA = """
create function fn_teste_falha() returns trigger language plpgsql as $$
begin raise exception 'falha simulada' using errcode = '23514'; end $$
"""


def arquivos(pasta) -> list[Path]:
    return [p for p in Path(pasta).rglob("*") if p.is_file()]


def falhar_na_escrita(monkeypatch):
    """O armazenamento escreve um pedaço do arquivo e falha (disco cheio)."""

    def _save(storage, nome, conteudo):
        caminho = Path(storage.path(nome))
        caminho.parent.mkdir(parents=True, exist_ok=True)
        caminho.write_bytes(b"pela metade")
        raise OSError("disco cheio")

    monkeypatch.setattr(FileSystemStorage, "_save", _save)


@pytest.fixture
def evidencia(como, tecnico, atendimento):
    api = como(tecnico)
    meta = metadados_foto()
    url = f"/api/v1/atendimentos/{atendimento}/evidencias"
    assert api.post(url, meta, format="json").status_code == 201
    return meta["id_evidencia"]


def situacao(banco_sql, id_evidencia):
    return banco_sql.um(
        "select status_upload || ':' || tentativas_upload from evidencia where id_evidencia = %s",
        id_evidencia,
    )


def test_falha_na_gravacao_da_evidencia_nao_deixa_arquivo_nem_marca_enviado(
    como, tecnico, evidencia, banco_sql, monkeypatch, _armazenamento_temporario
):
    api = como(tecnico)
    with monkeypatch.context() as m:
        falhar_na_escrita(m)
        with pytest.raises(OSError, match="disco cheio"):
            enviar_arquivo(api, evidencia, FOTO)

    assert situacao(banco_sql, evidencia) == "pendente:0"
    assert arquivos(_armazenamento_temporario) == []
    assert enviar_arquivo(api, evidencia, FOTO).status_code == 200
    assert len(arquivos(_armazenamento_temporario)) == 1


def test_erro_do_banco_depois_da_gravacao_apaga_o_arquivo(
    como, tecnico, evidencia, banco_sql, _armazenamento_temporario
):
    banco_sql.executar(FUNCAO_QUE_FALHA)
    banco_sql.executar(
        "create trigger trg_teste_falha before update on evidencia for each row"
        " when (new.status_upload = 'enviado') execute function fn_teste_falha()"
    )
    api = como(tecnico)

    resposta = enviar_arquivo(api, evidencia, FOTO)

    assert resposta.status_code == 422
    assert situacao(banco_sql, evidencia) == "pendente:0"
    assert arquivos(_armazenamento_temporario) == []

    banco_sql.executar("drop trigger trg_teste_falha on evidencia")
    assert enviar_arquivo(api, evidencia, FOTO).status_code == 200


def test_falha_no_commit_da_evidencia_apaga_o_arquivo(
    como, tecnico, evidencia, banco_sql, _armazenamento_temporario
):
    banco_sql.executar(FUNCAO_QUE_FALHA)
    banco_sql.executar(
        "create constraint trigger trg_teste_commit after update on evidencia"
        " deferrable initially deferred for each row execute function fn_teste_falha()"
    )

    with pytest.raises(DatabaseError, match="falha simulada"):
        enviar_arquivo(como(tecnico), evidencia, FOTO)

    assert situacao(banco_sql, evidencia) == "pendente:0"
    assert arquivos(_armazenamento_temporario) == []


def total_de_assinaturas(banco_sql):
    return banco_sql.um("select count(*) from assinatura")


def test_falha_na_gravacao_da_assinatura_nao_deixa_registro_nem_arquivo(
    como, tecnico, atendimento, banco_sql, monkeypatch, _armazenamento_temporario
):
    api = como(tecnico)
    criar_relatorio(api, atendimento, tecnico)
    with monkeypatch.context() as m:
        falhar_na_escrita(m)
        with pytest.raises(OSError, match="disco cheio"):
            assinar(api, atendimento, "cliente", imagem=PNG, forma="desenho")

    assert total_de_assinaturas(banco_sql) == 0
    assert arquivos(_armazenamento_temporario) == []
    assert assinar(api, atendimento, "cliente", imagem=PNG, forma="desenho")[0].status_code == 201


def test_falha_no_commit_da_assinatura_apaga_a_imagem(
    como, tecnico, atendimento, banco_sql, _armazenamento_temporario
):
    api = como(tecnico)
    criar_relatorio(api, atendimento, tecnico)
    banco_sql.executar(FUNCAO_QUE_FALHA)
    banco_sql.executar(
        "create constraint trigger trg_teste_commit after insert on assinatura"
        " deferrable initially deferred for each row execute function fn_teste_falha()"
    )

    with pytest.raises(DatabaseError, match="falha simulada"):
        assinar(api, atendimento, "cliente", imagem=PNG, forma="desenho")

    assert total_de_assinaturas(banco_sql) == 0
    assert arquivos(_armazenamento_temporario) == []
