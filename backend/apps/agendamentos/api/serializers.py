from rest_framework import serializers

from apps.agendamentos.models import Agendamento


class AgendamentoSerializer(serializers.ModelSerializer):
    class Meta:
        model = Agendamento
        fields = (
            "id_agendamento",
            "id_atendimento",
            "data_hora_agendada",
            "status",
            "id_criado_por",
            "data_criacao",
            "data_atualizacao",
        )
        read_only_fields = fields


class CriarAgendamentoSerializer(serializers.Serializer):
    id_atendimento = serializers.UUIDField()
    data_hora_agendada = serializers.DateTimeField()


class ReagendarSerializer(serializers.Serializer):
    data_hora_agendada = serializers.DateTimeField()
