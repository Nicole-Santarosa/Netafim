package com.example.netafim.ui

import com.example.netafim.core.modelo.CoordenadorDeSincronizacao
import com.example.netafim.core.modelo.ResultadoDoCiclo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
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
 * Dispara o ciclo PUSH/PULL do coordenador da Nicole, depois atualiza os catálogos, e guarda o estado para as telas. Um ciclo por vez: um pedido
 * feito enquanto outro roda é ignorado, porque o que está rodando já vai trazer o mesmo resultado.
 */
class SincronizacaoDoApp(
    private val coordenador: () -> CoordenadorDeSincronizacao,
    private val escopo: CoroutineScope,
    private val agora: () -> Instant = Instant::now,
    /** Roda depois de cada ciclo, com ou sem sucesso (hoje: o catálogo de culturas). Uma falha aqui é ignorada. */
    private val depoisDoCiclo: suspend () -> Unit = {},
) {
    private val trava = Mutex()
    private val _estado = MutableStateFlow<EstadoDaSincronizacao>(EstadoDaSincronizacao.NuncaRodou)
    val estado: StateFlow<EstadoDaSincronizacao> = _estado.asStateFlow()

    fun sincronizar() {
        if (trava.isLocked) return
        escopo.launch {
            if (!trava.tryLock()) return@launch
            try {
                _estado.value = EstadoDaSincronizacao.Sincronizando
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
            } finally {
                trava.unlock()
            }
        }
    }
}

/** Primeira linha da mensagem do erro, com no máximo 120 caracteres, para não despejar detalhes técnicos na tela. */
internal fun resumoDoErro(erro: Throwable): String {
    val linha = erro.message?.lineSequence()?.firstOrNull { it.isNotBlank() }?.trim() ?: erro.javaClass.simpleName
    return if (linha.length <= 120) linha else linha.take(119) + "…"
}
