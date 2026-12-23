"""Rotas do relatório (contrato: docs/api/relatorios-openapi.yaml, versão 0.5.0).

As views só leem a entrada, chamam o serviço e escolhem o status HTTP. Quem é o usuário e o que
ele pode fazer é decidido pelo banco (RLS), com o ator definido pela autenticação JWT dentro da
transação da requisição (ATOMIC_REQUESTS).
"""

import io
import json
from urllib.parse import urlencode

from django.db.transaction import non_atomic_requests
from django.http import FileResponse, Http404
from django.utils import timezone
from django.utils.decorators import method_decorator
from drf_spectacular.utils import OpenApiParameter, OpenApiResponse, extend_schema
from rest_framework import status
from rest_framework.exceptions import ValidationError
from rest_framework.parsers import MultiPartParser
from rest_framework.permissions import AllowAny, IsAuthenticated
from rest_framework.response import Response
from rest_framework.views import APIView

from apps.contas import contexto
from apps.relatorios import armazenamento, servicos
from apps.relatorios.serializers import (
    AssinaturaEntradaSerializer,
    AssinaturaSerializer,
    EvidenciaEntradaSerializer,
    EvidenciaSerializer,
    RelatorioEntradaSerializer,
    RelatorioPdfSerializer,
    RelatorioSerializer,
    TipoTreinamentoSerializer,
)


def _criado_ou_ok(criado: bool) -> int:
    return status.HTTP_201_CREATED if criado else status.HTTP_200_OK


class EvidenciasView(APIView):
    permission_classes = [IsAuthenticated]

    @extend_schema(
        tags=["evidencias"],
        request=EvidenciaEntradaSerializer,
        responses={200: EvidenciaSerializer, 201: EvidenciaSerializer},
    )
    def post(self, request, id_atendimento):
        entrada = EvidenciaEntradaSerializer(data=request.data)
        entrada.is_valid(raise_exception=True)
        evidencia, criada = servicos.registrar_evidencia(id_atendimento, entrada.validated_data)
        return Response(EvidenciaSerializer(evidencia).data, status=_criado_ou_ok(criada))


@method_decorator(non_atomic_requests, name="dispatch")
class _ViewQueGravaArquivo(APIView):
    """Troca a transação do ATOMIC_REQUESTS por uma que apaga o arquivo se não for confirmada.

    A autenticação roda dentro do ``super().dispatch``, então o ator do RLS vale como nas demais.
    """

    def dispatch(self, request, *args, **kwargs):
        with armazenamento.transacao_com_arquivos() as self.transacao:
            return super().dispatch(request, *args, **kwargs)


class RelatorioView(_ViewQueGravaArquivo):
    """GET devolve o relatório do atendimento; PUT cria ou atualiza o rascunho.

    Grava arquivo porque a alteração de um relatório finalizado (Netafim Admin) gera um PDF
    novo."""

    permission_classes = [IsAuthenticated]

    @extend_schema(tags=["relatorio"], responses=RelatorioSerializer)
    def get(self, request, id_atendimento):
        return Response(RelatorioSerializer(servicos.obter_relatorio(id_atendimento)).data)

    @extend_schema(
        tags=["relatorio"],
        request=RelatorioEntradaSerializer,
        responses={200: RelatorioSerializer, 201: RelatorioSerializer},
    )
    def put(self, request, id_atendimento):
        entrada = RelatorioEntradaSerializer(data=request.data)
        entrada.is_valid(raise_exception=True)
        relatorio, criado = servicos.salvar_relatorio(
            id_atendimento, entrada.validated_data, request.user, self.transacao
        )
        return Response(RelatorioSerializer(relatorio).data, status=_criado_ou_ok(criado))


class FinalizarRelatorioView(_ViewQueGravaArquivo):
    """Finaliza e, se todos os arquivos das evidências já chegaram, grava o PDF."""

    permission_classes = [IsAuthenticated]

    @extend_schema(tags=["relatorio"], request=None, responses=RelatorioSerializer)
    def post(self, request, id_atendimento):
        relatorio = servicos.finalizar_relatorio(id_atendimento, self.transacao)
        return Response(RelatorioSerializer(relatorio).data)


class ArquivoDaEvidenciaView(_ViewQueGravaArquivo):
    """Recebe os bytes da evidência no corpo, sem parser: o arquivo é lido em blocos direto da
    requisição, para um vídeo grande não ser carregado inteiro na memória."""

    permission_classes = [IsAuthenticated]

    @extend_schema(
        tags=["evidencias"],
        request={"application/octet-stream": {"type": "string", "format": "binary"}},
        responses={
            200: EvidenciaSerializer,
            422: OpenApiResponse(description="arquivo_divergente"),
        },
    )
    def put(self, request, id_evidencia):
        evidencia, conferiu = servicos.receber_arquivo(
            id_evidencia, request._request, request.content_type, self.transacao
        )
        if not conferiu:
            # Resposta direta (sem exceção) para a marcação de erro e a tentativa ficarem gravadas.
            return Response(
                {
                    "codigo": "arquivo_divergente",
                    "detail": "O tamanho ou o SHA-256 do arquivo não bate com o registrado.",
                },
                status=status.HTTP_422_UNPROCESSABLE_ENTITY,
            )
        return Response(EvidenciaSerializer(evidencia).data)


class AssinaturasView(_ViewQueGravaArquivo):
    """Assinatura em multipart: a parte ``dados`` (JSON) e, no desenho, a parte ``imagem``."""

    permission_classes = [IsAuthenticated]
    parser_classes = [MultiPartParser]

    @extend_schema(
        tags=["assinaturas"],
        request={"multipart/form-data": {"type": "object"}},
        responses={200: AssinaturaSerializer, 201: AssinaturaSerializer},
    )
    def post(self, request, id_atendimento):
        try:
            dados = json.loads(request.data.get("dados") or "")
        except (TypeError, ValueError):
            raise ValidationError({"dados": ["Envie os dados da assinatura em JSON."]}) from None
        entrada = AssinaturaEntradaSerializer(data=dados)
        entrada.is_valid(raise_exception=True)
        assinatura, criada = servicos.registrar_assinatura(
            id_atendimento,
            entrada.validated_data,
            request.FILES.get("imagem"),
            request.user.pk,
            self.transacao,
        )
        return Response(AssinaturaSerializer(assinatura).data, status=_criado_ou_ok(criada))


class TiposTreinamentoView(APIView):
    """GET com o catálogo oficial de tipos de treinamento, para o aplicativo montar a seleção
    múltipla do relatório de Treinamento. Sem paginação: o catálogo é pequeno e o aplicativo
    precisa dele inteiro, inclusive para guardar uma cópia e funcionar sem rede."""

    permission_classes = [IsAuthenticated]

    @extend_schema(tags=["relatorio"], responses=TipoTreinamentoSerializer(many=True))
    def get(self, request):
        tipos = servicos.listar_tipos_treinamento()
        return Response(TipoTreinamentoSerializer(tipos, many=True).data)


class PdfDoRelatorioView(_ViewQueGravaArquivo):
    """Metadados do PDF do conteúdo atual e um link temporário para baixar o arquivo.

    Grava arquivo porque, se o PDF ainda não foi gerado (falha na finalização, por exemplo), a
    chamada tenta gerar de novo.
    """

    permission_classes = [IsAuthenticated]

    @extend_schema(
        tags=["relatorio"],
        responses={
            200: RelatorioPdfSerializer,
            409: OpenApiResponse(description="pdf_em_geracao"),
            503: OpenApiResponse(description="pdf_indisponivel"),
        },
    )
    def get(self, request, id_atendimento):
        registro, nome = servicos.obter_pdf(id_atendimento, self.transacao)
        token = armazenamento.token_do_link(
            registro["storage_key"], nome, registro["hash_arquivo"].strip(), request.user.pk
        )
        url = request.build_absolute_uri(
            f"/api/v1/relatorios/pdf/arquivo?{urlencode({'token': token})}"
        )
        dados = {
            **registro,
            "url": url,
            "expira_em": armazenamento.expiracao_do_link(timezone.now()),
        }
        return Response(RelatorioPdfSerializer(dados).data)


class ArquivoDoPdfView(APIView):
    """Download pelo link temporário. Sem JWT: quem tem o link baixa até ele expirar, no tempo de
    RELATORIO_PDF_LINK_MINUTOS. O token leva a chave, o nome e o hash do arquivo e o id de quem
    pediu o link.

    O link não vale mais do que o acesso de quem o pediu. A cada download o banco responde, com
    esse usuário como ator, se ele ainda vê o atendimento e se o PDF não venceu por uma
    anonimização. Qualquer dúvida é 404, igual a link inválido, sem dizer o motivo.
    """

    authentication_classes = []
    permission_classes = [AllowAny]

    @extend_schema(
        tags=["relatorio"],
        parameters=[OpenApiParameter("token", str, required=True)],
        responses={
            (200, "application/pdf"): OpenApiResponse(description="O PDF."),
            404: OpenApiResponse(description="Link inválido ou expirado."),
            503: OpenApiResponse(description="pdf_indisponivel"),
        },
    )
    def get(self, request):
        lido = armazenamento.ler_token_do_link(request.query_params.get("token", ""))
        # A assinatura do token prova que ele saiu daqui, mas não que a chave é de um PDF. Esta rota
        # só entrega PDF de relatório, então a chave precisa ter o formato exato.
        if lido is None or not servicos.chave_e_de_pdf_do_relatorio(lido[0]):
            raise Http404("Link inválido ou expirado.")
        chave, nome, hash_esperado, id_usuario = lido
        # O id veio de um token assinado por esta API, então pode virar o ator, como o do JWT. Vale
        # só na transação desta requisição (ATOMIC_REQUESTS). Sem ator o RLS esconderia tudo.
        contexto.definir_ator(id_usuario)
        if not servicos.pdf_pode_ser_baixado(chave):
            raise Http404("Link inválido ou expirado.")
        # Link válido e arquivo que não pode ser entregue (sumiu ou não é o que foi gerado): não
        # é link inválido, então não é 404, e sim 503.
        conteudo = servicos.ler_arquivo_do_pdf(chave, hash_esperado)
        resposta = FileResponse(
            io.BytesIO(conteudo), content_type="application/pdf", as_attachment=True, filename=nome
        )
        resposta["Cache-Control"] = "private, no-store"
        return resposta
