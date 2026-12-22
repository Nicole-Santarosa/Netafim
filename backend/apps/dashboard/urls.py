from django.urls import path

from apps.dashboard.views import ResumoGerencialView

urlpatterns = [
    path("dashboard/gerencial/", ResumoGerencialView.as_view(), name="dashboard-gerencial"),
]
