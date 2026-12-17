package com.example.netafim.acesso.ui.fazendas

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.netafim.acesso.dominio.DadosFazenda
import com.example.netafim.acesso.dominio.ErroAcesso
import com.example.netafim.acesso.dominio.Fazenda
import com.example.netafim.acesso.dominio.RepositorioFazendas
import com.example.netafim.acesso.dominio.Resultado
import com.example.netafim.acesso.dominio.ValidacaoFazenda
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Mensagem de sucesso que a tela mostra uma vez. */
enum class AvisoFazenda { CRIADA, ALTERADA, EXCLUIDA }

/** Formulário aberto: [idFazenda] nulo é cadastro novo; preenchido é alteração. */
data class FormularioFazenda(
    val idFazenda: Int? = null,
    val nome: String = "",
    val localizacao: String = "",
    val latitude: String = "",
    val longitude: String = "",
    val erroNome: String? = null,
    val erroLocalizacao: String? = null,
    val erroLatitude: String? = null,
    val erroLongitude: String? = null,
    val erroGeral: String? = null,
)

data class FazendasEstado(
    val nomeCliente: String,
    val podeEditar: Boolean,
    val fazendas: List<Fazenda> = emptyList(),
    val carregando: Boolean = true,
    val erro: String? = null,
    val formulario: FormularioFazenda? = null,
    val salvando: Boolean = false,
    /** Fazenda esperando a confirmação da exclusão. */
    val paraExcluir: Fazenda? = null,
    val excluindo: Boolean = false,
    val aviso: AvisoFazenda? = null,
    val erroAcao: String? = null,
)

/**
 * Fazendas de um cliente: listar e, para quem tem `abrir_atendimento`, cadastrar, alterar e excluir.
 * A API decide de novo (e o RLS do banco também); as recusas aparecem como mensagem.
 */
class FazendasViewModel(
    private val repositorio: RepositorioFazendas,
    private val idCliente: Int,
    nomeCliente: String,
    podeEditar: Boolean,
) : ViewModel() {

    private val _estado = MutableStateFlow(FazendasEstado(nomeCliente = nomeCliente, podeEditar = podeEditar))
    val estado: StateFlow<FazendasEstado> = _estado.asStateFlow()

    init {
        carregar()
    }

    fun carregar() {
        _estado.update { it.copy(carregando = true, erro = null) }
        viewModelScope.launch {
            when (val r = repositorio.fazendas(idCliente)) {
                is Resultado.Sucesso -> _estado.update { it.copy(fazendas = ordenar(r.valor), carregando = false) }
                is Resultado.Falha -> _estado.update { it.copy(carregando = false, erro = r.erro.mensagem) }
            }
        }
    }

    private fun ordenar(lista: List<Fazenda>) = lista.sortedBy { semAcento(it.nome) }

    // ------------------------------------------------------------------ formulário

    fun novaFazenda() {
        if (!_estado.value.podeEditar) return
        _estado.update { it.copy(formulario = FormularioFazenda(), aviso = null, erroAcao = null) }
    }

    fun editar(fazenda: Fazenda) {
        if (!_estado.value.podeEditar) return
        _estado.update {
            it.copy(
                formulario = FormularioFazenda(
                    idFazenda = fazenda.id,
                    nome = fazenda.nome,
                    localizacao = fazenda.localizacao,
                    latitude = fazenda.latitude.orEmpty(),
                    longitude = fazenda.longitude.orEmpty(),
                ),
                aviso = null,
                erroAcao = null,
            )
        }
    }

    fun fecharFormulario() = _estado.update { if (it.salvando) it else it.copy(formulario = null) }

    private fun mudarFormulario(mudanca: (FormularioFazenda) -> FormularioFazenda) =
        _estado.update { e -> e.formulario?.let { e.copy(formulario = mudanca(it).copy(erroGeral = null)) } ?: e }

    fun mudarNome(valor: String) = mudarFormulario { it.copy(nome = valor, erroNome = null) }
    fun mudarLocalizacao(valor: String) = mudarFormulario { it.copy(localizacao = valor, erroLocalizacao = null) }
    fun mudarLatitude(valor: String) = mudarFormulario { it.copy(latitude = valor, erroLatitude = null, erroLongitude = null) }
    fun mudarLongitude(valor: String) = mudarFormulario { it.copy(longitude = valor, erroLatitude = null, erroLongitude = null) }

    fun salvar() {
        val atual = _estado.value
        val form = atual.formulario ?: return
        if (atual.salvando) return
        val erroNome = ValidacaoFazenda.validarNome(form.nome)
        val erroLocal = ValidacaoFazenda.validarLocalizacao(form.localizacao)
        val (erroLat, erroLon) = ValidacaoFazenda.validarCoordenadas(form.latitude, form.longitude)
        if (erroNome != null || erroLocal != null || erroLat != null || erroLon != null) {
            _estado.update {
                it.copy(
                    formulario = form.copy(
                        erroNome = erroNome, erroLocalizacao = erroLocal, erroLatitude = erroLat, erroLongitude = erroLon,
                    ),
                )
            }
            return
        }
        val dados = DadosFazenda(
            nome = form.nome.trim(),
            localizacao = form.localizacao.trim(),
            latitude = ValidacaoFazenda.normalizarCoordenada(form.latitude),
            longitude = ValidacaoFazenda.normalizarCoordenada(form.longitude),
        )
        _estado.update { it.copy(salvando = true) }
        viewModelScope.launch {
            val idFazenda = form.idFazenda
            val r = if (idFazenda == null) repositorio.criar(idCliente, dados) else repositorio.alterar(idFazenda, dados)
            when (r) {
                is Resultado.Sucesso -> _estado.update { e ->
                    val outras = e.fazendas.filterNot { it.id == r.valor.id }
                    e.copy(
                        salvando = false,
                        formulario = null,
                        fazendas = ordenar(outras + r.valor),
                        aviso = if (idFazenda == null) AvisoFazenda.CRIADA else AvisoFazenda.ALTERADA,
                    )
                }
                is Resultado.Falha -> _estado.update { e ->
                    e.copy(salvando = false, formulario = e.formulario?.let { aplicarErro(it, r.erro) })
                }
            }
        }
    }

    private fun aplicarErro(form: FormularioFazenda, erro: ErroAcesso): FormularioFazenda {
        if (erro is ErroAcesso.Campos) {
            val nome = erro.campos["nome_fazenda"]
            val local = erro.campos["localizacao"]
            val lat = erro.campos["latitude"]
            val lon = erro.campos["longitude"]
            if (listOf(nome, local, lat, lon).any { it != null }) {
                return form.copy(erroNome = nome, erroLocalizacao = local, erroLatitude = lat, erroLongitude = lon)
            }
        }
        return form.copy(erroGeral = erro.mensagem)
    }

    // ------------------------------------------------------------------ exclusão

    fun pedirExclusao(fazenda: Fazenda) {
        if (!_estado.value.podeEditar) return
        _estado.update { it.copy(paraExcluir = fazenda, aviso = null, erroAcao = null) }
    }

    fun cancelarExclusao() = _estado.update { if (it.excluindo) it else it.copy(paraExcluir = null) }

    fun confirmarExclusao() {
        val alvo = _estado.value.paraExcluir ?: return
        if (_estado.value.excluindo) return
        _estado.update { it.copy(excluindo = true) }
        viewModelScope.launch {
            when (val r = repositorio.excluir(alvo.id)) {
                is Resultado.Sucesso -> _estado.update { e ->
                    e.copy(
                        excluindo = false,
                        paraExcluir = null,
                        fazendas = e.fazendas.filterNot { it.id == alvo.id },
                        aviso = AvisoFazenda.EXCLUIDA,
                    )
                }
                is Resultado.Falha -> _estado.update { it.copy(excluindo = false, paraExcluir = null, erroAcao = r.erro.mensagem) }
            }
        }
    }

    fun avisoMostrado() = _estado.update { it.copy(aviso = null) }
}
