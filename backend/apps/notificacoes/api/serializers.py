from rest_framework import serializers

from apps.notificacoes.models import Notificacao


class NotificacaoSerializer(serializers.ModelSerializer):
    class Meta:
        model = Notificacao
        fields = (
            "id_notificacao",
            "id_atendimento",
            "tipo",
            "mensagem",
            "lida",
            "data_criacao",
        )
        read_only_fields = fields
