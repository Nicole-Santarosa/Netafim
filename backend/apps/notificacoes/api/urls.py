from django.urls import path

from apps.notificacoes.api.views import ListaNotificacoesView, MarcarNotificacaoLidaView

urlpatterns = [
    path("notificacoes", ListaNotificacoesView.as_view(), name="notificacoes-lista"),
    path(
        "notificacoes/<int:id_notificacao>/lida",
        MarcarNotificacaoLidaView.as_view(),
        name="notificacao-marcar-lida",
    ),
]
