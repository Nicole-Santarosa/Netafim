package com.example.netafim.ui

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Escuta a rede padrão do aparelho e chama [aoVoltarAConexao] quando a internet volta (RNF06). A regra de quando
 * disparar fica no [GatilhoDeConexao]; esta classe só traduz os avisos do Android para ele.
 *
 * Deve receber o Context da aplicação, e não o de uma Activity, porque o registro dura o processo inteiro e
 * guardar uma Activity aqui a manteria na memória depois de fechada.
 *
 * Todas as APIs usadas existem desde o nível 24 (registerDefaultNetworkCallback) ou antes, abaixo do minSdk 26
 * do app, por isso não há verificação de versão.
 */
class MonitorDeConexao(
    private val contexto: Context,
    private val aoVoltarAConexao: () -> Unit,
) {
    // O Android aceita no máximo 100 callbacks de rede registrados por app ao mesmo tempo e lança
    // TooManyRequestsException depois disso. Como este registro nunca é desfeito, chamar iniciar() de novo
    // registraria outro a cada vez; a marca garante um registro só.
    private val iniciado = AtomicBoolean(false)

    /** Lê o estado atual da conexão e começa a escutar as mudanças. Chamadas seguintes não fazem nada. */
    fun iniciar() {
        if (!iniciado.compareAndSet(false, true)) return
        val conectividade = contexto.getSystemService(ConnectivityManager::class.java)

        // O estado de agora entra como ponto de partida do gatilho, para o aviso que o Android manda logo depois do
        // registro (que só repete este mesmo estado) não contar como uma volta da conexão. A rede padrão é lida uma
        // vez só e usada tanto para as capacidades quanto como rede inicial do gatilho: duas leituras poderiam
        // pegar redes diferentes se a troca acontecesse entre elas.
        val redeInicial = conectividade.activeNetwork
        val capacidadesAtuais = redeInicial?.let { conectividade.getNetworkCapabilities(it) }
        val gatilho = GatilhoDeConexao(temInternet(capacidadesAtuais), redeInicial, aoVoltarAConexao)

        // Os avisos chegam numa thread do sistema. Nada pesado roda aqui: o callback só atualiza o gatilho, e o
        // gatilho, quando dispara, só pede o ciclo, que roda no escopo de corrotinas da sincronização.
        conectividade.registerDefaultNetworkCallback(object : ConnectivityManager.NetworkCallback() {
            override fun onCapabilitiesChanged(network: Network, capacidades: NetworkCapabilities) {
                gatilho.atualizar(network, temInternet(capacidades))
            }

            // A perda vai para o gatilho com a rede que caiu, sem consultar o sistema aqui. Numa troca de rede o
            // aviso da perda da rede antiga pode chegar depois do aviso da nova, e só o gatilho sabe qual delas é a
            // atual; ele ignora a perda de uma rede que já deixou de ser a padrão. Consultar o activeNetwork neste
            // ponto também não ajudaria, porque o estado do sistema pode já estar à frente dos avisos que ainda
            // estão na fila.
            override fun onLost(network: Network) {
                gatilho.perdeu(network)
            }
        })
    }

    /**
     * Só conta como internet a rede que diz ter acesso (INTERNET) e que o Android já conferiu que chega à internet
     * de verdade (VALIDATED). Sem a segunda, um Wi-Fi de portal cativo, que ainda pede login no navegador,
     * dispararia um ciclo fadado a falhar.
     */
    private fun temInternet(capacidades: NetworkCapabilities?): Boolean =
        capacidades != null &&
            capacidades.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            capacidades.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
}
