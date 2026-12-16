package com.example.netafim.feature.relatorio.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.netafim.feature.relatorio.data.RelatorioRepositorio
import com.example.netafim.feature.relatorio.domain.ValidadorRelatorio
import com.example.netafim.feature.relatorio.domain.idDoResponsavel
import com.example.netafim.feature.relatorio.model.AssinaturaRegistro
import com.example.netafim.feature.relatorio.model.EtapaRelatorio
import com.example.netafim.feature.relatorio.model.EvidenciaItem
import com.example.netafim.feature.relatorio.model.FormaAssinatura
import com.example.netafim.feature.relatorio.model.MotivoAtendimento
import com.example.netafim.feature.relatorio.model.OpcaoTipoTreinamento
import com.example.netafim.feature.relatorio.model.RelatorioUiState
import com.example.netafim.feature.relatorio.model.TipoAtendimento
import com.example.netafim.feature.relatorio.model.UsuarioDoRelatorio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.Instant

class RelatorioViewModel(
    private val repositorio: RelatorioRepositorio,
    private val escopoAssincrono: CoroutineScope? = null,
    private val verificadorArquivo: (String?) -> Boolean = ValidadorRelatorio::arquivoValidoPadrao,
    // Relógio injetável para que os testes controlem a hora da captura da assinatura.
    private val relogio: () -> Instant = { Instant.now() }
) : ViewModel() {

    private fun scope(): CoroutineScope = escopoAssincrono ?: viewModelScope

    private val _uiState = MutableStateFlow(RelatorioUiState())
    val uiState: StateFlow<RelatorioUiState> = _uiState.asStateFlow()

    fun iniciarRelatorio(
        idRelatorio: String,
        idAtendimento: String,
        numeroOs: String,
        dataConclusao: String,
        motivoCodigo: String
    ) {
        // Converte o código recebido. Se ele faltar ou for desconhecido, o motivo do rascunho
        // fica nulo e o erro vai para erroMotivo, que bloqueia o avanço e o salvamento.
        val resultadoMotivo = MotivoAtendimento.fromCodigo(motivoCodigo)
        val motivo = resultadoMotivo.getOrNull()
        val erroDoMotivo = resultadoMotivo.exceptionOrNull()?.let { erro ->
            "${erro.message ?: "Motivo do atendimento inválido."} O relatório não pode ser salvo."
        }
        _uiState.update { atual ->
            atual.copy(
                etapaAtual = EtapaRelatorio.CONSTATACOES,
                rascunho = atual.rascunho.copy(
                    idRelatorio = idRelatorio.ifBlank { atual.rascunho.idRelatorio },
                    idAtendimento = idAtendimento.ifBlank { atual.rascunho.idAtendimento },
                    numeroOs = numeroOs.ifBlank { atual.rascunho.numeroOs },
                    dataConclusao = dataConclusao.ifBlank { atual.rascunho.dataConclusao },
                    motivo = motivo
                ),
                erroMotivo = erroDoMotivo,
                salvoComSucesso = false,
                mensagemErro = null,
                mensagemAviso = null
            )
        }
    }

    // Guarda quem está logado e calcula quem é o especialista responsável do atendimento.
    fun definirUsuario(usuario: UsuarioDoRelatorio?, idTecnicoResponsavel: Int?) {
        _uiState.update {
            it.copy(
                usuarioLogado = usuario,
                usuarioDefinido = true,
                idResponsavel = idDoResponsavel(idTecnicoResponsavel, usuario),
                semResponsavel = idTecnicoResponsavel == null &&
                    usuario != null && !usuario.daNetafimOuDistribuidor
            )
        }
    }

    fun carregarRascunhoExistente(idAtendimento: String) {
        scope().launch {
            repositorio.recuperarRelatorio(idAtendimento)
                .onSuccess { recuperado ->
                    if (recuperado != null) {
                        val espValida = verificadorArquivo(recuperado.assinaturaEspecialista.caminhoImagemLocal)
                        val cliValida = verificadorArquivo(recuperado.assinaturaCliente.caminhoImagemLocal)
                        val rascunhoSaneado = recuperado.copy(
                            assinaturaEspecialista = recuperado.assinaturaEspecialista.copy(
                                confirmada = recuperado.assinaturaEspecialista.confirmada && espValida
                            ),
                            assinaturaCliente = recuperado.assinaturaCliente.copy(
                                confirmada = recuperado.assinaturaCliente.confirmada && cliValida
                            ),
                            evidencias = recuperado.evidencias.map { ev ->
                                val ok = ev.disponivel && ev.tamanhoBytes > 0L && verificadorArquivo(ev.caminhoLocal)
                                ev.copy(disponivel = ok)
                            }
                        )
                        _uiState.update {
                            it.copy(
                                rascunho = rascunhoSaneado,
                                mensagemErro = null,
                                salvoComSucesso = false
                            )
                        }
                    }
                }
                .onFailure { erro ->
                    _uiState.update {
                        it.copy(
                            mensagemErro = erro.message ?: "Não foi possível recuperar o relatório.",
                            salvoComSucesso = false
                        )
                    }
                }
        }
    }

    // Definir um motivo válido é o único jeito, junto com iniciarRelatorio, de limpar erroMotivo.
    fun atualizarMotivo(motivo: MotivoAtendimento) {
        _uiState.update {
            it.copy(
                rascunho = it.rascunho.copy(motivo = motivo),
                erroMotivo = null,
                mensagemErro = null,
                salvoComSucesso = false
            )
        }
    }

    fun atualizarTipoAtendimento(valor: TipoAtendimento) {
        _uiState.update { it.copy(rascunho = it.rascunho.copy(tipoAtendimento = valor), mensagemErro = null, salvoComSucesso = false) }
    }

    // Recebe a lista de tipos de treinamento de fora do módulo e a grava no estado. Qualquer id
    // que já estava marcado no rascunho e não existe mais na nova lista é descartado, para o
    // relatório não guardar um tipo que a pessoa nem consegue ver.
    fun definirOpcoesTipoTreinamento(opcoes: List<OpcaoTipoTreinamento>) {
        val idsValidos = opcoes.map { it.id }.toSet()
        _uiState.update { atual ->
            atual.copy(
                opcoesTipoTreinamento = opcoes,
                rascunho = atual.rascunho.copy(
                    tiposTreinamentoIds = atual.rascunho.tiposTreinamentoIds.filter { it in idsValidos }.toSet()
                )
            )
        }
    }

    // Marca o tipo se ainda não estava marcado e desmarca se já estava. Um id que não está na
    // lista de opções é recusado e nada muda no estado.
    fun alternarTipoTreinamento(id: Int) {
        _uiState.update { atual ->
            if (atual.opcoesTipoTreinamento.none { it.id == id }) return@update atual
            val marcados = atual.rascunho.tiposTreinamentoIds
            val novosMarcados = if (id in marcados) marcados - id else marcados + id
            atual.copy(
                rascunho = atual.rascunho.copy(tiposTreinamentoIds = novosMarcados),
                mensagemErro = null,
                salvoComSucesso = false
            )
        }
    }

    fun atualizarLocalTreinamento(valor: String) {
        _uiState.update { it.copy(rascunho = it.rascunho.copy(localTreinamento = valor), mensagemErro = null, salvoComSucesso = false) }
    }

    fun atualizarQtdPessoasTreinadas(valor: String) {
        _uiState.update { it.copy(rascunho = it.rascunho.copy(qtdPessoasTreinadas = valor), mensagemErro = null, salvoComSucesso = false) }
    }

    fun atualizarDescricaoConstatacoes(valor: String) {
        _uiState.update { it.copy(rascunho = it.rascunho.copy(descricaoConstatacoes = valor), mensagemErro = null, salvoComSucesso = false) }
    }

    fun atualizarAtividadesExecutadas(valor: String) {
        _uiState.update { it.copy(rascunho = it.rascunho.copy(atividadesExecutadas = valor), mensagemErro = null, salvoComSucesso = false) }
    }

    fun atualizarPlanoAcao(valor: String) {
        _uiState.update { it.copy(rascunho = it.rascunho.copy(planoAcao = valor), mensagemErro = null, salvoComSucesso = false) }
    }

    fun atualizarConclusaoVisita(valor: String) {
        _uiState.update { it.copy(rascunho = it.rascunho.copy(conclusaoVisita = valor), mensagemErro = null, salvoComSucesso = false) }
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
            atual.copy(
                rascunho = atual.rascunho.copy(evidencias = novaLista),
                mensagemErro = if (!valida) "Evidência sem arquivo válido ou indisponível." else null,
                salvoComSucesso = false
            )
        }
    }

    fun removerEvidencia(idEvidencia: String) {
        _uiState.update { atual ->
            val novaLista = atual.rascunho.evidencias.filterNot { it.id == idEvidencia }
            atual.copy(
                rascunho = atual.rascunho.copy(evidencias = novaLista),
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
        _uiState.update { it.copy(etapaAtual = etapa, mensagemErro = null) }
    }

    fun voltarEtapa() {
        _uiState.update { atual ->
            val anterior = atual.etapaAtual.anterior() ?: return@update atual
            atual.copy(etapaAtual = anterior, mensagemErro = null)
        }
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

    // Treinamento exige ao menos um tipo marcado, e os tipos só existem se a lista chegou. Sem
    // a lista a pessoa não tem o que marcar, então o relatório não anda e nada é enviado.
    // Devolve true quando o chamador deve parar.
    private fun recusarTreinamentoSemLista(): Boolean {
        val atual = _uiState.value
        if (atual.rascunho.motivo != MotivoAtendimento.TREINAMENTO) return false
        if (atual.opcoesTipoTreinamento.isNotEmpty()) return false
        _uiState.update {
            it.copy(
                mensagemErro = MENSAGEM_LISTA_TIPOS_TREINAMENTO_INDISPONIVEL,
                salvoComSucesso = false
            )
        }
        return true
    }

    fun avancarEtapa(): Boolean {
        if (recusarSemMotivo()) return false
        if (recusarTreinamentoSemLista()) return false
        val atual = _uiState.value
        val erro = ValidadorRelatorio.validarEtapa(atual.etapaAtual, atual.rascunho, verificadorArquivo)
        if (erro != null) {
            _uiState.update { it.copy(mensagemErro = erro, salvoComSucesso = false) }
            return false
        }
        val proxima = atual.etapaAtual.proxima()
        if (proxima != null) {
            _uiState.update { it.copy(etapaAtual = proxima, mensagemErro = null) }
        }
        return true
    }

    fun salvarRelatorio() {
        if (_uiState.value.salvando) return
        // Sem motivo válido o repositório nem é chamado e nada é marcado como salvo.
        if (recusarSemMotivo()) return
        // Treinamento sem a lista de tipos também não chega ao repositório.
        if (recusarTreinamentoSemLista()) return
        val snapshot = _uiState.value

        val erroValidacao = ValidadorRelatorio.validarFinalizacao(snapshot.rascunho, verificadorArquivo)
        if (erroValidacao != null) {
            _uiState.update {
                it.copy(
                    mensagemErro = erroValidacao,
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
                val resultado = repositorio.salvarRelatorio(snapshot.rascunho)
                resultado
                    .onSuccess {
                        _uiState.update {
                            it.copy(
                                salvando = false,
                                salvoComSucesso = true,
                                mensagemErro = null
                            )
                        }
                    }
                    .onFailure { erro ->
                        _uiState.update {
                            it.copy(
                                salvando = false,
                                salvoComSucesso = false,
                                mensagemErro = erro.message ?: "Falha ao salvar o relatório."
                            )
                        }
                    }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        salvando = false,
                        salvoComSucesso = false,
                        mensagemErro = e.message ?: "Erro inesperado ao salvar o relatório."
                    )
                }
            }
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
    }
}