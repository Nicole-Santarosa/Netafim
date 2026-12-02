from django.db import models


class TipoNotificacao(models.TextChoices):
    NOVO_ATENDIMENTO = "novo_atendimento", "Novo atendimento"
    ATRIBUIDO = "atribuido", "Atribuído"
    AGENDADO = "agendado", "Agendado"
    SINCRONIZADO = "sincronizado", "Sincronizado"
    CADASTRO_APROVADO = "cadastro_aprovado", "Cadastro aprovado"
    AVALIACAO_PENDENTE = "avaliacao_pendente", "Avaliação pendente"


class Notificacao(models.Model):
    id_notificacao = models.AutoField(primary_key=True)
    id_usuario = models.IntegerField()
    id_atendimento = models.UUIDField(null=True, blank=True)
    tipo = models.CharField(max_length=30, choices=TipoNotificacao.choices)
    mensagem = models.CharField(max_length=255)
    lida = models.BooleanField(default=False)
    data_criacao = models.DateTimeField()

    class Meta:
        managed = False
        db_table = "notificacao"

    def __str__(self):
        return f"Notificação {self.id_notificacao} - usuário {self.id_usuario}"
