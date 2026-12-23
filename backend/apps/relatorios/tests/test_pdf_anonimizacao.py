"""PDF do relatório depois da anonimização do cliente, de um especialista ou de um assinante.

Regra do responsável pela LGPD: PDF gerado antes da anonimização mais recente ligada ao atendimento
não é mais entregue, por nenhum caminho, e no lugar sai um novo sem os dados do titular. Cada PDF
leva na storage_key a marca das anonimizações que ele já respeita, e só vale enquanto ela for igual
à atual. Os testes
rodam contra o PostgreSQL real, com as funções de anonimização e a migração 031, e conferem o
texto que ficou dentro do arquivo PDF.
"""

import base64
import json
import re
import zlib
from contextlib import contextmanager
from urllib.parse import urlencode
from uuid import uuid4

import psycopg
import pytest
from django.core import signing
from django.db import connection, connections, transaction
from rest_framework.exceptions import NotFound

from apps.contas import contexto
from apps.contas.constantes import NivelPerfil, TipoOrganizacao
from apps.relatorios import armazenamento, pdf, servicos
from apps.relatorios.tests.test_pdf_relatorio import (
    _nomear,
    baixar,
    finalizar,
    pdfs,
    preencher,
    sinais_recebidos,  # noqa: F401
    url_pdf,
)
from apps.relatorios.tests.test_responsavel import especialistas

CLIENTE = "Fazenda Santa Luzia Ltda"
FAZENDA = "Sítio Boa Esperança"
TECNICO = "Walter Responsável"
APOIO = "Zélia Apoio"
ASSINANTE = "Pessoa de Teste"  # nome que assinar() manda nas duas assinaturas
AVISO = "(desenho omitido: titular anonimizado)"


# ------------------------------------------------------------------------- apoio dos testes
def texto_do_pdf(conteudo: bytes) -> str:
    """Texto desenhado nas páginas. Basta para o que o reportlab gera aqui: blocos comprimidos em
    ASCII85 com Flate e fontes padrão, em que cada trecho é um literal seguido de Tj."""
    trechos = []
    for bloco in re.findall(rb"stream\r?\n(.*?)endstream", conteudo, re.S):
        try:
            pagina = zlib.decompress(base64.a85decode(bloco.strip().removesuffix(b"~>")))
        except (ValueError, zlib.error):
            continue
        for literal in re.findall(rb"\(((?:\\.|[^\\)])*)\)\s*Tj", pagina, re.S):
            sem_octal = re.sub(rb"\\([0-7]{3})", lambda m: bytes([int(m[1], 8)]), literal)
            trechos.append(re.sub(rb"\\(.)", rb"\1", sem_octal).decode("cp1252"))
    return " ".join(" ".join(trechos).split())


def imagens_do_pdf(conteudo: bytes) -> int:
    return len(re.findall(rb"/Subtype\s*/Image", conteudo))


def anonimizar(admin, entidade, id_entidade):
    with contexto.como_ator(admin.pk), connection.cursor() as cursor:
        cursor.execute(f"select fn_anonimizar_{entidade}(%s)", [id_entidade])


def como_sistema(banco_sql, comando, *args):
    banco_sql.executar("begin")
    banco_sql.executar("set local app.acao_sistema = 'on'")
    banco_sql.executar(comando, *args)
    banco_sql.executar("commit")


def baixar_bytes(api, url):
    resposta = baixar(api, url)
    assert resposta.status_code == 200
    return b"".join(resposta.streaming_content)


@pytest.fixture
def apoio(criar_usuario):
    return criar_usuario(nome=APOIO)


@pytest.fixture
def cliente_admin(criar_usuario, cliente):
    return criar_usuario(TipoOrganizacao.CLIENTE, NivelPerfil.ADMIN, org=cliente)


@pytest.fixture
def finalizado(como, tecnico, apoio, cliente, atendimento, banco_sql):
    """Relatório finalizado com PDF: cliente e fazenda com nome, um apoio e dois desenhos."""
    _nomear(banco_sql, tecnico, TECNICO)
    como_sistema(
        banco_sql,
        "update atendimento set id_cliente = %s, nome_produtor = %s, snapshot_cliente = %s::jsonb,"
        " snapshot_propriedade = %s::jsonb where id_atendimento = %s",
        cliente.pk,
        CLIENTE,
        json.dumps({"nome": CLIENTE}),
        json.dumps({"nome_fazenda": FAZENDA}),
        atendimento,
    )
    api = como(tecnico)
    preencher(
        api,
        atendimento,
        tecnico,
        lista_de_especialistas=especialistas((tecnico, "responsavel"), (apoio, "apoio")),
        especialista_desenha=True,
    )
    finalizar(api, atendimento)
    assert len(pdfs(banco_sql, atendimento)) == 1
    return atendimento


def assinaturas_gravadas(banco_sql, atendimento):
    return banco_sql.todos(
        "select tipo_assinante, nome_assinante, forma_assinatura, storage_key from assinatura"
        " where id_atendimento = %s order by tipo_assinante",
        atendimento,
    )


# ------------------------------------------------------------------------- o PDF novo
def test_cliente_anonimizado_recusa_o_pdf_antigo_e_gera_um_sem_os_dados_dele(
    como,
    tecnico,
    netafim_admin,
    cliente,
    finalizado,
    banco_sql,
    api,
    _armazenamento_temporario,
    sinais_recebidos,  # noqa: F811
):
    tecnico_api = como(tecnico)
    link_antigo = tecnico_api.get(url_pdf(finalizado)).data["url"]
    antigo = baixar_bytes(api, link_antigo)
    # Confere primeiro que a leitura do texto funciona: o PDF antigo mostra tudo.
    for nome in (CLIENTE, FAZENDA, TECNICO, APOIO, f"Cliente: {ASSINANTE}"):
        assert nome in texto_do_pdf(antigo)
    assert imagens_do_pdf(antigo) == 3  # a foto e os dois desenhos
    assinaturas = assinaturas_gravadas(banco_sql, finalizado)
    [registro_antigo] = pdfs(banco_sql, finalizado)

    anonimizar(netafim_admin, "cliente", cliente.pk)
    # O desenho que não aparece mais também não pode ser exigido para gerar o PDF.
    [desenho] = [a[3] for a in assinaturas if a[0] == "cliente"]
    (_armazenamento_temporario / desenho).unlink()

    assert baixar(api, link_antigo).status_code == 404
    lido = tecnico_api.get(url_pdf(finalizado))
    assert lido.status_code == 200, lido.data
    novo = baixar_bytes(api, lido.data["url"])
    texto = texto_do_pdf(novo)
    assert CLIENTE not in texto
    assert FAZENDA not in texto
    assert "Fazenda anonimizada" in texto
    assert "Cliente: Cliente anonimizado" in texto
    assert f"Cliente: {ASSINANTE}" not in texto
    assert texto.count("Cliente anonimizado") == 2  # nos dados e na assinatura
    assert texto.count(AVISO) == 1
    assert imagens_do_pdf(novo) == 2
    # Quem não foi anonimizado continua no documento.
    assert TECNICO in texto and f"Especialista: {ASSINANTE}" in texto

    # O PDF antigo fica guardado e as assinaturas não mudam no banco.
    gravados = pdfs(banco_sql, finalizado)
    assert gravados[0] == registro_antigo
    assert (_armazenamento_temporario / registro_antigo[1]).read_bytes() == antigo
    assert assinaturas_gravadas(banco_sql, finalizado) == assinaturas

    # Ler de novo não gera outro PDF nem avisa outra vez.
    for _ in range(3):
        assert (
            tecnico_api.get(url_pdf(finalizado)).data["hash_arquivo"] == lido.data["hash_arquivo"]
        )
    assert len(pdfs(banco_sql, finalizado)) == 2
    assert len(sinais_recebidos) == 1  # a fixture começou a ouvir depois do primeiro PDF


def test_especialista_que_assinou_anonimizado_sai_sem_nome_e_sem_desenho(
    como, tecnico, netafim_admin, finalizado, banco_sql, api, _armazenamento_temporario
):
    admin_api = como(netafim_admin)
    link_antigo = admin_api.get(url_pdf(finalizado)).data["url"]
    assinaturas = assinaturas_gravadas(banco_sql, finalizado)

    anonimizar(netafim_admin, "usuario", tecnico.pk)
    [desenho] = [a[3] for a in assinaturas if a[0] == "especialista"]
    (_armazenamento_temporario / desenho).unlink()

    assert baixar(api, link_antigo).status_code == 404
    lido = admin_api.get(url_pdf(finalizado))
    assert lido.status_code == 200, lido.data
    novo = baixar_bytes(api, lido.data["url"])
    texto = texto_do_pdf(novo)
    assert TECNICO not in texto
    assert "Usuário anonimizado (Responsável)" in texto
    assert "Especialista: Usuário anonimizado" in texto
    assert f"Especialista: {ASSINANTE}" not in texto
    assert texto.count(AVISO) == 1
    assert imagens_do_pdf(novo) == 2
    # O cliente e o apoio não foram anonimizados.
    assert CLIENTE in texto and APOIO in texto and f"Cliente: {ASSINANTE}" in texto
    assert assinaturas_gravadas(banco_sql, finalizado) == assinaturas


def test_apoio_anonimizado_sai_so_da_lista_de_especialistas(
    como, tecnico, apoio, netafim_admin, finalizado, api
):
    tecnico_api = como(tecnico)
    link_antigo = tecnico_api.get(url_pdf(finalizado)).data["url"]

    anonimizar(netafim_admin, "usuario", apoio.pk)

    assert baixar(api, link_antigo).status_code == 404
    novo = baixar_bytes(api, tecnico_api.get(url_pdf(finalizado)).data["url"])
    texto = texto_do_pdf(novo)
    assert APOIO not in texto
    assert "Usuário anonimizado (Apoio)" in texto
    assert TECNICO in texto
    assert AVISO not in texto
    assert imagens_do_pdf(novo) == 3


def test_segunda_anonimizacao_vence_tambem_o_pdf_gerado_depois_da_primeira(
    como, tecnico, apoio, cliente, netafim_admin, finalizado, banco_sql, api
):
    tecnico_api = como(tecnico)
    anonimizar(netafim_admin, "usuario", apoio.pk)
    segundo_link = tecnico_api.get(url_pdf(finalizado)).data["url"]
    assert baixar(api, segundo_link).status_code == 200

    anonimizar(netafim_admin, "cliente", cliente.pk)

    assert baixar(api, segundo_link).status_code == 404
    texto = texto_do_pdf(baixar_bytes(api, tecnico_api.get(url_pdf(finalizado)).data["url"]))
    assert APOIO not in texto and CLIENTE not in texto
    assert len(pdfs(banco_sql, finalizado)) == 3


def test_anonimizar_a_mesma_pessoa_de_novo_vence_o_pdf_anterior(
    como, tecnico, apoio, netafim_admin, finalizado, banco_sql, api
):
    # O conteúdo do PDF não muda na segunda vez: só a data da anonimização é outra.
    tecnico_api = como(tecnico)
    anonimizar(netafim_admin, "usuario", apoio.pk)
    link = tecnico_api.get(url_pdf(finalizado)).data["url"]
    anonimizar(netafim_admin, "usuario", apoio.pk)

    assert baixar(api, link).status_code == 404
    novo = tecnico_api.get(url_pdf(finalizado))
    assert novo.status_code == 200, novo.data
    assert baixar(api, novo.data["url"]).status_code == 200
    chaves = [p[1] for p in pdfs(banco_sql, finalizado)]
    assert len(set(chaves)) == 3
    assert all(servicos.chave_e_de_pdf_do_relatorio(chave) for chave in chaves)


def test_marca_muda_com_entidade_id_ou_data_e_nao_com_a_ordem(finalizado):
    def marca(*linhas):
        valores = ", ".join(["(%s, %s, %s::timestamptz)"] * len(linhas))
        with connection.cursor() as cursor:
            cursor.execute(
                f"select {servicos._MARCA} from (values {valores})"  # noqa: S608
                " as z (entidade, id_entidade, data_anonimizacao)",
                [valor for linha in linhas for valor in linha],
            )
            return cursor.fetchone()[0]

    cliente = ("cliente", 1, "2026-12-23 10:00:00.000001-03")
    usuario = ("usuario", 2, "2026-12-23 11:00:00-03")
    base = marca(cliente, usuario)
    assert re.fullmatch(r"[0-9a-f]{12}", base)
    assert marca(usuario, cliente) == base
    # O mesmo instante escrito em outro fuso não é outra anonimização.
    assert marca(("cliente", 1, "2026-12-23 13:00:00.000001+00"), usuario) == base
    diferentes = {
        base,
        marca(cliente),
        marca(("usuario", *cliente[1:]), usuario),
        marca(("cliente", 9, cliente[2]), usuario),
        marca(("cliente", 1, "2026-12-23 10:00:00.000002-03"), usuario),
    }
    assert len(diferentes) == 5


# ------------------------------------------------------------------------- quem não gera
def test_cliente_admin_recebe_409_e_nunca_o_pdf_antigo(
    como, tecnico, cliente, cliente_admin, netafim_admin, finalizado, banco_sql, api
):
    cliente_api = como(cliente_admin)
    lido = cliente_api.get(url_pdf(finalizado))
    assert lido.status_code == 200, lido.data

    anonimizar(netafim_admin, "cliente", cliente.pk)

    recusado = cliente_api.get(url_pdf(finalizado))
    assert recusado.status_code == 409
    assert recusado.data["codigo"] == "pdf_em_geracao"
    assert baixar(api, lido.data["url"]).status_code == 404
    assert len(pdfs(banco_sql, finalizado)) == 1

    # Depois que um operador gera o novo, ele recebe esse.
    assert como(tecnico).get(url_pdf(finalizado)).status_code == 200
    liberado = cliente_api.get(url_pdf(finalizado))
    assert liberado.status_code == 200
    assert CLIENTE not in texto_do_pdf(baixar_bytes(api, liberado.data["url"]))


# ------------------------------------------------------------------------- outros módulos
def test_pdf_mais_recente_e_ler_pdf_ignoram_o_pdf_vencido(
    como, tecnico, cliente, netafim_admin, finalizado
):
    def chamar(funcao, *args):
        with contexto.como_ator(tecnico.pk):
            return funcao(*args)

    antigo = chamar(servicos.pdf_mais_recente, finalizado)["id_relatorio_pdf"]
    assert chamar(servicos.ler_pdf, antigo).startswith(b"%PDF-")

    anonimizar(netafim_admin, "cliente", cliente.pk)

    assert chamar(servicos.pdf_mais_recente, finalizado) is None
    with pytest.raises(NotFound):
        chamar(servicos.ler_pdf, antigo)

    assert como(tecnico).get(url_pdf(finalizado)).status_code == 200
    novo = chamar(servicos.pdf_mais_recente, finalizado)["id_relatorio_pdf"]
    assert novo != antigo
    assert CLIENTE not in texto_do_pdf(chamar(servicos.ler_pdf, novo))
    with pytest.raises(NotFound):
        chamar(servicos.ler_pdf, antigo)


@pytest.mark.parametrize("com_assinatura_do_cliente", [True, False])
def test_a_data_do_pdf_nao_o_torna_valido_depois_da_anonimizacao(
    como,
    tecnico,
    cliente,
    netafim_admin,
    finalizado,
    banco_sql,
    api,
    com_assinatura_do_cliente,
):
    """O que vale é a marca gravada na chave. Uma data de geração posterior não muda nada."""
    if not com_assinatura_do_cliente:
        # Sem ela, só os nomes do cliente e da fazenda mudam, e eles não entram na impressão.
        como_sistema(
            banco_sql,
            "update assinatura set deletado_em = now() where tipo_assinante = 'cliente'",
        )
    link_antigo = como(tecnico).get(url_pdf(finalizado)).data["url"]
    anonimizar(netafim_admin, "cliente", cliente.pk)
    banco_sql.executar("update relatorio_pdf set data_geracao = now() + interval '1 day'")

    assert baixar(api, link_antigo).status_code == 404
    lido = como(tecnico).get(url_pdf(finalizado))

    assert lido.status_code == 200, lido.data
    assert CLIENTE not in texto_do_pdf(baixar_bytes(api, lido.data["url"]))


# ------------------------------------------------------------------------- corrida
# A anonimização roda numa segunda conexão real e só é confirmada quando o teste manda. Enquanto
# isso, a geração lê o banco sem enxergar a mudança, como aconteceria em produção.
@contextmanager
def anonimizacao_aberta(admin, entidade, id_entidade):
    """Executa a anonimização em outra conexão e entrega a função que a confirma."""
    destino = connections["default"].settings_dict
    with psycopg.connect(
        host=destino["HOST"],
        port=destino["PORT"],
        dbname=destino["NAME"],
        user=destino["USER"],
        password=destino["PASSWORD"],
    ) as outra:
        outra.execute("select set_config('app.current_user_id', %s, true)", [str(admin.pk)])
        outra.execute(f"select fn_anonimizar_{entidade}(%s)", [id_entidade])
        yield outra.commit


def _conferir_troca(como, tecnico, atendimento, banco_sql, api, nome):
    """O PDF da corrida não sai por caminho nenhum, e a leitura seguinte entrega o certo."""
    id_da_corrida = banco_sql.um("select max(id_relatorio_pdf) from relatorio_pdf")
    with contexto.como_ator(tecnico.pk):
        assert servicos.pdf_mais_recente(atendimento) is None
    with contexto.como_ator(tecnico.pk), pytest.raises(NotFound):
        servicos.ler_pdf(id_da_corrida)

    lido = como(tecnico).get(url_pdf(atendimento))
    assert lido.status_code == 200, lido.data
    assert nome not in texto_do_pdf(baixar_bytes(api, lido.data["url"]))
    quantos = len(pdfs(banco_sql, atendimento))

    # O PDF novo fica: ler de novo não gera outro, e o da corrida continua recusado.
    assert como(tecnico).get(url_pdf(atendimento)).status_code == 200
    assert len(pdfs(banco_sql, atendimento)) == quantos
    with contexto.como_ator(tecnico.pk), pytest.raises(NotFound):
        servicos.ler_pdf(id_da_corrida)


def test_pdf_gerado_antes_do_commit_da_anonimizacao_e_recusado_depois_dele(
    como, tecnico, cliente, netafim_admin, finalizado, banco_sql, api
):
    with anonimizacao_aberta(netafim_admin, "cliente", cliente.pk) as confirmar:
        _nomear(banco_sql, tecnico, "Nome corrigido")  # obriga a gerar outro PDF agora
        durante = como(tecnico).get(url_pdf(finalizado))
        assert durante.status_code == 200, durante.data
        assert len(pdfs(banco_sql, finalizado)) == 2
        confirmar()

    assert baixar(api, durante.data["url"]).status_code == 404
    _conferir_troca(como, tecnico, finalizado, banco_sql, api, CLIENTE)


@pytest.mark.parametrize("quem_gera", ["leitura", "alteracao"])
@pytest.mark.parametrize("momento", ["depois_de_ler_os_nomes", "durante_o_desenho"])
def test_anonimizacao_confirmada_no_meio_da_geracao_nao_entrega_o_pdf(
    como,
    tecnico,
    apoio,
    netafim_admin,
    finalizado,
    banco_sql,
    api,
    monkeypatch,
    _armazenamento_temporario,
    momento,
    quem_gera,
):
    with anonimizacao_aberta(netafim_admin, "usuario", apoio.pk) as confirmar:
        _nomear(banco_sql, tecnico, "Nome corrigido")
        if momento == "depois_de_ler_os_nomes":
            linhas_original = servicos._linhas

            def ler_e_confirmar(comando, *args):
                linhas = linhas_original(comando, *args)
                if "fn_especialistas_do_relatorio" in comando:
                    confirmar()
                return linhas

            monkeypatch.setattr(servicos, "_linhas", ler_e_confirmar)
        else:
            montar_original = pdf.montar_pdf

            def montar_e_confirmar(dados, ler_arquivo):
                confirmar()
                return montar_original(dados, ler_arquivo)

            monkeypatch.setattr(pdf, "montar_pdf", montar_e_confirmar)
        if quem_gera == "leitura":
            resposta = como(tecnico).get(url_pdf(finalizado))
        else:
            # O que finalizar, assinar e enviar arquivo fazem: geram e confirmam a transação, com
            # ou sem PDF no fim.
            with armazenamento.transacao_com_arquivos() as transacao:
                contexto.definir_ator(tecnico.pk)
                assert servicos.gerar_pdf_se_pronto(finalizado, transacao) is None
        monkeypatch.undo()

    if quem_gera == "leitura":
        # A recusa desfaz a transação, então o PDF com o nome antigo nem fica gravado.
        assert resposta.status_code == 409
        assert resposta.data["codigo"] == "pdf_em_geracao"
        assert len(pdfs(banco_sql, finalizado)) == 1
    else:
        # Aqui ele fica gravado, com o nome que já tinha sido lido, mas nasce sem valer.
        chave = pdfs(banco_sql, finalizado)[1][1]
        assert APOIO in texto_do_pdf((_armazenamento_temporario / chave).read_bytes())
    _conferir_troca(como, tecnico, finalizado, banco_sql, api, APOIO)


# ------------------------------------------------------------------------- o link falha fechado
@pytest.mark.parametrize("perda", ["conta_inativa", "atendimento_de_outro_cliente"])
def test_link_de_quem_perdeu_o_acesso_responde_404(
    como, tecnico, cliente_admin, finalizado, banco_sql, api, perda
):
    link = como(cliente_admin).get(url_pdf(finalizado)).data["url"]
    link_do_tecnico = como(tecnico).get(url_pdf(finalizado)).data["url"]
    assert baixar(api, link).status_code == 200

    if perda == "conta_inativa":
        como_sistema(
            banco_sql,
            "update usuario set situacao = 'inativo' where id_usuario = %s",
            cliente_admin.pk,
        )
    else:
        como_sistema(
            banco_sql,
            "update atendimento set id_cliente = null where id_atendimento = %s",
            finalizado,
        )

    assert baixar(api, link).status_code == 404
    # O link vale para quem pediu: o do técnico, que continua vendo o atendimento, segue valendo.
    assert baixar(api, link_do_tecnico).status_code == 200


def _baixar_com(api, dados):
    token = signing.dumps(dados, salt="relatorios.link-temporario")
    return api.get(f"/api/v1/relatorios/pdf/arquivo?{urlencode({'token': token})}")


def test_link_sem_ator_ou_sem_registro_responde_404(
    tecnico, finalizado, banco_sql, api, _armazenamento_temporario
):
    [(_, chave, hash_gravado, _)] = pdfs(banco_sql, finalizado)
    dados = {"chave": chave, "nome": "r.pdf", "hash": hash_gravado.strip(), "ator": tecnico.pk}
    assert _baixar_com(api, dados).status_code == 200

    # Formato emitido antes de o link guardar quem pediu, e um ator vazio.
    assert _baixar_com(api, {c: v for c, v in dados.items() if c != "ator"}).status_code == 404
    assert _baixar_com(api, {**dados, "ator": None}).status_code == 404
    assert _baixar_com(api, {**dados, "ator": tecnico.pk + 1000}).status_code == 404

    # Arquivo no armazenamento, com o hash certo e a chave no formato, mas sem registro no banco.
    sem_registro = servicos.chave_do_pdf(uuid4(), 1, "0" * 12)
    copia = _armazenamento_temporario / sem_registro
    copia.parent.mkdir(parents=True)
    copia.write_bytes((_armazenamento_temporario / chave).read_bytes())
    assert _baixar_com(api, {**dados, "chave": sem_registro}).status_code == 404


def test_download_nao_deixa_o_ator_na_conexao(como, tecnico, finalizado, api):
    link = como(tecnico).get(url_pdf(finalizado)).data["url"]
    assert baixar(api, link).status_code == 200
    with transaction.atomic(), connection.cursor() as cursor:
        cursor.execute("select app_usuario_id()")
        assert cursor.fetchone()[0] is None
