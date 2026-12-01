from drf_spectacular.types import OpenApiTypes
from drf_spectacular.utils import OpenApiParameter, OpenApiResponse, extend_schema
from rest_framework import serializers, status
from rest_framework.exceptions import NotFound
from rest_framework.generics import ListAPIView
from rest_framework.permissions import IsAuthenticated
from rest_framework.response import Response
from rest_framework.views import APIView

from apps.satisfacao.api.serializers import (
    PesquisaSatisfacaoDetalheSerializer,
    PesquisaSatisfacaoSerializer,
    RegistrarRespostaPesquisaSerializer,
)
from apps.satisfacao.servicos import pesquisas
from apps.satisfacao.servicos.pesquisas import PerguntasInvalidas, PesquisaJaRespondida


class ListaPesquisasSatisfacaoView(ListAPIView):
    serializer_class = PesquisaSatisfacaoSerializer
    permission_classes = [IsAuthenticated]

    @extend_schema(
        tags=["satisfacao"],
        parameters=[
            OpenApiParameter(
                name="id_atendimento",
                type=OpenApiTypes.UUID,
                location=OpenApiParameter.QUERY,
                description="Filtra pela pesquisa vinculada a este atendimento.",
            )
        ],
    )
    def get(self, request, *args, **kwargs):
        return super().get(request, *args, **kwargs)

    def get_queryset(self):
        id_atendimento = self.request.query_params.get("id_atendimento")
        if id_atendimento:
            id_atendimento = serializers.UUIDField().run_validation(id_atendimento)
        return pesquisas.listar(id_atendimento)


class DetalhePesquisaSatisfacaoView(APIView):
    permission_classes = [IsAuthenticated]

    @extend_schema(
        tags=["satisfacao"],
        responses={
            200: PesquisaSatisfacaoDetalheSerializer,
            404: OpenApiResponse(description="Pesquisa não encontrada."),
        },
    )
    def get(self, request, id_pesquisa):
        pesquisa = pesquisas.obter(id_pesquisa)
        if pesquisa is None:
            raise NotFound("Pesquisa não encontrada.")
        return Response(PesquisaSatisfacaoDetalheSerializer(pesquisa).data)


class RegistrarRespostaPesquisaView(APIView):
    permission_classes = [IsAuthenticated]

    @extend_schema(
        tags=["satisfacao"],
        request=RegistrarRespostaPesquisaSerializer,
        responses={
            200: PesquisaSatisfacaoDetalheSerializer,
            404: OpenApiResponse(description="Pesquisa não encontrada ou fora do seu escopo."),
            409: OpenApiResponse(description="A pesquisa já foi respondida."),
        },
    )
    def post(self, request, id_pesquisa):
        entrada = RegistrarRespostaPesquisaSerializer(data=request.data)
        entrada.is_valid(raise_exception=True)
        try:
            pesquisa = pesquisas.registrar_resposta(
                id_pesquisa,
                entrada.validated_data["nota_geral"],
                entrada.validated_data["respostas"],
            )
        except PesquisaJaRespondida:
            return Response(
                {"detail": "A pesquisa já foi respondida."},
                status=status.HTTP_409_CONFLICT,
            )
        except PerguntasInvalidas as exc:
            raise serializers.ValidationError(
                {"respostas": "Uma ou mais perguntas informadas não existem."}
            ) from exc
        if pesquisa is None:
            raise NotFound("Pesquisa não encontrada ou fora do seu escopo.")
        return Response(PesquisaSatisfacaoDetalheSerializer(pesquisa).data)
