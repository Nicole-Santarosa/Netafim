package com.example.netafim.ui

import android.content.Context
import com.example.netafim.acesso.AcessoGrafo
import com.example.netafim.feature.relatorio.data.ArquivoCatalogoTiposTreinamento
import com.example.netafim.feature.relatorio.data.RepositorioTiposTreinamento
import okhttp3.ResponseBody
import retrofit2.http.GET

/** GET /tipos-treinamento do módulo de relatório (backend/apps/relatorios/views.py, TiposTreinamentoView). */
internal interface TiposTreinamentoApi {
    @GET("tipos-treinamento")
    suspend fun tiposTreinamento(): ResponseBody
}

/**
 * Catálogo oficial de tipos de treinamento do relatório, um por processo. Busca no servidor com
 * o cliente autenticado e guarda uma cópia na pasta interna do app, para o relatório de
 * Treinamento abrir sem rede com os mesmos ids do banco.
 */
internal object TiposTreinamentoNoApp {
    @Volatile
    private var repositorio: RepositorioTiposTreinamento? = null

    fun fonte(contexto: Context): RepositorioTiposTreinamento =
        repositorio ?: synchronized(this) {
            repositorio ?: criar(contexto.applicationContext).also { repositorio = it }
        }

    private fun criar(contexto: Context) = RepositorioTiposTreinamento(
        buscarDoServidor = {
            AcessoGrafo.retrofitAutenticado.create(TiposTreinamentoApi::class.java)
                .tiposTreinamento()
                .use { it.string() }
        },
        armazenamento = ArquivoCatalogoTiposTreinamento.naPastaDoApp(contexto.filesDir),
    )
}
