"""Montagem do PDF do relatório finalizado (decisão do grupo no #57: o servidor gera o PDF).

Este módulo só desenha: recebe os dados já lidos do banco (``servicos._dados_do_pdf``) e uma
função que devolve os bytes de um arquivo pela ``storage_key``. Não consulta o banco nem grava
nada, para o desenho poder mudar sem mexer nas regras.

As fotos são reduzidas antes de entrar no PDF (lado maior de até 1600 px, JPEG): uma foto pode ter
até 20 MB, e o PDF precisa caber num e-mail. Imagem que não abre (arquivo corrompido ou formato
inesperado) não impede o PDF: no lugar dela entra um aviso.
"""

import io
import logging
from collections.abc import Callable
from datetime import date, datetime
from xml.sax.saxutils import escape

from django.utils import timezone
from PIL import Image as ImagemPil
from PIL import ImageOps
from pillow_heif import register_heif_opener
from reportlab.lib import colors
from reportlab.lib.pagesizes import A4
from reportlab.lib.styles import ParagraphStyle, getSampleStyleSheet
from reportlab.lib.units import cm
from reportlab.platypus import (
    Image,
    KeepTogether,
    Paragraph,
    SimpleDocTemplate,
    Spacer,
    Table,
    TableStyle,
)

logger = logging.getLogger(__name__)

# O Pillow não abre HEIC sozinho, e o banco e o contrato aceitam foto image/heic. Sem este
# registro a foto viraria o aviso de imagem indisponível no PDF gravado, que não é refeito.
register_heif_opener()

LerArquivo = Callable[[str], bytes | None]

LADO_MAXIMO_DA_FOTO = 1600
QUALIDADE_DA_FOTO = 80
VERDE_NETAFIM = colors.HexColor("#00843D")

NOMES_DOS_MOTIVOS = {
    "digital_farming": "Digital Farming",
    "duvidas": "Dúvidas",
    "entrega_tecnica": "Entrega Técnica",
    "pos_venda": "Pós-venda",
    "programacao_feiras": "Programação de Feiras",
    "treinamento": "Treinamento",
}
NOMES_DOS_TIPOS_DE_ATENDIMENTO = {"online": "Online", "presencial": "Presencial"}
NOMES_DAS_ETAPAS = {
    "constatacao": "Constatações",
    "atividade": "Atividades executadas",
    "geral": "Atendimento",
    "anexo_extra": "Anexos",
}
NOMES_DOS_TIPOS_DE_ARQUIVO = {"foto": "Foto", "video": "Vídeo", "documento": "Documento"}
NOMES_DOS_ASSINANTES = {"especialista": "Especialista", "cliente": "Cliente"}
NOMES_DOS_PAPEIS = {"responsavel": "Responsável", "apoio": "Apoio"}

# Textos do relatório, na ordem do formulário oficial. Campo vazio não aparece: cada motivo
# preenche só os seus (tabela motivo_campo_relatorio).
CAMPOS_DE_TEXTO = (
    ("descricao_constatacoes", "Constatações"),
    ("atividades_executadas", "Atividades executadas"),
    ("plano_acao", "Plano de ação"),
    ("local_treinamento", "Local do treinamento"),
    ("qtd_pessoas_treinadas", "Número de pessoas treinadas"),
    ("estacao_funcionando", "Estação funcionando"),
    ("conclusao_visita", "Conclusão"),
)


def _estilos() -> dict[str, ParagraphStyle]:
    base = getSampleStyleSheet()
    return {
        "titulo": ParagraphStyle(
            "titulo", parent=base["Title"], textColor=VERDE_NETAFIM, spaceAfter=4
        ),
        "subtitulo": ParagraphStyle(
            "subtitulo", parent=base["Normal"], alignment=1, textColor=colors.grey
        ),
        "secao": ParagraphStyle(
            "secao",
            parent=base["Heading2"],
            textColor=VERDE_NETAFIM,
            spaceBefore=14,
            spaceAfter=6,
        ),
        "rotulo": ParagraphStyle("rotulo", parent=base["Normal"], fontName="Helvetica-Bold"),
        "texto": ParagraphStyle("texto", parent=base["Normal"], leading=14),
        "legenda": ParagraphStyle(
            "legenda", parent=base["Normal"], fontSize=8, textColor=colors.grey, alignment=1
        ),
    }


def _texto(valor) -> str:
    """Texto do usuário pronto para o Paragraph: escapa o XML e mantém as quebras de linha."""
    if valor is None:
        return "—"
    if isinstance(valor, bool):
        return "Sim" if valor else "Não"
    if isinstance(valor, datetime):
        return timezone.localtime(valor).strftime("%d/%m/%Y %H:%M")
    if isinstance(valor, date):
        return valor.strftime("%d/%m/%Y")
    return escape(str(valor)).replace("\n", "<br/>")


def _imagem(conteudo: bytes | None, largura: float, altura: float, *, foto: bool):
    """Flowable da imagem cabendo em largura x altura, ou ``None`` se não abrir."""
    if not conteudo:
        return None
    try:
        with ImagemPil.open(io.BytesIO(conteudo)) as original:
            imagem = ImageOps.exif_transpose(original)
            if foto:
                imagem = imagem.convert("RGB")
                imagem.thumbnail((LADO_MAXIMO_DA_FOTO, LADO_MAXIMO_DA_FOTO))
                saida = io.BytesIO()
                imagem.save(saida, "JPEG", quality=QUALIDADE_DA_FOTO)
            else:
                saida = io.BytesIO()
                imagem.save(saida, "PNG")
            largura_px, altura_px = imagem.size
    except Exception:  # Pillow levanta vários tipos para arquivo inválido
        logger.warning("imagem do relatório não pôde ser incluída no PDF", exc_info=True)
        return None
    escala = min(largura / largura_px, altura / altura_px)
    saida.seek(0)
    return Image(saida, width=largura_px * escala, height=altura_px * escala)


def _tabela_de_dados(linhas, estilos) -> Table:
    corpo = [
        [Paragraph(escape(rotulo), estilos["rotulo"]), Paragraph(_texto(valor), estilos["texto"])]
        for rotulo, valor in linhas
    ]
    tabela = Table(corpo, colWidths=[5 * cm, 12 * cm])
    tabela.setStyle(
        TableStyle(
            [
                ("VALIGN", (0, 0), (-1, -1), "TOP"),
                ("LINEBELOW", (0, 0), (-1, -1), 0.25, colors.lightgrey),
                ("BOTTOMPADDING", (0, 0), (-1, -1), 4),
            ]
        )
    )
    return tabela


def _secao_evidencias(evidencias, ler_arquivo: LerArquivo, estilos) -> list:
    if not evidencias:
        return []
    partes = [Paragraph("Evidências", estilos["secao"])]
    celulas, sem_imagem = [], []
    for evidencia in evidencias:
        etapa = NOMES_DAS_ETAPAS.get(evidencia["etapa"], evidencia["etapa"])
        legenda = f"{etapa} · {_texto(evidencia['data_captura'])}"
        imagem = None
        if evidencia["tipo_arquivo"] == "foto":
            imagem = _imagem(ler_arquivo(evidencia["storage_key"]), 8 * cm, 6 * cm, foto=True)
        if imagem is None:
            tipo = NOMES_DOS_TIPOS_DE_ARQUIVO.get(
                evidencia["tipo_arquivo"], evidencia["tipo_arquivo"]
            )
            aviso = "" if evidencia["tipo_arquivo"] != "foto" else " (imagem indisponível)"
            sem_imagem.append(f"{tipo}{aviso}: {legenda}")
            continue
        celulas.append([imagem, Paragraph(legenda, estilos["legenda"])])
    if celulas:
        linhas = []
        for inicio in range(0, len(celulas), 2):
            par = celulas[inicio : inicio + 2]
            linhas.append([c[0] for c in par] + [""] * (2 - len(par)))
            linhas.append([c[1] for c in par] + [""] * (2 - len(par)))
        grade = Table(linhas, colWidths=[8.5 * cm, 8.5 * cm])
        grade.setStyle(TableStyle([("ALIGN", (0, 0), (-1, -1), "CENTER")]))
        partes.append(grade)
    for linha in sem_imagem:
        partes.append(Paragraph(linha, estilos["texto"]))
    return partes


def _secao_assinaturas(
    assinaturas, ler_arquivo: LerArquivo, estilos, versao_do_relatorio: int | None = None
) -> list:
    """Seção de assinaturas: todas as ativas, cada uma com a versão do relatório em que foi feita.

    Editar o texto de um relatório finalizado sobe a versão, mas as assinaturas continuam ativas e
    entram no PDF novo. Sem a versão ao lado, ele pareceria assinado sobre o texto novo. Por isso,
    quando a assinatura é de uma versão anterior à do PDF, o texto avisa que o relatório mudou
    depois. Só números de versão entram nessas frases, nunca texto digitado pelo usuário.
    """
    if not assinaturas:
        return []
    blocos = []
    for assinatura in assinaturas:
        quem = NOMES_DOS_ASSINANTES.get(assinatura["tipo_assinante"], "")
        linhas = [
            Paragraph(f"{quem}: {_texto(assinatura['nome_assinante'])}", estilos["rotulo"]),
            Paragraph(f"Assinado em {_texto(assinatura['data_hora'])}", estilos["texto"]),
        ]
        # Registro sem a versão (dados montados à mão): não há o que afirmar, então nada é escrito.
        versao_assinada = assinatura.get("versao_relatorio_assinada")
        if versao_assinada is not None:
            linhas.append(
                Paragraph(f"Assinada na versão {versao_assinada} do relatório", estilos["texto"])
            )
            if versao_do_relatorio is not None and versao_assinada < versao_do_relatorio:
                linhas.append(
                    Paragraph(
                        "O relatório foi alterado depois desta assinatura e está na versão "
                        f"{versao_do_relatorio}",
                        estilos["texto"],
                    )
                )
        if assinatura["forma_assinatura"] == "desenho" and assinatura.get("titular_anonimizado"):
            aviso = Paragraph("(desenho omitido: titular anonimizado)", estilos["legenda"])
            linhas.insert(0, aviso)
        elif assinatura["forma_assinatura"] == "desenho" and assinatura["storage_key"]:
            desenho = _imagem(ler_arquivo(assinatura["storage_key"]), 7 * cm, 3 * cm, foto=False)
            if desenho is not None:
                desenho.hAlign = "LEFT"
            linhas.insert(0, desenho or Paragraph("(desenho indisponível)", estilos["legenda"]))
        blocos.append(KeepTogether([*linhas, Spacer(1, 10)]))
    return [Paragraph("Assinaturas", estilos["secao"]), *blocos]


def _rodape(dados: dict):
    texto = (
        f"{dados['protocolo']} · versão {dados['versao']} do relatório · gerado em "
        f"{timezone.localtime(dados['gerado_em']).strftime('%d/%m/%Y %H:%M')}"
    )

    def desenhar(canvas, documento):
        canvas.saveState()
        canvas.setFont("Helvetica", 8)
        canvas.setFillColor(colors.grey)
        canvas.drawString(2 * cm, 1.2 * cm, texto)
        canvas.drawRightString(A4[0] - 2 * cm, 1.2 * cm, f"Página {documento.page}")
        canvas.restoreState()

    return desenhar


def montar_pdf(dados: dict, ler_arquivo: LerArquivo) -> bytes:
    """Bytes do PDF do relatório. ``ler_arquivo(storage_key)`` devolve o arquivo ou ``None``."""
    estilos = _estilos()
    motivo = NOMES_DOS_MOTIVOS.get(dados["motivo"], dados["motivo"])
    partes: list = [
        Paragraph("Relatório do Atendimento", estilos["titulo"]),
        Paragraph(f"{escape(dados['protocolo'])} · {escape(motivo)}", estilos["subtitulo"]),
        Paragraph("Dados do atendimento", estilos["secao"]),
    ]
    linhas = [
        ("Protocolo", dados["protocolo"]),
        ("Motivo", motivo),
    ]
    if dados.get("tipo_atendimento"):
        linhas.append(
            (
                "Tipo de atendimento",
                NOMES_DOS_TIPOS_DE_ATENDIMENTO.get(
                    dados["tipo_atendimento"], dados["tipo_atendimento"]
                ),
            )
        )
    for rotulo, chave in (("Cliente", "cliente"), ("Fazenda", "fazenda"), ("Cidade", "cidade")):
        if dados.get(chave):
            linhas.append((rotulo, dados[chave]))
    linhas += [
        ("Abertura", dados["data_abertura"]),
        ("Finalização do relatório", dados["data_finalizacao"]),
    ]
    especialistas = [
        f"{e['nome']} ({NOMES_DOS_PAPEIS.get(e['papel'], e['papel'])})"
        for e in dados.get("especialistas", [])
    ]
    if especialistas:
        linhas.append(("Especialistas", "\n".join(especialistas)))
    if dados.get("tipos_treinamento"):
        linhas.append(("Tipos de treinamento", "\n".join(dados["tipos_treinamento"])))
    partes.append(_tabela_de_dados(linhas, estilos))

    textos = [
        (rotulo, dados["relatorio"][campo])
        for campo, rotulo in CAMPOS_DE_TEXTO
        if dados["relatorio"].get(campo) not in (None, "")
    ]
    if textos:
        partes.append(Paragraph("Relatório", estilos["secao"]))
        for rotulo, valor in textos:
            partes.append(Paragraph(escape(rotulo), estilos["rotulo"]))
            partes.append(Paragraph(_texto(valor), estilos["texto"]))
            partes.append(Spacer(1, 6))

    partes += _secao_evidencias(dados.get("evidencias", []), ler_arquivo, estilos)
    partes += _secao_assinaturas(
        dados.get("assinaturas", []), ler_arquivo, estilos, dados.get("versao")
    )

    saida = io.BytesIO()
    documento = SimpleDocTemplate(
        saida,
        pagesize=A4,
        leftMargin=2 * cm,
        rightMargin=2 * cm,
        topMargin=2 * cm,
        bottomMargin=2 * cm,
        title=f"Relatório do Atendimento {dados['protocolo']}",
        author="Netafim",
        invariant=True,
    )
    rodape = _rodape(dados)
    documento.build(partes, onFirstPage=rodape, onLaterPages=rodape)
    return saida.getvalue()
