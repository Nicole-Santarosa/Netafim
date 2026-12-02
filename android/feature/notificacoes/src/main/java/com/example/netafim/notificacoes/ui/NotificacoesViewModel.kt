package com.example.netafim.notificacoes.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.netafim.acesso.dominio.Resultado
import com.example.netafim.notificacoes.dominio.Notificacao
import com.example.netafim.notificacoes.dominio.RepositorioNotificacoes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class NotificacoesEstado(
    val notificacoes: List<Notificacao> = emptyList(),
    val carregando: Boolean = true,
    /** Falha ao carregar a lista. */
    val erro: String? = null,
    /** Falha ao marcar como lida; a lista continua na tela. */
    val erroAcao: String? = null,
    /** Notificação sendo marcada; null quando nada está em andamento. */
    val processandoId: Int? = null,
    val marcandoTodas: Boolean = false,
) {
    val naoLidas: Int get() = notificacoes.count { !it.lida }
}

/** Lista as notificações do usuário logado e marca como lidas. A API é quem decide; as recusas aparecem como mensagem. */
class NotificacoesViewModel(
    private val repositorio: RepositorioNotificacoes,
) : ViewModel() {

    private val _estado = MutableStateFlow(NotificacoesEstado())
    val estado: StateFlow<NotificacoesEstado> = _estado.asStateFlow()

    init {
        carregar()
    }

    fun carregar() {
        _estado.update { it.copy(carregando = true, erro = null, erroAcao = null) }
        viewModelScope.launch {
            when (val r = repositorio.listar()) {
                is Resultado.Sucesso -> _estado.update { it.copy(notificacoes = r.valor, carregando = false) }
                is Resultado.Falha -> _estado.update { it.copy(carregando = false, erro = r.erro.mensagem) }
            }
        }
    }

    /** Tocar numa notificação não lida marca como lida; numa já lida não faz nada. */
    fun marcarComoLida(notificacao: Notificacao) {
        val atual = _estado.value
        if (notificacao.lida || atual.processandoId != null || atual.marcandoTodas) return
        _estado.update { it.copy(processandoId = notificacao.id, erroAcao = null) }
        viewModelScope.launch {
            val erro = marcar(notificacao.id)
            _estado.update { it.copy(processandoId = null, erroAcao = erro) }
        }
    }

    /** Marca as não lidas uma a uma (a API não tem rota em lote) e para na primeira falha. */
    fun marcarTodasComoLidas() {
        val atual = _estado.value
        if (atual.naoLidas == 0 || atual.processandoId != null || atual.marcandoTodas) return
        _estado.update { it.copy(marcandoTodas = true, erroAcao = null) }
        viewModelScope.launch {
            var erro: String? = null
            for (n in atual.notificacoes.filterNot { it.lida }) {
                erro = marcar(n.id)
                if (erro != null) break
            }
            _estado.update { it.copy(marcandoTodas = false, erroAcao = erro) }
        }
    }

    /** Devolve a mensagem de erro, ou null se deu certo (e já atualiza a notificação na lista). */
    private suspend fun marcar(id: Int): String? = when (val r = repositorio.marcarComoLida(id)) {
        is Resultado.Sucesso -> {
            _estado.update { e -> e.copy(notificacoes = e.notificacoes.map { if (it.id == id) r.valor else it }) }
            null
        }
        is Resultado.Falha -> r.erro.mensagem
    }
}
