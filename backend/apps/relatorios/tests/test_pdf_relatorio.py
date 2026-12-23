"""PDF do relatório gerado pelo servidor, contra o PostgreSQL real (RLS e gatilhos).

Cenário: o mesmo atendimento de Dúvidas de test_relatorio_api. O PDF sai quando o relatório é
finalizado e todos os arquivos das evidências chegaram. Cada PDF é identificado pela versão do
relatório e por uma impressão do que ele mostra, então a mesma versão pode ter mais de um.
"""

import hashlib
import io
import json
import logging
import re
from urllib.parse import urlencode, urlsplit
from uuid import uuid4

import pytest
from django.core import signing
from django.db import transaction
from PIL import Image
from rest_framework.exceptions import NotFound

from apps.contas import contexto
from apps.contas.constantes import NivelPerfil, TipoOrganizacao
from apps.relatorios import armazenamento, pdf, servicos
from apps.relatorios.sinais import pdf_do_relatorio_gerado
from apps.relatorios.tests.test_relatorio_api import (
    assinar,
    criar_relatorio,
    enviar_arquivo,
    metadados_foto,
    trocar_tecnico,
    url_relatorio,
)
from apps.relatorios.tests.test_responsavel import atualizar, especialistas


def _imagem(formato: str, cor: str, tamanho=(2400, 1800)) -> bytes:
    saida = io.BytesIO()
    Image.new("RGB", tamanho, cor).save(saida, formato)
    return saida.getvalue()


FOTO = _imagem("JPEG", "green")
DESENHO = _imagem("PNG", "white", (600, 200))
# Diferente do desenho do cliente: o PDF guarda uma vez só duas imagens iguais.
DESENHO_DO_ESPECIALISTA = _imagem("PNG", "yellow", (600, 200))


# Hash de 64 caracteres que não pertence a arquivo nenhum: os testes de link que usam este valor
# são barrados antes de o hash ser comparado, pela chave ou pelo token.
HASH_QUALQUER = "0" * 64


def url_pdf(id_atendimento):
    return f"{url_relatorio(id_atendimento)}/pdf"


def preencher(
    api,
    atendimento,
    tecnico,
    *,
    enviar_foto=True,
    lista_de_especialistas=None,
    especialista_desenha=False,
):
    """Relatório de Dúvidas pronto para finalizar. Devolve o id da evidência.

    Sem ``lista_de_especialistas``, o único especialista é o técnico, como responsável. Ele assina
    com o nome digitado, a não ser com ``especialista_desenha``. O cliente sempre desenha.
    """
    extra = {} if lista_de_especialistas is None else {"especialistas": lista_de_especialistas}
    criado = criar_relatorio(
        api,
        atendimento,
        tecnico,
        descricao_constatacoes="Gotejador entupido",
        conclusao_visita="Orientado a limpar o filtro",
        **extra,
    )
    assert criado.status_code == 201, criado.data
    meta = metadados_foto(FOTO)
    assert api.post(f"/api/v1/atendimentos/{atendimento}/evidencias", meta, format="json")
    if enviar_foto:
        assert enviar_arquivo(api, meta["id_evidencia"], FOTO).status_code == 200
    desenho = {}
    if especialista_desenha:
        desenho = {"imagem": DESENHO_DO_ESPECIALISTA, "forma": "desenho"}
    assert assinar(api, atendimento, "especialista", **desenho)[0].status_code == 201
    cliente, _ = assinar(api, atendimento, "cliente", imagem=DESENHO, forma="desenho")
    assert cliente.status_code == 201, cliente.data
    return meta["id_evidencia"]


def finalizar(api, atendimento):
    resposta = api.post(f"{url_relatorio(atendimento)}/finalizar")
    assert resposta.status_code == 200, resposta.data
    return resposta


def pdfs(banco_sql, atendimento):
    return banco_sql.todos(
        "select p.versao, p.storage_key, p.hash_arquivo, p.tamanho_bytes from relatorio_pdf p"
        " join relatorio_atendimento r on r.id_relatorio = p.id_relatorio"
        " where r.id_atendimento = %s order by p.id_relatorio_pdf",
        atendimento,
    )


def baixar(api, url):
    partes = urlsplit(url)
    return api.get(f"{partes.path}?{partes.query}")


@pytest.fixture
def sinais_recebidos():
    recebidos = []

    def receptor(sender, **kwargs):
        recebidos.append(kwargs)

    pdf_do_relatorio_gerado.connect(receptor)
    yield recebidos
    pdf_do_relatorio_gerado.disconnect(receptor)


# --------------------------------------------------------------------------- geração
def test_finalizar_gera_o_pdf_e_o_link_baixa_o_arquivo(
    como, tecnico, atendimento, banco_sql, api, _armazenamento_temporario, sinais_recebidos
):
    tecnico_api = como(tecnico)
    preencher(tecnico_api, atendimento, tecnico)
    finalizar(tecnico_api, atendimento)

    [(versao, chave, hash_gravado, tamanho)] = pdfs(banco_sql, atendimento)
    assert re.fullmatch(rf"relatorios/{atendimento}/v{versao}-[0-9a-f]{{12}}\.pdf", chave)
    arquivo = (_armazenamento_temporario / chave).read_bytes()
    assert arquivo.startswith(b"%PDF-")
    assert hashlib.sha256(arquivo).hexdigest() == hash_gravado.strip()
    assert len(arquivo) == tamanho
    # A foto de 2400 px entra reduzida: o PDF fica bem menor que a soma das imagens originais.
    assert tamanho < 2 * 1024 * 1024
    assert [s["versao"] for s in sinais_recebidos] == [versao]
    assert str(sinais_recebidos[0]["id_atendimento"]) == str(atendimento)

    lido = tecnico_api.get(url_pdf(atendimento))
    assert lido.status_code == 200, lido.data
    assert lido.data["versao"] == versao
    assert lido.data["hash_arquivo"] == hash_gravado.strip()
    assert lido.data["tamanho_bytes"] == tamanho
    assert lido.data["expira_em"] > lido.data["data_geracao"]
    assert "storage_key" not in lido.data

    baixado = baixar(api, lido.data["url"])  # sem JWT: o link é a credencial
    assert baixado.status_code == 200
    assert baixado["Content-Type"] == "application/pdf"
    assert "attachment" in baixado["Content-Disposition"]
    assert b"".join(baixado.streaming_content) == arquivo

    # Ler de novo não gera outro PDF nem chama o receptor outra vez.
    assert tecnico_api.get(url_pdf(atendimento)).status_code == 200
    assert finalizar(tecnico_api, atendimento)
    assert len(pdfs(banco_sql, atendimento)) == 1
    assert len(sinais_recebidos) == 1


def test_pdf_espera_o_ultimo_arquivo_das_evidencias(
    como, tecnico, atendimento, banco_sql, sinais_recebidos
):
    api = como(tecnico)
    id_evidencia = preencher(api, atendimento, tecnico, enviar_foto=False)
    finalizar(api, atendimento)
    assert pdfs(banco_sql, atendimento) == []

    esperando = api.get(url_pdf(atendimento))
    assert esperando.status_code == 409
    assert esperando.data["codigo"] == "pdf_em_geracao"

    assert enviar_arquivo(api, id_evidencia, FOTO).status_code == 200
    assert len(pdfs(banco_sql, atendimento)) == 1
    assert len(sinais_recebidos) == 1
    assert api.get(url_pdf(atendimento)).status_code == 200


def test_sem_relatorio_rascunho_ou_atendimento_invisivel_responde_404(
    como, tecnico, atendimento, cliente_usuario
):
    api = como(tecnico)
    assert api.get(url_pdf(atendimento)).status_code == 404
    preencher(api, atendimento, tecnico)
    assert api.get(url_pdf(atendimento)).status_code == 404  # rascunho
    finalizar(api, atendimento)
    assert como(cliente_usuario).get(url_pdf(atendimento)).status_code == 404


def test_falha_no_receptor_desfaz_o_pdf_e_a_leitura_tenta_de_novo(
    como, tecnico, atendimento, banco_sql, _armazenamento_temporario
):
    def receptor_com_erro(sender, **kwargs):
        raise RuntimeError("falha no envio")

    api = como(tecnico)
    preencher(api, atendimento, tecnico)
    pdf_do_relatorio_gerado.connect(receptor_com_erro)
    try:
        finalizar(api, atendimento)  # a finalização não cai por causa do PDF
        assert pdfs(banco_sql, atendimento) == []
        assert not (_armazenamento_temporario / "relatorios").exists() or not any(
            (_armazenamento_temporario / "relatorios").rglob("*.pdf")
        )
        assert api.get(url_pdf(atendimento)).status_code == 409
    finally:
        pdf_do_relatorio_gerado.disconnect(receptor_com_erro)

    assert api.get(url_pdf(atendimento)).status_code == 200
    assert len(pdfs(banco_sql, atendimento)) == 1


def test_alteracao_do_admin_gera_o_pdf_da_nova_versao(
    como, tecnico, netafim_admin, atendimento, banco_sql, sinais_recebidos
):
    api = como(tecnico)
    preencher(api, atendimento, tecnico)
    finalizado = finalizar(api, atendimento).data

    alterado = como(netafim_admin).put(
        url_relatorio(atendimento),
        {
            "id_relatorio": finalizado["id_relatorio"],
            "versao": finalizado["versao"],
            "conclusao_visita": "Filtro trocado na segunda visita",
        },
        format="json",
    )
    assert alterado.status_code == 200, alterado.data
    assert alterado.data["versao"] > finalizado["versao"]

    gravados = pdfs(banco_sql, atendimento)
    assert [p[0] for p in gravados] == [finalizado["versao"], alterado.data["versao"]]
    assert [s["versao"] for s in sinais_recebidos] == [p[0] for p in gravados]
    assert gravados[0][1] != gravados[1][1]
    assert api.get(url_pdf(atendimento)).data["versao"] == alterado.data["versao"]


# ------------------------------------------------------------------ nomes dos especialistas no PDF
# Os nomes vêm de fn_especialistas_do_relatorio (migração 028): o RLS de usuario só mostra ao
# técnico a própria linha, então um join direto faria os apoios sumirem do documento.
def _nomear(banco_sql, pessoa, nome):
    banco_sql.executar("update usuario set nome = %s where id_usuario = %s", nome, pessoa.pk)


@pytest.fixture
def equipe(banco_sql, tecnico, criar_usuario):
    """O técnico responsável e dois apoios sem vínculo com o atendimento, com nomes fora da ordem
    de criação: o apoio criado primeiro é o último por nome."""
    _nomear(banco_sql, tecnico, "Walter Responsável")
    zelia = criar_usuario(nome="Zélia Apoio")
    ana = criar_usuario(nome="Ana Apoio")
    return especialistas((tecnico, "responsavel"), (zelia, "apoio"), (ana, "apoio"))


NOMES_NA_ORDEM_DO_PDF = [
    ("Walter Responsável", "responsavel"),
    ("Ana Apoio", "apoio"),
    ("Zélia Apoio", "apoio"),
]


@pytest.fixture
def dados_do_pdf_gerado(monkeypatch):
    """Guarda os dados entregues ao montador a cada geração, que segue montando o PDF de verdade."""
    recebidos = []
    montar_original = pdf.montar_pdf

    def capturar(dados, ler_arquivo):
        recebidos.append(dados)
        return montar_original(dados, ler_arquivo)

    monkeypatch.setattr(pdf, "montar_pdf", capturar)
    return recebidos


def _nomes(dados):
    return [(e["nome"], e["papel"]) for e in dados["especialistas"]]


def test_pdf_lista_o_responsavel_e_os_apoios_que_o_tecnico_nao_ve_no_usuario(
    como, tecnico, atendimento, equipe, dados_do_pdf_gerado
):
    api = como(tecnico)
    preencher(api, atendimento, tecnico, lista_de_especialistas=equipe)

    finalizar(api, atendimento)

    # O responsável vem primeiro e os apoios por nome, mesmo com a criação em outra ordem.
    [dados] = dados_do_pdf_gerado
    assert _nomes(dados) == NOMES_NA_ORDEM_DO_PDF


def test_pdf_da_nova_versao_do_admin_lista_os_mesmos_nomes(
    como, tecnico, netafim_admin, atendimento, equipe, banco_sql, dados_do_pdf_gerado
):
    api = como(tecnico)
    preencher(api, atendimento, tecnico, lista_de_especialistas=equipe)
    finalizado = finalizar(api, atendimento).data

    alterado = como(netafim_admin).put(
        url_relatorio(atendimento),
        {
            "id_relatorio": finalizado["id_relatorio"],
            "versao": finalizado["versao"],
            "conclusao_visita": "Filtro trocado na segunda visita",
        },
        format="json",
    )

    assert alterado.status_code == 200, alterado.data
    assert alterado.data["versao"] > finalizado["versao"]
    assert len(pdfs(banco_sql, atendimento)) == 2
    primeiro, segundo = dados_do_pdf_gerado
    assert segundo["versao"] == alterado.data["versao"]
    assert _nomes(primeiro) == _nomes(segundo) == NOMES_NA_ORDEM_DO_PDF


def test_apoio_removido_nao_aparece_no_pdf(
    como, tecnico, atendimento, equipe, banco_sql, dados_do_pdf_gerado
):
    api = como(tecnico)
    preencher(api, atendimento, tecnico, lista_de_especialistas=equipe)
    atual = api.get(url_relatorio(atendimento))
    # A Zélia sai do rascunho: o PUT da lista inteira marca a linha dela como excluída.
    sem_zelia = [e for e in equipe if e["id_usuario"] != equipe[1]["id_usuario"]]
    resposta = atualizar(api, atendimento, atual, especialistas=sem_zelia)
    assert resposta.status_code == 200, resposta.data
    assert (
        banco_sql.um("select count(*) from relatorio_especialista where deletado_em is not null")
        == 1
    )

    finalizar(api, atendimento)

    [dados] = dados_do_pdf_gerado
    assert _nomes(dados) == [("Walter Responsável", "responsavel"), ("Ana Apoio", "apoio")]


# --------------------------------------------------------------------------- snapshots (jsonb)
# O Django registra o jsonb como texto na conexão e o cursor direto de servicos devolve esse texto.
# O banco_sql dos testes (psycopg puro) devolve dict e esconderia o problema: por isso estes testes
# passam pela API, que lê pela conexão do Django, como em produção.
SNAPSHOT_CLIENTE = {"nome": "Fazenda Santa Luzia Ltda", "telefone": "16999990000"}
SNAPSHOT_PROPRIEDADE = {"nome_fazenda": "Sítio Boa Esperança", "localizacao": "Ribeirão Preto"}


def definir_snapshots(banco_sql, atendimento, cliente, propriedade):
    """Grava os snapshots do atendimento direto no banco; None grava NULL."""
    banco_sql.executar(
        "update atendimento set snapshot_cliente = %s::jsonb, snapshot_propriedade = %s::jsonb"
        " where id_atendimento = %s",
        None if cliente is None else json.dumps(cliente),
        None if propriedade is None else json.dumps(propriedade),
        atendimento,
    )


def test_snapshots_preenchidos_nao_travam_a_geracao_do_pdf(
    como, tecnico, atendimento, banco_sql, sinais_recebidos
):
    definir_snapshots(banco_sql, atendimento, SNAPSHOT_CLIENTE, SNAPSHOT_PROPRIEDADE)
    api = como(tecnico)
    preencher(api, atendimento, tecnico)
    finalizar(api, atendimento)

    # Se a leitura do snapshot falhasse, a geração seria engolida e a rota ficaria em 409.
    assert api.get(url_pdf(atendimento)).status_code == 200
    assert len(pdfs(banco_sql, atendimento)) == 1
    assert len(sinais_recebidos) == 1


def test_snapshot_anonimizado_ainda_gera_o_pdf(como, tecnico, atendimento, banco_sql):
    # É o que a anonimização do cliente grava: um objeto sem nome, e a propriedade zerada.
    definir_snapshots(banco_sql, atendimento, {"anonimizado": True}, None)
    api = como(tecnico)
    preencher(api, atendimento, tecnico)
    finalizar(api, atendimento)

    assert api.get(url_pdf(atendimento)).status_code == 200
    assert len(pdfs(banco_sql, atendimento)) == 1


def test_dados_do_pdf_usa_o_nome_do_snapshot(como, tecnico, atendimento, banco_sql, monkeypatch):
    definir_snapshots(banco_sql, atendimento, SNAPSHOT_CLIENTE, SNAPSHOT_PROPRIEDADE)
    recebidos = []

    def montar_falso(dados, ler_arquivo):
        recebidos.append(dados)
        return b"%PDF-falso"

    # Só interessa o que a geração entrega ao montador: o texto do PDF não dá para ler dos bytes.
    monkeypatch.setattr(pdf, "montar_pdf", montar_falso)
    api = como(tecnico)
    preencher(api, atendimento, tecnico)
    finalizar(api, atendimento)

    [dados] = recebidos
    assert dados["cliente"] == SNAPSHOT_CLIENTE["nome"]
    assert dados["fazenda"] == SNAPSHOT_PROPRIEDADE["nome_fazenda"]


def test_json_como_dict_aceita_dict_texto_e_nulo(caplog):
    original = {"nome": "Fazenda"}
    assert servicos._json_como_dict(original) == original
    assert servicos._json_como_dict('{"nome": "Fazenda", "n": 1}') == {"nome": "Fazenda", "n": 1}
    assert servicos._json_como_dict(None) == {}

    # JSON válido que não é objeto não serve para quem chama .get: vira vazio, sem aviso.
    for valor in ("[1, 2]", "42", '"texto"', "null"):
        assert servicos._json_como_dict(valor) == {}
    assert caplog.records == []

    # Texto que não é JSON também vira vazio, com um aviso que não repete o conteúdo.
    with caplog.at_level(logging.WARNING, logger=servicos.logger.name):
        assert servicos._json_como_dict("isto não é json") == {}
    assert len(caplog.records) == 1
    assert "isto não é json" not in caplog.text


# --------------------------------------------------------------------------- arquivo ausente
@pytest.mark.parametrize("pasta", ["evidencias", "assinaturas"])
def test_arquivo_ausente_nao_gera_pdf_ate_ele_voltar(
    como, tecnico, atendimento, banco_sql, api, _armazenamento_temporario, sinais_recebidos, pasta
):
    tecnico_api = como(tecnico)
    preencher(tecnico_api, atendimento, tecnico)
    # preencher deixa um arquivo em cada pasta: a foto da evidência e o desenho do cliente (o
    # especialista assina com o nome digitado, sem arquivo). Para o banco os dois estão
    # entregues, e só o armazenamento sabe que um deles sumiu.
    [arquivo] = (_armazenamento_temporario / pasta / str(atendimento)).iterdir()
    conteudo = arquivo.read_bytes()
    arquivo.unlink()

    finalizar(tecnico_api, atendimento)  # a finalização não cai por causa do PDF

    esperando = tecnico_api.get(url_pdf(atendimento))
    assert esperando.status_code == 409
    assert esperando.data["codigo"] == "pdf_em_geracao"
    # Nada ficou para trás: nem registro, nem arquivo, nem aviso para quem envia o PDF.
    assert pdfs(banco_sql, atendimento) == []
    assert list((_armazenamento_temporario / "relatorios").rglob("*.pdf")) == []
    assert sinais_recebidos == []

    # Com o arquivo de volta, a própria leitura gera o PDF, e o link baixa normalmente.
    arquivo.write_bytes(conteudo)
    lido = tecnico_api.get(url_pdf(atendimento))
    assert lido.status_code == 200, lido.data
    assert len(pdfs(banco_sql, atendimento)) == 1
    baixado = baixar(api, lido.data["url"])
    assert baixado.status_code == 200
    assert b"".join(baixado.streaming_content).startswith(b"%PDF-")


@pytest.mark.parametrize("conteudo", [b"nao e imagem", b""], ids=["invalido", "vazio"])
def test_arquivo_presente_que_nao_e_imagem_ainda_gera_o_pdf(
    como, tecnico, atendimento, api, _armazenamento_temporario, conteudo
):
    """Só a falta do arquivo segura o PDF. Um arquivo que existe mas não abre como imagem não vai
    melhorar numa nova tentativa, então o PDF sai com o aviso no lugar da imagem."""
    tecnico_api = como(tecnico)
    preencher(tecnico_api, atendimento, tecnico)
    for pasta in ("evidencias", "assinaturas"):
        [arquivo] = (_armazenamento_temporario / pasta / str(atendimento)).iterdir()
        arquivo.write_bytes(conteudo)

    finalizar(tecnico_api, atendimento)
    lido = tecnico_api.get(url_pdf(atendimento))
    assert lido.status_code == 200, lido.data
    baixado = baixar(api, lido.data["url"])
    assert baixado.status_code == 200
    assert b"".join(baixado.streaming_content).startswith(b"%PDF-")


# --------------------------------------------------------------------------- link
def test_link_alterado_ou_expirado_responde_404(como, tecnico, atendimento, api, settings):
    tecnico_api = como(tecnico)
    preencher(tecnico_api, atendimento, tecnico)
    finalizar(tecnico_api, atendimento)
    url = tecnico_api.get(url_pdf(atendimento)).data["url"]

    assert baixar(api, url + "x").status_code == 404
    assert api.get("/api/v1/relatorios/pdf/arquivo").status_code == 404
    settings.RELATORIO_PDF_LINK_MINUTOS = -1
    assert baixar(api, url).status_code == 404


def test_link_nao_serve_arquivo_fora_dos_pdfs(api, _armazenamento_temporario):
    (_armazenamento_temporario / "evidencias").mkdir(parents=True)
    (_armazenamento_temporario / "evidencias" / "x").write_bytes(b"foto")
    token = armazenamento.token_do_link("evidencias/x", "x.pdf", HASH_QUALQUER, 1)
    assert api.get(f"/api/v1/relatorios/pdf/arquivo?token={token}").status_code == 404
    token = armazenamento.token_do_link("relatorios/nao-existe.pdf", "x.pdf", HASH_QUALQUER, 1)
    assert api.get(f"/api/v1/relatorios/pdf/arquivo?token={token}").status_code == 404


@pytest.mark.parametrize(
    ("chave", "gravado_em"),
    [
        ("relatorios/segredo.txt", "relatorios/segredo.txt"),
        (
            "relatorios/0f8fad5b-d9cb-469f-a165-70867728950e/v1.txt",
            "relatorios/0f8fad5b-d9cb-469f-a165-70867728950e/v1.txt",
        ),
        # O prefixo está certo, mas o caminho sai da pasta dos PDFs e chega na evidência.
        ("relatorios/../evidencias/x", "evidencias/x"),
    ],
)
def test_link_so_serve_chave_no_formato_exato_do_pdf(
    api, _armazenamento_temporario, chave, gravado_em
):
    # O arquivo existe e o token é válido: se a chave não fosse conferida, ele seria entregue.
    arquivo = _armazenamento_temporario / gravado_em
    arquivo.parent.mkdir(parents=True)
    arquivo.write_bytes(b"conteudo reservado")
    token = armazenamento.token_do_link(chave, "x.pdf", HASH_QUALQUER, 1)
    resposta = api.get(f"/api/v1/relatorios/pdf/arquivo?{urlencode({'token': token})}")
    assert resposta.status_code == 404


# ------------------------------------------------------------- mesma versão, conteúdo diferente
# A versão do relatório só sobe quando um campo de texto muda (fn_relatorio_antes, na base).
# Especialistas, assinaturas e tipos mudam sem subir a versão, e o PDF precisa acompanhar: sai um
# PDF novo da mesma versão, com outra chave, e o anterior continua guardado.
def _baixar_bytes(api, url):
    baixado = baixar(api, url)
    assert baixado.status_code == 200
    return b"".join(baixado.streaming_content)


def _conferir_segundo_pdf(banco_sql, atendimento, armazenamento_temporario, primeiro):
    """Há dois PDFs da mesma versão e o primeiro segue intacto. Devolve o segundo registro."""
    gravados = pdfs(banco_sql, atendimento)
    assert len(gravados) == 2
    assert gravados[0] == primeiro
    segundo = gravados[1]
    assert segundo[0] == primeiro[0]  # mesma versão
    assert segundo[1] != primeiro[1]  # outra storage_key
    for registro in gravados:
        conteudo = (armazenamento_temporario / registro[1]).read_bytes()
        assert hashlib.sha256(conteudo).hexdigest() == registro[2].strip()
        assert servicos.chave_e_de_pdf_do_relatorio(registro[1])
    return segundo


def _finalizado_com_um_pdf(como, tecnico, atendimento, banco_sql, lista=None):
    api = como(tecnico)
    preencher(api, atendimento, tecnico, lista_de_especialistas=lista)
    finalizado = finalizar(api, atendimento)
    [primeiro] = pdfs(banco_sql, atendimento)
    return api, finalizado, primeiro


def test_apoio_removido_pelo_admin_gera_outro_pdf_da_mesma_versao(
    como,
    tecnico,
    netafim_admin,
    atendimento,
    equipe,
    banco_sql,
    api,
    _armazenamento_temporario,
    sinais_recebidos,
    dados_do_pdf_gerado,
):
    tecnico_api, finalizado, primeiro = _finalizado_com_um_pdf(
        como, tecnico, atendimento, banco_sql, equipe
    )
    bytes_do_primeiro = (_armazenamento_temporario / primeiro[1]).read_bytes()
    sem_zelia = [e for e in equipe if e["id_usuario"] != equipe[1]["id_usuario"]]

    alterado = atualizar(como(netafim_admin), atendimento, finalizado, especialistas=sem_zelia)

    assert alterado.status_code == 200, alterado.data
    assert alterado.data["versao"] == finalizado.data["versao"]
    segundo = _conferir_segundo_pdf(banco_sql, atendimento, _armazenamento_temporario, primeiro)
    assert (_armazenamento_temporario / primeiro[1]).read_bytes() == bytes_do_primeiro
    assert len(sinais_recebidos) == 2
    lido = tecnico_api.get(url_pdf(atendimento))
    assert lido.data["hash_arquivo"] == segundo[2].strip()
    assert _baixar_bytes(api, lido.data["url"]).startswith(b"%PDF-")
    assert _nomes(dados_do_pdf_gerado[-1]) == [
        ("Walter Responsável", "responsavel"),
        ("Ana Apoio", "apoio"),
    ]


def test_apoio_incluido_pelo_admin_so_aparece_no_segundo_pdf(
    como,
    tecnico,
    netafim_admin,
    atendimento,
    equipe,
    banco_sql,
    _armazenamento_temporario,
    dados_do_pdf_gerado,
):
    sem_zelia = [e for e in equipe if e["id_usuario"] != equipe[1]["id_usuario"]]
    _, finalizado, primeiro = _finalizado_com_um_pdf(
        como, tecnico, atendimento, banco_sql, sem_zelia
    )

    alterado = atualizar(como(netafim_admin), atendimento, finalizado, especialistas=equipe)

    assert alterado.status_code == 200, alterado.data
    _conferir_segundo_pdf(banco_sql, atendimento, _armazenamento_temporario, primeiro)
    antes, depois = dados_do_pdf_gerado[0], dados_do_pdf_gerado[-1]
    assert ("Zélia Apoio", "apoio") not in _nomes(antes)
    assert _nomes(depois) == NOMES_NA_ORDEM_DO_PDF


def _tipos_de_assinante(dados):
    return sorted(a["tipo_assinante"] for a in dados["assinaturas"])


def _trocar_responsavel(como, netafim_admin, atendimento, finalizado, antigo, novo):
    alterado = atualizar(
        como(netafim_admin),
        atendimento,
        finalizado,
        especialistas=especialistas((antigo, "apoio"), (novo, "responsavel")),
    )
    assert alterado.status_code == 200, alterado.data
    assert alterado.data["versao"] == finalizado.data["versao"]
    return alterado


def test_troca_do_responsavel_gera_pdf_sem_a_assinatura_do_antigo_especialista(
    como,
    tecnico,
    outro_tecnico,
    netafim_admin,
    atendimento,
    banco_sql,
    api,
    _armazenamento_temporario,
    sinais_recebidos,
    dados_do_pdf_gerado,
):
    tecnico_api, finalizado, primeiro = _finalizado_com_um_pdf(
        como, tecnico, atendimento, banco_sql
    )
    bytes_do_primeiro = (_armazenamento_temporario / primeiro[1]).read_bytes()

    alterado = _trocar_responsavel(
        como, netafim_admin, atendimento, finalizado, tecnico, outro_tecnico
    )

    # A assinatura do responsável antigo sofre exclusão lógica e a do cliente continua ativa.
    assert [a["tipo_assinante"] for a in alterado.data["assinaturas"]] == ["cliente"]
    segundo = _conferir_segundo_pdf(banco_sql, atendimento, _armazenamento_temporario, primeiro)
    antes, depois = dados_do_pdf_gerado
    assert _tipos_de_assinante(antes) == ["cliente", "especialista"]
    assert _tipos_de_assinante(depois) == ["cliente"]
    # O primeiro PDF continua guardado como estava, com a assinatura que foi excluída.
    assert (_armazenamento_temporario / primeiro[1]).read_bytes() == bytes_do_primeiro
    lido = tecnico_api.get(url_pdf(atendimento))
    assert lido.data["hash_arquivo"] == segundo[2].strip()
    assert len(sinais_recebidos) == 2


def test_assinatura_nova_depois_da_troca_gera_o_pdf_na_hora(
    como,
    tecnico,
    netafim_admin,
    atendimento,
    banco_sql,
    _armazenamento_temporario,
    sinais_recebidos,
    dados_do_pdf_gerado,
):
    _, finalizado, primeiro = _finalizado_com_um_pdf(como, tecnico, atendimento, banco_sql)
    # Depois de finalizado só o Netafim Admin registra assinatura (026), e a do especialista só
    # pelo próprio responsável: por isso o admin assume o atendimento e o relatório.
    trocar_tecnico(banco_sql, atendimento, netafim_admin)
    _trocar_responsavel(como, netafim_admin, atendimento, finalizado, tecnico, netafim_admin)
    antes = pdfs(banco_sql, atendimento)
    sinais_recebidos.clear()

    resposta, _ = assinar(como(netafim_admin), atendimento, "especialista")  # nenhum GET é feito

    assert resposta.status_code == 201, resposta.data
    depois = pdfs(banco_sql, atendimento)
    assert depois[: len(antes)] == antes
    assert depois[0] == primeiro
    assert len(depois) == len(antes) + 1
    assert depois[-1][0] == primeiro[0]
    assert len(sinais_recebidos) == 1
    assert _tipos_de_assinante(dados_do_pdf_gerado[-1]) == ["cliente", "especialista"]
    assert (_armazenamento_temporario / primeiro[1]).exists()


def test_falha_na_geracao_nao_muda_a_resposta_da_assinatura(
    como, tecnico, netafim_admin, atendimento, banco_sql, _armazenamento_temporario
):
    _, finalizado, _ = _finalizado_com_um_pdf(como, tecnico, atendimento, banco_sql)
    # Uma versão nova libera outra assinatura do cliente (o banco aceita uma ativa por versão).
    alterado = atualizar(
        como(netafim_admin), atendimento, finalizado, conclusao_visita="Filtro trocado"
    )
    assert alterado.status_code == 200, alterado.data
    antes = pdfs(banco_sql, atendimento)

    def receptor_com_erro(sender, **kwargs):
        raise RuntimeError("falha no envio")

    pdf_do_relatorio_gerado.connect(receptor_com_erro)
    try:
        resposta, dados = assinar(como(netafim_admin), atendimento, "cliente")
    finally:
        pdf_do_relatorio_gerado.disconnect(receptor_com_erro)

    assert resposta.status_code == 201, resposta.data
    assert (
        banco_sql.um(
            "select count(*) from assinatura where id_assinatura = %s", dados["id_assinatura"]
        )
        == 1
    )
    assert pdfs(banco_sql, atendimento) == antes
    assert len(list((_armazenamento_temporario / "relatorios").rglob("*.pdf"))) == len(antes)


def test_conteudo_que_volta_ao_estado_anterior_gera_um_pdf_mais_recente(
    como,
    tecnico,
    netafim_admin,
    atendimento,
    equipe,
    banco_sql,
    api,
    _armazenamento_temporario,
    sinais_recebidos,
    dados_do_pdf_gerado,
):
    tecnico_api, finalizado, primeiro = _finalizado_com_um_pdf(
        como, tecnico, atendimento, banco_sql, equipe
    )
    sem_zelia = [e for e in equipe if e["id_usuario"] != equipe[1]["id_usuario"]]
    admin_api = como(netafim_admin)

    # A, B, A, B, A: cada volta grava um PDF novo, e o mais recente é sempre o do conteúdo atual.
    for lista in (sem_zelia, equipe, sem_zelia, equipe):
        alterado = atualizar(admin_api, atendimento, finalizado, especialistas=lista)
        assert alterado.status_code == 200, alterado.data
        with transaction.atomic():
            contexto.definir_ator(tecnico.pk)
            recente = servicos.pdf_mais_recente(atendimento)
        assert recente["id_relatorio_pdf"] == sinais_recebidos[-1]["id_relatorio_pdf"]
        assert len(_nomes(dados_do_pdf_gerado[-1])) == len(lista)

    gravados = pdfs(banco_sql, atendimento)
    assert gravados[0] == primeiro
    assert {p[0] for p in gravados} == {primeiro[0]}  # a versão não subiu
    chave_a, chave_b = (p[1].removesuffix(".pdf") for p in gravados[:2])
    assert [p[1] for p in gravados] == [
        f"{chave_a}.pdf",
        f"{chave_b}.pdf",
        f"{chave_a}-2.pdf",
        f"{chave_b}-2.pdf",
        f"{chave_a}-3.pdf",
    ]
    assert len(sinais_recebidos) == 5

    # Ler de novo devolve o último, sem gravar nem avisar outra vez, e o link dele baixa.
    for _ in range(3):
        lido = tecnico_api.get(url_pdf(atendimento))
        assert lido.data["hash_arquivo"] == gravados[-1][2].strip()
    assert _baixar_bytes(api, lido.data["url"]).startswith(b"%PDF-")
    assert pdfs(banco_sql, atendimento) == gravados
    assert len(sinais_recebidos) == 5
    for _, chave, hash_gravado, _ in gravados:
        conteudo = (_armazenamento_temporario / chave).read_bytes()
        assert hashlib.sha256(conteudo).hexdigest() == hash_gravado.strip()


def test_sem_mudanca_no_conteudo_nao_gera_pdf_novo(
    como, tecnico, netafim_admin, atendimento, equipe, banco_sql, sinais_recebidos
):
    tecnico_api, finalizado, primeiro = _finalizado_com_um_pdf(
        como, tecnico, atendimento, banco_sql, equipe
    )
    admin_api = como(netafim_admin)

    assert tecnico_api.get(url_pdf(atendimento)).status_code == 200
    mesmos = atualizar(
        admin_api,
        atendimento,
        finalizado,
        especialistas=equipe,
        conclusao_visita=finalizado.data["conclusao_visita"],
    )
    assert mesmos.status_code == 200, mesmos.data
    # Colunas que o PDF não mostra: data de atualização do relatório e sync_seq.
    banco_sql.executar("begin")
    banco_sql.executar("set local app.acao_sistema = 'on'")
    banco_sql.executar(
        "update relatorio_atendimento set data_atualizacao = now() + interval '1 day',"
        " sync_seq = sync_seq + 1000 where id_atendimento = %s",
        atendimento,
    )
    banco_sql.executar("commit")
    assert tecnico_api.get(url_pdf(atendimento)).status_code == 200

    assert pdfs(banco_sql, atendimento) == [primeiro]
    assert len(sinais_recebidos) == 1


def test_cliente_admin_recebe_409_ate_um_operador_gerar_o_pdf_atual(
    como, tecnico, cliente, criar_usuario, atendimento, banco_sql
):
    cliente_admin = criar_usuario(TipoOrganizacao.CLIENTE, NivelPerfil.ADMIN, org=cliente)
    banco_sql.executar("begin")
    banco_sql.executar("set local app.acao_sistema = 'on'")
    banco_sql.executar(
        "update atendimento set id_cliente = %s where id_atendimento = %s",
        cliente.pk,
        atendimento,
    )
    banco_sql.executar("commit")
    tecnico_api, _, primeiro = _finalizado_com_um_pdf(como, tecnico, atendimento, banco_sql)
    assert como(cliente_admin).get(url_pdf(atendimento)).status_code == 200
    # O nome no cadastro muda o que o PDF mostra sem passar por nenhuma rota do relatório.
    _nomear(banco_sql, tecnico, "Nome corrigido")

    recusado = como(cliente_admin).get(url_pdf(atendimento))

    assert recusado.status_code == 409
    assert recusado.data["codigo"] == "pdf_em_geracao"
    assert pdfs(banco_sql, atendimento) == [primeiro]
    assert tecnico_api.get(url_pdf(atendimento)).status_code == 200
    assert como(cliente_admin).get(url_pdf(atendimento)).status_code == 200
    assert len(pdfs(banco_sql, atendimento)) == 2


# --------------------------------------------------------------------------- impressão
def _dados_completos():
    """Dados com uma evidência e uma assinatura, incluindo colunas que o PDF não mostra."""
    return _dados(
        data_abertura="2026-12-01T10:00:00",
        data_finalizacao="2026-12-02T10:00:00",
        gerado_em="2026-12-03T10:00:00",
        evidencias=[
            {
                "etapa": "geral",
                "tipo_arquivo": "foto",
                "data_captura": "2026-12-01",
                "storage_key": "evidencias/a",
                "status_upload": "enviado",
                "varredura_status": "pendente",
                "tentativas_upload": 0,
                "data_upload": "2026-12-01",
            }
        ],
        assinaturas=[
            {
                "tipo_assinante": "cliente",
                "nome_assinante": "Ana",
                "data_hora": "2026-12-02",
                "versao_relatorio_assinada": 2,
                "forma_assinatura": "nome_digitado",
                "storage_key": None,
                "conteudo_hash": "0" * 64,
                "id_usuario": None,
            }
        ],
    )


def test_impressao_ignora_o_que_o_pdf_nao_mostra_ou_depende_de_quem_le():
    outro = _dados_completos()
    outro.update(cliente="Outro nome", fazenda="Outra fazenda", gerado_em="2027-01-01")
    outro["relatorio"].update(
        data_criacao="x", data_atualizacao="y", status="rascunho", id_preenchido_por=9
    )
    outro["evidencias"][0].update(
        status_upload="erro", varredura_status="ok", tentativas_upload=3, data_upload="z"
    )
    outro["assinaturas"][0].update(conteudo_hash="1" * 64, id_usuario=7)

    impressao = servicos._impressao_do_pdf(_dados_completos())

    assert re.fullmatch(r"[0-9a-f]{12}", impressao)
    assert servicos._impressao_do_pdf(outro) == impressao


INCLUIDOS = [
    ("protocolo",),
    ("motivo",),
    ("tipo_atendimento",),
    ("cidade",),
    ("data_abertura",),
    ("data_finalizacao",),
    ("versao",),
    *(("relatorio", campo) for campo, _ in pdf.CAMPOS_DE_TEXTO),
    ("especialistas", 0, "nome"),
    ("especialistas", 0, "papel"),
    ("tipos_treinamento", 0),
    *(("evidencias", 0, c) for c in ("etapa", "tipo_arquivo", "data_captura", "storage_key")),
    *(
        ("assinaturas", 0, c)
        for c in (
            "tipo_assinante",
            "nome_assinante",
            "data_hora",
            "versao_relatorio_assinada",
            "forma_assinatura",
            "storage_key",
        )
    ),
]


@pytest.mark.parametrize("caminho", INCLUIDOS, ids=lambda c: ".".join(map(str, c)))
def test_impressao_muda_com_cada_campo_mostrado(caminho):
    outro = _dados_completos()
    alvo = outro
    for passo in caminho[:-1]:
        alvo = alvo[passo]
    alvo[caminho[-1]] = "valor diferente"

    assert servicos._impressao_do_pdf(outro) != servicos._impressao_do_pdf(_dados_completos())


# --------------------------------------------------------------------------- versão das assinaturas
# Quando o Netafim Admin edita um relatório finalizado a versão sobe, mas as assinaturas continuam
# ativas e entram no PDF novo. Cada uma diz em que versão foi feita, para o PDF novo não parecer
# assinado sobre o texto novo. Nada é escondido nem invalidado.
def _textos_da_secao(partes):
    """Texto simples de todos os parágrafos da seção, inclusive os dos blocos agrupados."""
    textos = []
    for parte in partes:
        if hasattr(parte, "_content"):
            textos += _textos_da_secao(parte._content)
        elif hasattr(parte, "getPlainText"):
            textos.append(parte.getPlainText())
    return textos


def _assinatura_da_versao(versao_assinada):
    assinatura = {
        "tipo_assinante": "cliente",
        "nome_assinante": "Ana Souza",
        "forma_assinatura": "nome_digitado",
        "data_hora": None,
        "storage_key": None,
    }
    if versao_assinada is not None:
        assinatura["versao_relatorio_assinada"] = versao_assinada
    return assinatura


def _secao(assinatura, versao_do_relatorio):
    partes = pdf._secao_assinaturas(
        [assinatura], lambda chave: None, pdf._estilos(), versao_do_relatorio
    )
    return "\n".join(_textos_da_secao(partes))


def test_secao_de_assinaturas_mostra_a_versao_assinada():
    texto = _secao(_assinatura_da_versao(2), versao_do_relatorio=2)

    assert "Assinada na versão 2 do relatório" in texto
    assert "foi alterado depois" not in texto


def test_secao_de_assinaturas_avisa_quando_a_assinatura_e_de_versao_anterior():
    texto = _secao(_assinatura_da_versao(1), versao_do_relatorio=2)

    assert "Assinada na versão 1 do relatório" in texto
    assert "O relatório foi alterado depois desta assinatura e está na versão 2" in texto


def test_secao_de_assinaturas_sem_a_versao_assinada_nao_escreve_nada_sobre_versao():
    # Quem monta os dados à mão (ou um registro antigo) pode não trazer a chave: o desenho tolera.
    texto = _secao(_assinatura_da_versao(None), versao_do_relatorio=2)

    assert "Ana Souza" in texto
    assert "versão" not in texto


def test_pdf_da_nova_versao_leva_as_assinaturas_com_a_versao_em_que_foram_feitas(
    como, tecnico, netafim_admin, atendimento, banco_sql, monkeypatch
):
    api = como(tecnico)
    preencher(api, atendimento, tecnico)
    finalizado = finalizar(api, atendimento).data
    pdf_da_primeira_versao = pdfs(banco_sql, atendimento)
    assert len(pdf_da_primeira_versao) == 1

    recebidos = []
    montar_original = pdf.montar_pdf

    def capturar(dados, ler_arquivo):
        recebidos.append(dados)
        return montar_original(dados, ler_arquivo)

    textos_das_assinaturas = []
    secao_original = pdf._secao_assinaturas

    def capturar_secao(*args, **kwargs):
        partes = secao_original(*args, **kwargs)
        textos_das_assinaturas.append("\n".join(_textos_da_secao(partes)))
        return partes

    monkeypatch.setattr(pdf, "montar_pdf", capturar)
    monkeypatch.setattr(pdf, "_secao_assinaturas", capturar_secao)
    alterado = como(netafim_admin).put(
        url_relatorio(atendimento),
        {
            "id_relatorio": finalizado["id_relatorio"],
            "versao": finalizado["versao"],
            "conclusao_visita": "Filtro trocado na segunda visita",
        },
        format="json",
    )
    assert alterado.status_code == 200, alterado.data

    # A geração da nova versão recebeu as duas assinaturas, ainda marcadas com a versão antiga.
    [dados] = recebidos
    assert dados["versao"] == alterado.data["versao"] > finalizado["versao"]
    assert len(dados["assinaturas"]) == 2
    assert {a["versao_relatorio_assinada"] for a in dados["assinaturas"]} == {finalizado["versao"]}
    no_banco = banco_sql.todos(
        "select versao_relatorio_assinada from assinatura where id_atendimento = %s", atendimento
    )
    assert {linha[0] for linha in no_banco} == {finalizado["versao"]}

    # E o texto que entrou no PDF novo diz isso: assinada na versão antiga, relatório já na nova.
    [texto] = textos_das_assinaturas
    assert texto.count(f"Assinada na versão {finalizado['versao']} do relatório") == 2
    assert f"está na versão {alterado.data['versao']}" in texto

    # O PDF da primeira versão continua registrado, com o mesmo arquivo e o mesmo hash.
    assert pdfs(banco_sql, atendimento)[0] == pdf_da_primeira_versao[0]


# --------------------------------------------------------------------------- arquivo indisponível
# O registro de relatorio_pdf existe, mas o arquivo sumiu ou não bate com o hash gravado. O mesmo
# conteúdo não é refeito (o app só insere em relatorio_pdf e o rodapé leva a hora da geração),
# então a resposta é 503 pdf_indisponivel, e nunca pdf_em_geracao, que pede para tentar de novo.
def _apagar_o_pdf(banco_sql, atendimento, armazenamento_temporario):
    [(_, chave, _, _)] = pdfs(banco_sql, atendimento)
    arquivo = armazenamento_temporario / chave
    arquivo.unlink()
    return arquivo


def test_registro_existente_com_arquivo_ausente_nao_entrega_link(
    como, tecnico, atendimento, banco_sql, _armazenamento_temporario, caplog
):
    api = como(tecnico)
    preencher(api, atendimento, tecnico)
    finalizar(api, atendimento)
    registro_antes = pdfs(banco_sql, atendimento)
    _apagar_o_pdf(banco_sql, atendimento, _armazenamento_temporario)

    with caplog.at_level(logging.ERROR, logger="apps.relatorios.servicos"):
        resposta = api.get(url_pdf(atendimento))

    assert resposta.status_code == 503
    assert resposta.data["codigo"] == "pdf_indisponivel"
    assert "url" not in resposta.data
    # Nada foi regerado: o registro é o mesmo e o arquivo continua faltando.
    assert pdfs(banco_sql, atendimento) == registro_antes
    assert list((_armazenamento_temporario / "relatorios").rglob("*.pdf")) == []
    assert any(r.levelno == logging.ERROR for r in caplog.records)


def test_leitura_com_hash_diferente_do_gravado_nao_entrega_link(
    como, tecnico, atendimento, banco_sql, _armazenamento_temporario, caplog
):
    api = como(tecnico)
    preencher(api, atendimento, tecnico)
    finalizar(api, atendimento)
    registro_antes = pdfs(banco_sql, atendimento)
    [(_, chave, _, _)] = registro_antes
    (_armazenamento_temporario / chave).write_bytes(b"%PDF-adulterado")

    with caplog.at_level(logging.ERROR, logger="apps.relatorios.servicos"):
        resposta = api.get(url_pdf(atendimento))

    assert resposta.status_code == 503
    assert resposta.data["codigo"] == "pdf_indisponivel"
    assert "url" not in resposta.data
    assert pdfs(banco_sql, atendimento) == registro_antes
    assert any(r.levelno == logging.ERROR for r in caplog.records)


def test_download_nao_entrega_pdf_com_hash_diferente_do_gravado(
    como, tecnico, atendimento, banco_sql, api, _armazenamento_temporario, caplog
):
    tecnico_api = como(tecnico)
    preencher(tecnico_api, atendimento, tecnico)
    finalizar(tecnico_api, atendimento)
    lido = tecnico_api.get(url_pdf(atendimento))
    assert lido.status_code == 200, lido.data
    [(_, chave, _, _)] = pdfs(banco_sql, atendimento)
    (_armazenamento_temporario / chave).write_bytes(b"%PDF-adulterado")

    with caplog.at_level(logging.ERROR, logger="apps.relatorios.servicos"):
        baixado = baixar(api, lido.data["url"])

    assert baixado.status_code == 503
    assert baixado.data["codigo"] == "pdf_indisponivel"
    assert b"%PDF-adulterado" not in baixado.content
    assert any(r.levelno == logging.ERROR for r in caplog.records)


def test_download_com_arquivo_ausente_depois_do_link_responde_indisponivel(
    como, tecnico, atendimento, banco_sql, api, _armazenamento_temporario
):
    tecnico_api = como(tecnico)
    preencher(tecnico_api, atendimento, tecnico)
    finalizar(tecnico_api, atendimento)
    lido = tecnico_api.get(url_pdf(atendimento))
    assert lido.status_code == 200, lido.data
    _apagar_o_pdf(banco_sql, atendimento, _armazenamento_temporario)

    baixado = baixar(api, lido.data["url"])

    assert baixado.status_code == 503
    assert baixado.data["codigo"] == "pdf_indisponivel"


def test_link_emitido_antes_do_hash_e_recusado(
    como, tecnico, atendimento, banco_sql, api, _armazenamento_temporario
):
    tecnico_api = como(tecnico)
    preencher(tecnico_api, atendimento, tecnico)
    finalizar(tecnico_api, atendimento)
    [(_, chave, _, _)] = pdfs(banco_sql, atendimento)
    # O PDF existe, a chave é a certa e quem pediu vê o atendimento: só falta o hash no token.
    token_antigo = signing.dumps(
        {"chave": chave, "nome": "relatorio.pdf", "ator": tecnico.pk},
        salt="relatorios.link-temporario",
    )

    resposta = api.get(f"/api/v1/relatorios/pdf/arquivo?{urlencode({'token': token_antigo})}")

    assert resposta.status_code == 404


def test_formato_da_chave_do_pdf():
    # O que chave_do_pdf gera tem de ser aceito: se um dos dois mudar sozinho, este teste avisa.
    imp = "0123456789ab"
    for versao in (1, 27):
        for ordem in (1, 2, 13):
            chave = servicos.chave_do_pdf(uuid4(), versao, imp, ordem)
            assert servicos.chave_e_de_pdf_do_relatorio(chave), chave
            marcada = servicos.chave_do_pdf(uuid4(), versao, imp, ordem, marca=imp)
            assert f"-a{imp}" in marcada
            assert servicos.chave_e_de_pdf_do_relatorio(marcada), marcada
    # Sem anonimização a chave é a de sempre, para os PDFs que já existem seguirem válidos.
    assert servicos.chave_do_pdf("x", 1, imp) == f"relatorios/x/v1-{imp}.pdf"

    ident = "0f8fad5b-d9cb-469f-a165-70867728950e"
    for chave in (
        "",
        f"relatorios/{ident}/v1.pdf",  # formato antigo, sem a impressão
        f"relatorios/{ident}/v1-{imp}-.pdf",
        f"relatorios/{ident}/v1-{imp}-1.pdf",  # o primeiro não leva sufixo
        f"relatorios/{ident}/v1-{imp}-02.pdf",
        f"relatorios/{ident}/v1-{imp}-2-3.pdf",
        f"relatorios/{ident}/v1-{imp}-x.pdf",
        f"relatorios/{ident}/v1-{imp}-a.pdf",
        f"relatorios/{ident}/v1-{imp}-a{imp[:-1]}.pdf",
        f"relatorios/{ident}/v1-{imp}-a{imp}-a{imp}.pdf",
        f"relatorios/{ident}/v1-{imp}-2-a{imp}.pdf",  # a marca vem antes do número
        f"relatorios/{ident}/v1-a{imp}.pdf",
        f"relatorios/{ident}/v1-{imp[:-1]}.pdf",
        f"relatorios/{ident}/v1-{imp}0.pdf",
        f"relatorios/{ident}/v1-{imp.upper()}.pdf",
        f"relatorios/{ident}/v1-{'g' * 12}.pdf",
        f"relatorios/{ident.upper()}/v1-{imp}.pdf",
        f"relatorios/{ident.replace('-', '')}/v1-{imp}.pdf",
        f"relatorios/{ident}/v-{imp}.pdf",
        f"relatorios/{ident}/v-1-{imp}.pdf",
        f"relatorios/{ident}/v1-{imp}.txt",
        f"relatorios/{ident}/v1-{imp}xpdf",
        f"relatorios/{ident}/extra/v1-{imp}.pdf",
        f"relatorios/{ident}/../{ident}/v1-{imp}.pdf",
        f"outra/relatorios/{ident}/v1-{imp}.pdf",
        f"relatorios/{ident}/v1-{imp}.pdf\n",
    ):
        assert not servicos.chave_e_de_pdf_do_relatorio(chave), chave


# ------------------------------------------------------------------ funções para outros módulos
def test_pdf_mais_recente_e_ler_pdf(como, tecnico, atendimento, _armazenamento_temporario):
    api = como(tecnico)
    preencher(api, atendimento, tecnico)

    with transaction.atomic():
        contexto.definir_ator(tecnico.pk)
        assert servicos.pdf_mais_recente(atendimento) is None

    finalizar(api, atendimento)
    with transaction.atomic():
        contexto.definir_ator(tecnico.pk)
        registro = servicos.pdf_mais_recente(atendimento)
        assert registro["id_relatorio_pdf"] > 0
        conteudo = servicos.ler_pdf(registro["id_relatorio_pdf"])
        assert hashlib.sha256(conteudo).hexdigest() == registro["hash_arquivo"].strip()

        (_armazenamento_temporario / registro["storage_key"]).write_bytes(b"%PDF-adulterado")
        with pytest.raises(ValueError):
            servicos.ler_pdf(registro["id_relatorio_pdf"])
        with pytest.raises(NotFound):
            servicos.ler_pdf(registro["id_relatorio_pdf"] + 1000)


def test_ler_pdf_com_arquivo_ausente_levanta_value_error(
    como, tecnico, atendimento, _armazenamento_temporario
):
    api = como(tecnico)
    preencher(api, atendimento, tecnico)
    finalizar(api, atendimento)

    with transaction.atomic():
        contexto.definir_ator(tecnico.pk)
        registro = servicos.pdf_mais_recente(atendimento)
        (_armazenamento_temporario / registro["storage_key"]).unlink()
        # Mesma família de falha do hash que não bate: quem chama trata um só tipo de erro.
        with pytest.raises(ValueError, match="não foi encontrado"):
            servicos.ler_pdf(registro["id_relatorio_pdf"])


# --------------------------------------------------------------------------- desenho
def _dados(**extra):
    from django.utils import timezone

    agora = timezone.now()
    return {
        "protocolo": "OS-0001",
        "motivo": "treinamento",
        "tipo_atendimento": "presencial",
        "cliente": "Fazenda <Boa> & Cia",
        "fazenda": None,
        "cidade": "Ribeirão Preto",
        "data_abertura": agora,
        "data_finalizacao": agora,
        "versao": 2,
        "relatorio": {
            "local_treinamento": "Galpão",
            "qtd_pessoas_treinadas": 12,
            "estacao_funcionando": False,
            "conclusao_visita": "Linha 1\nLinha 2",
            "plano_acao": "",
        },
        "especialistas": [{"nome": "Ana", "papel": "responsavel"}],
        "tipos_treinamento": ["Agronômico"],
        "evidencias": [],
        "assinaturas": [],
        "gerado_em": agora,
        **extra,
    }


def test_montar_pdf_aceita_imagem_invalida_e_arquivo_ausente():
    evidencias = [
        {"etapa": "geral", "tipo_arquivo": "foto", "storage_key": "a", "data_captura": None},
        {"etapa": "geral", "tipo_arquivo": "foto", "storage_key": "b", "data_captura": None},
        {"etapa": "geral", "tipo_arquivo": "foto", "storage_key": "c", "data_captura": None},
        {"etapa": "geral", "tipo_arquivo": "video", "storage_key": "d", "data_captura": None},
    ]
    assinaturas = [
        {
            "tipo_assinante": "cliente",
            "nome_assinante": "Cliente",
            "forma_assinatura": "desenho",
            "data_hora": None,
            "storage_key": "e",
        }
    ]
    arquivos = {"a": FOTO, "b": b"nao e imagem", "c": None, "e": b"\x89PNG quebrado"}
    conteudo = pdf.montar_pdf(_dados(evidencias=evidencias, assinaturas=assinaturas), arquivos.get)
    assert conteudo.startswith(b"%PDF-")
    assert b"OS-0001" in conteudo


# --------------------------------------------------------------------------- foto HEIC
# É o formato padrão da câmera de muitos aparelhos, aceito pelo banco e pelo contrato. O Pillow
# sozinho não abre HEIC: sem o abridor registrado em pdf.py, a foto vira o aviso no lugar da imagem.
def _foto_heic() -> bytes:
    # Codifica direto pelo pillow_heif, sem registrar o abridor no Pillow: se o teste registrasse,
    # ele passaria mesmo com o registro de pdf.py removido.
    import pillow_heif

    saida = io.BytesIO()
    pillow_heif.from_pillow(Image.new("RGB", (640, 480), "green")).save(saida, quality=80)
    return saida.getvalue()


def test_foto_heic_entra_no_pdf(como, tecnico, atendimento, api, monkeypatch):
    foto = _foto_heic()
    textos_das_evidencias = []
    secao_original = pdf._secao_evidencias

    def capturar_secao(*args, **kwargs):
        partes = secao_original(*args, **kwargs)
        textos_das_evidencias.append("\n".join(_textos_da_secao(partes)))
        return partes

    monkeypatch.setattr(pdf, "_secao_evidencias", capturar_secao)
    tecnico_api = como(tecnico)
    criado = criar_relatorio(
        tecnico_api,
        atendimento,
        tecnico,
        descricao_constatacoes="Gotejador entupido",
        conclusao_visita="Orientado a limpar o filtro",
    )
    assert criado.status_code == 201, criado.data
    meta = {**metadados_foto(foto), "mime_type": "image/heic"}
    registrada = tecnico_api.post(
        f"/api/v1/atendimentos/{atendimento}/evidencias", meta, format="json"
    )
    assert registrada.status_code == 201, registrada.data
    enviado = enviar_arquivo(tecnico_api, meta["id_evidencia"], foto, mime="image/heic")
    assert enviado.status_code == 200, enviado.data
    # Assinaturas por nome digitado: a única imagem que o PDF pode ter é a da foto.
    assert assinar(tecnico_api, atendimento, "especialista")[0].status_code == 201
    assert assinar(tecnico_api, atendimento, "cliente")[0].status_code == 201

    finalizar(tecnico_api, atendimento)

    lido = tecnico_api.get(url_pdf(atendimento))
    assert lido.status_code == 200, lido.data
    [texto] = textos_das_evidencias
    assert "imagem indisponível" not in texto
    baixado = baixar(api, lido.data["url"])
    assert b"/Subtype /Image" in b"".join(baixado.streaming_content)
