from datetime import datetime
from decimal import ROUND_HALF_UP, Decimal
from zoneinfo import ZoneInfo

from django.db.models import Avg, Count, DurationField, ExpressionWrapper, F, Q, QuerySet, Subquery
from django.db.models.functions import Trim
from django.utils import timezone

from apps.atendimentos.models import Atendimento, AtendimentoProblema, ProblemaCategoria, Status
from apps.satisfacao.models import PesquisaSatisfacao

FUSO_DASHBOARD = ZoneInfo("America/Sao_Paulo")
CATEGORIAS_DASHBOARD = (
    "Bombeamento",
    "Automação",
    "Filtragem",
    "Emissores",
    "Cavalete",
)
STATUS_SLA = (Status.RESOLVIDO, Status.ENCERRADO, Status.ENCERRADO_SEM_AVALIACAO)
STATUS_ABERTOS = (Status.ABERTO, Status.DESTINADO, Status.AGENDADO, Status.EM_ATENDIMENTO)
STATUS_ENCERRADOS = (Status.ENCERRADO, Status.ENCERRADO_SEM_AVALIACAO)


def _periodo_ano_atual() -> tuple[int, datetime, datetime]:
    ano = timezone.localdate(timezone=FUSO_DASHBOARD).year
    inicio = datetime(ano, 1, 1, tzinfo=FUSO_DASHBOARD)
    fim = datetime(ano + 1, 1, 1, tzinfo=FUSO_DASHBOARD)
    return ano, inicio, fim


def _nps(respostas: dict[str, int]) -> int | None:
    total = respostas["total"]
    if total == 0:
        return None
    pontos = (
        Decimal(100) * Decimal(respostas["promotores"] - respostas["detratores"]) / Decimal(total)
    )
    return int(pontos.quantize(Decimal("1"), rounding=ROUND_HALF_UP))


def _motivo_mais_recorrente(atendimentos: QuerySet) -> str | None:
    motivos = list(
        atendimentos.annotate(motivo_normalizado=Trim("motivo"))
        .exclude(motivo__isnull=True)
        .exclude(motivo_normalizado="")
        .values("motivo_normalizado")
        .annotate(total=Count("id_atendimento"))
        .order_by("-total", "motivo_normalizado")[:2]
    )
    if not motivos or (len(motivos) > 1 and motivos[0]["total"] == motivos[1]["total"]):
        return None
    return motivos[0]["motivo_normalizado"]


def _frequencia_categorias(atendimentos: QuerySet) -> list[dict]:
    ids_atendimentos = atendimentos.values("id_atendimento")
    frequencias = []
    for nome in CATEGORIAS_DASHBOARD:
        ids_categoria = ProblemaCategoria.objects.filter(nome=nome).values("id_categoria")
        quantidade = (
            AtendimentoProblema.objects.filter(
                deletado_em__isnull=True,
                id_categoria__in=Subquery(ids_categoria),
                id_atendimento__in=Subquery(ids_atendimentos),
            )
            .values("id_atendimento")
            .distinct()
            .count()
        )
        frequencias.append({"categoria": nome, "quantidade": quantidade})
    return frequencias


def montar_resumo_gerencial() -> dict:
    """Agrega somente linhas visíveis pelas mesmas tabelas e RLS da listagem.

    `sla_medio` é expresso em horas. A abertura offline pode vir do relógio do
    aparelho, enquanto a conclusão vem do servidor; a média usa os instantes
    gravados sem tentar corrigir diferenças de relógio.
    """
    ano, inicio, fim = _periodo_ano_atual()
    base_anual = Atendimento.objects.filter(
        deletado_em__isnull=True,
        data_abertura__gte=inicio,
        data_abertura__lt=fim,
    )

    status_counts = base_anual.aggregate(
        total=Count("id_atendimento"),
        em_aberto=Count("id_atendimento", filter=Q(status__in=STATUS_ABERTOS)),
        resolvidos=Count("id_atendimento", filter=Q(status=Status.RESOLVIDO)),
        encerrados=Count("id_atendimento", filter=Q(status__in=STATUS_ENCERRADOS)),
        cancelados=Count("id_atendimento", filter=Q(status=Status.CANCELADO)),
    )

    duracao = ExpressionWrapper(
        F("data_conclusao") - F("data_abertura"), output_field=DurationField()
    )
    sla_timedelta = base_anual.filter(
        status__in=STATUS_SLA,
        data_conclusao__isnull=False,
    ).aggregate(media=Avg(duracao))["media"]
    sla_horas = None if sla_timedelta is None else sla_timedelta.total_seconds() / 3600

    atendimentos_nao_excluidos = Atendimento.objects.filter(deletado_em__isnull=True).values(
        "id_atendimento"
    )
    pesquisas_respondidas = PesquisaSatisfacao.objects.filter(
        data_resposta__gte=inicio,
        data_resposta__lt=fim,
        data_resposta__isnull=False,
        nota_geral__isnull=False,
        id_atendimento__in=Subquery(atendimentos_nao_excluidos),
    )
    pesquisa_agregada = pesquisas_respondidas.aggregate(
        media=Avg("nota_geral"),
        total=Count("id_pesquisa"),
        promotores=Count("id_pesquisa", filter=Q(nota_geral__gte=9)),
        detratores=Count("id_pesquisa", filter=Q(nota_geral__lte=6)),
    )
    score_nps = _nps(pesquisa_agregada)

    motivos = base_anual.exclude(status=Status.CANCELADO)
    return {
        "ano_referencia": ano,
        "atendimentos_ano": status_counts["total"],
        "sla_medio": sla_horas,
        "satisfacao_media": pesquisa_agregada["media"],
        "nps": score_nps,
        "motivo_mais_recorrente": _motivo_mais_recorrente(motivos),
        "frequencia_categorias": _frequencia_categorias(motivos),
        "em_aberto": status_counts["em_aberto"],
        "resolvidos": status_counts["resolvidos"],
        "encerrados": status_counts["encerrados"],
        "cancelados": status_counts["cancelados"],
    }
