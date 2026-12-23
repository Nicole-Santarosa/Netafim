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

from apps.relatorios import pdf
from apps.relatorios.tests.test_pdf_relatorio import (
    FOTO as FOTO_REAL,
)
from apps.relatorios.tests.test_pdf_relatorio import (
    finalizar,
    preencher,
    url_pdf,
)
from apps.relatorios.tests.test_relatorio_api import (
    FOTO,
    PNG,
    assinar,
    criar_relatorio,
    enviar_arquivo,
    metadados_foto,
)
from apps.relatorios.tests.test_responsavel import atualizar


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


# --------------------------------------------------------------------------- ordem das travas
# Quem salva ou finaliza trava a linha do relatório; quem gera o PDF usa a trava do relatório e, ao
# inserir em relatorio_pdf, precisa da mesma linha por causa da chave estrangeira. Se cada fluxo
# pegar as duas numa ordem, um espera o outro e o PostgreSQL derruba uma das requisições.
def _preparar_leitura(como, tecnico, netafim_admin, atendimento, banco_sql):
    api = como(tecnico)
    preencher(api, atendimento, tecnico)
    finalizado = finalizar(api, atendimento)
    # O nome novo muda o que o PDF mostra sem passar pela API: a próxima leitura gera outro.
    banco_sql.executar(
        "update usuario set nome = 'Nome corrigido' where id_usuario = %s", tecnico.pk
    )
    return finalizado, lambda: api.get(url_pdf(atendimento)), 200


def _preparar_assinatura(como, tecnico, netafim_admin, atendimento, banco_sql):
    api = como(tecnico)
    preencher(api, atendimento, tecnico)
    admin_api = como(netafim_admin)
    # A versão nova libera outra assinatura do cliente (o banco aceita uma ativa por versão).
    alterado = atualizar(
        admin_api, atendimento, finalizar(api, atendimento), conclusao_visita="Segunda visita"
    )
    assert alterado.status_code == 200, alterado.data
    return alterado, lambda: assinar(admin_api, atendimento, "cliente")[0], 201


def _preparar_arquivo(como, tecnico, netafim_admin, atendimento, banco_sql):
    api = como(tecnico)
    id_evidencia = preencher(api, atendimento, tecnico, enviar_foto=False)
    finalizado = finalizar(api, atendimento)
    return finalizado, lambda: enviar_arquivo(api, id_evidencia, FOTO_REAL), 200


@pytest.mark.parametrize("quem_trava_o_relatorio", ["salvar", "finalizar"])
@pytest.mark.parametrize(
    "preparar",
    [_preparar_leitura, _preparar_assinatura, _preparar_arquivo],
    ids=["leitura", "assinatura", "arquivo"],
)
def test_gerar_o_pdf_e_alterar_o_relatorio_ao_mesmo_tempo_nao_trava(
    como,
    tecnico,
    netafim_admin,
    atendimento,
    banco_sql,
    monkeypatch,
    caplog,
    preparar,
    quem_trava_o_relatorio,
):
    relatorio, gerar, esperado = preparar(como, tecnico, netafim_admin, atendimento, banco_sql)
    api_que_altera = como(netafim_admin)
    api_que_altera.raise_request_exception = False

    def alterar():
        if quem_trava_o_relatorio == "salvar":
            return atualizar(
                api_que_altera, atendimento, relatorio, conclusao_visita="Texto novo do admin"
            )
        return api_que_altera.post(f"/api/v1/atendimentos/{atendimento}/relatorio/finalizar")

    # A geração para dentro do desenho do PDF, já com a trava dele e antes do insert, até a outra
    # requisição ficar esperando uma trava. Assim a corrida acontece sempre na mesma ordem.
    gerando, pode_inserir = threading.Event(), threading.Event()
    montar_original = pdf.montar_pdf

    def montar_e_esperar(dados, ler_arquivo):
        conteudo = montar_original(dados, ler_arquivo)
        if not gerando.is_set():
            gerando.set()
            assert pode_inserir.wait(timeout=20)
        return conteudo

    monkeypatch.setattr(pdf, "montar_pdf", montar_e_esperar)
    respostas = {}

    def executar(nome, chamada):
        try:
            respostas[nome] = chamada()
        except BaseException as erro:  # devolvido ao teste, que falha com ele
            respostas[nome] = erro
        finally:
            connections.close_all()

    threads = [
        threading.Thread(target=executar, args=("gerar", gerar)),
        threading.Thread(target=executar, args=("alterar", alterar)),
    ]
    try:
        threads[0].start()
        assert gerando.wait(timeout=20), respostas
        threads[1].start()
        limite = time.monotonic() + 15
        while not banco_sql.um(
            "select count(*) from pg_locks l join pg_database d on d.oid = l.database"
            " where d.datname = current_database() and not l.granted"
        ):
            assert time.monotonic() < limite, f"a alteração não chegou a esperar: {respostas}"
            time.sleep(0.02)
    finally:
        pode_inserir.set()
        for thread in threads:
            if thread.ident is not None:
                thread.join(timeout=30)

    assert not any(thread.is_alive() for thread in threads)
    assert "deadlock detected" not in caplog.text
    assert {nome: getattr(r, "status_code", r) for nome, r in respostas.items()} == {
        "gerar": esperado,
        "alterar": 200,
    }
