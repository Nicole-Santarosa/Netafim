package com.example.netafim.notificacoes

import com.example.netafim.acesso.AcessoGrafo
import com.example.netafim.notificacoes.dados.NotificacoesApi
import com.example.netafim.notificacoes.dados.RepositorioNotificacoesRemoto
import com.example.netafim.notificacoes.dominio.RepositorioNotificacoes
import kotlinx.serialization.json.Json

/** Ponto de entrada do módulo (injeção manual, como o AcessoGrafo). Exige o AcessoGrafo inicializado. */
object NotificacoesGrafo {
    private val json = Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

    val repositorio: RepositorioNotificacoes by lazy {
        RepositorioNotificacoesRemoto(AcessoGrafo.retrofitAutenticado.create(NotificacoesApi::class.java), json)
    }
}
