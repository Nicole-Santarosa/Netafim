from drf_spectacular.utils import extend_schema_field
from rest_framework import serializers

from apps.satisfacao.models import PerguntaSatisfacao, PesquisaSatisfacao, RespostaSatisfacao
from apps.satisfacao.servicos import pesquisas


class PesquisaSatisfacaoSerializer(serializers.ModelSerializer):
    class Meta:
        model = PesquisaSatisfacao
        fields = (
            "id_pesquisa",
            "id_atendimento",
            "id_usuario_respondente",
            "nome_respondente",
            "nota_geral",
            "data_envio",
            "data_resposta",
        )
        read_only_fields = fields


class PerguntaSatisfacaoSerializer(serializers.ModelSerializer):
    class Meta:
        model = PerguntaSatisfacao
        fields = ("id_pergunta", "texto", "ordem")
        read_only_fields = fields


class RespostaSatisfacaoSerializer(serializers.ModelSerializer):
    class Meta:
        model = RespostaSatisfacao
        fields = ("id_resposta", "id_pergunta", "nota")
        read_only_fields = fields


class PesquisaSatisfacaoDetalheSerializer(PesquisaSatisfacaoSerializer):
    perguntas = serializers.SerializerMethodField()
    respostas = serializers.SerializerMethodField()

    class Meta(PesquisaSatisfacaoSerializer.Meta):
        fields = (*PesquisaSatisfacaoSerializer.Meta.fields, "perguntas", "respostas")

    @extend_schema_field(PerguntaSatisfacaoSerializer(many=True))
    def get_perguntas(self, obj):
        return PerguntaSatisfacaoSerializer(pesquisas.perguntas_ativas(), many=True).data

    @extend_schema_field(RespostaSatisfacaoSerializer(many=True))
    def get_respostas(self, obj):
        return RespostaSatisfacaoSerializer(pesquisas.respostas_da_pesquisa(obj.pk), many=True).data


class RespostaSatisfacaoItemSerializer(serializers.Serializer):
    id_pergunta = serializers.IntegerField(min_value=1)
    nota = serializers.IntegerField(min_value=0, max_value=10)


class RegistrarRespostaPesquisaSerializer(serializers.Serializer):
    nota_geral = serializers.IntegerField(min_value=0, max_value=10)
    respostas = RespostaSatisfacaoItemSerializer(many=True, required=False, default=list)

    def validate_respostas(self, respostas):
        ids = [resposta["id_pergunta"] for resposta in respostas]
        if len(ids) != len(set(ids)):
            raise serializers.ValidationError("Não envie mais de uma nota para a mesma pergunta.")
        return respostas
