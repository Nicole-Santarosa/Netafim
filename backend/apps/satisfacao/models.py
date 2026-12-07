from django.db import models


class PesquisaSatisfacao(models.Model):
    id_pesquisa = models.AutoField(primary_key=True)
    id_atendimento = models.UUIDField()
    id_usuario_respondente = models.IntegerField(null=True, blank=True)
    nome_respondente = models.CharField(max_length=150, null=True, blank=True)
    nota_geral = models.SmallIntegerField(null=True, blank=True)
    data_envio = models.DateTimeField()
    data_resposta = models.DateTimeField(null=True, blank=True)

    class Meta:
        managed = False
        db_table = "pesquisa_satisfacao"

    def __str__(self):
        return f"Pesquisa {self.id_pesquisa} - atendimento {self.id_atendimento}"


class PerguntaSatisfacao(models.Model):
    id_pergunta = models.AutoField(primary_key=True)
    texto = models.CharField(max_length=200)
    ordem = models.SmallIntegerField(default=0)
    ativa = models.BooleanField(default=True)

    class Meta:
        managed = False
        db_table = "pergunta_satisfacao"

    def __str__(self):
        return f"Pergunta {self.id_pergunta}: {self.texto}"


class RespostaSatisfacao(models.Model):
    id_resposta = models.AutoField(primary_key=True)
    id_pesquisa = models.IntegerField()
    id_pergunta = models.IntegerField()
    nota = models.SmallIntegerField()

    class Meta:
        managed = False
        db_table = "resposta_satisfacao"

    def __str__(self):
        return (
            f"Resposta {self.id_resposta} - pesquisa {self.id_pesquisa}, "
            f"pergunta {self.id_pergunta}"
        )
