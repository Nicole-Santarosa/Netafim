from drf_spectacular.utils import OpenApiParameter, OpenApiResponse, extend_schema
from rest_framework import serializers, status
from rest_framework.exceptions import NotFound
from rest_framework.generics import ListAPIView
from rest_framework.permissions import IsAuthenticated
from rest_framework.response import Response
from rest_framework.views import APIView

from apps.agendamentos.api.serializers import (
    AgendamentoSerializer,
    CriarAgendamentoSerializer,
    ReagendarSerializer,
)
from apps.agendamentos.servicos import agendamentos


class ListaAgendamentosView(ListAPIView):
    serializer_class = AgendamentoSerializer
    permission_classes = [IsAuthenticated]

    @extend_schema(
        tags=["agendamentos"],
        parameters=[
            OpenApiParameter(
                name="id_atendimento",
                type=str,
                location=OpenApiParameter.QUERY,
                description="Filtra pelo UUID do atendimento.",
            )
        ],
    )
    def get(self, request, *args, **kwargs):
        return super().get(request, *args, **kwargs)

    def get_queryset(self):
        id_atendimento = self.request.query_params.get("id_atendimento")
        if id_atendimento:
            id_atendimento = serializers.UUIDField().run_validation(id_atendimento)
        return agendamentos.listar(id_atendimento)

    @extend_schema(
        tags=["agendamentos"],
        request=CriarAgendamentoSerializer,
        responses={201: AgendamentoSerializer},
    )
    def post(self, request, *args, **kwargs):
        entrada = CriarAgendamentoSerializer(data=request.data)
        entrada.is_valid(raise_exception=True)
        agendamento = agendamentos.criar(
            entrada.validated_data["id_atendimento"],
            entrada.validated_data["data_hora_agendada"],
            request.user.pk,
        )
        if agendamento is None:
            raise NotFound("Atendimento não encontrado ou fora do seu escopo.")
        return Response(
            AgendamentoSerializer(agendamento).data,
            status=status.HTTP_201_CREATED,
        )


class DetalheAgendamentoView(APIView):
    permission_classes = [IsAuthenticated]

    @extend_schema(tags=["agendamentos"], responses=AgendamentoSerializer)
    def get(self, request, id_agendamento):
        agendamento = agendamentos.obter(id_agendamento)
        if agendamento is None:
            raise NotFound("Agendamento não encontrado.")
        return Response(AgendamentoSerializer(agendamento).data)


class ReagendarView(APIView):
    permission_classes = [IsAuthenticated]

    @extend_schema(
        tags=["agendamentos"],
        request=ReagendarSerializer,
        responses={
            201: AgendamentoSerializer,
            404: OpenApiResponse(description="Agendamento ativo não encontrado."),
        },
    )
    def post(self, request, id_agendamento):
        entrada = ReagendarSerializer(data=request.data)
        entrada.is_valid(raise_exception=True)
        novo = agendamentos.reagendar(
            id_agendamento,
            entrada.validated_data["data_hora_agendada"],
            request.user.pk,
        )
        if novo is None:
            raise NotFound("Agendamento ativo não encontrado.")
        return Response(AgendamentoSerializer(novo).data, status=status.HTTP_201_CREATED)


class CancelarAgendamentoView(APIView):
    permission_classes = [IsAuthenticated]

    @extend_schema(
        tags=["agendamentos"],
        request=None,
        responses={
            204: None,
            404: OpenApiResponse(description="Agendamento ativo não encontrado."),
        },
    )
    def post(self, request, id_agendamento):
        agendamento = agendamentos.cancelar(id_agendamento)
        if agendamento is None:
            raise NotFound("Agendamento ativo não encontrado.")
        return Response(status=status.HTTP_204_NO_CONTENT)
