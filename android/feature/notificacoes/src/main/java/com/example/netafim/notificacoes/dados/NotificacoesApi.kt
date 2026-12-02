package com.example.netafim.notificacoes.dados

import com.example.netafim.acesso.dados.PaginaDto
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.Path
import retrofit2.http.Query

/** Rotas de notificações da API (`apps/notificacoes`, PR #63). */
interface NotificacoesApi {
    @GET("notificacoes")
    suspend fun notificacoes(@Query("page") pagina: Int): PaginaDto<NotificacaoDto>

    /** Sem corpo: a API só marca como lida. */
    @PATCH("notificacoes/{id}/lida")
    suspend fun marcarComoLida(@Path("id") id: Int): NotificacaoDto
}

@Serializable
data class NotificacaoDto(
    @SerialName("id_notificacao") val idNotificacao: Int,
    @SerialName("id_atendimento") val idAtendimento: String? = null,
    val tipo: String,
    val mensagem: String,
    val lida: Boolean = false,
    @SerialName("data_criacao") val dataCriacao: String? = null,
)
