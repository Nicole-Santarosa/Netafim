package com.example.netafim.ui

/**
 * Decide quando a volta da internet deve disparar uma sincronização (RNF06). É Kotlin puro, sem nada do Android,
 * para a regra ser testada na JVM; quem traduz os avisos do sistema em [atualizar] e [perdeu] é o MonitorDeConexao.
 * A rede chega como um identificador opaco (no app, o Network do Android; nos testes, um texto), comparado só por
 * igualdade.
 *
 * Só dispara na passagem de "sem internet" para "com internet". O estado inicial vem do Android no momento do
 * registro: assim o primeiro aviso, que o sistema manda logo depois de registrar e só repete o estado atual, não
 * vira um disparo. Isso não deixa o app sem sincronizar ao abrir, porque a entrada no app (login ou sessão
 * restaurada) já pede um ciclo pela navegação.
 *
 * Troca de rede: quando a rede padrão muda (por exemplo, de Wi-Fi para dados móveis), o Android avisa a rede nova e
 * a perda da antiga, mas não garante a ordem desses avisos. Se a perda do Wi-Fi chegasse depois de os dados já
 * serem a rede atual e derrubasse o estado, o gatilho ficaria com "sem internet" com a internet ativa, e o aviso
 * seguinte dos dados viraria uma volta falsa, com um ciclo sem necessidade. Por isso o gatilho guarda qual é a rede
 * atual e só aceita a perda dela: a perda de uma rede que já deixou de ser a padrão é ignorada.
 *
 * Na ordem inversa, com a perda da rede atual chegando antes do aviso da nova, houve de fato um intervalo sem rede
 * padrão. O disparo quando a nova chega é então uma volta real e é aceito.
 *
 * Não há intervalo mínimo entre disparos. Para disparar de novo, a conexão precisa cair antes, então avisos
 * repetidos com internet (troca de rede, mudança de capacidades) não geram ciclos em sequência. E, se a conexão
 * oscilar enquanto um ciclo roda, a SincronizacaoDoApp ignora o pedido da mesma conta até o ciclo terminar.
 */
class GatilhoDeConexao(
    temInternetNoInicio: Boolean,
    redeInicial: Any?,
    private val aoVoltarAConexao: () -> Unit,
) {
    // Os avisos chegam numa thread do ConnectivityManager, e onLost e onCapabilitiesChanged podem vir de chamadas
    // diferentes; a trava garante que ler o estado anterior e gravar o novo (rede atual e internet) aconteça de uma
    // vez só.
    private val trava = Any()
    private var tinhaInternet = temInternetNoInicio

    // A rede padrão do último aviso, ou nula depois que ela caiu (ou se não havia rede no registro).
    private var redeAtual: Any? = redeInicial

    /**
     * Recebe o estado de [rede], que passa a ser a rede atual. Chama a ação só quando o estado anterior era sem
     * internet e o novo é com.
     */
    fun atualizar(rede: Any, temInternet: Boolean) {
        val voltou = synchronized(trava) {
            val anterior = tinhaInternet
            redeAtual = rede
            tinhaInternet = temInternet
            !anterior && temInternet
        }
        // A ação roda fora da trava: ela só pede um ciclo, mas não há motivo para segurar a trava enquanto isso.
        if (voltou) aoVoltarAConexao()
    }

    /**
     * Recebe a perda de [rede]. Só conta como queda se ela for a rede atual; a perda de outra rede é ignorada,
     * porque quem cai ali é uma rede que já deixou de ser a padrão.
     */
    fun perdeu(rede: Any) {
        synchronized(trava) {
            if (rede == redeAtual) {
                tinhaInternet = false
                redeAtual = null
            }
        }
    }
}
