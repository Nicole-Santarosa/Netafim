package com.example.netafim.dashboard

import com.example.netafim.acesso.AcessoGrafo
import com.example.netafim.dashboard.dados.DashboardApi
import com.example.netafim.dashboard.dados.RepositorioDashboardRemoto
import com.example.netafim.dashboard.dominio.RepositorioDashboard
import kotlinx.serialization.json.Json

object DashboardGrafo {
    private val json = Json { ignoreUnknownKeys = true; explicitNulls = false }
    val repositorio: RepositorioDashboard by lazy {
        RepositorioDashboardRemoto(
            AcessoGrafo.retrofitAutenticado.create(DashboardApi::class.java),
            json,
        )
    }
}
