from rest_framework import serializers


class FrequenciaCategoriaSerializer(serializers.Serializer):
    categoria = serializers.CharField(read_only=True)
    quantidade = serializers.IntegerField(read_only=True, allow_null=True)


class ResumoGerencialSerializer(serializers.Serializer):
    ano_referencia = serializers.IntegerField(read_only=True)
    atendimentos_ano = serializers.IntegerField(read_only=True)
    sla_medio = serializers.FloatField(
        read_only=True,
        allow_null=True,
        help_text=(
            "Duração média em horas; pode refletir diferença entre relógio do aparelho e servidor."
        ),
    )
    satisfacao_media = serializers.FloatField(read_only=True, allow_null=True)
    nps = serializers.IntegerField(
        read_only=True,
        allow_null=True,
        help_text=(
            "Promotores 9–10 menos detratores 0–6; faixas pendentes de confirmação da Netafim."
        ),
    )
    motivo_mais_recorrente = serializers.CharField(read_only=True, allow_null=True)
    frequencia_categorias = FrequenciaCategoriaSerializer(many=True, read_only=True)
    em_aberto = serializers.IntegerField(read_only=True, allow_null=True)
    resolvidos = serializers.IntegerField(read_only=True, allow_null=True)
    encerrados = serializers.IntegerField(read_only=True, allow_null=True)
    cancelados = serializers.IntegerField(read_only=True, allow_null=True)
