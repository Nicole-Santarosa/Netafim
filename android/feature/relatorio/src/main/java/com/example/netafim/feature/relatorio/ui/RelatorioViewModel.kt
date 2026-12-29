package com.example.netafim.feature.relatorio.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.netafim.feature.relatorio.data.RelatorioRepositorio
import com.example.netafim.feature.relatorio.domain.ValidadorRelatorio
import com.example.netafim.feature.relatorio.domain.idDoResponsavel
import com.example.netafim.feature.relatorio.model.AssinaturaRegistro
import com.example.netafim.feature.relatorio.model.EstadoCatalogoTiposTreinamento
import com.example.netafim.feature.relatorio.model.EtapaRelatorio
import com.example.netafim.feature.relatorio.model.EvidenciaItem
import com.example.netafim.feature.relatorio.model.EspecialistaRelatorio
import com.example.netafim.feature.relatorio.model.FormaAssinatura
import com.example.netafim.feature.relatorio.model.MotivoAtendimento
import com.example.netafim.feature.relatorio.model.OpcaoTipoTreinamento
import com.example.netafim.feature.relatorio.model.PapelEspecialistaRelatorio
import com.example.netafim.feature.relatorio.model.RelatorioRascunho
import com.example.netafim.feature.relatorio.model.RelatorioUiState
import com.example.netafim.feature.relatorio.model.TipoAtendimento
import com.example.netafim.feature.relatorio.model.UsuarioDoRelatorio
import com.example.netafim.feature.relatorio.model.etapasDoRelatorio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.time.Instant
import java.util.UUID

@OptIn(FlowPreview::class)
class RelatorioViewModel(
    private val repositorio: RelatorioRepositorio,
    private val escopoAssincrono: CoroutineScope? = null,
    private val verificadorArquivo: (String?) -> Boolean = ValidadorRelatorio::arquivoValidoPadrao,
    // Relógio injetável para que os testes controlem a hora da captura da assinatura.
    private val relogio: () -> Instant = { Instant.now() },
    private val gerarIdRelatorio: () -> String = { UUID.randomUUID().toString() },
) : ViewModel() {

    private fun scope(): CoroutineScope = escopoAssincrono ?: viewModelScope

    private fun RelatorioUiState.atualizarRascunho(
        transformar: (RelatorioRascunho) -> RelatorioRascunho,
    ): RelatorioUiState {
        val novoRascunho = transformar(rascunho)
        val anterior = rascunho.copy(
            idRelatorio = novoRascunho.idRelatorio,
            idAtendimento = novoRascunho.idAtendimento,
            numeroOs = novoRascunho.numeroOs,
            dataConclusao = novoRascunho.dataConclusao,
            assinaturaEspecialista = novoRascunho.assinaturaEspecialista,
            assinaturaCliente = novoRascunho.assinaturaCliente,
            evidencias = rascunho.evidencias.map { it.copy(caminhoLocal = "", disponivel = true) },
        )
        val novoConteudo = novoRascunho.copy(
            evidencias = novoRascunho.evidencias.map { it.copy(caminhoLocal = "", disponivel = true) },
        )
        val salvo = if (anterior == novoConteudo) {
            novoRascunho
        } else {
            novoRascunho.copy(
                assinaturaEspecialista = novoRascunho.assinaturaEspecialista.copy(confirmada = false),
                assinaturaCliente = novoRascunho.assinaturaCliente.copy(confirmada = false),
            )
        }
        return copy(rascunho = salvo)
    }

    private val _uiState = MutableStateFlow(RelatorioUiState())
    val uiState: StateFlow<RelatorioUiState> = _uiState.asStateFlow()
    private val rascunhoCarregado = MutableStateFlow(false)
    private val gravacaoMutex = if (escopoAssincrono == null) gravacaoCompartilhada else Mutex()
    private var jobDaRecuperacao: Job? = null

    init {
        scope().launch {
            combine(
                _uiState.map { it.rascunho }.distinctUntilChanged(),
                rascunhoCarregado,
            ) { rascunho, carregado -> rascunho to carregado }
                .debounce(400)
                .collect { (rascunho, carregado) ->
                    if (carregado && rascunho.idAtendimento.isNotBlank()) {
                        salvarRascunhoAutomaticamente(rascunho)
                    }
                }
        }
    }

    fun iniciarRelatorio(
        idRelatorio: String,
        idAtendimento: String,
        numeroOs: String,
        dataConclusao: String,
        motivoCodigo: String,
        tiposTreinamentoIds: Set<Int> = emptySet(),
    ) {
        jobDaRecuperacao?.cancel()
        jobDaRecuperacao = null
        // Converte o código recebido. Se ele faltar ou for desconhecido, o motivo do rascunho
        // fica nulo e o erro vai para erroMotivo, que bloqueia o avanço e o salvamento.
        val resultadoMotivo = MotivoAtendimento.fromCodigo(motivoCodigo)
        val motivo = resultadoMotivo.getOrNull()
        val erroDoMotivo = resultadoMotivo.exceptionOrNull()?.let { erro ->
            "${erro.message ?: "Motivo do atendimento inválido."} O relatório não pode ser salvo."
        }
        rascunhoCarregado.value = false
        _uiState.update { atual ->
            val base = if (atual.rascunho.idAtendimento.isNotBlank() &&
                atual.rascunho.idAtendimento != idAtendimento
            ) {
                RelatorioRascunho(especialistas = atual.idResponsavel?.let {
                    listOf(EspecialistaRelatorio(it, PapelEspecialistaRelatorio.RESPONSAVEL))
                }.orEmpty())
            } else atual.rascunho
            atual.copy(
                etapaAtual = etapasDoRelatorio(motivo).first(),
                rascunho = base.copy(
                    idRelatorio = idRelatorio.ifBlank {
                        base.idRelatorio.ifBlank { gerarIdRelatorio() }
                    },
                    idAtendimento = idAtendimento.ifBlank { base.idAtendimento },
                    numeroOs = numeroOs.ifBlank { base.numeroOs },
                    dataConclusao = dataConclusao.ifBlank { base.dataConclusao },
                    tiposTreinamentoIds = tiposTreinamentoIds,
                    motivo = motivo
                ),
                erroMotivo = erroDoMotivo,
                salvando = false,
                salvoComSucesso = false,
                mensagemErro = null,
                mensagemAviso = null,
                rascunhoRecuperado = false,
                salvamentoAutomaticoBloqueado = false,
            )
        }
    }

    // Guarda quem está logado e calcula quem é o especialista responsável do atendimento.
    fun definirUsuario(usuario: UsuarioDoRelatorio?, idTecnicoResponsavel: Int?) {
        val idResponsavel = idDoResponsavel(idTecnicoResponsavel, usuario)
        _uiState.update {
            val especialistas = if (it.rascunho.especialistas.isEmpty() && idResponsavel != null) {
                listOf(EspecialistaRelatorio(idResponsavel, PapelEspecialistaRelatorio.RESPONSAVEL))
            } else {
                it.rascunho.especialistas
            }
            it.copy(
                usuarioLogado = usuario,
                usuarioDefinido = true,
                idResponsavel = idResponsavel,
                rascunho = it.atualizarRascunho { rascunho ->
                    rascunho.copy(especialistas = especialistas)
                }.rascunho,
                semResponsavel = idTecnicoResponsavel == null &&
                    usuario != null && !usuario.daNetafimOuDistribuidor
            )
        }
    }

    fun carregarRascunhoExistente(
        idAtendimento: String,
        tiposDaAbertura: suspend () -> Collection<Int> = { emptyList() },
    ): Job {
        jobDaRecuperacao?.cancel()
        rascunhoCarregado.value = false
        _uiState.update { it.copy(salvamentoAutomaticoBloqueado = true) }
        val job = scope().launch {
            try {
                val recuperado = repositorio.recuperarRelatorio(idAtendimento).getOrThrow()
                val atendimentoAtual = _uiState.value.rascunho.idAtendimento
                if (!isActive || (atendimentoAtual.isNotBlank() && atendimentoAtual != idAtendimento)) return@launch
                // Rascunhos antigos podem ter sido gravados antes de a abertura fornecer a seleção.
                val precisaDeSelecao = recuperado == null ||
                    (recuperado.tiposTreinamentoIds.isEmpty() && !recuperado.tiposTreinamentoConfirmados)
                val tiposIniciais = if (precisaDeSelecao &&
                    _uiState.value.rascunho.motivo == MotivoAtendimento.TREINAMENTO
                ) tiposDaAbertura() else emptyList()
                if (!isActive) return@launch
                if (recuperado != null) {
                    val espValida = verificadorArquivo(recuperado.assinaturaEspecialista.caminhoImagemLocal)
                    val cliValida = verificadorArquivo(recuperado.assinaturaCliente.caminhoImagemLocal)
                    val saneado = recuperado.copy(
                        assinaturaEspecialista = recuperado.assinaturaEspecialista.copy(
                            confirmada = recuperado.assinaturaEspecialista.confirmada && espValida
                        ),
                        assinaturaCliente = recuperado.assinaturaCliente.copy(
                            confirmada = recuperado.assinaturaCliente.confirmada && cliValida
                        ),
                        evidencias = recuperado.evidencias.map { ev ->
                            ev.copy(disponivel = ev.disponivel && ev.tamanhoBytes > 0L && verificadorArquivo(ev.caminhoLocal))
                        }
                    )
                    _uiState.update { atual ->
                        val comResponsavel = if (saneado.especialistas.isEmpty() && atual.idResponsavel != null) {
                            saneado.copy(
                                especialistas = listOf(
                                    EspecialistaRelatorio(atual.idResponsavel, PapelEspecialistaRelatorio.RESPONSAVEL)
                                ),
                                assinaturaEspecialista = saneado.assinaturaEspecialista.copy(confirmada = false),
                                assinaturaCliente = saneado.assinaturaCliente.copy(confirmada = false),
                            )
                        } else saneado
                        val filtrado = atual.copy(rascunho = comResponsavel)
                            .filtrarTiposDoCatalogo(atual.catalogoTiposTreinamento)
                        filtrado.copy(
                            etapaAtual = etapaValida(atual.etapaAtual, comResponsavel.motivo),
                            rascunho = filtrado.rascunho.copy(
                                idRelatorio = comResponsavel.idRelatorio.ifBlank { atual.rascunho.idRelatorio },
                                numeroOs = comResponsavel.numeroOs.ifBlank { atual.rascunho.numeroOs },
                                dataConclusao = comResponsavel.dataConclusao.ifBlank { atual.rascunho.dataConclusao },
                            ),
                            erroMotivo = if (comResponsavel.motivo != null) null else atual.erroMotivo,
                            mensagemAviso = avisoSemFalhaDeRecuperacao(filtrado.mensagemAviso),
                            mensagemErro = null,
                            salvoComSucesso = false,
                            rascunhoRecuperado = true,
                            salvamentoAutomaticoBloqueado = false,
                        )
                    }
                } else {
                    _uiState.update {
                        it.copy(
                            rascunhoRecuperado = false,
                            salvamentoAutomaticoBloqueado = false,
                            mensagemErro = null,
                            mensagemAviso = avisoSemFalhaDeRecuperacao(it.mensagemAviso),
                        )
                    }
                }
                // O autosave só é liberado depois da leitura da seleção inicial.
                definirTiposDaAbertura(tiposIniciais)
                rascunhoCarregado.value = true
            } catch (erro: CancellationException) {
                throw erro
            } catch (erro: Exception) {
                if (!isActive) return@launch
                rascunhoCarregado.value = false
                _uiState.update {
                    it.copy(
                        mensagemErro = erro.message ?: "Não foi possível recuperar o relatório.",
                        mensagemAviso = MENSAGEM_RASCUNHO_NAO_RECUPERADO,
                        salvoComSucesso = false,
                        salvamentoAutomaticoBloqueado = true,
                    )
                }
            }
        }
        jobDaRecuperacao = job
        return job
    }

    private fun avisoSemFalhaDeRecuperacao(aviso: String?): String? =
        aviso.takeUnless { it == MENSAGEM_RASCUNHO_NAO_RECUPERADO }

    private suspend fun salvarRascunhoAutomaticamente(
        rascunho: RelatorioRascunho,
        exigirCarregado: Boolean = true,
    ) {
        try {
            gravacaoMutex.withLock {
                val atual = _uiState.value
                if ((exigirCarregado && !rascunhoCarregado.value) ||
                    atual.salvamentoAutomaticoBloqueado || atual.salvando || atual.salvoComSucesso ||
                    atual.rascunho != rascunho || rascunho.idAtendimento.isBlank()
                ) return
                repositorio.salvarRascunho(rascunho).getOrThrow()
            }
        } catch (erro: CancellationException) {
            throw erro
        } catch (erro: Exception) {
            _uiState.update { estado ->
                if (estado.rascunho == rascunho) {
                    estado.copy(mensagemErro = erro.message ?: "Não foi possível salvar o rascunho.")
                } else estado
            }
        }
    }

    override fun onCleared() {
        val rascunho = _uiState.value.rascunho
        if (rascunhoCarregado.value && rascunho.idAtendimento.isNotBlank()) {
            escopoPersistencia.launch(start = CoroutineStart.UNDISPATCHED) {
                salvarRascunhoAutomaticamente(rascunho)
            }
        }
        super.onCleared()
    }

    // Definir um motivo válido é o único jeito, junto com iniciarRelatorio, de limpar erroMotivo.
    fun atualizarMotivo(motivo: MotivoAtendimento) {
        _uiState.update {
            it.atualizarRascunho { rascunho -> rascunho.copy(motivo = motivo) }.copy(
                etapaAtual = etapaValida(it.etapaAtual, motivo),
                erroMotivo = null,
                mensagemErro = null,
                salvoComSucesso = false
            )
        }
    }

    fun atualizarTipoAtendimento(valor: TipoAtendimento) {
        _uiState.update {
            it.atualizarRascunho { rascunho -> rascunho.copy(tipoAtendimento = valor) }
                .copy(mensagemErro = null, salvoComSucesso = false)
        }
    }

    // Preserva os IDs enquanto o catálogo não estiver disponível.
    fun definirCatalogoTiposTreinamento(catalogo: EstadoCatalogoTiposTreinamento) {
        _uiState.update { it.filtrarTiposDoCatalogo(catalogo) }
    }

    private fun RelatorioUiState.filtrarTiposDoCatalogo(catalogo: EstadoCatalogoTiposTreinamento): RelatorioUiState {
        val (tiposValidos, descartou) = filtrarPeloCatalogo(rascunho.tiposTreinamentoIds, catalogo)
        if (!descartou) return copy(catalogoTiposTreinamento = catalogo)
        return atualizarRascunho {
            it.copy(tiposTreinamentoIds = tiposValidos, tiposTreinamentoConfirmados = false)
        }.copy(
            catalogoTiposTreinamento = catalogo,
            mensagemAviso = MENSAGEM_TIPO_TREINAMENTO_DESCARTADO,
        )
    }

    // Atalho para quem já tem a lista pronta. Lista vazia equivale a catálogo indisponível.
    fun definirOpcoesTipoTreinamento(opcoes: List<OpcaoTipoTreinamento>) {
        definirCatalogoTiposTreinamento(
            if (opcoes.isEmpty()) {
                EstadoCatalogoTiposTreinamento.Indisponivel
            } else {
                EstadoCatalogoTiposTreinamento.Disponivel(opcoes)
            }
        )
    }

    // Devolve os ids que continuam valendo e se algum foi descartado. Só filtra com o catálogo pronto.
    private fun filtrarPeloCatalogo(
        ids: Set<Int>,
        catalogo: EstadoCatalogoTiposTreinamento
    ): Pair<Set<Int>, Boolean> {
        if (catalogo !is EstadoCatalogoTiposTreinamento.Disponivel) return ids to false
        val existentes = catalogo.opcoes.map { it.id }.toSet()
        val validos = ids.filter { it in existentes }.toSet()
        return validos to (validos.size != ids.size)
    }

    // Marca o tipo se ainda não estava marcado e desmarca se já estava. Um id que não está na
    // lista de opções é recusado e nada muda no estado.
    fun alternarTipoTreinamento(id: Int) {
        _uiState.update { atual ->
            if (atual.opcoesTipoTreinamento.none { it.id == id }) return@update atual
            val marcados = atual.rascunho.tiposTreinamentoIds
            val novosMarcados = if (id in marcados) marcados - id else marcados + id
            atual.atualizarRascunho { rascunho ->
                rascunho.copy(tiposTreinamentoIds = novosMarcados, tiposTreinamentoConfirmados = true)
            }.copy(
                mensagemErro = null,
                salvoComSucesso = false
            )
        }
    }

    fun definirTiposDaAbertura(ids: Collection<Int>) {
        if (ids.isEmpty()) return
        _uiState.update { atual ->
            if (atual.salvamentoAutomaticoBloqueado || atual.rascunho.motivo != MotivoAtendimento.TREINAMENTO ||
                atual.rascunho.tiposTreinamentoConfirmados || atual.rascunho.tiposTreinamentoIds.isNotEmpty()
            ) return@update atual
            val (validos, descartou) = filtrarPeloCatalogo(ids.toSet(), atual.catalogoTiposTreinamento)
            atual.atualizarRascunho {
                it.copy(tiposTreinamentoIds = validos, tiposTreinamentoConfirmados = false)
            }.copy(mensagemAviso = if (descartou) MENSAGEM_TIPO_TREINAMENTO_DESCARTADO else atual.mensagemAviso)
        }
    }

    fun confirmarTiposTreinamento() {
        _uiState.update { atual ->
            if (atual.rascunho.tiposTreinamentoIds.isEmpty()) return@update atual
            atual.copy(
                rascunho = atual.rascunho.copy(tiposTreinamentoConfirmados = true),
                mensagemErro = null,
            )
        }
    }

    fun atualizarLocalTreinamento(valor: String) {
        _uiState.update {
            it.atualizarRascunho { rascunho -> rascunho.copy(localTreinamento = valor) }
                .copy(mensagemErro = null, salvoComSucesso = false)
        }
    }

    fun atualizarQtdPessoasTreinadas(valor: String) {
        _uiState.update {
            it.atualizarRascunho { rascunho -> rascunho.copy(qtdPessoasTreinadas = valor) }
                .copy(mensagemErro = null, salvoComSucesso = false)
        }
    }

    fun atualizarDescricaoConstatacoes(valor: String) {
        _uiState.update {
            it.atualizarRascunho { rascunho -> rascunho.copy(descricaoConstatacoes = valor) }
                .copy(mensagemErro = null, salvoComSucesso = false)
        }
    }

    fun atualizarAtividadesExecutadas(valor: String) {
        _uiState.update {
            it.atualizarRascunho { rascunho -> rascunho.copy(atividadesExecutadas = valor) }
                .copy(mensagemErro = null, salvoComSucesso = false)
        }
    }

    fun atualizarPlanoAcao(valor: String) {
        _uiState.update {
            it.atualizarRascunho { rascunho -> rascunho.copy(planoAcao = valor) }
                .copy(mensagemErro = null, salvoComSucesso = false)
        }
    }

    fun atualizarConclusaoVisita(valor: String) {
        _uiState.update {
            it.atualizarRascunho { rascunho -> rascunho.copy(conclusaoVisita = valor) }
                .copy(mensagemErro = null, salvoComSucesso = false)
        }
    }

    fun adicionarEvidencia(item: EvidenciaItem) {
        // Combinação que o banco recusaria (foto ou vídeo fora da câmera do app, PDF fora do
        // anexo extra, MIME fora da lista: CHECKs ck_evid_origem_tipo, ck_evid_documento e
        // ck_evid_mime) nem entra no rascunho, para não ir para o envio e voltar com erro.
        if (!ValidadorRelatorio.evidenciaCompativelComBanco(item)) {
            _uiState.update {
                it.copy(
                    mensagemErro = MENSAGEM_EVIDENCIA_INCOMPATIVEL,
                    salvoComSucesso = false
                )
            }
            return
        }
        val valida =item.disponivel && item.tamanhoBytes > 0L && verificadorArquivo(item.caminhoLocal)
        val itemNormalizado = item.copy(disponivel = valida)
        _uiState.update { atual ->
            val novaLista = atual.rascunho.evidencias.filterNot { it.id == itemNormalizado.id } + itemNormalizado
            atual.atualizarRascunho { rascunho ->
                rascunho.copy(evidencias = novaLista)
            }.copy(
                mensagemErro = if (!valida) "Evidência sem arquivo válido ou indisponível." else null,
                salvoComSucesso = false
            )
        }
    }

    fun removerEvidencia(idEvidencia: String) {
        _uiState.update { atual ->
            val novaLista = atual.rascunho.evidencias.filterNot { it.id == idEvidencia }
            atual.atualizarRascunho { rascunho ->
                rascunho.copy(evidencias = novaLista)
            }.copy(
                mensagemErro = null,
                salvoComSucesso = false
            )
        }
    }

    fun marcarEvidenciaIndisponivel(idEvidencia: String, motivoErro: String) {
        _uiState.update { atual ->
            val novaLista = atual.rascunho.evidencias.map { item ->
                if (item.id == idEvidencia) item.copy(disponivel = false) else item
            }
            atual.copy(
                rascunho = atual.rascunho.copy(evidencias = novaLista),
                mensagemErro = motivoErro,
                salvoComSucesso = false
            )
        }
    }

    // nomeAssinante sem valor padrão de propósito: quem chama tem que mandar o nome, que o
    // banco grava em nome_assinante (NOT NULL, linha 662). Sem nome a assinatura não é confirmada.
    // Só o especialista responsável assina, e o nome gravado é sempre o do usuário logado: o
    // texto recebido em nomeAssinante é ignorado.
    fun confirmarAssinaturaEspecialista(caminhoImagemLocal: String?, nomeAssinante: String) {
        val estado = _uiState.value
        val usuario = estado.usuarioLogado
        if (usuario == null || !estado.podeAssinarComoEspecialista) {
            _uiState.update {
                it.copy(mensagemErro = avisoDeBloqueioDoEspecialista(it), salvoComSucesso = false)
            }
            return
        }
        val arquivoOk = verificadorArquivo(caminhoImagemLocal)
        val nome = usuario.nome.trim()
        val confirmada = arquivoOk && nome.isNotEmpty()
        // O relógio é lido uma única vez, fora do update, que pode rodar mais de uma vez.
        // Assinatura recusada não ganha data e hora.
        val instanteCaptura = if (confirmada) relogio() else null
        _uiState.update { atual ->
            atual.copy(
                rascunho = atual.rascunho.copy(
                    assinaturaEspecialista = AssinaturaRegistro(
                        tipoAssinante = "especialista",
                        caminhoImagemLocal = caminhoImagemLocal?.takeIf { it.isNotBlank() },
                        nomeAssinante = nome,
                        confirmada = confirmada,
                        dataHoraCaptura = instanteCaptura,
                        forma = FormaAssinatura.DESENHO
                    )
                ),
                mensagemErro = when {
                    !arquivoOk -> "Arquivo da assinatura do especialista não encontrado ou inválido."
                    nome.isEmpty() -> MENSAGEM_NOME_ASSINANTE
                    else -> null
                },
                salvoComSucesso = false
            )
        }
    }

    // Limpar segue a mesma regra de assinar: quem não é o responsável não apaga a assinatura.
    fun limparAssinaturaEspecialista() {
        if (!_uiState.value.podeAssinarComoEspecialista) {
            _uiState.update {
                it.copy(mensagemErro = avisoDeBloqueioDoEspecialista(it), salvoComSucesso = false)
            }
            return
        }
        _uiState.update { atual ->
            atual.copy(
                rascunho = atual.rascunho.copy(
                    assinaturaEspecialista = AssinaturaRegistro(
                        tipoAssinante = "especialista",
                        caminhoImagemLocal = null,
                        nomeAssinante = "",
                        confirmada = false,
                        dataHoraCaptura = null
                    )
                ),
                mensagemErro = null,
                salvoComSucesso = false
            )
        }
    }

    // Mesma regra do especialista: nome obrigatório, sem valor padrão.
    fun confirmarAssinaturaCliente(caminhoImagemLocal: String?, nomeAssinante: String) {
        val arquivoOk = verificadorArquivo(caminhoImagemLocal)
        val nome = nomeAssinante.trim()
        val confirmada = arquivoOk && nome.isNotEmpty()
        // O relógio é lido uma única vez, fora do update, que pode rodar mais de uma vez.
        // Assinatura recusada não ganha data e hora.
        val instanteCaptura = if (confirmada) relogio() else null
        _uiState.update { atual ->
            atual.copy(
                rascunho = atual.rascunho.copy(
                    assinaturaCliente = AssinaturaRegistro(
                        tipoAssinante = "cliente",
                        caminhoImagemLocal = caminhoImagemLocal?.takeIf { it.isNotBlank() },
                        nomeAssinante = nome,
                        confirmada = confirmada,
                        dataHoraCaptura = instanteCaptura,
                        forma = FormaAssinatura.DESENHO
                    )
                ),
                mensagemErro = when {
                    !arquivoOk -> "Arquivo da assinatura do cliente não encontrado ou inválido."
                    nome.isEmpty() -> MENSAGEM_NOME_ASSINANTE
                    else -> null
                },
                salvoComSucesso = false
            )
        }
    }

    fun limparAssinaturaCliente() {
        _uiState.update { atual ->
            atual.copy(
                rascunho = atual.rascunho.copy(
                    assinaturaCliente = AssinaturaRegistro(
                        tipoAssinante = "cliente",
                        caminhoImagemLocal = null,
                        nomeAssinante = "",
                        confirmada = false,
                        dataHoraCaptura = null
                    )
                ),
                mensagemErro = null,
                salvoComSucesso = false
            )
        }
    }

    fun selecionarEtapa(etapa: EtapaRelatorio) {
        _uiState.update { atual ->
            if (etapa !in atual.etapas) return@update atual
            atual.copy(etapaAtual = etapa, mensagemErro = null)
        }
    }

    fun voltarEtapa() {
        if (_uiState.value.etapaAtual.anterior() == null) return
        _uiState.update { atual ->
            val etapas = atual.etapas
            val anterior = etapas.getOrNull(etapas.indexOf(atual.etapaAtual) - 1) ?: return@update atual
            atual.copy(etapaAtual = anterior, mensagemErro = null)
        }
        salvarRascunho()
    }

    fun salvarRascunho() {
        val atual = _uiState.value
        if (atual.salvamentoAutomaticoBloqueado || atual.salvando || atual.rascunho.idAtendimento.isBlank()) return
        scope().launch { salvarRascunhoAutomaticamente(atual.rascunho, exigirCarregado = false) }
    }

    private fun etapaValida(etapa: EtapaRelatorio, motivo: MotivoAtendimento?): EtapaRelatorio {
        val etapas = etapasDoRelatorio(motivo)
        return if (etapa in etapas) etapa else etapas.first()
    }

    // Sem motivo definido o relatório não anda: não dá para saber quais campos são obrigatórios
    // nem com que classificação o relatório seria gravado. Mostra o erro do motivo (ou o aviso
    // padrão) e devolve true quando o chamador deve parar.
    private fun recusarSemMotivo(): Boolean {
        val atual = _uiState.value
        if (atual.rascunho.motivo != null) return false
        _uiState.update {
            it.copy(
                mensagemErro = it.erroMotivo ?: MENSAGEM_MOTIVO_NAO_INFORMADO,
                salvoComSucesso = false
            )
        }
        return true
    }

    // Treinamento exige ao menos um tipo marcado, e os tipos só existem se o catálogo chegou.
    // Sem o catálogo a pessoa não tem o que marcar, então o relatório não anda e nada é enviado.
    // Com o catálogo pronto, nenhum id fora dele passa (o banco recusaria). A regra de "ao menos
    // um tipo" fica no ValidadorRelatorio. Devolve true quando o chamador deve parar.
    private fun recusarTreinamentoSemLista(
        exigirConfirmacao: Boolean,
        mensagemDeConfirmacao: String = MENSAGEM_CONFIRMAR_TIPOS_TREINAMENTO,
    ): Boolean {
        val atual = _uiState.value
        if (atual.rascunho.motivo != MotivoAtendimento.TREINAMENTO) return false
        val mensagem = when (val catalogo = atual.catalogoTiposTreinamento) {
            EstadoCatalogoTiposTreinamento.Carregando -> MENSAGEM_LISTA_TIPOS_TREINAMENTO_CARREGANDO
            EstadoCatalogoTiposTreinamento.Indisponivel -> MENSAGEM_LISTA_TIPOS_TREINAMENTO_INDISPONIVEL
            is EstadoCatalogoTiposTreinamento.Disponivel -> {
                val existentes = catalogo.opcoes.map { it.id }.toSet()
                when {
                    !atual.rascunho.tiposTreinamentoIds.all { it in existentes } -> MENSAGEM_TIPO_TREINAMENTO_INEXISTENTE
                    exigirConfirmacao && atual.rascunho.tiposTreinamentoIds.isNotEmpty() &&
                        !atual.rascunho.tiposTreinamentoConfirmados -> mensagemDeConfirmacao
                    else -> return false
                }
            }
        }
        _uiState.update {
            it.copy(
                mensagemErro = mensagem,
                salvoComSucesso = false
            )
        }
        return true
    }

    fun avancarEtapa(): Boolean {
        if (recusarSemMotivo()) return false
        if (recusarTreinamentoSemLista(exigirConfirmacao = _uiState.value.etapaAtual == EtapaRelatorio.CONSTATACOES)) return false
        val atual = _uiState.value
        val erro = ValidadorRelatorio.validarEtapa(atual.etapaAtual, atual.rascunho, verificadorArquivo)
        if (erro != null) {
            _uiState.update { it.copy(mensagemErro = erro, salvoComSucesso = false) }
            return false
        }
        val etapas = atual.etapas
        val proxima = etapas.getOrNull(etapas.indexOf(atual.etapaAtual) + 1)
        if (proxima != null) {
            _uiState.update { it.copy(etapaAtual = proxima, mensagemErro = null) }
            salvarRascunho()
        }
        return true
    }

    fun salvarRelatorio() {
        if (_uiState.value.salvando || jobDaRecuperacao?.isActive == true) return
        // Sem motivo válido o repositório nem é chamado e nada é marcado como salvo.
        if (recusarSemMotivo()) return
        // Treinamento sem a lista de tipos também não chega ao repositório.
        if (recusarTreinamentoSemLista(
                exigirConfirmacao = true,
                mensagemDeConfirmacao = MENSAGEM_VOLTAR_E_CONFIRMAR_TIPOS_TREINAMENTO,
            )
        ) return
        val snapshot = _uiState.value

        val erroValidacao = ValidadorRelatorio.validarFinalizacao(snapshot.rascunho, verificadorArquivo)
        val erroResponsavel = if (snapshot.rascunho.especialistas.count {
                it.papel == PapelEspecialistaRelatorio.RESPONSAVEL
            } != 1
        ) "Informe um especialista responsável antes de finalizar." else null
        if (erroValidacao != null || erroResponsavel != null) {
            _uiState.update {
                it.copy(
                    mensagemErro = erroValidacao ?: erroResponsavel,
                    salvoComSucesso = false
                )
            }
            return
        }

        _uiState.update {
            it.copy(
                salvando = true,
                mensagemErro = null,
                salvoComSucesso = false
            )
        }

        scope().launch {
            try {
                gravacaoMutex.withLock {
                    if (_uiState.value.rascunho == snapshot.rascunho) {
                        repositorio.salvarRelatorio(snapshot.rascunho).getOrThrow()
                    }
                }
                concluirSalvamento(snapshot.rascunho, null)
            } catch (e: CancellationException) {
                concluirSalvamento(snapshot.rascunho, "Salvamento interrompido.")
                throw e
            } catch (e: Exception) {
                concluirSalvamento(snapshot.rascunho, e.message ?: "Falha ao salvar o relatório.")
            }
        }
    }

    private fun concluirSalvamento(snapshot: RelatorioRascunho, erro: String?) {
        _uiState.update { atual ->
            if (atual.rascunho.idAtendimento != snapshot.idAtendimento || !atual.salvando) return@update atual
            if (atual.rascunho != snapshot) return@update atual.copy(salvando = false, salvoComSucesso = false)
            atual.copy(salvando = false, salvoComSucesso = erro == null, mensagemErro = erro)
        }
    }

    fun registrarFalhaEvidenciaOuAssinatura(mensagem: String) {
        _uiState.update {
            it.copy(
                mensagemErro = mensagem,
                salvoComSucesso = false
            )
        }
    }

    companion object {
        // A última gravação não deve depender do ciclo de vida da tela encerrada.
        private val escopoPersistencia = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val gravacaoCompartilhada = Mutex()
        // Mensagens mostradas na tela; ficam aqui para os testes compararem o mesmo texto.
        const val MENSAGEM_EVIDENCIA_INCOMPATIVEL =
            "Evidência em formato não aceito: foto e vídeo só pela câmera do app e PDF só como anexo extra."
        const val MENSAGEM_NOME_ASSINANTE = "Informe o nome de quem assina."
        const val MENSAGEM_SOMENTE_RESPONSAVEL_ASSINA = "Só o especialista responsável pode assinar."
        const val MENSAGEM_ATENDIMENTO_SEM_RESPONSAVEL =
            "Este atendimento não tem técnico atribuído. Sem técnico, só um usuário da Netafim ou de " +
                "um distribuidor pode assinar como especialista."

        // Por que a assinatura do especialista está bloqueada; a tela e as ações usam o mesmo texto.
        fun avisoDeBloqueioDoEspecialista(estado: RelatorioUiState): String =
            if (estado.semResponsavel) {
                MENSAGEM_ATENDIMENTO_SEM_RESPONSAVEL
            } else {
                MENSAGEM_SOMENTE_RESPONSAVEL_ASSINA
            }
        const val MENSAGEM_MOTIVO_NAO_INFORMADO =
            "Motivo do atendimento não informado. O relatório não pode ser salvo."
        const val MENSAGEM_LISTA_TIPOS_TREINAMENTO_INDISPONIVEL =
            "A lista de tipos de treinamento não está disponível. O relatório de treinamento não pode avançar."
        const val MENSAGEM_LISTA_TIPOS_TREINAMENTO_CARREGANDO =
            "A lista de tipos de treinamento ainda está carregando. Aguarde para avançar."
        const val MENSAGEM_TIPO_TREINAMENTO_INEXISTENTE =
            "Há um tipo de treinamento marcado que não existe no cadastro. Revise os tipos marcados."
        const val MENSAGEM_CONFIRMAR_TIPOS_TREINAMENTO =
            "Confirme os tipos de treinamento ministrados. Eles vieram da abertura do atendimento."
        const val MENSAGEM_RASCUNHO_NAO_RECUPERADO =
            "Não foi possível recuperar o rascunho salvo. O preenchimento desta tela não será gravado automaticamente."
        const val MENSAGEM_VOLTAR_E_CONFIRMAR_TIPOS_TREINAMENTO =
            "Volte a Constatações e confirme os tipos de treinamento ministrados."
        const val MENSAGEM_TIPO_TREINAMENTO_DESCARTADO =
            "Um tipo de treinamento marcado não existe mais no cadastro e foi desmarcado."
    }
}
