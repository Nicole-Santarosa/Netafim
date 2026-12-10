package com.example.netafim.ui

/**
 * Decide quando a volta da internet deve disparar uma sincronização (RNF06). É Kotlin puro, sem nada do Android,
 * para a regra ser testada na JVM; quem traduz os avisos do sistema em [atualizar] é o MonitorDeConexao.
 *
 * Só dispara na passagem de "sem internet" para "com internet". O estado inicial vem do Android no momento do
 * registro: assim o primeiro aviso, que o sistema manda logo depois de registrar e só repete o estado atual, não
 * vira um disparo. Isso não deixa o app sem sincronizar ao abrir, porque a entrada no app (login ou sessão
 * restaurada) já pede um ciclo pela navegação.
 *
 * Não há intervalo mínimo entre disparos. Para disparar de novo, a conexão precisa cair antes, então avisos
 * repetidos com internet (troca de rede, mudança de capacidades) não geram ciclos em sequência. E, se a conexão
 * oscilar enquanto um ciclo roda, a SincronizacaoDoApp ignora o pedido da mesma conta até o ciclo terminar.
 */
class GatilhoDeConexao(
    temInternetNoInicio: Boolean,
    private val aoVoltarAConexao: () -> Unit,
) {
    // Os avisos chegam numa thread do ConnectivityManager, e onLost e onCapabilitiesChanged podem vir de chamadas
    // diferentes; a trava garante que ler o estado anterior e gravar o novo aconteça de uma vez só.
    private val trava = Any()
    private var tinhaInternet = temInternetNoInicio

    /** Recebe o estado atual da conexão. Chama a ação só quando o anterior era sem internet e o novo é com. */
    fun atualizar(temInternet: Boolean) {
        val voltou = synchronized(trava) {
            val anterior = tinhaInternet
            tinhaInternet = temInternet
            !anterior && temInternet
        }
        // A ação roda fora da trava: ela só pede um ciclo, mas não há motivo para segurar a trava enquanto isso.
        if (voltou) aoVoltarAConexao()
    }
}
