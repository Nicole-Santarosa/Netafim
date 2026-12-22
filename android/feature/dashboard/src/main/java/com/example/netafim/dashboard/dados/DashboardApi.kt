package com.example.netafim.dashboard.dados

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.http.GET

interface DashboardApi {
    @GET("dashboard/gerencial/")
    suspend fun obterResumo(): ResumoGerencialDto
}

@Serializable
data class FrequenciaCategoriaDto(
    val categoria: String,
    val quantidade: Int? = null,
)

@Serializable
data class ResumoGerencialDto(
    @SerialName("ano_referencia") val anoReferencia: Int,
    @SerialName("atendimentos_ano") val atendimentosAno: Int? = null,
    @SerialName("sla_medio") val slaMedio: Double? = null,
    @SerialName("satisfacao_media") val satisfacaoMedia: Double? = null,
    val nps: Int? = null,
    @SerialName("motivo_mais_recorrente") val motivoMaisRecorrente: String? = null,
    @SerialName("frequencia_categorias") val frequenciaCategorias: List<FrequenciaCategoriaDto> = emptyList(),
    @SerialName("em_aberto") val emAberto: Int? = null,
    val resolvidos: Int? = null,
    val encerrados: Int? = null,
    val cancelados: Int? = null,
)
