from drf_spectacular.utils import OpenApiResponse, extend_schema
from rest_framework.exceptions import NotFound
from rest_framework.generics import ListAPIView
from rest_framework.permissions import IsAuthenticated
from rest_framework.response import Response
from rest_framework.views import APIView

from apps.notificacoes.api.serializers import NotificacaoSerializer
from apps.notificacoes.servicos import notificacoes


class ListaNotificacoesView(ListAPIView):
    serializer_class = NotificacaoSerializer
    permission_classes = [IsAuthenticated]

    @extend_schema(tags=["notificacoes"])
    def get(self, request, *args, **kwargs):
        return super().get(request, *args, **kwargs)

    def get_queryset(self):
        return notificacoes.listar_do_usuario(self.request.user.pk)


class MarcarNotificacaoLidaView(APIView):
    permission_classes = [IsAuthenticated]

    @extend_schema(
        tags=["notificacoes"],
        request=None,
        responses={
            200: NotificacaoSerializer,
            404: OpenApiResponse(description="Notificação não encontrada."),
        },
    )
    def patch(self, request, id_notificacao):
        notificacao = notificacoes.marcar_como_lida(request.user.pk, id_notificacao)
        if notificacao is None:
            raise NotFound("Notificação não encontrada.")
        return Response(NotificacaoSerializer(notificacao).data)
