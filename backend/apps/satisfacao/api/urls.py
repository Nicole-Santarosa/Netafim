from django.urls import path

from apps.satisfacao.api.views import (
    DetalhePesquisaSatisfacaoView,
    ListaPesquisasSatisfacaoView,
    RegistrarRespostaPesquisaView,
)

urlpatterns = [
    path(
        "pesquisas-satisfacao",
        ListaPesquisasSatisfacaoView.as_view(),
        name="pesquisa-satisfacao-lista",
    ),
    path(
        "pesquisas-satisfacao/<int:id_pesquisa>",
        DetalhePesquisaSatisfacaoView.as_view(),
        name="pesquisa-satisfacao-detalhe",
    ),
    path(
        "pesquisas-satisfacao/<int:id_pesquisa>/respostas",
        RegistrarRespostaPesquisaView.as_view(),
        name="pesquisa-satisfacao-responder",
    ),
]
