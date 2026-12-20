package com.example.netafim.ui

import com.example.netafim.core.modelo.CoordenadorDeSincronizacao
import com.example.netafim.core.modelo.ResultadoDoCiclo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.Instant

/** Como está a sincronização, para a tela Sincronizar mostrar. */
sealed interface EstadoDaSincronizacao {
    /** Nenhum ciclo rodou ainda desde que o app abriu. */
    data object NuncaRodou : EstadoDaSincronizacao

    data object Sincronizando : EstadoDaSincronizacao

    /** O último ciclo terminou em [em] com este [resultado]. */
    data class Terminou(val resultado: ResultadoDoCiclo, val em: Instant) : EstadoDaSincronizacao

    /** O ciclo lançou um erro inesperado (não é falha de rede nem do servidor, que vêm em [ResultadoDoCiclo]). */
    data class Falhou(val mensagem: String, val em: Instant) : EstadoDaSincronizacao
}

/**
 * Dispara o ciclo PUSH/PULL do coordenador do ciclo, depois atualiza os catálogos, e guarda o estado para as telas.
 *
 * Cada ciclo pertence à conta que o pediu ([usuarioAtual] no momento do pedido). Um pedido da mesma conta enquanto
 * um ciclo dela roda é ignorado, porque o que está rodando já vai trazer o mesmo resultado. Ao sair da conta
 * ([trocarDeSessao] com null) ou entrar com outra, o ciclo da conta anterior é cancelado antes de começar outro:
 * o coordenador guarda o id do usuário no início do ciclo, mas o token vai em cada chamada, então um ciclo que
 * continuasse depois da troca poderia gravar dados da conta nova como se fossem da antiga.
 */
class SincronizacaoDoApp(
    private val coordenador: () -> CoordenadorDeSincronizacao,
    private val escopo: CoroutineScope,
    private val usuarioAtual: () -> Int?,
    private val agora: () -> Instant = Instant::now,
    /** Roda depois de cada ciclo, com ou sem sucesso (hoje: o catálogo de culturas). Uma falha aqui é ignorada. */
    private val depoisDoCiclo: suspend () -> Unit = {},
    /** Roda quando a conta muda, inclusive ao sair, antes do ciclo da conta nova. Precisa ser rápido: não suspende. */
    private val aoTrocarDeConta: () -> Unit = {},
) {
    private val trava = Any()
    private var trabalho: Job? = null
    private var donoDoTrabalho: Int? = null
    private val _estado = MutableStateFlow<EstadoDaSincronizacao>(EstadoDaSincronizacao.NuncaRodou)
    val estado: StateFlow<EstadoDaSincronizacao> = _estado.asStateFlow()

    /**
     * Pedido de um ciclo para a conta logada agora (botão da tela Sincronizar ou volta da conexão).
     *
     * Sem conta logada, não faz nada: não chama [trocarDeSessao] e não cancela o ciclo que estiver rodando. O pedido
     * sem conta pode vir da rede antes de a sessão ser restaurada na abertura do app, e nesse caso não há o que
     * sincronizar nem o que cancelar. Quem cancela o ciclo quando a pessoa sai da conta é [trocarDeSessao] com null,
     * chamado pela navegação. Com conta, segue para [trocarDeSessao], que ignora o pedido se já houver um ciclo
     * desta mesma conta rodando.
     */
    fun sincronizar() {
        val idDoUsuario = usuarioAtual() ?: return
        trocarDeSessao(idDoUsuario)
    }

    /**
     * A conta logada passou a ser [idDoUsuario] (null = ninguém logado). Cancela o ciclo de outra conta, se houver,
     * e começa um ciclo para esta. Se já há um ciclo desta mesma conta rodando, não faz nada.
     *
     * [aoTrocarDeConta] só é chamado quando a conta é outra. Um novo ciclo da mesma conta não conta como troca.
     */
    fun trocarDeSessao(idDoUsuario: Int?) {
        synchronized(trava) {
            val anterior = trabalho
            if (anterior?.isActive == true && donoDoTrabalho == idDoUsuario) return
            anterior?.cancel()
            val mudouDeConta = donoDoTrabalho != idDoUsuario
            donoDoTrabalho = idDoUsuario
            // Depois do cancelamento e antes do ciclo novo: o que for reiniciado aqui já vale para a conta que entrou.
            if (mudouDeConta) aoTrocarDeConta()
            if (idDoUsuario == null) {
                trabalho = null
                _estado.value = EstadoDaSincronizacao.NuncaRodou
                return
            }
            trabalho = escopo.launch {
                // Espera o ciclo cancelado terminar de sair, para os dois nunca mexerem no banco ao mesmo tempo.
                anterior?.join()
                rodarCiclo()
            }
        }
    }

    private suspend fun rodarCiclo() {
        _estado.value = EstadoDaSincronizacao.Sincronizando
        try {
            _estado.value = try {
                EstadoDaSincronizacao.Terminou(coordenador().sincronizar(), agora())
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                EstadoDaSincronizacao.Falhou(resumoDoErro(e), agora())
            }
            try {
                depoisDoCiclo()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Sem rede ou resposta inválida: fica o que já estava no aparelho, e o próximo ciclo tenta de novo.
            }
        } catch (e: CancellationException) {
            // Ciclo cancelado pela troca de conta: a tela não pode ficar presa em "Sincronizando".
            if (_estado.value == EstadoDaSincronizacao.Sincronizando) _estado.value = EstadoDaSincronizacao.NuncaRodou
            throw e
        }
    }
}

/** Primeira linha da mensagem do erro, com no máximo 120 caracteres, para não despejar detalhes técnicos na tela. */
internal fun resumoDoErro(erro: Throwable): String {
    val linha = erro.message?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() ?: erro.javaClass.simpleName
    return if (linha.length <= 120) linha else linha.take(119) + "…"
}
