package com.example.netafim.atendimento.ui.correcao

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.netafim.atendimento.dominio.AlteracoesDaSelecao
import com.example.netafim.atendimento.dominio.CatalogoDeProblemasNaTela
import com.example.netafim.atendimento.dominio.ErroAoSalvar
import com.example.netafim.atendimento.dominio.LIMITE_DE_PROBLEMAS
import com.example.netafim.atendimento.dominio.alteracoesDosProblemas
import com.example.netafim.atendimento.dominio.categoriasComSubitemPendente
import com.example.netafim.atendimento.dominio.erroDoResultado
import com.example.netafim.atendimento.dominio.observarCatalogoDeProblemas
import com.example.netafim.atendimento.dominio.problemasAjustadosAoCatalogo
import com.example.netafim.atendimento.dominio.problemasComSubitemEscolhido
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

    // A seleção ainda não bate com o catálogo atual: a pessoa precisa tocar em Atualizar seleção antes de salvar.
    CATALOGO_ALTERADO,

    // A seleção passa do limite de problemas por atendimento, que o repositório também recusa.
    PROBLEMAS_DEMAIS,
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
        combine(motivoDaAbertura(), catalogo) { motivo, catalogo -> catalogo.categorias(motivo) }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(ESPERA_SEM_TELA_MS), emptyList())

    // O que na seleção em edição não bate mais com o catálogo atual do motivo da abertura. Só compara com catálogo
    // conhecido (Disponivel ou Vazio): carregando ou indisponível não há com o que comparar, e o valor é sem alterações.
    // O motivo sem catálogo de problemas também não compara nada.
    val alteracoesNaSelecao: StateFlow<AlteracoesDaSelecao> =
        combine(motivoDaAbertura(), _problemas, catalogo) { motivo, problemas, catalogo ->
            alteracoesDosProblemas(motivo, problemas, catalogo.categoriasConhecidas(motivo))
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(ESPERA_SEM_TELA_MS), AlteracoesDaSelecao())

    // As categorias marcadas só com o par sem subitem que passaram a ter subitens no catálogo. A tela não desenha esse
    // par, então precisa apontar a categoria para a pessoa escolher um subitem (ou tirar a categoria).
    val categoriasComSubitemPendente: StateFlow<Set<Int>> =
        combine(motivoDaAbertura(), _problemas, catalogo) { motivo, problemas, catalogo ->
            categoriasComSubitemPendente(motivo, problemas, catalogo.categoriasConhecidas(motivo))
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(ESPERA_SEM_TELA_MS), emptySet())

    // A seleção precisa de revisão quando o catálogo mudou sob ela (item removido) ou quando há categoria pendente de
    // subitem. É o que acende o aviso da tela, barra o salvar e é limpo por Atualizar seleção ou pela escolha.
    val precisaDeRevisao: StateFlow<Boolean> =
        combine(alteracoesNaSelecao, categoriasComSubitemPendente) { alteracoes, pendentes ->
            alteracoes.houveAlteracao || pendentes.isNotEmpty()
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(ESPERA_SEM_TELA_MS), false)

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
            when {
                problema in atuais -> atuais - problema
                // Escolher um subitem troca o par antigo sem subitem da categoria, como na abertura.
                problema.idSubcategoria != null -> problemasComSubitemEscolhido(atuais, problema)
                else -> atuais + problema
            }
        }
        alterouProblemas = true
        if (_campoInvalido.value == CampoInvalidoDaCorrecao.PROBLEMAS && _problemas.value.isNotEmpty()) {
            _campoInvalido.value = null
        }
        if (_campoInvalido.value == CampoInvalidoDaCorrecao.PROBLEMAS_DEMAIS &&
            _problemas.value.size <= LIMITE_DE_PROBLEMAS
        ) {
            _campoInvalido.value = null
        }
        limparErroDoCatalogoSeJaBate()
    }

    // Aplica à seleção em edição o ajuste ao catálogo atual (a mesma regra da abertura): tira a categoria que saiu, o
    // subitem que saiu e o subitem de categoria que ficou sem subitens. Só mexe nos problemas, e só com catálogo
    // conhecido. Depois do ajuste, tira também o par sem subitem das categorias que têm subitens: a pessoa escolhe um
    // subitem nas linhas que a tela mostra ou fica sem a categoria. Se a seleção ficar vazia, o salvar pede os
    // problemas de novo.
    fun revisarSelecao() {
        val motivo = (_estado.value as? EstadoDaCorrecaoAbertura.Pronto)?.dados?.motivo
        val conhecidas = catalogo.value.categoriasConhecidas(motivo)
        val ajustados = problemasAjustadosAoCatalogo(motivo, _problemas.value, conhecidas)
        val pendentes = categoriasComSubitemPendente(motivo, ajustados, conhecidas)
        val revisados = ajustados.filterNot { it.idSubcategoria == null && it.idCategoria in pendentes }.toSet()
        if (revisados != _problemas.value) {
            _problemas.value = revisados
            alterouProblemas = true
        }
        if (_campoInvalido.value == CampoInvalidoDaCorrecao.PROBLEMAS_DEMAIS &&
            _problemas.value.size <= LIMITE_DE_PROBLEMAS
        ) {
            _campoInvalido.value = null
        }
        limparErroDoCatalogoSeJaBate()
    }

    // O erro de catálogo alterado só vale enquanto a diferença existe: quando a seleção passa a bater, ele some.
    private fun limparErroDoCatalogoSeJaBate() {
        if (_campoInvalido.value == CampoInvalidoDaCorrecao.CATALOGO_ALTERADO && !precisaDeRevisaoAgora()) {
            _campoInvalido.value = null
        }
    }

    // A comparação na hora, sem depender de alguém coletando alteracoesNaSelecao: o salvar precisa do valor de agora.
    // catalogo.value só é confiável com a tela coletando o fluxo (a tela coleta, e os testes usam manterColetando).
    private fun precisaDeRevisaoAgora(): Boolean {
        val motivo = (_estado.value as? EstadoDaCorrecaoAbertura.Pronto)?.dados?.motivo
        val conhecidas = catalogo.value.categoriasConhecidas(motivo)
        return alteracoesDosProblemas(motivo, _problemas.value, conhecidas).houveAlteracao ||
            categoriasComSubitemPendente(motivo, _problemas.value, conhecidas).isNotEmpty()
    }

    private fun motivoDaAbertura() =
        _estado.map { (it as? EstadoDaCorrecaoAbertura.Pronto)?.dados?.motivo }.distinctUntilChanged()

    fun salvar() {
        if (_salvando.value || _salvou.value) return
        val dados = (_estado.value as? EstadoDaCorrecaoAbertura.Pronto)?.dados ?: return
        if (_descricao.value.isBlank()) {
            _campoInvalido.value = CampoInvalidoDaCorrecao.DESCRICAO
            return
        }
        // Seleção que não bate com o catálogo atual, ou categoria que passou a ter subitens e segue sem escolha: o
        // repositório recusaria tudo, então a pessoa revisa antes.
        if (precisaDeRevisaoAgora()) {
            _campoInvalido.value = CampoInvalidoDaCorrecao.CATALOGO_ALTERADO
            return
        }
        // Mais problemas do que o limite por atendimento: o repositório também recusaria, então a pessoa ajusta antes.
        if (_problemas.value.size > LIMITE_DE_PROBLEMAS) {
            _campoInvalido.value = CampoInvalidoDaCorrecao.PROBLEMAS_DEMAIS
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
