import logging
from uuid import UUID

from django.db import DatabaseError, connection, transaction

from apps.notificacoes.models import Notificacao, TipoNotificacao

logger = logging.getLogger(__name__)
_TIPOS_NOTIFICACAO = {
    TipoNotificacao.NOVO_ATENDIMENTO,
    TipoNotificacao.ATRIBUIDO,
    TipoNotificacao.AGENDADO,
    TipoNotificacao.CADASTRO_APROVADO,
    TipoNotificacao.AVALIACAO_PENDENTE,
}


def criar_notificacao(id_usuario, tipo, id_atendimento=None) -> None:
    """Solicita ao banco a criação validada de uma notificação interna.

    O destinatário e o evento são autorizados por app_criar_notificacao(). A chamada
    usa um savepoint: uma falha SQL da notificação é registrada, mas não marca para
    rollback a transação que originou o evento.
    """
    tipo = getattr(tipo, "value", tipo)
    if tipo not in _TIPOS_NOTIFICACAO:
        raise ValueError("Tipo de notificação inválido.")

    if id_atendimento is not None:
        try:
            id_atendimento = UUID(str(id_atendimento))
        except (TypeError, ValueError, AttributeError) as exc:
            raise ValueError("Identificador de atendimento inválido.") from exc

    try:
        with transaction.atomic(), connection.cursor() as cursor:
            cursor.execute(
                "select public.app_criar_notificacao(%s, %s, %s)",
                [id_usuario, tipo, id_atendimento],
            )
            if cursor.fetchone() is None:
                raise RuntimeError(
                    "app_criar_notificacao() não retornou o identificador esperado."
                )
    except DatabaseError:
        logger.exception(
            "Falha ao criar notificação (tipo=%s, id_usuario=%s, id_atendimento=%s)",
            tipo,
            id_usuario,
            id_atendimento,
        )


def listar_do_usuario(id_usuario):
    return Notificacao.objects.filter(id_usuario=id_usuario).order_by(
        "-data_criacao", "-id_notificacao"
    )


def marcar_como_lida(id_usuario, id_notificacao):
    notificacao = Notificacao.objects.filter(
        id_usuario=id_usuario,
        pk=id_notificacao,
    ).first()
    if notificacao is None:
        return None

    if not notificacao.lida:
        notificacao.lida = True
        notificacao.save(update_fields=["lida"])
    return notificacao




