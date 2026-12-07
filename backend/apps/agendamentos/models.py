from django.db import models
from django.db.models.functions import Now


class StatusAgendamento(models.TextChoices):
    ATIVO = "ativo", "Ativo"
    CANCELADO = "cancelado", "Cancelado"
    REALIZADO = "realizado", "Realizado"


class Agendamento(models.Model):
    id_agendamento = models.AutoField(primary_key=True)
    id_atendimento = models.UUIDField()
    data_hora_agendada = models.DateTimeField()
    status = models.CharField(
        max_length=15,
        choices=StatusAgendamento.choices,
        default=StatusAgendamento.ATIVO,
    )
    id_criado_por = models.IntegerField()
    data_criacao = models.DateTimeField(db_default=Now())
    data_atualizacao = models.DateTimeField(db_default=Now())
    deletado_em = models.DateTimeField(null=True, blank=True)
    # O gatilho do banco define sync_seq antes da validação da coluna NOT NULL.
    sync_seq = models.BigIntegerField(null=True, blank=True)

    class Meta:
        managed = False
        db_table = "agendamento"

    def __str__(self):
        return f"Agendamento {self.id_agendamento} ({self.status})"
