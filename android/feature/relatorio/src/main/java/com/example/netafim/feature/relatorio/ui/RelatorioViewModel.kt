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
import com.example.netafim.feature.relatorio.model.FormaAssinatura
import com.example.netafim.feature.relatorio.model.MotivoAtendimento
import com.example.netafim.feature.relatorio.model.OpcaoTipoTreinamento
import com.example.netafim.feature.relatorio.model.RelatorioUiState
import com.example.netafim.feature.relatorio.model.TipoAtendimento
import com.example.netafim.feature.relatorio.model.UsuarioDoRelatorio
import com.example.netafim.feature.relatorio.model.etapasDoRelatorio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.time.Instant
import java.util.UUID

class RelatorioViewModel(
    private val repositorio: RelatorioRepositorio,
    private val escopoAssincrono: CoroutineScope? = null,
    private val verificadorArquivo: (String?) -> Boolean = ValidadorRelatorio::arquivoValidoPadrao,
    // Relógio injetável para que os testes controlem a hora da captura da assinatura.
    private val relogio: () -> Instant = { Instant.now() },
    // Gera o idRelatorio (UUID do aparelho, que vai no PUT da API). Injetável para os testes.
    private val gerarIdRelatorio: () -> String = { UUID.randomUUID().toString() }
) : ViewModel() {

    private fun scope(): CoroutineScope = escopoAssincrono ?: viewModelScope

    private val _uiState = MutableStateFlow(RelatorioUiState())
    val uiState: StateFlow<RelatorioUiState> = _uiState.asStateFlow()

    // Leitura do rascunho gravado que está em andamento. Guardada para poder ser cancelada quando
    // outra leitura começa ou quando um relatório novo é iniciado: o resultado de uma leitura
    // antiga não pode ser aplicado por cima do que vale agora.
    private var jobDaRecuperacao: Job? = null

    fun iniciarRelatorio(
        idRelatorio: String,
        idAtendimento: String,
        numeroOs: String,
        dataConclusao: String,
        motivoCodigo: String
    ) {
        // A leitura do relatório anterior, se ainda estiver rodando, não pode aplicar nada neste.
        jobDaRecuperacao?.cancel()
        jobDaRecuperacao = null
        // Converte o código recebido. Se ele faltar ou for desconhecido, o motivo do rascunho
        // fica nulo e o erro vai para erroMotivo, que bloqueia o avanço e o salvamento.
        val resultadoMotivo = MotivoAtendimento.fromCodigo(motivoCodigo)
        val motivo = resultadoMotivo.getOrNull()
        val erroDoMotivo = resultadoMotivo.exceptionOrNull()?.let { erro ->
            "${erro.message ?: "Motivo do atendimento inválido."} O relatório não pode ser salvo."
        }
        _uiState.update { atual ->
            atual.copy(
                // Começa na primeira etapa que existe para o motivo.
                etapaAtual = etapasDoRelatorio(motivo).first(),
                rascunho = atual.rascunho.copy(
                    // Sem id vindo de fora nem de um rascunho já carregado, gera um novo. Um rascunho
                    // recuperado depois traz o próprio id e substitui este.
                    idRelatorio = idRelatorio.ifBlank { atual.rascunho.idRelatorio.ifBlank { gerarIdRelatorio() } },
                    idAtendimento = idAtendimento.ifBlank { atual.rascunho.idAtendimento },
                    numeroOs = numeroOs.ifBlank { atual.rascunho.numeroOs },
                    dataConclusao = dataConclusao.ifBlank { atual.rascunho.dataConclusao },
                    motivo = motivo
                ),
                erroMotivo = erroDoMotivo,
                salvoComSucesso = false,
                mensagemErro = null,
                mensagemAviso = null,
                // Começa um relatório do zero: só carregarRascunhoExistente volta a marcar que
                // existe um rascunho gravado e a bloquear o salvamento durante a leitura.
                rascunhoRecuperado = false,
                salvamentoAutomaticoBloqueado = false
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

    // Devolve o Job para quem precisa esperar a recuperação terminar (a tela, antes de aplicar
    // os tipos da abertura).
    fun carregarRascunhoExistente(idAtendimento: String): Job {
        // Uma leitura nova vale mais que a anterior: cancela a que ainda estiver rodando.
        jobDaRecuperacao?.cancel()
        // Enquanto o rascunho gravado não for lido, o salvamento automático fica bloqueado. Liga
        // aqui, de forma síncrona, e não dentro do launch: assim não existe um instante em que a
        // leitura já foi pedida e o estado inicial ainda poderia ser gravado por cima do rascunho.
        _uiState.update { it.copy(salvamentoAutomaticoBloqueado = true) }
        val job = scope().launch {
            val resultado = repositorio.recuperarRelatorio(idAtendimento)
            // Um repositório que captura exceções pode devolver a leitura cancelada como um
            // resultado comum (até como falha). Se este job foi cancelado, o resultado é de uma
            // leitura que não vale mais e não pode mexer no estado.
            if (!isActive) return@launch
            resultado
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
                        _uiState.update { atual ->
                            // Com o catálogo pronto, tipos que saíram do cadastro são desmarcados
                            // e a pessoa é avisada. Sem catálogo, os ids ficam guardados até ele
                            // chegar (ver definirCatalogoTiposTreinamento).
                            val (tiposValidos, descartou) =
                                filtrarPeloCatalogo(rascunhoSaneado.tiposTreinamentoIds, atual.catalogoTiposTreinamento)
                            atual.copy(
                                etapaAtual = etapaValida(atual.etapaAtual, rascunhoSaneado.motivo),
                                rascunho = rascunhoSaneado.copy(
                                    // O id do rascunho gravado vale; só um registro sem id fica com o atual.
                                    idRelatorio = rascunhoSaneado.idRelatorio.ifBlank { atual.rascunho.idRelatorio },
                                    tiposTreinamentoIds = tiposValidos
                                ),
                                mensagemErro = null,
                                mensagemAviso = if (descartou) {
                                    MENSAGEM_TIPO_TREINAMENTO_DESCARTADO
                                } else {
                                    avisoSemFalhaDeRecuperacao(atual.mensagemAviso)
                                },
                                salvoComSucesso = false,
                                // Há um rascunho gravado, ainda que com a seleção de tipos vazia.
                                rascunhoRecuperado = true,
                                // A leitura deu certo: o rascunho gravado já está em tela.
                                salvamentoAutomaticoBloqueado = false
                            )
                        }
                    } else {
                        // Nada gravado para este atendimento: o estado inicial é o ponto de partida
                        // correto e pode ser gravado a partir de agora.
                        _uiState.update {
                            it.copy(
                                salvamentoAutomaticoBloqueado = false,
                                mensagemAviso = avisoSemFalhaDeRecuperacao(it.mensagemAviso)
                            )
                        }
                    }
                }
                .onFailure { erro ->
                    // O rascunho pode existir e só não ter sido lido. O bloqueio continua ligado e
                    // a pessoa é avisada de que o preenchimento desta tela não será gravado sozinho.
                    _uiState.update {
                        it.copy(
                            mensagemErro = erro.message ?: "Não foi possível recuperar o relatório.",
                            mensagemAviso = MENSAGEM_RASCUNHO_NAO_RECUPERADO,
                            salvoComSucesso = false
                        )
                    }
                }
        }
        jobDaRecuperacao = job
        return job
    }

    // Tira da tela o aviso de falha de recuperação, que deixou de valer quando uma leitura dá
    // certo. Qualquer outro aviso continua como estava.
    private fun avisoSemFalhaDeRecuperacao(aviso: String?): String? =
        aviso.takeUnless { it == MENSAGEM_RASCUNHO_NAO_RECUPERADO }

    // Definir um motivo válido é o único jeito, junto com iniciarRelatorio, de limpar erroMotivo.
    fun atualizarMotivo(motivo: MotivoAtendimento) {
        _uiState.update {
            it.copy(
                etapaAtual = etapaValida(it.etapaAtual, motivo),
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

    // Recebe o catálogo oficial de fora do módulo e o grava no estado.
    // - Pronto: qualquer id marcado que não existe no catálogo é desmarcado, com aviso, para o
    //   relatório não guardar um tipo que a pessoa nem consegue ver nem um id que o banco recusaria.
    // - Carregando ou indisponível: os ids marcados são mantidos. Assim um rascunho recuperado
    //   antes de o catálogo chegar não perde a escolha da pessoa.
    fun definirCatalogoTiposTreinamento(catalogo: EstadoCatalogoTiposTreinamento) {
        _uiState.update { atual ->
            val (tiposValidos, descartou) = filtrarPeloCatalogo(atual.rascunho.tiposTreinamentoIds, catalogo)
            atual.copy(
                catalogoTiposTreinamento = catalogo,
                rascunho = atual.rascunho.copy(tiposTreinamentoIds = tiposValidos),
                mensagemAviso = if (descartou) MENSAGEM_TIPO_TREINAMENTO_DESCARTADO else atual.mensagemAviso
            )
        }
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
            atual.copy(
                // Mexer na seleção já é a confirmação do especialista.
                rascunho = atual.rascunho.copy(tiposTreinamentoIds = novosMarcados, tiposTreinamentoConfirmados = true),
                mensagemErro = null,
                salvoComSucesso = false
            )
        }
    }

    // Tipos solicitados na abertura do atendimento: ponto de partida do relatório. Só entram quando
    // não existe rascunho gravado e a lista atual está vazia, e chegam sem confirmação. Um rascunho
    // recuperado com a seleção vazia é uma escolha do especialista (ele desmarcou tudo e saiu), e
    // reaplicar os tipos da abertura desfaria essa escolha toda vez que a tela fosse reaberta.
    // Também não entram enquanto a leitura do rascunho está em andamento ou falhou: pode existir um
    // rascunho que ainda não foi lido, e os tipos da abertura passariam por cima dele.
    fun definirTiposDaAbertura(ids: Collection<Int>) {
        if (ids.isEmpty()) return
        _uiState.update { atual ->
            if (atual.salvamentoAutomaticoBloqueado ||
                atual.rascunhoRecuperado ||
                atual.rascunho.tiposTreinamentoIds.isNotEmpty()
            ) {
                return@update atual
            }
            val (validos, _) = filtrarPeloCatalogo(ids.toSet(), atual.catalogoTiposTreinamento)
            atual.copy(
                rascunho = atual.rascunho.copy(tiposTreinamentoIds = validos, tiposTreinamentoConfirmados = false)
            )
        }
    }

    // O especialista confirma, sem mudar nada, que os tipos marcados foram os ministrados.
    fun confirmarTiposTreinamento() {
        _uiState.update { atual ->
            if (atual.rascunho.tiposTreinamentoIds.isEmpty()) return@update atual
            atual.copy(
                rascunho = atual.rascunho.copy(tiposTreinamentoConfirmados = true),
                mensagemErro = null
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

    // Etapa que não existe para o motivo é ignorada.
    fun selecionarEtapa(etapa: EtapaRelatorio) {
        _uiState.update { atual ->
            if (etapa !in atual.etapas) return@update atual
            atual.copy(etapaAtual = etapa, mensagemErro = null)
        }
    }

    // Volta para a etapa anterior que existe para o motivo (pula as etapas sem campos).
    fun voltarEtapa() {
        _uiState.update { atual ->
            val etapas = atual.etapas
            val anterior = etapas.getOrNull(etapas.indexOf(atual.etapaAtual) - 1) ?: return@update atual
            atual.copy(etapaAtual = anterior, mensagemErro = null)
        }
        salvarRascunho()
    }

    // Grava o rascunho como está, sem validar, para o preenchimento sobreviver ao fechar o app.
    // Roda a cada troca de etapa e quando a tela sai de cena (app em segundo plano). Sem
    // atendimento não há chave para gravar. Uma falha aqui não interrompe o preenchimento; o
    // "Salvar relatório" final mostra o erro se a gravação continuar falhando.
    fun salvarRascunho() {
        val atual = _uiState.value
        // Também não grava enquanto a leitura do rascunho gravado está em andamento ou falhou: o
        // estado em tela seria o inicial, e gravá-lo apagaria um rascunho que existe.
        if (atual.salvando || atual.rascunho.idAtendimento.isBlank() || atual.salvamentoAutomaticoBloqueado) return
        val rascunho = atual.rascunho
        scope().launch {
            runCatching { repositorio.salvarRascunho(rascunho) }
        }
    }

    // Mantém a etapa se ela existe para o motivo; senão, vai para a primeira que existe.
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
    //
    // A confirmação dos tipos só é cobrada quando exigirConfirmacao é verdadeiro. O botão de
    // confirmar existe apenas na etapa Constatações, então só faz sentido cobrar ao sair dela e no
    // salvamento final; nas outras etapas a pessoa não teria como atender ao aviso. A mensagem
    // muda conforme o ponto: no salvamento final, a tela é a de Assinatura, sem o botão, e por
    // isso o texto manda voltar a Constatações. As checagens do catálogo valem sempre.
    private fun recusarTreinamentoSemLista(
        exigirConfirmacao: Boolean,
        mensagemDeConfirmacao: String = MENSAGEM_CONFIRMAR_TIPOS_TREINAMENTO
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
                    // Lista vazia fica com a mensagem do validador ("selecione ao menos um").
                    exigirConfirmacao &&
                        atual.rascunho.tiposTreinamentoIds.isNotEmpty() &&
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
        // O botão de confirmar os tipos está só em Constatações: é ao sair dela que se cobra.
        val saindoDeConstatacoes = _uiState.value.etapaAtual == EtapaRelatorio.CONSTATACOES
        if (recusarTreinamentoSemLista(exigirConfirmacao = saindoDeConstatacoes)) return false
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
        }
        salvarRascunho()
        return true
    }

    fun salvarRelatorio() {
        if (_uiState.value.salvando) return
        // Sem motivo válido o repositório nem é chamado e nada é marcado como salvo.
        if (recusarSemMotivo()) return
        // Treinamento sem a lista de tipos, ou com tipos ainda não confirmados, também não chega
        // ao repositório. Aqui a pessoa está na Assinatura e precisa voltar para confirmar.
        if (recusarTreinamentoSemLista(
                exigirConfirmacao = true,
                mensagemDeConfirmacao = MENSAGEM_VOLTAR_E_CONFIRMAR_TIPOS_TREINAMENTO
            )
        ) return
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
        const val MENSAGEM_LISTA_TIPOS_TREINAMENTO_CARREGANDO =
            "A lista de tipos de treinamento ainda está carregando. Aguarde para avançar."
        const val MENSAGEM_TIPO_TREINAMENTO_INEXISTENTE =
            "Há um tipo de treinamento marcado que não existe no cadastro. Revise os tipos marcados."
        const val MENSAGEM_CONFIRMAR_TIPOS_TREINAMENTO =
            "Confirme os tipos de treinamento ministrados. Eles vieram da abertura do atendimento."
        const val MENSAGEM_RASCUNHO_NAO_RECUPERADO =
            "Não foi possível recuperar o rascunho salvo. O preenchimento desta tela não será gravado automaticamente."
        // Usada no salvamento final, quando a pessoa já está na Assinatura, que não tem o botão.
        const val MENSAGEM_VOLTAR_E_CONFIRMAR_TIPOS_TREINAMENTO =
            "Volte a Constatações e confirme os tipos de treinamento ministrados."
        const val MENSAGEM_TIPO_TREINAMENTO_DESCARTADO =
            "Um tipo de treinamento marcado não existe mais no cadastro e foi desmarcado."
    }
}