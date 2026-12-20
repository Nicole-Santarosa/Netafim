package com.example.netafim.atendimento.ui.correcao

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.netafim.atendimento.dominio.CatalogoDeProblemasNaTela
import com.example.netafim.atendimento.dominio.ErroAoSalvar
import com.example.netafim.atendimento.dominio.erroDoResultado
import com.example.netafim.atendimento.dominio.observarCatalogoDeProblemas
import com.example.netafim.atendimento.ui.lista.ESPERA_SEM_TELA_MS
import com.example.netafim.core.modelo.AtendimentoRepository
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.DadosParaCorrigirAbertura
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas
import com.example.netafim.core.modelo.ProblemaDaSolicitacao
import com.example.netafim.core.modelo.ResultadoDaAcao
import com.example.netafim.core.modelo.MotivoAtendimento
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface EstadoDaCorrecaoAbertura {
    data object Carregando : EstadoDaCorrecaoAbertura
    data object Indisponivel : EstadoDaCorrecaoAbertura
    data class Pronto(val dados: DadosParaCorrigirAbertura) : EstadoDaCorrecaoAbertura
}

enum class CampoInvalidoDaCorrecao {
    DESCRICAO,
    PROBLEMAS,
}

// estadoDaBusca é a situação da busca do catálogo de problemas, que vem do app. Nulo quer dizer que ninguém informou.
class CorrigirAberturaViewModel(
    private val id: String,
    private val repositorio: AtendimentoRepository,
    estadoDaBusca: StateFlow<EstadoDaBuscaDoCatalogoDeProblemas>? = null,
) : ViewModel() {
    private val _estado = MutableStateFlow<EstadoDaCorrecaoAbertura>(EstadoDaCorrecaoAbertura.Carregando)
    val estado: StateFlow<EstadoDaCorrecaoAbertura> = _estado.asStateFlow()

    private val _descricao = MutableStateFlow("")
    val descricao: StateFlow<String> = _descricao.asStateFlow()

    private val _problemas = MutableStateFlow<Set<ProblemaDaSolicitacao>>(emptySet())
    val problemas: StateFlow<Set<ProblemaDaSolicitacao>> = _problemas.asStateFlow()

    // O mesmo catálogo da abertura, com a situação da busca no servidor. Começa em Carregando e fica assim até o banco
    // local responder.
    val catalogo: StateFlow<CatalogoDeProblemasNaTela> = repositorio.observarCatalogoDeProblemas(estadoDaBusca)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(ESPERA_SEM_TELA_MS),
            CatalogoDeProblemasNaTela(),
        )

    // Categorias do motivo da abertura que está sendo corrigida.
    val categorias: StateFlow<List<CategoriaDeProblema>> =
        combine(
            _estado.map { (it as? EstadoDaCorrecaoAbertura.Pronto)?.dados?.motivo }.distinctUntilChanged(),
            catalogo,
        ) { motivo, catalogo -> catalogo.categorias(motivo) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(ESPERA_SEM_TELA_MS), emptyList())

    private val _campoInvalido = MutableStateFlow<CampoInvalidoDaCorrecao?>(null)
    val campoInvalido: StateFlow<CampoInvalidoDaCorrecao?> = _campoInvalido.asStateFlow()

    private val _erro = MutableStateFlow<ErroAoSalvar?>(null)
    val erro: StateFlow<ErroAoSalvar?> = _erro.asStateFlow()

    private val _salvando = MutableStateFlow(false)
    val salvando: StateFlow<Boolean> = _salvando.asStateFlow()

    private val _salvou = MutableStateFlow(false)
    val salvou: StateFlow<Boolean> = _salvou.asStateFlow()

    private var inicializouFormulario = false
    private var alterouProblemas = false

    init {
        viewModelScope.launch {
            repositorio.observarAberturaParaCorrecao(id).collect { dados ->
                if (dados == null) {
                    _estado.value = EstadoDaCorrecaoAbertura.Indisponivel
                } else {
                    if (!inicializouFormulario) {
                        _descricao.value = dados.descricao
                        _problemas.value = dados.problemas.toSet()
                        inicializouFormulario = true
                    }
                    _estado.value = EstadoDaCorrecaoAbertura.Pronto(dados)
                }
            }
        }
    }

    fun alterarDescricao(valor: String) {
        _descricao.value = valor
        if (_campoInvalido.value == CampoInvalidoDaCorrecao.DESCRICAO && valor.isNotBlank()) {
            _campoInvalido.value = null
        }
    }

    fun alternarProblema(problema: ProblemaDaSolicitacao) {
        _problemas.update { atuais ->
            if (problema in atuais) atuais - problema else atuais + problema
        }
        alterouProblemas = true
        if (_campoInvalido.value == CampoInvalidoDaCorrecao.PROBLEMAS && _problemas.value.isNotEmpty()) {
            _campoInvalido.value = null
        }
    }

    fun salvar() {
        if (_salvando.value || _salvou.value) return
        val dados = (_estado.value as? EstadoDaCorrecaoAbertura.Pronto)?.dados ?: return
        if (_descricao.value.isBlank()) {
            _campoInvalido.value = CampoInvalidoDaCorrecao.DESCRICAO
            return
        }
        val exigeProblemas = dados.motivo == MotivoAtendimento.POS_VENDA ||
            dados.motivo == MotivoAtendimento.DIGITAL_FARMING
        if (exigeProblemas && _problemas.value.isEmpty() &&
            (dados.problemas.isEmpty() || alterouProblemas)
        ) {
            _campoInvalido.value = CampoInvalidoDaCorrecao.PROBLEMAS
            return
        }

        _campoInvalido.value = null
        _erro.value = null
        _salvando.value = true
        viewModelScope.launch {
            val problemasParaSalvar = if (alterouProblemas) _problemas.value.toList() else null
            val resultado = repositorio.completarDescricaoEProblemasDaAbertura(
                id = id,
                descricao = _descricao.value,
                problemas = problemasParaSalvar,
            )
            if (resultado == ResultadoDaAcao.Sucesso) {
                _salvou.value = true
            } else {
                _erro.value = erroDoResultado(resultado)
            }
            _salvando.value = false
        }
    }

    fun dispensarErro() {
        _erro.value = null
    }

    companion object {
        fun fabrica(
            id: String,
            repositorio: AtendimentoRepository,
            estadoDaBusca: StateFlow<EstadoDaBuscaDoCatalogoDeProblemas>? = null,
        ): ViewModelProvider.Factory =
            viewModelFactory { initializer { CorrigirAberturaViewModel(id, repositorio, estadoDaBusca) } }
    }
}
