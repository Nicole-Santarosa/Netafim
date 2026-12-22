package com.example.netafim.dashboard.dominio

import com.example.netafim.acesso.dominio.Resultado

data class FrequenciaCategoria(val categoria: String, val quantidade: Int?)

data class ResumoGerencial(
    val anoReferencia: Int,
    val atendimentosAno: Int?,
    val slaMedio: Double?,
    val satisfacaoMedia: Double?,
    val nps: Int?,
    val motivoMaisRecorrente: String?,
    val frequenciaCategorias: List<FrequenciaCategoria>,
    val emAberto: Int?,
    val resolvidos: Int?,
    val encerrados: Int?,
    val cancelados: Int?,
)

interface RepositorioDashboard {
    suspend fun obterResumo(): Resultado<ResumoGerencial>
}
