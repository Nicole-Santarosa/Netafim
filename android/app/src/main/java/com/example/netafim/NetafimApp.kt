package com.example.netafim

import android.app.Application
import com.example.netafim.acesso.AcessoGrafo
import com.example.netafim.ui.AtendimentoNoApp
import com.example.netafim.ui.MonitorDeConexao

class NetafimApp : Application() {
    override fun onCreate() {
        super.onCreate()
        AcessoGrafo.inicializar(
            contexto = this,
            configuracao = AcessoGrafo.Configuracao(
                urlApi = BuildConfig.URL_API,
                versaoApp = BuildConfig.VERSION_NAME,
                depuracao = BuildConfig.DEBUG,
                hostLink = BuildConfig.LINK_HOST,
                esquemaProprio = BuildConfig.DEBUG,
            ),
        )

        // Inicializa Room e os repositórios de persistência local.
        PersistenciaGrafo.inicializar(this)

        // Sincroniza quando a internet volta (RNF06). Fica no Application, e não numa tela, porque vive enquanto o
        // processo vive, é criado uma vez só (um registro de rede, sem repetir a cada tela aberta) e não segura
        // nenhuma Activity. Precisa vir depois das duas inicializações acima, porque o ciclo usa o acesso e a
        // persistência. Limite: com o processo encerrado pelo sistema não há aviso de rede nem disparo; o próximo
        // ciclo acontece quando a pessoa abrir o app de novo.
        MonitorDeConexao(this) { AtendimentoNoApp.sincronizacao.sincronizar() }.iniciar()
    }
}
