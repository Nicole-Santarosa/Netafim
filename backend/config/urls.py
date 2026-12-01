from django.urls import include, path
from drf_spectacular.views import SpectacularAPIView, SpectacularSwaggerView

urlpatterns = [
    path("api/v1/", include("apps.contas.api.urls")),
    path("api/v1/", include("apps.notificacoes.api.urls")),
    path("api/v1/", include("apps.agendamentos.api.urls")),
    path("api/v1/", include("apps.satisfacao.api.urls")),
    path("api/schema/", SpectacularAPIView.as_view(), name="schema"),
    path("api/docs/", SpectacularSwaggerView.as_view(url_name="schema"), name="swagger-ui"),
]
