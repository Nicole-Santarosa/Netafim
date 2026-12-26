"""Validação por campo das entradas do contrato (400 no formato padrão do DRF).

As regras que o banco já garante (combinação tipo x origem x etapa, MIME por tipo, quem pode
gravar) não são repetidas aqui: o banco recusa e o tratador central responde 422. Aqui fica só
o formato e os limites de tamanho, que o banco não conhece.
"""

from rest_framework import serializers

from apps.relatorios.servicos import LIMITE_POR_TIPO


class EspecialistaSerializer(serializers.Serializer):
    id_usuario = serializers.IntegerField(min_value=1)
    papel = serializers.ChoiceField(choices=["responsavel", "apoio"])


class RelatorioEntradaSerializer(serializers.Serializer):
    id_relatorio = serializers.UUIDField()
    versao = serializers.IntegerField(min_value=1, required=False)
    descricao_constatacoes = serializers.CharField(
        allow_null=True, allow_blank=True, required=False
    )
    atividades_executadas = serializers.CharField(allow_null=True, allow_blank=True, required=False)
    plano_acao = serializers.CharField(allow_null=True, allow_blank=True, required=False)
    conclusao_visita = serializers.CharField(allow_null=True, allow_blank=True, required=False)
    local_treinamento = serializers.CharField(
        max_length=150, allow_null=True, allow_blank=True, required=False
    )
    qtd_pessoas_treinadas = serializers.IntegerField(
        min_value=1, max_value=32767, allow_null=True, required=False
    )
    estacao_funcionando = serializers.BooleanField(allow_null=True, required=False)
    especialistas = EspecialistaSerializer(many=True, required=False)
    # Conjunto completo dos tipos de treinamento do atendimento (substitui o que estava gravado).
    # Se existem no catálogo e se o motivo aceita tipos, o serviço confere.
    tipos_treinamento = serializers.ListField(
        child=serializers.IntegerField(min_value=1), required=False
    )

    def validate_tipos_treinamento(self, valor):
        if len(valor) != len(set(valor)):
            raise serializers.ValidationError("Cada tipo de treinamento aparece uma vez só.")
        return valor

    def validate_especialistas(self, valor):
        ids = [e["id_usuario"] for e in valor]
        if len(ids) != len(set(ids)):
            raise serializers.ValidationError("Cada especialista aparece uma vez só.")
        if sum(e["papel"] == "responsavel" for e in valor) > 1:
            raise serializers.ValidationError("Só um especialista pode ser o responsável.")
        return valor


class EvidenciaEntradaSerializer(serializers.Serializer):
    id_evidencia = serializers.UUIDField()
    etapa = serializers.ChoiceField(choices=["constatacao", "atividade", "geral", "anexo_extra"])
    tipo_arquivo = serializers.ChoiceField(choices=["foto", "video", "documento"])
    mime_type = serializers.CharField(max_length=50)
    tamanho_bytes = serializers.IntegerField(min_value=1, max_value=524288000)
    hash_arquivo = serializers.RegexField(r"^[0-9a-f]{64}$")
    origem_captura = serializers.ChoiceField(choices=["camera_app", "anexo"])
    data_captura = serializers.DateTimeField()
    latitude = serializers.FloatField(min_value=-90, max_value=90, allow_null=True, required=False)
    longitude = serializers.FloatField(
        min_value=-180, max_value=180, allow_null=True, required=False
    )

    def validate(self, dados):
        limite = LIMITE_POR_TIPO[dados["tipo_arquivo"]]
        if dados["tamanho_bytes"] > limite:
            raise serializers.ValidationError(
                {"tamanho_bytes": [f"O limite para {dados['tipo_arquivo']} é {limite} bytes."]}
            )
        if (dados.get("latitude") is None) != (dados.get("longitude") is None):
            raise serializers.ValidationError(
                {"latitude": ["Envie latitude e longitude juntas, ou nenhuma das duas."]}
            )
        return dados


class AssinaturaEntradaSerializer(serializers.Serializer):
    id_assinatura = serializers.UUIDField()
    tipo_assinante = serializers.ChoiceField(choices=["especialista", "cliente"])
    nome_assinante = serializers.CharField(max_length=150)
    forma_assinatura = serializers.ChoiceField(choices=["desenho", "nome_digitado"])
    data_hora = serializers.DateTimeField()


# ------------------------------------------------------------------ saídas (para a documentação)
class EvidenciaSerializer(EvidenciaEntradaSerializer):
    storage_key = serializers.CharField()
    status_upload = serializers.CharField()
    varredura_status = serializers.CharField()
    tentativas_upload = serializers.IntegerField()
    data_upload = serializers.DateTimeField(allow_null=True)


class AssinaturaSerializer(AssinaturaEntradaSerializer):
    id_usuario = serializers.IntegerField(allow_null=True)
    versao_relatorio_assinada = serializers.IntegerField()
    conteudo_hash = serializers.CharField()
    storage_key = serializers.CharField(allow_null=True)


class RelatorioSerializer(serializers.Serializer):
    id_relatorio = serializers.UUIDField()
    id_atendimento = serializers.UUIDField()
    status = serializers.CharField()
    versao = serializers.IntegerField()
    id_preenchido_por = serializers.IntegerField()
    data_finalizacao = serializers.DateTimeField(allow_null=True)
    descricao_constatacoes = serializers.CharField(allow_null=True)
    atividades_executadas = serializers.CharField(allow_null=True)
    plano_acao = serializers.CharField(allow_null=True)
    conclusao_visita = serializers.CharField(allow_null=True)
    local_treinamento = serializers.CharField(allow_null=True)
    qtd_pessoas_treinadas = serializers.IntegerField(allow_null=True)
    estacao_funcionando = serializers.BooleanField(allow_null=True)
    especialistas = EspecialistaSerializer(many=True)
    tipos_treinamento = serializers.ListField(child=serializers.IntegerField())
    evidencias = EvidenciaSerializer(many=True)
    assinaturas = AssinaturaSerializer(many=True)
    data_criacao = serializers.DateTimeField()
    data_atualizacao = serializers.DateTimeField()


class TipoTreinamentoSerializer(serializers.Serializer):
    """Um tipo do catálogo oficial: o id do banco e o nome que aparece na tela."""

    id_tipo_treinamento = serializers.IntegerField(read_only=True)
    nome = serializers.CharField(read_only=True)


class RelatorioPdfSerializer(serializers.Serializer):
    """Metadados do PDF da versão atual e o link temporário de download (RelatorioPdf)."""

    versao = serializers.IntegerField(read_only=True)
    hash_arquivo = serializers.CharField(read_only=True)
    tamanho_bytes = serializers.IntegerField(read_only=True)
    data_geracao = serializers.DateTimeField(read_only=True)
    url = serializers.URLField(read_only=True)
    expira_em = serializers.DateTimeField(read_only=True)

    def to_representation(self, instance):
        dados = super().to_representation(instance)
        # char(64) no banco: sem espaço sobrando, para bater com o padrão do contrato.
        dados["hash_arquivo"] = dados["hash_arquivo"].strip()
        return dados
