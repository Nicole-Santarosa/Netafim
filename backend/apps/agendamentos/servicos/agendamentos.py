import logging

from django.db import connection, transaction

from apps.agendamentos.models import Agendamento, StatusAgendamento
from apps.notificacoes.models import TipoNotificacao
from apps.notificacoes.servicos import notificacoes

_STATUS_DESTINADO = "destinado"
_STATUS_AGENDADO = "agendado"
logger = logging.getLogger(__name__)


def listar(id_atendimento=None):
    agendamentos = Agendamento.objects.filter(deletado_em__isnull=True).order_by("id_agendamento")
    if id_atendimento is not None:
        agendamentos = agendamentos.filter(id_atendimento=id_atendimento)
    return agendamentos


def obter(id_agendamento):
    return Agendamento.objects.filter(
        pk=id_agendamento,
        deletado_em__isnull=True,
    ).first()


def _criar_ativo(id_atendimento, data_hora_agendada, id_usuario):
    return Agendamento.objects.create(
        id_atendimento=id_atendimento,
        data_hora_agendada=data_hora_agendada,
        status=StatusAgendamento.ATIVO,
        id_criado_por=id_usuario,
    )


def _pode_operar_atendimento(id_atendimento):
    # Usa a mesma função de escopo aplicada pela policy RLS do banco, sem
    # duplicar o modelo nem as regras do módulo de atendimentos.
    with connection.cursor() as cursor:
        cursor.execute(
            "select app_atendimento_visivel(%s) is true and app_atendimento_operavel(%s) is true",
            [id_atendimento, id_atendimento],
        )
        return cursor.fetchone()[0] is True


def _bloquear_atendimento(id_atendimento):
    # Serializa a criação/recriação do agendamento e a transição de status.
    with connection.cursor() as cursor:
        cursor.execute(
            "select id_solicitante, status from atendimento "
            "where id_atendimento = %s and deletado_em is null for update",
            [id_atendimento],
        )
        return cursor.fetchone()


def _marcar_como_agendado(id_atendimento):
    # O INSERT do agendamento já ocorreu, atendendo ao requisito do gatilho de status.
    # Os gatilhos de atendimento registram a transição e atualizam o histórico.
    with connection.cursor() as cursor:
        cursor.execute(
            "update atendimento set status = %s "
            "where id_atendimento = %s and status = %s and deletado_em is null",
            [_STATUS_AGENDADO, id_atendimento, _STATUS_DESTINADO],
        )
        if cursor.rowcount != 1:
            raise RuntimeError("Não foi possível confirmar a transição para agendado.")


def _notificar_solicitante(id_usuario, id_atendimento):
    try:
        notificacoes.criar_notificacao(
            id_usuario,
            TipoNotificacao.AGENDADO,
            id_atendimento,
        )
    except Exception:
        logger.exception(
            "Falha ao criar notificação de agendamento (tipo=%s, id_usuario=%s, id_atendimento=%s)",
            TipoNotificacao.AGENDADO,
            id_usuario,
            id_atendimento,
        )


def criar(id_atendimento, data_hora_agendada, id_usuario):
    with transaction.atomic():
        if not _pode_operar_atendimento(id_atendimento):
            return None

        atendimento = _bloquear_atendimento(id_atendimento)
        if atendimento is None:
            return None
        id_solicitante, status_atendimento = atendimento
        if status_atendimento not in (_STATUS_DESTINADO, _STATUS_AGENDADO):
            return None

        # O gatilho do banco cancela eventual agendamento ativo anterior antes
        # do INSERT; o índice parcial garante que nunca coexistam dois ativos.
        agendamento = _criar_ativo(id_atendimento, data_hora_agendada, id_usuario)

        if status_atendimento == _STATUS_DESTINADO:
            _marcar_como_agendado(id_atendimento)

        _notificar_solicitante(id_solicitante, id_atendimento)
        return agendamento


def reagendar(id_agendamento, data_hora_agendada, id_usuario):
    with transaction.atomic():
        id_atendimento = (
            Agendamento.objects.filter(
                pk=id_agendamento,
                status=StatusAgendamento.ATIVO,
                deletado_em__isnull=True,
            )
            .values_list("id_atendimento", flat=True)
            .first()
        )
        if id_atendimento is None or not _pode_operar_atendimento(id_atendimento):
            return None

        # Mantém uma ordem de bloqueios consistente com criar(): atendimento e
        # depois agendamento, evitando que o gatilho dispute as linhas na ordem inversa.
        atendimento = _bloquear_atendimento(id_atendimento)
        if atendimento is None:
            return None
        id_solicitante, status_atendimento = atendimento
        if status_atendimento != _STATUS_AGENDADO:
            return None

        atual = (
            Agendamento.objects.select_for_update()
            .filter(
                pk=id_agendamento,
                id_atendimento=id_atendimento,
                status=StatusAgendamento.ATIVO,
                deletado_em__isnull=True,
            )
            .first()
        )
        if atual is None:
            return None

        # O gatilho cancela o anterior e registra o histórico de reagendamento.
        novo = _criar_ativo(id_atendimento, data_hora_agendada, id_usuario)
        _notificar_solicitante(id_solicitante, id_atendimento)
        return novo


def cancelar(id_agendamento):
    with transaction.atomic():
        id_atendimento = (
            Agendamento.objects.filter(
                pk=id_agendamento,
                status=StatusAgendamento.ATIVO,
                deletado_em__isnull=True,
            )
            .values_list("id_atendimento", flat=True)
            .first()
        )
        # Mesma verificação de escopo de criar() e reagendar(): quem não vê ou
        # não pode operar o atendimento recebe 404, como se o agendamento não
        # existisse. O RLS do banco continua como segunda barreira.
        if id_atendimento is None or not _pode_operar_atendimento(id_atendimento):
            return None

        # Mesma ordem de bloqueios de criar() e reagendar(): atendimento e
        # depois agendamento.
        if _bloquear_atendimento(id_atendimento) is None:
            return None

        atualizado = Agendamento.objects.filter(
            pk=id_agendamento,
            id_atendimento=id_atendimento,
            status=StatusAgendamento.ATIVO,
            deletado_em__isnull=True,
        ).update(status=StatusAgendamento.CANCELADO)
        if not atualizado:
            return None
        return obter(id_agendamento)
