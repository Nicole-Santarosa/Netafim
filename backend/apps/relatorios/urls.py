from django.urls import path

from apps.relatorios.views import (
    ArquivoDaEvidenciaView,
    AssinaturasView,
    EvidenciasView,
    FinalizarRelatorioView,
    RelatorioView,
    TiposTreinamentoView,
)

# Contrato: docs/api/relatorios-openapi.yaml (versão 0.3.0). O PDF (GET .../relatorio/pdf)
# entra em outro PR, junto com a geração no servidor.
urlpatterns = [
    path("atendimentos/<uuid:id_atendimento>/relatorio", RelatorioView.as_view()),
    path(
        "atendimentos/<uuid:id_atendimento>/relatorio/finalizar",
        FinalizarRelatorioView.as_view(),
    ),
    path("atendimentos/<uuid:id_atendimento>/evidencias", EvidenciasView.as_view()),
    path("evidencias/<uuid:id_evidencia>/arquivo", ArquivoDaEvidenciaView.as_view()),
    path("atendimentos/<uuid:id_atendimento>/assinaturas", AssinaturasView.as_view()),
    path("tipos-treinamento", TiposTreinamentoView.as_view()),
]
