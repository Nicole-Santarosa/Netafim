"""Gestão de usuários, organizações, perfis, domínios e aparelhos."""

from django.db import transaction
from django.db.models import Q
from django.shortcuts import get_object_or_404
from django.utils import timezone
from drf_spectacular.types import OpenApiTypes
from drf_spectacular.utils import (
    OpenApiParameter,
    OpenApiResponse,
    extend_schema,
    extend_schema_view,
)
from rest_framework import mixins, status, viewsets
from rest_framework.decorators import action
from rest_framework.permissions import IsAuthenticated
from rest_framework.response import Response

from ..constantes import Permissao as P
from ..constantes import StatusOrganizacao, TipoOrganizacao
from ..escopo import RequerPermissao, SomenteNetafimAdmin, usuarios_visiveis
from ..excecoes import ErroNegocio, SemPermissao
from ..models import (
    Cliente,
    Dispositivo,
    Distribuidor,
    DominioEmailCorporativo,
    Perfil,
    PerfilPermissao,
    Permissao,
    Propriedade,
)
from ..servicos import auditoria, mfa, titular, usuarios
from ..servicos.auditoria import Acao
from . import serializers as s

# --------------------------------------------------------------------------- usuários

FILTROS_USUARIO = [
    OpenApiParameter("situacao", OpenApiTypes.STR, description="pendente, ativo, ..."),
    OpenApiParameter("tipo_organizacao", OpenApiTypes.STR),
    OpenApiParameter("id_distribuidor", OpenApiTypes.INT),
    OpenApiParameter("id_cliente", OpenApiTypes.INT),
    OpenApiParameter("busca", OpenApiTypes.STR, description="Parte do nome ou do e-mail"),
]


@extend_schema_view(
    list=extend_schema(parameters=FILTROS_USUARIO),
    create=extend_schema(request=s.CriarUsuarioSerializer, responses={201: s.UsuarioSerializer}),
    partial_update=extend_schema(request=s.AtualizarDadosSerializer, responses=s.UsuarioSerializer),
)
@extend_schema(tags=["usuarios"])
class UsuarioViewSet(
    mixins.ListModelMixin,
    mixins.RetrieveModelMixin,
    mixins.DestroyModelMixin,
    viewsets.GenericViewSet,
):
    """
    Lista e gerencia usuários no escopo do ator: o Netafim Admin vê todos; admins de
    distribuidor e de cliente veem só a própria organização.
    """

    serializer_class = s.UsuarioSerializer
    lookup_field = "id_usuario"
    lookup_value_regex = r"\d+"
    permission_classes = [RequerPermissao.de(P.EDITAR_USUARIO, P.CRIAR_USUARIO, P.APROVAR_CADASTRO)]

    def get_queryset(self):
        qs = usuarios_visiveis(self.request.user).order_by("nome", "id_usuario")
        if self.action != "list":
            return qs
        params = self.request.query_params
        if situacao := params.get("situacao"):
            qs = qs.filter(situacao=situacao)
        if tipo := params.get("tipo_organizacao"):
            qs = qs.filter(tipo_organizacao=tipo)
        if id_distribuidor := params.get("id_distribuidor"):
            qs = qs.filter(distribuidor_id=id_distribuidor)
        if id_cliente := params.get("id_cliente"):
            qs = qs.filter(cliente_id=id_cliente)
        if busca := params.get("busca", "").strip():
            qs = qs.filter(Q(nome__icontains=busca) | Q(email__icontains=busca))
        return qs

    def _resposta(self, usuario, codigo=status.HTTP_200_OK):
        usuario = usuarios_visiveis(self.request.user).filter(pk=usuario.pk).first() or usuario
        return Response(s.UsuarioSerializer(usuario).data, status=codigo)

    def create(self, request):
        entrada = s.CriarUsuarioSerializer(data=request.data)
        entrada.is_valid(raise_exception=True)
        novo = usuarios.criar_por_admin(request.user, request=request, **entrada.validated_data)
        return self._resposta(novo, status.HTTP_201_CREATED)

    def partial_update(self, request, id_usuario=None):
        alvo = self.get_object()
        entrada = s.AtualizarDadosSerializer(data=request.data, partial=True)
        entrada.is_valid(raise_exception=True)
        usuarios.editar(request.user, alvo, request=request, **entrada.validated_data)
        return self._resposta(alvo)

    def destroy(self, request, id_usuario=None):
        usuarios.excluir(request.user, self.get_object(), request=request)
        return Response(status=status.HTTP_204_NO_CONTENT)

    @extend_schema(request=s.AprovarSerializer, responses=s.UsuarioSerializer)
    @action(detail=True, methods=["post"])
    def aprovar(self, request, id_usuario=None):
        entrada = s.AprovarSerializer(data=request.data)
        entrada.is_valid(raise_exception=True)
        alvo = usuarios.aprovar(
            request.user, self.get_object(), request=request, **entrada.validated_data
        )
        return self._resposta(alvo)

    @extend_schema(request=None, responses=s.UsuarioSerializer)
    @action(detail=True, methods=["post"])
    def recusar(self, request, id_usuario=None):
        alvo = usuarios.recusar(request.user, self.get_object(), request=request)
        return self._resposta(alvo)

    @extend_schema(request=s.SituacaoSerializer, responses=s.UsuarioSerializer)
    @action(detail=True, methods=["post"])
    def situacao(self, request, id_usuario=None):
        entrada = s.SituacaoSerializer(data=request.data)
        entrada.is_valid(raise_exception=True)
        alvo = usuarios.alterar_situacao(
            request.user, self.get_object(), entrada.validated_data["situacao"], request=request
        )
        return self._resposta(alvo)

    @extend_schema(request=s.DefinirPerfilSerializer, responses=s.UsuarioSerializer)
    @action(detail=True, methods=["post"])
    def perfil(self, request, id_usuario=None):
        entrada = s.DefinirPerfilSerializer(data=request.data)
        entrada.is_valid(raise_exception=True)
        alvo = usuarios.definir_perfil(
            request.user, self.get_object(), entrada.validated_data["id_perfil"], request=request
        )
        return self._resposta(alvo)

    @extend_schema(request=None, responses={204: None})
    @action(detail=True, methods=["post"], url_path="reenviar-convite")
    def reenviar_convite(self, request, id_usuario=None):
        usuarios.reenviar_convite(request.user, self.get_object(), request=request)
        return Response(status=status.HTTP_204_NO_CONTENT)

    @extend_schema(request=None, responses={204: None})
    @action(detail=True, methods=["post"], url_path="mfa/resetar")
    def mfa_resetar(self, request, id_usuario=None):
        """Netafim Admin remove o MFA de quem perdeu o aparelho (e encerra as sessões da pessoa)."""
        mfa.redefinir(request.user, self.get_object(), request=request)
        return Response(status=status.HTTP_204_NO_CONTENT)

    @extend_schema(responses=s.DispositivoSerializer(many=True))
    @action(detail=True, methods=["get"], pagination_class=None)
    def dispositivos(self, request, id_usuario=None):
        """Aparelhos do usuário. Gestão de aparelhos é só do Netafim Admin."""
        # antes do get_object: quem não é Netafim Admin não descobre se o usuário existe
        if not request.user.eh_netafim_admin:
            raise SemPermissao()
        alvo = self.get_object()
        return Response(s.DispositivoSerializer(alvo.dispositivos.all(), many=True).data)


# --------------------------------------------------------------------------- organizações


class SoftDeleteMixin:
    """DELETE marca deletado_em (tombstone propagado ao aplicativo pelo sync_seq)."""

    def perform_destroy(self, instancia):
        if instancia.usuarios.filter(deletado_em__isnull=True).exists():
            raise ErroNegocio(
                "Exclua ou mova os usuários desta organização antes.",
                "organizacao_com_usuarios",
                status_code=409,
            )
        instancia.deletado_em = timezone.now()
        instancia.save(update_fields=["deletado_em", "data_atualizacao"])


@extend_schema(tags=["organizacoes"])
class DistribuidorViewSet(SoftDeleteMixin, viewsets.ModelViewSet):
    """Netafim gerencia; usuários de distribuidor consultam o próprio."""

    serializer_class = s.DistribuidorSerializer
    queryset = Distribuidor.objects.all()
    lookup_field = "id_distribuidor"
    lookup_value_regex = r"\d+"
    http_method_names = ["get", "post", "patch", "delete", "head", "options"]

    def perform_destroy(self, instancia):
        if instancia.clientes.filter(deletado_em__isnull=True).exists():
            raise ErroNegocio(
                "Exclua ou mova os clientes deste distribuidor antes.",
                "distribuidor_com_clientes",
                status_code=409,
            )
        super().perform_destroy(instancia)

    def get_permissions(self):
        if self.action in {"list", "retrieve", "opcoes"}:
            return [IsAuthenticated()]
        return [SomenteNetafimAdmin()]

    @extend_schema(
        summary="Distribuidores ativos para escolher (id, nome e região)",
        description=(
            "Lista os distribuidores ativos, sem paginação e só com id, nome e região, para o "
            "cliente final escolher o distribuidor da sua região (o `GET /distribuidores` mostra "
            "ao cliente apenas o distribuidor do cadastro dele). Disponível para Netafim e "
            "cliente; "
            "usuário de distribuidor recebe 403."
        ),
        responses=s.DistribuidorOpcaoSerializer(many=True),
    )
    @action(detail=False, methods=["get"], pagination_class=None)
    def opcoes(self, request):
        if request.user.tipo_organizacao == TipoOrganizacao.DISTRIBUIDOR:
            raise SemPermissao()
        ativos = Distribuidor.objects.filter(status=StatusOrganizacao.ATIVO).order_by("nome", "pk")
        return Response(s.DistribuidorOpcaoSerializer(ativos, many=True).data)

    def get_queryset(self):
        u = self.request.user
        qs = Distribuidor.objects.all()
        if u.tipo_organizacao == TipoOrganizacao.NETAFIM:
            return qs
        if u.tipo_organizacao == TipoOrganizacao.DISTRIBUIDOR:
            return qs.filter(pk=u.distribuidor_id)
        if u.tipo_organizacao == TipoOrganizacao.CLIENTE and u.cliente.distribuidor_id:
            return qs.filter(pk=u.cliente.distribuidor_id)
        return qs.none()


@extend_schema(tags=["organizacoes"])
class ClienteViewSet(SoftDeleteMixin, viewsets.ModelViewSet):
    """Netafim gerencia; distribuidores consultam a carteira; clientes, a própria empresa."""

    serializer_class = s.ClienteSerializer
    queryset = Cliente.objects.all()
    lookup_field = "id_cliente"
    lookup_value_regex = r"\d+"
    http_method_names = ["get", "post", "patch", "delete", "head", "options"]

    def get_permissions(self):
        if self.action in {"list", "retrieve"}:
            return [IsAuthenticated()]
        return [SomenteNetafimAdmin()]

    def get_queryset(self):
        return clientes_visiveis(self.request.user).select_related("distribuidor")


def clientes_visiveis(u):
    """Clientes que o usuário enxerga (mesma regra de ``app_cliente_visivel`` no banco)."""
    qs = Cliente.objects.all()
    if u.tipo_organizacao == TipoOrganizacao.NETAFIM:
        return qs
    if u.tipo_organizacao == TipoOrganizacao.DISTRIBUIDOR:
        return qs.filter(distribuidor_id=u.distribuidor_id)
    if u.tipo_organizacao == TipoOrganizacao.CLIENTE:
        return qs.filter(pk=u.cliente_id)
    return qs.none()


@extend_schema_view(
    list=extend_schema(
        parameters=[
            OpenApiParameter(
                "id_cliente", OpenApiTypes.INT, description="Só as fazendas deste cliente"
            )
        ]
    ),
)
@extend_schema(tags=["organizacoes"])
class PropriedadeViewSet(viewsets.ModelViewSet):
    """
    Fazendas (propriedades) dos clientes. Lê quem enxerga o cliente; cadastra, altera e exclui
    quem, além disso, tem ``abrir_atendimento`` (as mesmas regras do RLS de ``propriedade``).
    A exclusão é lógica: o atendimento que já aponta para a fazenda continua válido.
    """

    serializer_class = s.PropriedadeSerializer
    queryset = Propriedade.objects.all()
    lookup_field = "id_propriedade"
    lookup_value_regex = r"\d+"
    http_method_names = ["get", "post", "patch", "delete", "head", "options"]

    def get_permissions(self):
        if self.action in {"list", "retrieve"}:
            return [IsAuthenticated()]
        return [RequerPermissao.de(P.ABRIR_ATENDIMENTO)()]

    def get_queryset(self):
        qs = Propriedade.objects.filter(cliente__in=clientes_visiveis(self.request.user))
        if self.action == "list":
            id_cliente = self.request.query_params.get("id_cliente")
            if id_cliente is not None:
                if not id_cliente.isdigit():
                    raise ErroNegocio("id_cliente inválido.", "parametro_invalido")
                qs = qs.filter(cliente_id=int(id_cliente))
        return qs

    def get_serializer_context(self):
        contexto = super().get_serializer_context()
        if getattr(self.request, "user", None) is not None:
            contexto["clientes"] = clientes_visiveis(self.request.user)
        return contexto

    def perform_destroy(self, instancia):
        instancia.deletado_em = timezone.now()
        instancia.save(update_fields=["deletado_em", "data_atualizacao"])


# --------------------------------------------------------------------------- perfis


@extend_schema(tags=["perfis"])
class PerfilViewSet(viewsets.ReadOnlyModelViewSet):
    serializer_class = s.PerfilSerializer
    queryset = Perfil.objects.prefetch_related("permissoes")
    lookup_field = "id_perfil"
    lookup_value_regex = r"\d+"
    pagination_class = None

    @extend_schema(request=s.PermissoesDoPerfilSerializer, responses=s.PerfilSerializer)
    @action(detail=True, methods=["put"], permission_classes=[SomenteNetafimAdmin])
    def permissoes(self, request, id_perfil=None):
        """Substitui as permissões do perfil (RF05 – gerenciar permissões)."""
        perfil = self.get_object()
        entrada = s.PermissoesDoPerfilSerializer(data=request.data)
        entrada.is_valid(raise_exception=True)
        novas = set(entrada.validated_data["permissoes"])
        atuais = set(perfil.permissoes.values_list("codigo", flat=True))
        if perfil.eh_admin and perfil.tipo_organizacao == TipoOrganizacao.NETAFIM:
            essenciais = {P.APROVAR_CADASTRO, P.DEFINIR_PERFIL}
            if not essenciais <= novas:
                raise ErroNegocio(
                    "O Netafim Admin não pode perder aprovar cadastros e definir perfis.",
                    "permissao_essencial",
                )
        with transaction.atomic():
            PerfilPermissao.objects.filter(
                perfil=perfil, permissao__codigo__in=atuais - novas
            ).delete()
            PerfilPermissao.objects.bulk_create(
                [
                    PerfilPermissao(perfil=perfil, permissao=p)
                    for p in Permissao.objects.filter(codigo__in=novas - atuais)
                ]
            )
        for codigo in sorted(novas - atuais):
            auditoria.registrar(
                Acao.PERMISSAO_CONCEDIDA,
                usuario=request.user,
                request=request,
                entidade=perfil,
                permissao=codigo,
            )
        for codigo in sorted(atuais - novas):
            auditoria.registrar(
                Acao.PERMISSAO_REVOGADA,
                usuario=request.user,
                request=request,
                entidade=perfil,
                permissao=codigo,
            )
        return Response(s.PerfilSerializer(Perfil.objects.get(pk=perfil.pk)).data)


@extend_schema(tags=["perfis"])
class PermissaoViewSet(viewsets.ReadOnlyModelViewSet):
    serializer_class = s.PermissaoSerializer
    queryset = Permissao.objects.all()
    lookup_field = "codigo"
    pagination_class = None


# --------------------------------------------------------------------------- configuração


@extend_schema(tags=["configuracao"])
class DominioViewSet(viewsets.ModelViewSet):
    serializer_class = s.DominioSerializer
    queryset = DominioEmailCorporativo.objects.select_related("distribuidor")
    lookup_field = "id_dominio"
    lookup_value_regex = r"\d+"
    permission_classes = [SomenteNetafimAdmin]
    # Sem "delete" de propósito: o esquema do grupo dá ao app_django só select, insert e update em
    # dominio_email_corporativo (001_schema_inicial.sql). Domínio se desativa (PATCH ativo=false);
    # um DELETE terminaria em "permission denied" (500).
    http_method_names = ["get", "post", "patch", "head", "options"]

    def perform_create(self, serializer):
        dominio = serializer.save()
        auditoria.registrar(
            Acao.CONFIGURACAO_ALTERADA,
            usuario=self.request.user,
            request=self.request,
            entidade=dominio,
            operacao="criar",
        )

    def perform_update(self, serializer):
        dominio = serializer.save()
        auditoria.registrar(
            Acao.CONFIGURACAO_ALTERADA,
            usuario=self.request.user,
            request=self.request,
            entidade=dominio,
            operacao="alterar",
        )


@extend_schema(tags=["configuracao"])
class DispositivoViewSet(viewsets.GenericViewSet):
    queryset = Dispositivo.objects.all()
    lookup_field = "id_dispositivo"
    permission_classes = [SomenteNetafimAdmin]

    @extend_schema(request=None, responses=s.DispositivoSerializer)
    @action(detail=True, methods=["post"])
    def revogar(self, request, id_dispositivo=None):
        """Aparelho perdido ou roubado: revoga o acesso e os tokens dele."""
        aparelho = get_object_or_404(Dispositivo, pk=id_dispositivo)
        if aparelho.revogado_em is None:
            aparelho.revogado_em = timezone.now()
            aparelho.save(update_fields=["revogado_em"])
            auditoria.registrar(
                Acao.DISPOSITIVO_REVOGADO,
                usuario=request.user,
                request=request,
                entidade=aparelho,
                id_dispositivo=aparelho.pk,
            )
        return Response(s.DispositivoSerializer(aparelho).data)


# --------------------------------------------------------------------------- pedidos de titulares


@extend_schema(tags=["lgpd"])
class SolicitacaoTitularViewSet(viewsets.ViewSet):
    """Fila de pedidos de titulares (LGPD). Somente o Netafim Admin."""

    permission_classes = [SomenteNetafimAdmin]
    lookup_value_regex = r"\d+"

    @extend_schema(
        parameters=[OpenApiParameter("status", str, enum=list(titular.STATUS), required=False)],
        responses=s.SolicitacaoAdminSerializer(many=True),
    )
    def list(self, request):
        return Response(titular.listar(request.user, request.query_params.get("status")))

    @extend_schema(request=None, responses=s.SolicitacaoAdminSerializer)
    @action(detail=True, methods=["post"])
    def analisar(self, request, pk=None):
        return Response(titular.analisar(request.user, int(pk), request=request))

    @extend_schema(request=None, responses=s.SolicitacaoAdminSerializer)
    @action(detail=True, methods=["post"])
    def atender(self, request, pk=None):
        return Response(titular.atender(request.user, int(pk), request=request))

    @extend_schema(
        request=None,
        responses={
            200: s.DadosPessoaisSerializer,
            400: OpenApiResponse(
                description="`tipo_sem_exportacao` (não é acesso nem portabilidade), "
                "`pedido_negado` ou `titular_sem_conta`."
            ),
            404: OpenApiResponse(description="`solicitacao_nao_encontrada`."),
        },
    )
    @action(detail=True, methods=["get"], url_path="dados")
    def dados(self, request, pk=None):
        """Cópia dos dados do titular do pedido (acesso ou portabilidade), para o Netafim Admin.

        Só lê, sem mudar o pedido. Vale também para pedido já atendido (a cópia pode ser gerada de
        novo) e para titular inativo ou anonimizado (sai o que restou). Cada leitura é auditada.
        """
        return Response(titular.exportar_dados_do_titular(request.user, int(pk), request=request))

    @extend_schema(request=s.NegarSolicitacaoSerializer, responses=s.SolicitacaoAdminSerializer)
    @action(detail=True, methods=["post"])
    def negar(self, request, pk=None):
        entrada = s.NegarSolicitacaoSerializer(data=request.data)
        entrada.is_valid(raise_exception=True)
        pedido = titular.negar(
            request.user, int(pk), entrada.validated_data["justificativa"], request=request
        )
        return Response(pedido)
