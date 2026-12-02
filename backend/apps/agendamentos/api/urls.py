from django.urls import path

from apps.agendamentos.api.views import (
    CancelarAgendamentoView,
    DetalheAgendamentoView,
    ListaAgendamentosView,
    ReagendarView,
)

urlpatterns = [
    path("agendamentos", ListaAgendamentosView.as_view(), name="agendamento-lista"),
    path(
        "agendamentos/<int:id_agendamento>",
        DetalheAgendamentoView.as_view(),
        name="agendamento-detalhe",
    ),
    path(
        "agendamentos/<int:id_agendamento>/reagendar",
        ReagendarView.as_view(),
        name="agendamento-reagendar",
    ),
    path(
        "agendamentos/<int:id_agendamento>/cancelar",
        CancelarAgendamentoView.as_view(),
        name="agendamento-cancelar",
    ),
]
