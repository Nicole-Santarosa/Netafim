package com.example.netafim.acesso.ui.fazendas

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.netafim.acesso.dominio.Opcao
import com.example.netafim.acesso.dominio.RepositorioFazendas
import com.example.netafim.acesso.dominio.Resultado
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.Normalizer

data class ClientesEstado(
    val clientes: List<Opcao> = emptyList(),
    val carregando: Boolean = true,
    val erro: String? = null,
    val busca: String = "",
) {
    /** Clientes que batem com a busca (sem diferença de maiúsculas nem de acentos). */
    val visiveis: List<Opcao>
        get() {
            val termo = semAcento(busca.trim())
            return if (termo.isEmpty()) clientes else clientes.filter { semAcento(it.nome).contains(termo) }
        }
}

internal fun semAcento(texto: String): String =
    Normalizer.normalize(texto, Normalizer.Form.NFD).replace(Regex("\\p{Mn}+"), "").lowercase()

/** Lista de clientes que a pessoa enxerga; tocar em um abre as fazendas dele. */
class ClientesViewModel(private val repositorio: RepositorioFazendas) : ViewModel() {

    private val _estado = MutableStateFlow(ClientesEstado())
    val estado: StateFlow<ClientesEstado> = _estado.asStateFlow()

    init {
        carregar()
    }

    fun carregar() {
        _estado.update { it.copy(carregando = true, erro = null) }
        viewModelScope.launch {
            when (val r = repositorio.clientes()) {
                is Resultado.Sucesso -> _estado.update {
                    it.copy(clientes = r.valor.sortedBy { c -> semAcento(c.nome) }, carregando = false)
                }
                is Resultado.Falha -> _estado.update { it.copy(carregando = false, erro = r.erro.mensagem) }
            }
        }
    }

    fun mudarBusca(valor: String) = _estado.update { it.copy(busca = valor) }
}
