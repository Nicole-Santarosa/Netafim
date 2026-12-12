"""Duas requisições simultâneas com o mesmo UUID.

A fixture ``banco`` dá um banco por teste com transações reais (sem a transação revertida do
``django_db``), então cada thread usa a própria conexão. Para a corrida não depender de sorte, a
conexão de apoio trava a tabela contra escrita e só a libera quando as duas requisições estão
paradas esperando: nenhuma delas viu o registro da outra antes de começar.
"""

import threading
import time

import pytest
from django.db import connections

from apps.relatorios.tests.test_relatorio_api import (
    FOTO,
    PNG,
    assinar,
    criar_relatorio,
    enviar_arquivo,
    metadados_foto,
)


def ao_mesmo_tempo(banco_sql, tabela, *chamadas):
    resultados = [None] * len(chamadas)

    def executar(indice, chamada):
        try:
            resultados[indice] = chamada()
        except BaseException as erro:  # devolvido ao teste, que falha com ele
            resultados[indice] = erro
        finally:
            connections.close_all()

    threads = [threading.Thread(target=executar, args=item) for item in enumerate(chamadas)]
    banco_sql.executar("begin")
    try:
        banco_sql.executar(f"lock table {tabela} in exclusive mode")
        for thread in threads:
            thread.start()
        limite = time.monotonic() + 15
        while banco_sql.um(
            "select count(*) from pg_locks l join pg_database d on d.oid = l.database"
            " where d.datname = current_database() and not l.granted"
        ) < len(chamadas):
            assert time.monotonic() < limite, f"as requisições não chegaram a esperar: {resultados}"
            time.sleep(0.05)
    finally:
        banco_sql.executar("commit")
        for thread in threads:
            if thread.ident is not None:
                thread.join(timeout=30)

    assert not any(thread.is_alive() for thread in threads)
    for resultado in resultados:
        if isinstance(resultado, BaseException):
            raise resultado
    return resultados


@pytest.mark.parametrize(
    ("segunda_etapa", "esperado"),
    [("constatacao", [200, 201]), ("atividade", [201, 409])],
)
def test_metadados_simultaneos_criam_uma_evidencia_so(
    como, tecnico, atendimento, banco_sql, segunda_etapa, esperado
):
    url = f"/api/v1/atendimentos/{atendimento}/evidencias"
    meta = metadados_foto()
    corpos = [meta, {**meta, "etapa": segunda_etapa}]
    apis = [como(tecnico), como(tecnico)]

    respostas = ao_mesmo_tempo(
        banco_sql,
        "evidencia",
        *(
            lambda api=api, corpo=corpo: api.post(url, corpo, format="json")
            for api, corpo in zip(apis, corpos, strict=True)
        ),
    )

    assert sorted(r.status_code for r in respostas) == esperado
    assert banco_sql.um("select count(*) from evidencia") == 1


@pytest.mark.parametrize(
    ("segundo_tipo", "esperado"),
    [("cliente", [200, 201]), ("especialista", [201, 409])],
)
def test_assinaturas_simultaneas_criam_uma_so(
    como, tecnico, atendimento, banco_sql, _armazenamento_temporario, segundo_tipo, esperado
):
    criar_relatorio(como(tecnico), atendimento, tecnico)
    ident = "0b9f6f3e-6a3a-4d8e-9a55-5f0f2f1d7c11"
    apis = [como(tecnico), como(tecnico)]

    respostas = ao_mesmo_tempo(
        banco_sql,
        "assinatura",
        *(
            lambda api=api, tipo=tipo: assinar(
                api, atendimento, tipo, imagem=PNG, forma="desenho", ident=ident
            )[0]
            for api, tipo in zip(apis, ["cliente", segundo_tipo], strict=True)
        ),
    )

    assert sorted(r.status_code for r in respostas) == esperado
    assert banco_sql.um("select count(*) from assinatura") == 1
    chave = banco_sql.um("select storage_key from assinatura")
    assert (_armazenamento_temporario / chave).read_bytes() == PNG


def preparar_envio_duplo(como, tecnico, atendimento):
    meta = metadados_foto()
    url = f"/api/v1/atendimentos/{atendimento}/evidencias"
    assert como(tecnico).post(url, meta, format="json").status_code == 201
    apis = [como(tecnico), como(tecnico)]
    for api in apis:
        api.raise_request_exception = False
    return [lambda api=api: enviar_arquivo(api, meta["id_evidencia"], FOTO) for api in apis]


def test_envios_simultaneos_do_mesmo_arquivo(
    como, tecnico, atendimento, banco_sql, _armazenamento_temporario
):
    envios = preparar_envio_duplo(como, tecnico, atendimento)

    respostas = ao_mesmo_tempo(banco_sql, "evidencia", *envios)

    assert [r.status_code for r in respostas] == [200, 200]
    chave, situacao = banco_sql.um("select storage_key, status_upload from evidencia")
    assert situacao == "enviado"
    assert (_armazenamento_temporario / chave).read_bytes() == FOTO


def test_limpeza_de_um_envio_que_falhou_nao_apaga_o_arquivo_do_outro(
    como, tecnico, atendimento, banco_sql, _armazenamento_temporario
):
    envios = preparar_envio_duplo(como, tecnico, atendimento)
    # Só o primeiro commit falha (a sequência não volta atrás no rollback).
    banco_sql.executar("create sequence seq_teste_falha")
    banco_sql.executar(
        "create function fn_teste_falha_uma_vez() returns trigger language plpgsql"
        " security definer set search_path = public, pg_temp as $$ begin"
        " if nextval('seq_teste_falha') = 1 then raise exception 'falha simulada'; end if;"
        " return null; end $$"
    )
    banco_sql.executar(
        "create constraint trigger trg_teste_commit after update on evidencia deferrable"
        " initially deferred for each row execute function fn_teste_falha_uma_vez()"
    )

    respostas = ao_mesmo_tempo(banco_sql, "evidencia", *envios)

    assert sorted(r.status_code for r in respostas) == [200, 500]
    chave, situacao = banco_sql.um("select storage_key, status_upload from evidencia")
    assert situacao == "enviado"
    assert (_armazenamento_temporario / chave).read_bytes() == FOTO
