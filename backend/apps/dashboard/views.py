from drf_spectacular.utils import extend_schema
from rest_framework.permissions import IsAuthenticated
from rest_framework.response import Response
from rest_framework.views import APIView

from apps.contas.constantes import Permissao
from apps.contas.escopo import RequerPermissao
from apps.dashboard.serializers import ResumoGerencialSerializer
from apps.dashboard.services import montar_resumo_gerencial


class ResumoGerencialView(APIView):
    permission_classes = [IsAuthenticated, RequerPermissao.de(Permissao.DASHBOARD_GERENCIAL)]

    @extend_schema(tags=["dashboard"], responses=ResumoGerencialSerializer)
    def get(self, request):
        resumo = montar_resumo_gerencial()
        return Response(ResumoGerencialSerializer(resumo).data)
