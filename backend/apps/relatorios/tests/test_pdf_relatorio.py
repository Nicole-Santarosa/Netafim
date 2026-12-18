"""PDF do relatório gerado pelo servidor, contra o PostgreSQL real (RLS e gatilhos).

Cenário: o mesmo atendimento de Dúvidas de test_relatorio_api. O PDF sai quando o relatório é
finalizado e todos os arquivos das evidências chegaram; cada versão tem o seu PDF.
"""

import hashlib
import io
from urllib.parse import urlsplit

import pytest
from django.db import transaction
from PIL import Image
from rest_framework.exceptions import NotFound

from apps.contas import contexto
from apps.relatorios import pdf, servicos
from apps.relatorios.sinais import pdf_do_relatorio_gerado
from apps.relatorios.tests.test_relatorio_api import (
    assinar,
    criar_relatorio,
    enviar_arquivo,
    metadados_foto,
    url_relatorio,
)


def _imagem(formato: str, cor: str, tamanho=(2400, 1800)) -> bytes:
    saida = io.BytesIO()
    Image.new("RGB", tamanho, cor).save(saida, formato)
    return saida.getvalue()


FOTO = _imagem("JPEG", "green")
DESENHO = _imagem("PNG", "white", (600, 200))


def url_pdf(id_atendimento):
    return f"{url_relatorio(id_atendimento)}/pdf"


def preencher(api, atendimento, tecnico, *, enviar_foto=True):
    """Relatório de Dúvidas pronto para finalizar. Devolve o id da evidência."""
    criado = criar_relatorio(
        api,
        atendimento,
        tecnico,
        descricao_constatacoes="Gotejador entupido",
        conclusao_visita="Orientado a limpar o filtro",
    )
    assert criado.status_code == 201, criado.data
    meta = metadados_foto(FOTO)
    assert api.post(f"/api/v1/atendimentos/{atendimento}/evidencias", meta, format="json")
    if enviar_foto:
        assert enviar_arquivo(api, meta["id_evidencia"], FOTO).status_code == 200
    assert assinar(api, atendimento, "especialista")[0].status_code == 201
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
    assert chave == f"relatorios/{atendimento}/v{versao}.pdf"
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
    assert api.get(url_pdf(atendimento)).data["versao"] == alterado.data["versao"]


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
    from apps.relatorios import armazenamento

    (_armazenamento_temporario / "evidencias").mkdir(parents=True)
    (_armazenamento_temporario / "evidencias" / "x").write_bytes(b"foto")
    token = armazenamento.token_do_link("evidencias/x", "x.pdf")
    assert api.get(f"/api/v1/relatorios/pdf/arquivo?token={token}").status_code == 404
    token = armazenamento.token_do_link("relatorios/nao-existe.pdf", "x.pdf")
    assert api.get(f"/api/v1/relatorios/pdf/arquivo?token={token}").status_code == 404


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
