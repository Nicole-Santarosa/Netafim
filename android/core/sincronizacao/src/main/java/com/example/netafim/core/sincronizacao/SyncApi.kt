package com.example.netafim.core.sincronizacao

import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.Query

// As duas rotas da sincronização, relativas à base /api/v1/ que o Retrofit já recebe pronta (sync.md, seção
// 1: rotas sem barra final). Nenhuma das duas usa conversor: o corpo do push vai já serializado e a resposta
// volta como texto, porque quem decide o que cada status e cada corpo significam é o
// InterpretadorDeSincronizacao. Por isso o retorno é Response<ResponseBody>, que expõe o status HTTP mesmo
// quando ele não é de sucesso.
internal interface SyncApi {

    // Envia um lote de operações (sync.md, seção 3.1). O servidor responde 200 com um resultado por operação,
    // mesmo quando algumas falham (seção 3.4).
    @POST("sync/push")
    suspend fun push(@Body corpo: RequestBody): Response<ResponseBody>

    // Pede uma página de atendimentos alterados depois de "desde" (sync.md, seção 2). Só existem esses dois
    // parâmetros: o cursor vem na resposta e a página seguinte é pedida com desde igual a ele.
    @GET("sync/pull")
    suspend fun pull(
        @Query("desde") desde: Long,
        @Query("limite") limite: Int,
    ): Response<ResponseBody>
}
