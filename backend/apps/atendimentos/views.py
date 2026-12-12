from rest_framework import serializers, status
from rest_framework.exceptions import NotFound
from rest_framework.pagination import PageNumberPagination
from rest_framework.permissions import IsAuthenticated
from rest_framework.response import Response
from rest_framework.views import APIView

from apps.atendimentos.models import (
    Atendimento,
    Cultura,
    HistoricoAtendimento,
    Origem,
    ProblemaCategoria,
    ProblemaSubcategoria,
    Status,
)
from apps.atendimentos.serializers import (
    AberturaAtendimentoSerializer,
    AtendimentoAlteracaoSerializer,
    AtendimentoCriadoSerializer,
    AtendimentoDetalheSerializer,
    AtendimentoListaSerializer,
    CulturaSerializer,
    HistoricoAtendimentoSerializer,
    ProblemaCategoriaCatalogoSerializer,
)
from apps.atendimentos.servicos import abrir_atendimento, atualizar_atendimento


def ler_filtro(request, campo, escolhas):
    """Lê o filtro opcional ?campo=valor da URL. Só aceita os valores das
    choices do model; qualquer outro responde 400 com o erro apontando o campo.
    Devolve None quando o filtro não foi informado."""
    valor = request.query_params.get(campo)
    if valor is not None and valor not in escolhas.values:
        raise serializers.ValidationError(
            {campo: f"Valor inválido. Use um destes: {', '.join(escolhas.values)}."}
        )
    return valor


class PaginacaoAtendimentos(PageNumberPagination):
    """Paginação da lista: 25 por página. Fica aqui, e não na configuração
    global, para a view não depender dela. A resposta segue o formato padrão do
    DRF: count, next, previous e results."""

    page_size = 25


class AtendimentosView(APIView):
    """GET lista os atendimentos visíveis ao usuário; POST abre um novo."""

    # Declarado aqui, e não só na configuração global, para a rota continuar
    # fechada mesmo se a configuração global mudar.
    permission_classes = [IsAuthenticated]

    # authentication_classes não é definido de propósito: vale a configuração
    # global do projeto. A autenticação real (JWT) é de outro módulo, que ainda
    # não está nesta branch. É ela quem informa ao banco quem é o usuário
    # (set_config) antes de esta view rodar, e o RLS depende disso.

    def get(self, request):
        # Filtros opcionais ?status= e ?origem=. Cada um é validado contra as
        # choices do model (valor inválido responde 400). Os informados entram
        # juntos no mesmo filter(), então valem como E.
        filtros = {}
        for campo, escolhas in (("status", Status), ("origem", Origem)):
            valor = ler_filtro(request, campo, escolhas)
            if valor is not None:
                filtros[campo] = valor

        # Não há filtro por usuário nem por perfil de propósito: quem decide o
        # que cada pessoa enxerga é o RLS do banco. Aqui só tiramos os excluídos
        # logicamente e ordenamos do mais novo para o mais antigo, com o
        # id_atendimento para desempatar e a paginação ficar estável.
        consulta = Atendimento.objects.filter(deletado_em__isnull=True, **filtros)
        consulta = consulta.order_by("-data_abertura", "id_atendimento")

        paginador = PaginacaoAtendimentos()
        pagina = paginador.paginate_queryset(consulta, request, view=self)
        return paginador.get_paginated_response(AtendimentoListaSerializer(pagina, many=True).data)

    def post(self, request):
        # Valida o corpo. Se estiver errado, o DRF responde 400 com o erro por
        # campo e a função termina aqui. O id do usuário vai no context porque
        # o serializer confere o id_distribuidor_origem de quem é de distribuidor.
        serializer = AberturaAtendimentoSerializer(
            data=request.data, context={"id_usuario": request.user.pk}
        )
        serializer.is_valid(raise_exception=True)

        # O solicitante é sempre o usuário autenticado, nunca algo do corpo.
        # Erros do banco não são capturados: o tradutor de apps/core/erros.py
        # converte em resposta HTTP.
        atendimento = abrir_atendimento(request.user.pk, serializer.validated_data)

        return Response(
            AtendimentoCriadoSerializer(atendimento).data,
            status=status.HTTP_201_CREATED,
        )


def montar_detalhe(atendimento):
    """Dados completos do atendimento mais a linha do tempo (chave historico).
    Usada pelo GET e pelo PATCH, para as duas respostas terem o mesmo formato."""
    # Linha do tempo em uma consulta só, da mais antiga para a mais nova; o
    # id_historico desempata eventos com a mesma data.
    historico = HistoricoAtendimento.objects.filter(
        id_atendimento=atendimento.id_atendimento
    ).order_by("data_evento", "id_historico")

    dados = dict(AtendimentoDetalheSerializer(atendimento).data)
    dados["historico"] = HistoricoAtendimentoSerializer(historico, many=True).data
    return dados


class DetalheAtendimentoView(APIView):
    """GET com os dados completos de um atendimento e a linha do tempo dele;
    PATCH que altera status, destinação, técnico ou situação do projeto."""

    permission_classes = [IsAuthenticated]

    def get(self, request, id_atendimento):
        # Busca só pelo id e ignora os excluídos. Não há filtro por usuário: o
        # RLS do banco esconde o que a pessoa não pode ver, e o resultado é o
        # mesmo de um id que não existe. Responder 404 (e não 403) evita revelar
        # que o atendimento existe.
        atendimento = Atendimento.objects.filter(
            id_atendimento=id_atendimento, deletado_em__isnull=True
        ).first()
        if atendimento is None:
            raise NotFound()

        return Response(montar_detalhe(atendimento))

    def patch(self, request, id_atendimento):
        # Valida o corpo: versão obrigatória e pelo menos uma mudança.
        serializer = AtendimentoAlteracaoSerializer(data=request.data)
        serializer.is_valid(raise_exception=True)

        # Separa a versão que o aplicativo conhece do resto, que são as mudanças.
        mudancas = dict(serializer.validated_data)
        versao_esperada = mudancas.pop("versao")

        # Erros do banco (transição proibida, falta de permissão no gatilho) não
        # são capturados: o tradutor de apps/core/erros.py converte em 422.
        atendimento = atualizar_atendimento(id_atendimento, versao_esperada, mudancas)

        return Response(montar_detalhe(atendimento))


class CulturasView(APIView):
    """GET com o catálogo de culturas, para o aplicativo montar a lista de
    escolha do formulário de abertura."""

    permission_classes = [IsAuthenticated]

    def get(self, request):
        # Sem paginação: o catálogo é pequeno e o aplicativo precisa dele
        # inteiro. Só as culturas em uso (o RLS libera o catálogo para todo
        # usuário ativo, mas não esconde as excluídas logicamente), em ordem de
        # nome, com o id para desempatar.
        culturas = Cultura.objects.filter(deletado_em__isnull=True).order_by("nome", "id_cultura")
        return Response(CulturaSerializer(culturas, many=True).data)


class ProblemasView(APIView):
    """GET com o catálogo de problemas (categorias e subitens), para o
    aplicativo montar a escolha do problema no formulário de abertura. Segue o
    padrão da CulturasView."""

    permission_classes = [IsAuthenticated]

    def get(self, request):
        # Sem paginação: o catálogo é pequeno e o aplicativo precisa dele
        # inteiro. Só o que está em uso: ativa e sem exclusão lógica, nas duas
        # tabelas (o RLS libera o catálogo a todo usuário ativo, mas não esconde
        # nem o desligado nem o excluído). As categorias vêm agrupadas por
        # motivo (aplicavel_a) e, dentro dele, na ordem do formulário, com o
        # nome e o id para desempatar.
        categorias = list(
            ProblemaCategoria.objects.filter(ativa=True, deletado_em__isnull=True).order_by(
                "aplicavel_a", "ordem", "nome", "id_categoria"
            )
        )

        # Os subitens de todas as categorias numa segunda consulta, e não uma
        # por categoria. O filtro pelas categorias em uso vai como lista de ids
        # já lidos, para um subitem ativo de categoria desligada não entrar.
        subitens = ProblemaSubcategoria.objects.filter(
            id_categoria__in=[categoria.id_categoria for categoria in categorias],
            ativa=True,
            deletado_em__isnull=True,
        ).order_by("ordem", "descricao", "id_subcategoria")
        por_categoria = {}
        for subitem in subitens:
            por_categoria.setdefault(subitem.id_categoria, []).append(subitem)

        # Cada categoria leva a própria lista pronta; categoria sem subitem fica
        # com lista vazia, que é o sinal para o aplicativo não pedir o subitem.
        for categoria in categorias:
            categoria.subcategorias_ativas = por_categoria.get(categoria.id_categoria, [])
        return Response(ProblemaCategoriaCatalogoSerializer(categorias, many=True).data)
