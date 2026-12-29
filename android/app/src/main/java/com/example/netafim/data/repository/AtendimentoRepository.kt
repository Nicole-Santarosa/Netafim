package com.example.netafim.data.repository

import androidx.room.withTransaction
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.local.AtendimentoEntity
import com.example.netafim.data.local.CategoriaProblemaLocalEntity
import com.example.netafim.data.local.CulturaLocalEntity
import com.example.netafim.data.local.DistribuidorLocalEntity
import com.example.netafim.data.local.SyncStatus
import com.example.netafim.data.local.SubcategoriaProblemaLocalEntity
import com.example.netafim.data.local.OrigemRegistro
import com.example.netafim.data.local.HistoricoEntity
import com.example.netafim.data.sync.SyncOperationEntity
import com.example.netafim.data.sync.SyncOperationStatus
import com.example.netafim.data.sync.SyncConflictEntity
import com.example.netafim.data.sync.ResultadoPushAplicadoEntity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import com.example.netafim.core.modelo.AlteracaoDeAtendimento
import com.example.netafim.core.modelo.Atendimento as AtendimentoDom
import com.example.netafim.core.modelo.AtendimentoRepository as AtendimentoRepositoryContract
import com.example.netafim.core.modelo.Cultura
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.ConflitoDoAtendimento
import com.example.netafim.core.modelo.DadosParaCorrigirAbertura
import com.example.netafim.core.modelo.DestinadoA
import com.example.netafim.core.modelo.Distribuidor
import com.example.netafim.core.modelo.FiltroDeAtendimentos
import com.example.netafim.core.modelo.Mudanca
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.OrdemDaLista
import com.example.netafim.core.modelo.OrigemAtendimento
import com.example.netafim.core.modelo.OrigemDoRegistro
import com.example.netafim.core.modelo.ProblemaDaSolicitacao
import com.example.netafim.core.modelo.SubcategoriaDeProblema
import com.example.netafim.core.modelo.ResultadoDaAcao
import com.example.netafim.core.modelo.ResultadoDaOperacao
import com.example.netafim.core.modelo.ResultadoAplicacaoPush
import com.example.netafim.core.modelo.SituacaoDeSincronizacao
import com.example.netafim.core.modelo.SituacaoDoProjeto
import com.example.netafim.core.modelo.StatusAtendimento
import com.example.netafim.core.modelo.SolicitacaoDeAbertura
import com.example.netafim.core.modelo.TipoVenda
import com.example.netafim.core.sincronizacao.AplicacaoLocal
import com.example.netafim.core.sincronizacao.ConversaoDoRegistro
import com.example.netafim.core.sincronizacao.ItemBruto
import com.example.netafim.core.sincronizacao.OperacaoNaFila
import com.example.netafim.core.sincronizacao.ResultadoDaAplicacaoLocal
import com.example.netafim.core.sincronizacao.converterRegistro
import org.json.JSONArray
import org.json.JSONObject

// Camada intermediária entre o aplicativo e o banco de dados local.
class AtendimentoRepository(
    // O banco de dados local do aplicativo.
    private val banco: NetafimDatabase,
    private val usuarioDonoIdAtual: () -> Int? = { null },
    private val usuarioDonoIdFlow: Flow<Int?> = flowOf(null),
) : AplicacaoLocal, AtendimentoRepositoryContract {

    private val atendimentoDao = banco.atendimentoDao() // O DAO para operações de atendimento.

    private val operacaoDao = banco.syncOperationDao() // O DAO para operações de sincronização.
    private val conflitoDao = banco.syncConflictDao()
    private val catalogoDao = banco.catalogoDao()

    /** A seleção inicial pode existir antes do primeiro rascunho. */
    suspend fun tiposTreinamentoDaAbertura(usuarioDonoId: Int, idAtendimento: String): List<Int> {
        check(usuarioDonoId > 0 && usuarioDonoIdAtual() == usuarioDonoId) {
            "A sessão mudou durante a leitura dos tipos de treinamento."
        }
        val ids = banco.atendimentoTipoTreinamentoLocalDao().listarIdsAtivos(usuarioDonoId, idAtendimento)
        check(usuarioDonoIdAtual() == usuarioDonoId) { "A sessão mudou durante a leitura dos tipos de treinamento." }
        return ids
    }

    private data class DadosErroPush(
        val estadoOperacao: String,
        val codigoErro: String?,
        val mensagemErro: String,
        val detalhesErroJson: String?,
        val httpStatus: Int?
    )

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observarAtendimento(id: String): Flow<AtendimentoDom?> =
        usuarioDonoIdFlow.flatMapLatest { usuarioDonoId ->
            if (usuarioDonoId == null || usuarioDonoId <= 0 || id.isBlank()) {
                flowOf(null)
            } else {
                combine(
                    atendimentoDao.observarPorId(usuarioDonoId, id),
                    conflitoDao.observarMaisRecente(usuarioDonoId, id),
                    operacaoDao.observarUltimaOperacaoComErro(usuarioDonoId, id),
                    operacaoDao.observarUltimaOperacaoEmConflito(usuarioDonoId, id),
                ) { entidade, conflito, erro, operacaoEmConflito ->
                    entidade?.let {
                        converterEntidade(
                            entidade = it,
                            conflitoLocal = conflito,
                            operacaoComErro = erro,
                            operacaoEmConflito = operacaoEmConflito,
                        )
                    }
                }
            }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observarAberturaParaCorrecao(id: String): Flow<DadosParaCorrigirAbertura?> =
        usuarioDonoIdFlow.flatMapLatest { usuarioDonoId ->
            if (usuarioDonoId == null || usuarioDonoId <= 0 || id.isBlank()) {
                flowOf(null)
            } else {
                combine(
                    atendimentoDao.observarPorId(usuarioDonoId, id),
                    operacaoDao.observarCriacaoDeAtendimento(usuarioDonoId, id),
                ) { atendimento, operacao ->
                    dadosParaCorrigirAbertura(atendimento, operacao, id)
                }
            }
        }

    private fun dadosParaCorrigirAbertura(
        atendimento: AtendimentoEntity?,
        operacao: SyncOperationEntity?,
        id: String,
    ): DadosParaCorrigirAbertura? {
        if (atendimento == null || operacao == null ||
            atendimento.origemRegistro != OrigemRegistro.LOCAL || atendimento.versaoBase != 0 ||
            atendimento.statusLocal !in setOf(SyncStatus.PENDENTE_ENVIO, SyncStatus.ERRO) ||
            operacao.estado != SyncOperationStatus.ERRO ||
            operacao.codigoErro != "abertura_incompativel" || operacao.usuarioDonoId != atendimento.usuarioDonoId ||
            operacao.id != id || operacao.entidade != "atendimento" || operacao.tipo != "criar"
        ) {
            return null
        }
        val diagnostico = runCatching { JSONObject(operacao.detalhesErroJson.orEmpty()) }.getOrNull()
            ?: return null
        val payload = runCatching { JSONObject(operacao.campos) }.getOrNull()
            ?: return null
        if (payload.optString("id_atendimento") != id) return null
        val motivo = MotivoAtendimento.entries.firstOrNull { it.codigo == payload.optString("motivo") }
            ?: return null
        val campoDescricao = when (motivo) {
            MotivoAtendimento.POS_VENDA,
            MotivoAtendimento.DIGITAL_FARMING,
            MotivoAtendimento.DUVIDAS -> "descricao_problema"
            MotivoAtendimento.ENTREGA_TECNICA,
            MotivoAtendimento.TREINAMENTO -> "necessidade"
            else -> return null
        }
        val exigeProblemas = motivo == MotivoAtendimento.POS_VENDA ||
                motivo == MotivoAtendimento.DIGITAL_FARMING
        val camposCorrigiveis = setOf(campoDescricao, "problemas")
        val chaves = diagnostico.keys().asSequence().toSet()
        if (chaves.none { it in camposCorrigiveis } ||
            chaves.any { it !in setOf("descricao_problema", "necessidade", "problemas") }
        ) {
            return null
        }
        val problemasJson = payload.optJSONArray("problemas")
        val problemas = buildList {
            if (problemasJson != null) {
                for (indice in 0 until problemasJson.length()) {
                    val item = problemasJson.optJSONObject(indice) ?: continue
                    val idCategoria = item.optInt("id_categoria")
                    if (idCategoria <= 0) continue
                    val idSubcategoria = if (item.has("id_subcategoria") && !item.isNull("id_subcategoria")) {
                        item.optInt("id_subcategoria").takeIf { it > 0 }
                    } else {
                        null
                    }
                    add(ProblemaDaSolicitacao(idCategoria, idSubcategoria))
                }
            }
        }
        if (!exigeProblemas && "problemas" in chaves) return null
        return DadosParaCorrigirAbertura(
            motivo = motivo,
            descricao = payload.optString(campoDescricao).takeUnless { it == "null" }.orEmpty(),
            problemas = problemas,
            diagnostico = operacao.mensagemErro ?: diagnostico.toString(),
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observarAtendimentos(filtro: FiltroDeAtendimentos): Flow<List<com.example.netafim.core.modelo.ItemDeAtendimento>> =
        usuarioDonoIdFlow.flatMapLatest { usuarioDonoId ->
            if (usuarioDonoId == null || usuarioDonoId <= 0) {
                flowOf(emptyList())
            } else {
                atendimentoDao.listarTodos(usuarioDonoId).map { entidades ->
                    entidades.mapNotNull { entidade ->
                        val atendimento = converterEntidade(entidade) ?: return@mapNotNull null
                        atendimento.takeIf { correspondeAoFiltro(entidade, it, filtro, usuarioDonoId) }
                    }.let { atendimentos ->
                        val ordenados = when (filtro.ordem) {
                            OrdemDaLista.FILA_DO_TECNICO -> atendimentos.sortedWith(
                                compareBy<AtendimentoDom> {
                                    if (it.item.status == StatusAtendimento.EM_ATENDIMENTO) 0 else 1
                                }.thenBy { it.item.abertoEm }
                                    .thenBy { it.item.protocolo.orEmpty() }
                            )
                            OrdemDaLista.MAIS_RECENTE_PRIMEIRO -> atendimentos.sortedWith(
                                compareByDescending<AtendimentoDom> { it.item.abertoEm }
                                    .thenBy { it.item.id }
                            )
                        }
                        ordenados.map { it.item }
                    }
                }
            }
        }

    override suspend fun abrirAtendimento(solicitacao: SolicitacaoDeAbertura): ResultadoDaAcao {
        val usuarioDonoId = usuarioDonoIdAtual()?.takeIf { it > 0 }
            ?: return ResultadoDaAcao.SemPermissao
        val erros = validarAbertura(solicitacao)
        if (erros.isNotEmpty()) return ResultadoDaAcao.DadosInvalidos(erros)

        return banco.withTransaction {
            val culturas = catalogoDao.buscarCulturas(solicitacao.culturas.sorted())
            if (culturas.size != solicitacao.culturas.size) {
                return@withTransaction ResultadoDaAcao.DadosInvalidos(
                    mapOf("culturas" to "Atualize o catálogo de culturas antes de abrir o atendimento.")
                )
            }
            if (!problemasValidosNoCatalogo(solicitacao.motivo, solicitacao.problemas)) {
                return@withTransaction ResultadoDaAcao.DadosInvalidos(
                    mapOf("problemas" to "Selecione problemas disponíveis para este motivo.")
                )
            }

            val payload = criarPayloadDeAbertura(solicitacao)
            val registroLocal = criarRegistroLocal(solicitacao, culturas, payload, usuarioDonoId)
            val atendimento = AtendimentoEntity(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = solicitacao.id,
                dadosJson = registroLocal.toString(),
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.PENDENTE_ENVIO,
                versaoBase = 0,
                dataCriacaoLocal = System.currentTimeMillis(),
            )
            val operacao = SyncOperationEntity(
                idOperacao = UUID.randomUUID().toString(),
                usuarioDonoId = usuarioDonoId,
                entidade = "atendimento",
                id = solicitacao.id,
                tipo = "criar",
                versaoBase = null,
                campos = payload.toString(),
                feitoEm = dataAtualIso8601(),
                estado = SyncOperationStatus.PENDENTE,
                idAtendimento = solicitacao.id,
            )

            // Um UUID repetido não cria outra cópia nem outra operação.
            if (atendimentoDao.buscarPorId(usuarioDonoId, solicitacao.id) == null) {
                atendimentoDao.salvarLocalmente(atendimento)
                operacaoDao.inserir(operacao)
            }
            ResultadoDaAcao.Sucesso
        }
    }

    /**
     * Completa uma criação local antiga e reativa a operação já enfileirada.
     * O tipo de venda precisa seguir no POST de criação porque o PATCH não aceita esse campo.
     */
    suspend fun completarTipoDeVenda(id: String, tipoVenda: TipoVenda): ResultadoDaAcao {
        val usuarioDonoId = usuarioDonoIdAtual()?.takeIf { it > 0 }
            ?: return ResultadoDaAcao.SemPermissao

        return banco.withTransaction {
            val atual = atendimentoDao.buscarPorId(usuarioDonoId, id)
                ?: return@withTransaction ResultadoDaAcao.NaoEncontrado
            if (atual.origemRegistro != OrigemRegistro.LOCAL || atual.versaoBase != 0) {
                return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "O tipo de venda só pode ser completado em uma criação local ainda não confirmada."
                )
            }
            if (atual.statusLocal == SyncStatus.CONFLITO) {
                return@withTransaction ResultadoDaAcao.ConflitoDeVersao
            }
            if (atual.statusLocal != SyncStatus.PENDENTE_ENVIO && atual.statusLocal != SyncStatus.ERRO) {
                return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "O atendimento não está aguardando a criação no servidor."
                )
            }

            val criacoes = operacaoDao.listarDoAtendimento(usuarioDonoId, id).filter {
                it.entidade == "atendimento" &&
                        it.id == id &&
                        it.tipo == "criar"
            }
            val operacao = criacoes.singleOrNull()
                ?: return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "Não foi encontrada uma única operação de criação para este atendimento."
                )
            if (operacao.estado !in setOf(
                    SyncOperationStatus.PENDENTE,
                    SyncOperationStatus.REJEITADA,
                    SyncOperationStatus.ERRO,
                )
            ) {
                return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "A operação não pode ser reativada no estado atual."
                )
            }

            // Todos os campos registrados precisam ser tipo_venda para permitir a reativação.
            val rejeitadaPorTipoVenda = operacao.detalhesErroJson?.let { json ->
                runCatching {
                    val detalhes = JSONObject(json)
                    val camposComErro = detalhes.keys().asSequence().toList()

                    camposComErro.isNotEmpty() &&
                            camposComErro.all { it == "tipo_venda" }
                }.getOrDefault(false)
            } == true
            if (operacao.estado != SyncOperationStatus.PENDENTE && !rejeitadaPorTipoVenda) {
                return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "A operação não foi rejeitada por falta do tipo de venda."
                )
            }

            val payload = runCatching { JSONObject(operacao.campos) }.getOrNull()
                ?: return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "O payload da operação de criação está inválido."
                )
            if (payload.optString("id_atendimento") != id) {
                return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "O identificador do payload não corresponde ao atendimento."
                )
            }
            val tipoJaEnviado = if (payload.has("tipo_venda") && !payload.isNull("tipo_venda")) {
                payload.optString("tipo_venda")
            } else {
                ""
            }
            if (
                tipoJaEnviado.isNotBlank() &&
                tipoJaEnviado != tipoVenda.codigo &&
                !rejeitadaPorTipoVenda
            ) {
                return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "O payload já contém outro tipo de venda."
                )
            }

            val registroLocal = runCatching { JSONObject(atual.dadosJson) }.getOrNull()
                ?: return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "Os dados locais do atendimento estão inválidos."
                )
            payload.put("tipo_venda", tipoVenda.codigo)
            val atendimentoAtualizado = atual.copy(
                dadosJson = registroLocal.put("tipo_venda", tipoVenda.codigo).toString(),
                statusLocal = SyncStatus.PENDENTE_ENVIO,
            )

            check(atendimentoDao.atualizarLocalmente(atendimentoAtualizado) > 0L) {
                "Não foi possível gravar o tipo de venda no atendimento local."
            }
            check(
                operacaoDao.reativarCriacaoComPayload(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    idAtendimento = id,
                    campos = payload.toString(),
                    estadoAtual = operacao.estado,
                    estadoPendente = SyncOperationStatus.PENDENTE,
                ) == 1
            ) {
                "A operação de criação mudou antes de ser reativada."
            }

            ResultadoDaAcao.Sucesso
        }
    }

    /**
     * Corrige descrição/problemas da criação local existente e reativa a mesma operação em uma transação.
     * O diagnóstico só é recuperável quando aponta um dos campos corrigidos por este método.
     */
    override suspend fun completarDescricaoEProblemasDaAbertura(
        id: String,
        descricao: String,
        problemas: List<ProblemaDaSolicitacao>?,
    ): ResultadoDaAcao {
        val usuarioDonoId = usuarioDonoIdAtual()?.takeIf { it > 0 }
            ?: return ResultadoDaAcao.SemPermissao

        return banco.withTransaction {
            val atual = atendimentoDao.buscarPorId(usuarioDonoId, id)
                ?: return@withTransaction ResultadoDaAcao.NaoEncontrado
            if (atual.origemRegistro != OrigemRegistro.LOCAL || atual.versaoBase != 0) {
                return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "A abertura só pode ser completada antes da confirmação no servidor."
                )
            }
            if (atual.statusLocal == SyncStatus.CONFLITO) {
                return@withTransaction ResultadoDaAcao.ConflitoDeVersao
            }
            if (atual.statusLocal != SyncStatus.PENDENTE_ENVIO && atual.statusLocal != SyncStatus.ERRO) {
                return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "O atendimento não está aguardando a criação no servidor."
                )
            }

            val operacao = operacaoDao.listarDoAtendimento(usuarioDonoId, id)
                .filter { it.entidade == "atendimento" && it.id == id && it.tipo == "criar" }
                .singleOrNull()
                ?: return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "Não foi encontrada uma única operação de criação para este atendimento."
                )
            if (operacao.estado != SyncOperationStatus.ERRO ||
                operacao.codigoErro != "abertura_incompativel"
            ) {
                return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "A operação não foi classificada como abertura incompatível."
                )
            }

            val payload = runCatching { JSONObject(operacao.campos) }.getOrNull()
                ?: return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "O payload da operação de criação está inválido."
                )
            if (payload.optString("id_atendimento") != id) {
                return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "O identificador do payload não corresponde ao atendimento."
                )
            }
            val motivo = MotivoAtendimento.entries.firstOrNull {
                it.codigo == payload.optString("motivo")
            } ?: return@withTransaction ResultadoDaAcao.RegraRecusada(
                "O motivo do payload não é reconhecido para a abertura."
            )
            val campoDescricao = when (motivo) {
                MotivoAtendimento.POS_VENDA,
                MotivoAtendimento.DIGITAL_FARMING,
                MotivoAtendimento.DUVIDAS -> "descricao_problema"
                MotivoAtendimento.ENTREGA_TECNICA,
                MotivoAtendimento.TREINAMENTO -> "necessidade"
                else -> return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "O motivo do payload não pode ser usado na abertura."
                )
            }
            val exigeProblemas = motivo == MotivoAtendimento.POS_VENDA ||
                    motivo == MotivoAtendimento.DIGITAL_FARMING
            val detalhes = operacao.detalhesErroJson?.let { json ->
                runCatching { JSONObject(json) }.getOrNull()
            }
            val camposCorrigiveis = if (exigeProblemas) {
                setOf(campoDescricao, "problemas")
            } else {
                setOf(campoDescricao)
            }
            val erroCorrigivel = detalhes?.let { diagnostico ->
                val camposComErro = diagnostico.keys().asSequence().toList()
                camposComErro.isNotEmpty() && camposComErro.all { it in camposCorrigiveis }
            } == true
            if (!erroCorrigivel) {
                return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "O diagnóstico não contém apenas campos corrigíveis nesta abertura."
                )
            }
            if (descricao.isBlank()) {
                return@withTransaction ResultadoDaAcao.DadosInvalidos(
                    mapOf(campoDescricao to "Informe a descrição obrigatória para este motivo.")
                )
            }

            val problemasParaValidar = problemas ?: lerProblemasDoPayload(payload)
                ?: return@withTransaction ResultadoDaAcao.DadosInvalidos(
                    mapOf("problemas" to "Revise os problemas da abertura antes de reenviar.")
                )
            if (exigeProblemas && problemasParaValidar.isEmpty()) {
                return@withTransaction ResultadoDaAcao.DadosInvalidos(
                    mapOf("problemas" to "Selecione pelo menos um problema para este motivo.")
                )
            }
            if (!exigeProblemas && problemasParaValidar.isNotEmpty()) {
                return@withTransaction ResultadoDaAcao.DadosInvalidos(
                    mapOf("problemas" to "Problemas só se aplicam aos motivos Pós-venda e Digital Farming.")
                )
            }
            if (!problemasValidosNoCatalogo(motivo, problemasParaValidar)) {
                return@withTransaction ResultadoDaAcao.DadosInvalidos(
                    mapOf("problemas" to "Selecione problemas disponíveis para este motivo.")
                )
            }

            payload.put(campoDescricao, descricao.trim())
            val problemasCorrigidos = problemas?.let(::criarJsonDeProblemas)
            if (problemasCorrigidos != null) {
                if (problemasCorrigidos.length() == 0 && !exigeProblemas) {
                    payload.remove("problemas")
                } else {
                    payload.put("problemas", problemasCorrigidos)
                }
            }

            val registroLocal = runCatching { JSONObject(atual.dadosJson) }.getOrNull()
                ?: return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "Os dados locais do atendimento estão inválidos."
                )
            registroLocal.put(campoDescricao, descricao.trim())
            if (problemasCorrigidos != null) {
                if (problemasCorrigidos.length() == 0 && !exigeProblemas) {
                    registroLocal.remove("problemas")
                } else {
                    registroLocal.put("problemas", problemasCorrigidos)
                }
            }

            check(
                atendimentoDao.atualizarLocalmente(
                    atual.copy(
                        dadosJson = registroLocal.toString(),
                        statusLocal = SyncStatus.PENDENTE_ENVIO,
                    )
                ) > 0L
            ) { "Não foi possível gravar os dados corrigidos no atendimento local." }
            check(
                operacaoDao.reativarCriacaoComPayload(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    idAtendimento = id,
                    campos = payload.toString(),
                    estadoAtual = operacao.estado,
                    estadoPendente = SyncOperationStatus.PENDENTE,
                ) == 1
            ) { "A operação de criação mudou antes de ser reativada." }

            ResultadoDaAcao.Sucesso
        }
    }
    override suspend fun iniciarAtendimento(id: String): ResultadoDaAcao {
        val usuarioDonoId = usuarioDonoIdAtual()?.takeIf { it > 0 }
            ?: return ResultadoDaAcao.SemPermissao
        val entidade = atendimentoDao.buscarPorId(usuarioDonoId, id)
            ?: return ResultadoDaAcao.NaoEncontrado
        val atendimento = converterEntidade(entidade)
            ?: return ResultadoDaAcao.NaoEncontrado
        if (atendimento.item.status != StatusAtendimento.AGENDADO) {
            return ResultadoDaAcao.RegraRecusada("Somente um atendimento agendado pode ser iniciado.")
        }
        return alterarAtendimento(
            id,
            AlteracaoDeAtendimento(status = StatusAtendimento.EM_ATENDIMENTO),
        )
    }

    override suspend fun alterarAtendimento(
        id: String,
        alteracao: AlteracaoDeAtendimento,
    ): ResultadoDaAcao {
        val usuarioDonoId = usuarioDonoIdAtual()?.takeIf { it > 0 }
            ?: return ResultadoDaAcao.SemPermissao
        val atual = atendimentoDao.buscarPorId(usuarioDonoId, id)
            ?: return ResultadoDaAcao.NaoEncontrado
        if (atual.statusLocal == SyncStatus.CONFLITO) return ResultadoDaAcao.ConflitoDeVersao
        if (atual.versaoBase < 1) {
            return ResultadoDaAcao.RegraRecusada(
                "Aguarde a confirmação da criação antes de alterar o atendimento."
            )
        }

        val alteracaoJson = criarPayloadDeAlteracao(alteracao)
        val dadosAtualizados = aplicarPayloadLocal(atual.dadosJson, alteracaoJson)
        return banco.withTransaction {
            val operacoes = operacaoDao.listarDoAtendimento(usuarioDonoId, id)
            if (operacoes.any { it.estado == SyncOperationStatus.EM_PROCESSAMENTO }) {
                return@withTransaction ResultadoDaAcao.RegraRecusada(
                    "Aguarde o término da sincronização antes de editar este atendimento."
                )
            }

            val operacaoPendente = operacoes.lastOrNull {
                it.estado == SyncOperationStatus.PENDENTE && it.tipo == "atualizar"
            }
            val payload = operacaoPendente?.let { JSONObject(it.campos).mesclar(alteracaoJson) } ?: alteracaoJson
            val entidadeAtualizada = atual.copy(
                dadosJson = dadosAtualizados,
                statusLocal = SyncStatus.PENDENTE_ENVIO,
            )
            check(atendimentoDao.atualizarLocalmente(entidadeAtualizada) > 0L) {
                "Não foi possível gravar a alteração local do atendimento."
            }

            if (operacaoPendente != null) {
                check(
                    operacaoDao.atualizarPayloadPendente(
                        usuarioDonoId = usuarioDonoId,
                        idOperacao = operacaoPendente.idOperacao,
                        campos = payload.toString(),
                        versaoBase = atual.versaoBase,
                    ) == 1
                ) { "A operação pendente mudou de estado antes de ser atualizada." }
            } else {
                operacaoDao.inserir(
                    SyncOperationEntity(
                        idOperacao = UUID.randomUUID().toString(),
                        usuarioDonoId = usuarioDonoId,
                        entidade = "atendimento",
                        id = id,
                        tipo = "atualizar",
                        versaoBase = atual.versaoBase,
                        campos = payload.toString(),
                        feitoEm = dataAtualIso8601(),
                        estado = SyncOperationStatus.PENDENTE,
                        idAtendimento = id,
                    )
                )
            }
            ResultadoDaAcao.Sucesso
        }
    }

    override fun observarCulturas(): Flow<List<Cultura>> =
        catalogoDao.observarCulturas().map { entidades -> entidades.map { Cultura(it.id, it.nome) } }

    override fun observarDistribuidores(): Flow<List<Distribuidor>> =
        catalogoDao.observarDistribuidoresAtivos().map { entidades ->
            entidades.map { Distribuidor(it.id, it.nome) }
        }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observarCategoriasDeProblema(
        motivo: MotivoAtendimento,
    ): Flow<List<CategoriaDeProblema>> {
        if (motivo != MotivoAtendimento.POS_VENDA &&
            motivo != MotivoAtendimento.DIGITAL_FARMING
        ) {
            return flowOf(emptyList())
        }
        return catalogoDao.observarCategoriasProblema(motivo.codigo).flatMapLatest { categorias ->
            if (categorias.isEmpty()) {
                flowOf(emptyList())
            } else {
                combine(
                    categorias.map { categoria ->
                        observarSubcategoriasDaCategoria(categoria.id).map { subcategorias ->
                            CategoriaDeProblema(
                                id = categoria.id,
                                nome = categoria.nome,
                                aplicavelA = motivo,
                                subcategorias = subcategorias,
                            )
                        }
                    },
                ) { it.toList() }
            }
        }
    }

    override fun observarSubcategoriasDaCategoria(
        idCategoria: Int,
    ): Flow<List<SubcategoriaDeProblema>> =
        if (idCategoria <= 0) {
            flowOf(emptyList())
        } else {
            catalogoDao.observarSubcategoriasDaCategoria(idCategoria).map { entidades ->
                entidades.map { SubcategoriaDeProblema(it.id, it.descricao) }
            }
        }

    /** Substitui o catálogo recebido pela camada de comunicação sem depender de rede neste repositório. */
    suspend fun atualizarCatalogoCulturas(culturas: List<Cultura>) {
        require(culturas.all { it.id > 0 && it.nome.isNotBlank() })
        banco.withTransaction {
            catalogoDao.excluirCulturas()
            if (culturas.isNotEmpty()) {
                catalogoDao.inserirCulturas(culturas.map { CulturaLocalEntity(it.id, it.nome.trim()) })
            }
        }
    }

    /**
     * Substitui categorias e subcategorias em uma transação, preservando a ordem da API.
     *
     * - Uma lista vazia mantém o catálogo anterior.
     * - Dados inválidos são recusados antes da transação e não alteram o catálogo.
     * - Uma lista válida substitui categorias e subcategorias atomicamente.
     */
    suspend fun atualizarCatalogoProblemas(categorias: List<CategoriaDeProblema>) {
        if (categorias.isEmpty()) return

        require(categorias.all { it.id > 0 && it.nome.isNotBlank() })
        require(categorias.map { it.id }.distinct().size == categorias.size)
        require(categorias.all { categoria ->
            categoria.subcategorias.all { it.id > 0 && it.descricao.isNotBlank() } &&
                    categoria.subcategorias.map { it.id }.distinct().size ==
                    categoria.subcategorias.size
        })

        banco.withTransaction {
            catalogoDao.excluirSubcategoriasProblema()
            catalogoDao.excluirCategoriasProblema()

            catalogoDao.inserirCategoriasProblema(
                categorias.mapIndexed { ordem, categoria ->
                    CategoriaProblemaLocalEntity(
                        id = categoria.id,
                        nome = categoria.nome.trim(),
                        aplicavelA = categoria.aplicavelA.codigo,
                        ordem = ordem,
                    )
                },
            )

            catalogoDao.inserirSubcategoriasProblema(
                categorias.flatMap { categoria ->
                    categoria.subcategorias.mapIndexed { ordem, subcategoria ->
                        SubcategoriaProblemaLocalEntity(
                            id = subcategoria.id,
                            categoriaId = categoria.id,
                            descricao = subcategoria.descricao.trim(),
                            ordem = ordem,
                        )
                    }
                },
            )
        }
    }

    /** Substitui distribuidores em uma única transação e preserva o indicador de atividade do servidor. */
    suspend fun atualizarCatalogoDistribuidores(distribuidores: List<Pair<Distribuidor, Boolean>>) {
        require(distribuidores.all { it.first.id > 0 && it.first.nome.isNotBlank() })
        banco.withTransaction {
            catalogoDao.excluirDistribuidores()
            if (distribuidores.isNotEmpty()) {
                catalogoDao.inserirDistribuidores(
                    distribuidores.map { (distribuidor, ativo) ->
                        DistribuidorLocalEntity(distribuidor.id, distribuidor.nome.trim(), ativo)
                    }
                )
            }
        }
    }

    private fun validarAbertura(solicitacao: SolicitacaoDeAbertura): Map<String, String> = buildMap {
        if (solicitacao.id.isBlank()) put("id_atendimento", "Informe um identificador válido.")
        if (solicitacao.contato.isBlank()) put("contato_solicitante", "Informe um contato.")
        if (solicitacao.culturas.isEmpty()) put("culturas", "Selecione pelo menos uma cultura.")
        if (solicitacao.motivo == MotivoAtendimento.PROGRAMACAO_FEIRAS) {
            put("motivo", "Programação de feiras não pode ser usada na abertura.")
        }
        val campoDescricao = when (solicitacao.motivo) {
            MotivoAtendimento.POS_VENDA,
            MotivoAtendimento.DIGITAL_FARMING,
            MotivoAtendimento.DUVIDAS -> "descricao_problema"
            MotivoAtendimento.ENTREGA_TECNICA,
            MotivoAtendimento.TREINAMENTO -> "necessidade"
            else -> null
        }
        if (campoDescricao != null && solicitacao.descricao.isBlank()) {
            put(campoDescricao, "Informe a descrição obrigatória para este motivo.")
        }
        val exigeProblemas = solicitacao.motivo == MotivoAtendimento.POS_VENDA ||
                solicitacao.motivo == MotivoAtendimento.DIGITAL_FARMING
        if (exigeProblemas && solicitacao.problemas.isEmpty()) {
            put("problemas", "Selecione pelo menos um problema para este motivo.")
        }
        if (!exigeProblemas && solicitacao.problemas.isNotEmpty()) {
            put("problemas", "Problemas só se aplicam aos motivos Pós-venda e Digital Farming.")
        }
        if (solicitacao.problemas.size > 30) {
            put("problemas", "Selecione no máximo 30 problemas.")
        }
        if (solicitacao.problemas.any { it.idCategoria <= 0 || it.idSubcategoria?.let { id -> id <= 0 } == true }) {
            put("problemas", "Os identificadores dos problemas devem ser positivos.")
        }
        when (solicitacao.origem) {
            OrigemAtendimento.CLIENTE_FINAL -> {
                if (solicitacao.idCliente == null) put("id_cliente", "Informe o cliente.")
                if (solicitacao.nomeFazenda.isBlank()) put("nome_fazenda_informado", "Informe a fazenda.")
                if (solicitacao.cidade.isBlank()) put("cidade", "Informe a cidade.")
            }
            OrigemAtendimento.DISTRIBUIDOR -> {
                if (solicitacao.nomeProdutor.isBlank()) put("nome_produtor", "Informe o produtor.")
                if (solicitacao.cidade.isBlank()) put("cidade", "Informe a cidade.")
            }
            OrigemAtendimento.NETAFIM -> {
                if (solicitacao.nomeProdutor.isBlank()) put("nome_produtor", "Informe o produtor.")
                if (solicitacao.cidade.isBlank()) put("cidade", "Informe a cidade.")
                if (solicitacao.areaSetor == null) put("area_setor", "Informe a área ou setor.")
            }
            OrigemAtendimento.DESCONHECIDO -> put("origem", "A origem do atendimento é inválida.")
        }
    }

    private suspend fun problemasValidosNoCatalogo(
        motivo: MotivoAtendimento,
        problemas: List<ProblemaDaSolicitacao>,
    ): Boolean {
        if (problemas.isEmpty()) return true
        if (problemas.size > 30 || problemas.size != problemas.toSet().size) return false
        if (problemas.any { it.idCategoria <= 0 || it.idSubcategoria?.let { id -> id <= 0 } == true }) {
            return false
        }

        val idsCategorias = problemas.map { it.idCategoria }.distinct()
        val categorias = catalogoDao.buscarCategoriasProblema(motivo.codigo, idsCategorias)
        if (categorias.size != idsCategorias.size) return false

        val subcategorias = catalogoDao.buscarSubcategoriasDasCategorias(idsCategorias).groupBy { it.categoriaId }
        return problemas.all { problema ->
            val disponiveis = subcategorias[problema.idCategoria].orEmpty()
            when {
                disponiveis.isEmpty() -> problema.idSubcategoria == null
                problema.idSubcategoria == null -> false
                else -> disponiveis.any { it.id == problema.idSubcategoria }
            }
        }
    }

    private fun lerProblemasDoPayload(payload: JSONObject): List<ProblemaDaSolicitacao>? {
        if (!payload.has("problemas")) return emptyList()
        val itens = payload.opt("problemas") as? JSONArray ?: return null
        if (itens.length() > 30) return null

        val problemas = mutableListOf<ProblemaDaSolicitacao>()
        for (indice in 0 until itens.length()) {
            val item = itens.optJSONObject(indice) ?: return null
            val idCategoria = item.inteiroPositivo("id_categoria") ?: return null
            val idSubcategoria = if (!item.has("id_subcategoria") || item.isNull("id_subcategoria")) {
                null
            } else {
                item.inteiroPositivo("id_subcategoria") ?: return null
            }
            problemas += ProblemaDaSolicitacao(idCategoria, idSubcategoria)
        }
        return problemas.takeIf { it.size == it.toSet().size }
    }

    private fun JSONObject.inteiroPositivo(chave: String): Int? {
        val numero = opt(chave) as? Number ?: return null
        val valor = numero.toLong()
        if (valor <= 0 || valor > Int.MAX_VALUE || numero.toDouble() != valor.toDouble()) return null
        return valor.toInt()
    }

    private fun criarPayloadDeAbertura(solicitacao: SolicitacaoDeAbertura): JSONObject {
        val culturas = JSONArray()
        solicitacao.culturas.sorted().forEach(culturas::put)
        val payload = JSONObject()
            .put("id_atendimento", solicitacao.id)
            .put("origem", solicitacao.origem.codigo)
            .put("motivo", solicitacao.motivo.codigo)
            .put("contato_solicitante", solicitacao.contato.trim())
            .put("tipo_venda", solicitacao.tipoVenda.codigo)
            .put("culturas", culturas)
            .put("data_abertura", solicitacao.abertoEm.toString())
            .putOptional("id_cliente", solicitacao.idCliente)
            .putOptional("id_distribuidor_origem", solicitacao.idDistribuidorOrigem)
            .putOptional("nome_produtor", solicitacao.nomeProdutor.trim())
            .putOptional("nome_fazenda_informado", solicitacao.nomeFazenda.trim())
            .putOptional("cidade", solicitacao.cidade.trim())
            .putOptional("area_setor", solicitacao.areaSetor?.codigo)

        if (solicitacao.tipoVenda == TipoVenda.PROJETO) {
            payload.putOptional("numero_projeto_br", solicitacao.numeroProjetoBr.trim())
        }

        val campoDescricao = when (solicitacao.motivo) {
            MotivoAtendimento.POS_VENDA,
            MotivoAtendimento.DIGITAL_FARMING,
            MotivoAtendimento.DUVIDAS -> "descricao_problema"
            MotivoAtendimento.ENTREGA_TECNICA,
            MotivoAtendimento.TREINAMENTO -> "necessidade"
            else -> null
        }
        campoDescricao?.let { payload.putOptional(it, solicitacao.descricao.trim()) }
        if (solicitacao.problemas.isNotEmpty()) {
            payload.put("problemas", criarJsonDeProblemas(solicitacao.problemas))
        }
        return payload
    }

    private fun criarJsonDeProblemas(problemas: List<ProblemaDaSolicitacao>): JSONArray = JSONArray().apply {
        problemas.forEach { problema ->
            val json = JSONObject().put("id_categoria", problema.idCategoria)
            problema.idSubcategoria?.let { json.put("id_subcategoria", it) }
            put(json)
        }
    }

    private fun criarRegistroLocal(
        solicitacao: SolicitacaoDeAbertura,
        culturas: List<CulturaLocalEntity>,
        payload: JSONObject,
        usuarioDonoId: Int,
    ): JSONObject {
        val culturasJson = JSONArray()
        culturas.forEach { culturasJson.put(JSONObject().put("id_cultura", it.id).put("nome", it.nome)) }
        return JSONObject(payload.toString())
            .put("status", StatusAtendimento.ABERTO.codigo)
            .put("data_abertura", solicitacao.abertoEm.toString())
            .put("numero_protocolo", JSONObject.NULL)
            .put("id_solicitante", usuarioDonoId)
            .put("data_conclusao", JSONObject.NULL)
            .put("historico", JSONArray())
            .put("culturas", culturasJson)
    }

    private fun criarPayloadDeAlteracao(alteracao: AlteracaoDeAtendimento): JSONObject {
        val payload = JSONObject()
        alteracao.status?.let { payload.put("status", it.codigo) }
        alteracao.destinadoA?.let { payload.put("destinado_a", it.codigo) }
        alteracao.idDistribuidor?.let { payload.put("id_distribuidor", it) }
        when (val tecnico = alteracao.idTecnicoResponsavel) {
            Mudanca.Manter -> Unit
            is Mudanca.Definir -> payload.put("id_tecnico_responsavel", tecnico.valor ?: JSONObject.NULL)
        }
        when (val situacao = alteracao.situacaoProjeto) {
            Mudanca.Manter -> Unit
            is Mudanca.Definir -> payload.put("situacao_projeto", situacao.valor?.codigo ?: JSONObject.NULL)
        }
        return payload
    }

    private fun aplicarPayloadLocal(json: String, payload: JSONObject): String {
        val local = JSONObject(json)
        val chaves = payload.keys()
        while (chaves.hasNext()) {
            val chave = chaves.next()
            local.put(chave, payload.get(chave))
        }
        return local.toString()
    }

    private fun JSONObject.putOptional(chave: String, valor: Any?): JSONObject {
        if (valor != null && (valor !is String || valor.isNotBlank())) put(chave, valor)
        return this
    }

    private fun JSONObject.mesclar(outro: JSONObject): JSONObject {
        val chaves = outro.keys()
        while (chaves.hasNext()) {
            val chave = chaves.next()
            put(chave, outro.get(chave))
        }
        return this
    }

    private fun correspondeAoFiltro(
        entidade: AtendimentoEntity,
        atendimento: AtendimentoDom,
        filtro: FiltroDeAtendimentos,
        usuarioDonoId: Int,
    ): Boolean {
        val item = atendimento.item
        if (filtro.status.isNotEmpty() && item.status !in filtro.status) return false
        if (filtro.origem.isNotEmpty() && item.origem !in filtro.origem) return false
        if (filtro.sincronizacao.isNotEmpty() && item.sincronizacao !in filtro.sincronizacao) return false
        if (filtro.somenteMeusComoTecnico && item.idTecnicoResponsavel != usuarioDonoId) return false
        when (filtro.origemDoRegistro) {
            OrigemDoRegistro.LOCAL -> if (entidade.origemRegistro != OrigemRegistro.LOCAL) return false
            OrigemDoRegistro.SERVIDOR -> if (entidade.origemRegistro != OrigemRegistro.SERVIDOR) return false
            null -> Unit
        }
        val busca = filtro.busca.trim().lowercase()
        if (busca.isNotEmpty()) {
            val campos = listOf(
                item.id,
                item.protocolo.orEmpty(),
                item.nomeCliente.orEmpty(),
                item.local.orEmpty(),
                atendimento.produtor,
                atendimento.nomeFazenda.orEmpty(),
                atendimento.cidade.orEmpty(),
            )
            if (campos.none { busca in it.lowercase() }) return false
        }
        return true
    }

    private fun converterEntidade(
        entidade: AtendimentoEntity,
        conflitoLocal: SyncConflictEntity? = null,
        operacaoComErro: SyncOperationEntity? = null,
        operacaoEmConflito: SyncOperationEntity? = null,
    ): AtendimentoDom? {
        val sincronizacao = when (entidade.statusLocal) {
            SyncStatus.SINCRONIZADO -> SituacaoDeSincronizacao.SINCRONIZADO
            SyncStatus.PENDENTE_ENVIO -> SituacaoDeSincronizacao.PENDENTE_DE_ENVIO
            SyncStatus.CONFLITO -> SituacaoDeSincronizacao.CONFLITO
            else -> SituacaoDeSincronizacao.ERRO
        }
        val conflito = if (sincronizacao == SituacaoDeSincronizacao.CONFLITO) {
            conflitoLocal?.let { criarConflitoDeDominio(it, operacaoEmConflito) }
        } else {
            null
        }
        val mensagemErro = if (sincronizacao == SituacaoDeSincronizacao.ERRO) {
            operacaoComErro?.mensagemErro ?: "Não foi possível sincronizar este atendimento."
        } else {
            null
        }
        val convertido = converterRegistro(entidade.dadosJson, sincronizacao, conflito, mensagemErro)
        return (convertido as? ConversaoDoRegistro.Convertido)?.atendimento
    }

    private fun criarConflitoDeDominio(
        conflito: SyncConflictEntity,
        operacao: SyncOperationEntity?,
    ): ConflitoDoAtendimento? {
        // O modelo compartilhado descreve alterações de PATCH; conflito de criação não tem uma alteração PATCH equivalente.
        if (operacao?.tipo != "atualizar") return null
        val alteracao = runCatching {
            val json = JSONObject(operacao.campos)
            val status = json.optString("status").takeIf { it.isNotBlank() }?.let(StatusAtendimento::deCodigo)
            val destino = json.optString("destinado_a").takeIf { it.isNotBlank() }?.let(DestinadoA::deCodigo)
            val idDistribuidor = json.optInt("id_distribuidor").takeIf { json.has("id_distribuidor") && !json.isNull("id_distribuidor") }
            val tecnico = if (json.has("id_tecnico_responsavel")) {
                Mudanca.Definir(json.optInt("id_tecnico_responsavel").takeUnless { json.isNull("id_tecnico_responsavel") })
            } else {
                Mudanca.Manter
            }
            val situacao = if (json.has("situacao_projeto")) {
                val codigo = json.optString("situacao_projeto").takeUnless { json.isNull("situacao_projeto") }
                Mudanca.Definir(codigo?.let(SituacaoDoProjeto::deCodigo))
            } else {
                Mudanca.Manter
            }
            AlteracaoDeAtendimento(status, destino, idDistribuidor, tecnico, situacao)
        }.getOrNull() ?: return null
        val servidor = (converterRegistro(conflito.registroServidorJson) as? ConversaoDoRegistro.Convertido)?.atendimento
        return ConflitoDoAtendimento(conflito.versaoServidor, servidor, alteracao)
    }
    // Adapta os contratos do ciclo de sincronização às transações Room já existentes.
    override suspend fun aplicarResultadoDoPush(
        usuarioDonoId: Int,
        operacao: OperacaoNaFila,
        resultado: ResultadoDaOperacao,
        registroJson: String?,
    ): ResultadoDaAplicacaoLocal {
        return when (
            val aplicado = aplicarResultadoPush(
                usuarioDonoId = usuarioDonoId,
                idOperacao = operacao.idOperacao.valor,
                idAtendimento = operacao.idAtendimento,
                resultado = resultado,
                registroServidorJson = registroJson,
            )
        ) {
            ResultadoAplicacaoPush.Aplicado -> ResultadoDaAplicacaoLocal.Aplicado
            ResultadoAplicacaoPush.JaAplicado -> ResultadoDaAplicacaoLocal.JaAplicado
            is ResultadoAplicacaoPush.ResultadoDivergenteParaOperacao ->
                ResultadoDaAplicacaoLocal.ResultadoDivergente
            is ResultadoAplicacaoPush.FalhaDePersistenciaLocal ->
                ResultadoDaAplicacaoLocal.FalhaLocal(
                    aplicado.causa.message ?: "Não foi possível persistir o resultado do PUSH."
                )
            ResultadoAplicacaoPush.RespostaObsoleta -> ResultadoDaAplicacaoLocal.RespostaObsoleta
        }
    }

    /**
     * Converte itens brutos e aplica atendimentos, histórico e tombstones pela transação única já validada.
     */
    override suspend fun aplicarPaginaDoPull(usuarioDonoId: Int, itens: List<ItemBruto>) {
        val atendimentos = mutableListOf<AtendimentoEntity>()
        val historicos = mutableListOf<HistoricoEntity>()
        val idsRemovidos = mutableListOf<String>()

        itens.forEach { item ->
            when (item) {
                is ItemBruto.Atualizado -> {
                    val registro = item.registro
                    require(registro.idAtendimento.isNotBlank())
                    require(registro.versao >= 0)
                    require(registro.syncSeq >= 0L)
                    val objeto = JSONObject(registro.json)
                    val convertido = converterRegistro(registro.json)
                    require(convertido is ConversaoDoRegistro.Convertido) {
                        (convertido as? ConversaoDoRegistro.Falhou)?.motivo
                            ?: "O registro recebido no PULL não pôde ser convertido."
                    }
                    require(convertido.atendimento.item.id == registro.idAtendimento) {
                        "O id_atendimento do JSON difere do id interpretado na página."
                    }

                    atendimentos += AtendimentoEntity(
                        usuarioDonoId = usuarioDonoId,
                        idAtendimento = registro.idAtendimento,
                        numeroProtocolo = objeto.textoOpcional("numero_protocolo"),
                        dadosJson = registro.json,
                        origemRegistro = OrigemRegistro.SERVIDOR,
                        statusLocal = SyncStatus.SINCRONIZADO,
                        versaoBase = registro.versao,
                        syncSeqServidor = registro.syncSeq,
                        dataCriacaoLocal = System.currentTimeMillis(),
                    )
                    historicos += converterHistoricoPull(usuarioDonoId, registro.idAtendimento, objeto)
                }

                is ItemBruto.Removido -> {
                    require(item.idAtendimento.isNotBlank())
                    require(item.versao >= 0)
                    require(item.syncSeq >= 0L)
                    idsRemovidos += item.idAtendimento
                }

                // O coordenador filtra entidades alheias antes da chamada; se aparecerem aqui, não pertencem à
                // persistência local de atendimentos e não devem criar ou apagar dados locais.
                is ItemBruto.OutraEntidade -> Unit
            }
        }

        aplicarPaginaCompletaDoPull(
            usuarioDonoId = usuarioDonoId,
            atendimentos = atendimentos,
            historicos = historicos,
            idsRemovidos = idsRemovidos,
        )
    }

    override suspend fun reconciliar(usuarioDonoId: Int, idsNoServidor: Set<String>) {
        reconciliarResincronizacaoCompleta(usuarioDonoId, idsNoServidor)
    }

    private fun converterHistoricoPull(
        usuarioDonoId: Int,
        idAtendimento: String,
        registro: JSONObject,
    ): List<HistoricoEntity> {
        val eventos = registro.optJSONArray("historico") ?: return emptyList()
        return List(eventos.length()) { indice ->
            val evento = eventos.getJSONObject(indice)
            val valorAnterior = evento.opt("valor_anterior")
            val valorNovo = evento.opt("valor_novo")
            HistoricoEntity(
                usuarioDonoId = usuarioDonoId,
                idHistorico = evento.getLong("id_historico"),
                idAtendimento = idAtendimento,
                tipoEvento = evento.getString("tipo_evento"),
                origemEvento = evento.getString("origem_evento"),
                valorAnterior = valorAnterior.takeUnless { it == JSONObject.NULL }?.toString(),
                // O esquema atual exige texto não nulo; o JSON bruto continua preservado em dadosJson.
                valorNovo = valorNovo.takeUnless { it == JSONObject.NULL }?.toString().orEmpty(),
                dataEvento = evento.getString("data_evento"),
            )
        }
    }

    private fun JSONObject.textoOpcional(chave: String): String? =
        if (isNull(chave)) null else optString(chave).takeIf(String::isNotBlank)
    // ---------------------------------------------------------
    // OPERAÇÕES LOCAIS
    // ---------------------------------------------------------

    // Insere o atendimento e sua operação de sincronização dentro de uma única transação Room.
    suspend fun salvarAtendimento(
        usuarioDonoId: Int,
        atendimento: AtendimentoEntity
    ) {
        exigirProprietarioCorreto(usuarioDonoId, atendimento) // Verifica se o atendimento pertence ao usuário.

        // Cria uma cópia do atendimento com status de pendência de envio.
        val atendimentoPendente = atendimento.copy(
            origemRegistro = OrigemRegistro.LOCAL,
            statusLocal = SyncStatus.PENDENTE_ENVIO
        )

        // Cria uma operação de sincronização para o atendimento.
        val operacao = SyncOperationEntity(
            idOperacao = UUID.randomUUID().toString(),
            usuarioDonoId = usuarioDonoId,
            entidade = "atendimento",
            id = atendimento.idAtendimento,
            tipo = "criar",
            versaoBase = null,
            campos = atendimentoPendente.dadosJson,
            feitoEm = dataAtualIso8601(),
            estado = SyncOperationStatus.PENDENTE
        )

        // Salva o atendimento e a operação de sincronização dentro de uma transação para garantir consistência.
        banco.withTransaction {
            atendimentoDao.salvarLocalmente(atendimentoPendente)
            operacaoDao.inserir(operacao)
        }
    }

    /**
     * Aplica um resultado estruturado do PUSH ao armazenamento local.
     *
     * O JSON bruto do registro é fornecido pela camada que classifica a resposta, pois este repositório
     * mantém o snapshot em JSON e não interpreta nem serializa respostas HTTP.
     */
    suspend fun aplicarResultadoPush(
        usuarioDonoId: Int,
        idOperacao: String,
        idAtendimento: String,
        resultado: ResultadoDaOperacao,
        registroServidorJson: String? = null
    ): ResultadoAplicacaoPush {
        require(usuarioDonoId > 0) {
            "O ID do usuário proprietário deve ser válido."
        }
        require(idOperacao.isNotBlank()) {
            "O ID da operação não pode estar vazio."
        }
        require(idAtendimento.isNotBlank()) {
            "O ID do atendimento não pode estar vazio."
        }

        fun obterRegistroServidorJson(): String =
            requireNotNull(registroServidorJson) {
                "O JSON do registro do servidor é obrigatório para este resultado."
            }.also {
                require(it.isNotBlank()) {
                    "O JSON do registro do servidor não pode estar vazio."
                }
            }

        fun validarIdDoRegistro(idRecebido: String) {
            require(idRecebido == idAtendimento) {
                "O resultado do servidor não corresponde ao atendimento informado."
            }
        }

        // Valida a resposta estruturada antes de abrir a transação para não registrar entrada inválida como falha de banco.
        val idDoRegistro = when (resultado) {
            is ResultadoDaOperacao.Criado -> resultado.registro.atendimento.item.id
            is ResultadoDaOperacao.Atualizado -> resultado.registro.atendimento.item.id
            is ResultadoDaOperacao.DuplicadoIgual -> resultado.registro.atendimento.item.id
            is ResultadoDaOperacao.DuplicidadeComConteudoDiferente -> resultado.registroDoServidor.atendimento.item.id
            is ResultadoDaOperacao.ConflitoDeVersao -> resultado.registroDoServidor.atendimento.item.id
            is ResultadoDaOperacao.Rejeitada,
            ResultadoDaOperacao.OperacaoReutilizada,
            is ResultadoDaOperacao.Desconhecido -> null
        }
        require(idDoRegistro == null || idDoRegistro == idAtendimento) {
            "O resultado do servidor não corresponde ao atendimento informado."
        }
        when (resultado) {
            is ResultadoDaOperacao.Criado,
            is ResultadoDaOperacao.Atualizado,
            is ResultadoDaOperacao.DuplicadoIgual,
            is ResultadoDaOperacao.DuplicidadeComConteudoDiferente,
            is ResultadoDaOperacao.ConflitoDeVersao -> obterRegistroServidorJson()
            is ResultadoDaOperacao.Rejeitada -> {
                check(!(resultado.status == 409 && resultado.codigo == "operacao_reutilizada")) {
                    "409 operacao_reutilizada deve ser classificada como OperacaoReutilizada."
                }
                require(resultado.status in setOf(400, 403, 404, 409, 422)) {
                    "O status HTTP não corresponde a uma rejeição individual do contrato."
                }
                check(
                    !(resultado.status == 409 && resultado.codigo == "duplicado") || registroServidorJson == null
                ) {
                    "409 duplicado com registro do servidor deve ser classificado como conflito de conteúdo."
                }
            }
            ResultadoDaOperacao.OperacaoReutilizada,
            is ResultadoDaOperacao.Desconhecido -> Unit
        }
        val (tipoResultado, fingerprint) = FingerprintResultadoPush.calcular(
            idAtendimento = idAtendimento,
            resultado = resultado,
            registroServidorJson = registroServidorJson,
        )

        return try {
            banco.withTransaction {
                val resultadoAnterior =
                    banco.resultadoPushAplicadoDao().buscar(usuarioDonoId, idOperacao)
                if (resultadoAnterior != null) {
                    if (
                        resultadoAnterior.idAtendimento == idAtendimento &&
                        resultadoAnterior.tipoResultado == tipoResultado &&
                        resultadoAnterior.fingerprint == fingerprint
                    ) {
                        ResultadoAplicacaoPush.JaAplicado
                    } else {
                        ResultadoAplicacaoPush.ResultadoDivergenteParaOperacao(idOperacao)
                    }
                } else {
                    val operacaoAtual = operacaoDao.buscarPorId(
                        usuarioDonoId = usuarioDonoId,
                        idOperacao = idOperacao,
                    )

                    if (
                        operacaoAtual == null ||
                        operacaoAtual.estado != SyncOperationStatus.EM_PROCESSAMENTO
                    ) {
                        ResultadoAplicacaoPush.RespostaObsoleta
                    } else {
                        when (resultado) {
                            is ResultadoDaOperacao.Criado -> {
                                val registro = resultado.registro
                                validarIdDoRegistro(registro.atendimento.item.id)
                                confirmarPushBemSucedido(
                                    usuarioDonoId = usuarioDonoId,
                                    idOperacao = idOperacao,
                                    idAtendimento = idAtendimento,
                                    numeroProtocolo = registro.atendimento.item.protocolo,
                                    dadosJsonServidor = obterRegistroServidorJson(),
                                    versaoBase = registro.versao,
                                    syncSeqServidor = registro.syncSeq
                                )
                            }

                            is ResultadoDaOperacao.Atualizado -> {
                                val registro = resultado.registro
                                validarIdDoRegistro(registro.atendimento.item.id)
                                confirmarPushBemSucedido(
                                    usuarioDonoId = usuarioDonoId,
                                    idOperacao = idOperacao,
                                    idAtendimento = idAtendimento,
                                    numeroProtocolo = registro.atendimento.item.protocolo,
                                    dadosJsonServidor = obterRegistroServidorJson(),
                                    versaoBase = registro.versao,
                                    syncSeqServidor = registro.syncSeq
                                )
                            }

                            is ResultadoDaOperacao.DuplicadoIgual -> {
                                val registro = resultado.registro
                                validarIdDoRegistro(registro.atendimento.item.id)
                                confirmarPushBemSucedido(
                                    usuarioDonoId = usuarioDonoId,
                                    idOperacao = idOperacao,
                                    idAtendimento = idAtendimento,
                                    numeroProtocolo = registro.atendimento.item.protocolo,
                                    dadosJsonServidor = obterRegistroServidorJson(),
                                    versaoBase = registro.versao,
                                    syncSeqServidor = registro.syncSeq
                                )
                            }

                            is ResultadoDaOperacao.DuplicidadeComConteudoDiferente -> {
                                validarIdDoRegistro(resultado.registroDoServidor.atendimento.item.id)
                                registrarConflitoPush(
                                    usuarioDonoId = usuarioDonoId,
                                    idOperacao = idOperacao,
                                    idAtendimento = idAtendimento,
                                    registroServidorJson = obterRegistroServidorJson(),
                                    versaoServidor = resultado.registroDoServidor.versao
                                )
                            }

                            is ResultadoDaOperacao.ConflitoDeVersao -> {
                                validarIdDoRegistro(resultado.registroDoServidor.atendimento.item.id)
                                registrarConflitoPush(
                                    usuarioDonoId = usuarioDonoId,
                                    idOperacao = idOperacao,
                                    idAtendimento = idAtendimento,
                                    registroServidorJson = obterRegistroServidorJson(),
                                    versaoServidor = resultado.versaoAtualDoServidor
                                )
                            }

                            is ResultadoDaOperacao.Rejeitada -> {
                                registrarErroPush(
                                    usuarioDonoId = usuarioDonoId,
                                    idOperacao = idOperacao,
                                    idAtendimento = idAtendimento,
                                    resultado = resultado
                                )
                            }

                            ResultadoDaOperacao.OperacaoReutilizada -> registrarErroPush(
                                usuarioDonoId = usuarioDonoId,
                                idOperacao = idOperacao,
                                idAtendimento = idAtendimento,
                                resultado = resultado
                            )

                            is ResultadoDaOperacao.Desconhecido -> registrarErroPush(
                                usuarioDonoId = usuarioDonoId,
                                idOperacao = idOperacao,
                                idAtendimento = idAtendimento,
                                resultado = resultado
                            )
                        }
                        val insercoes = banco.resultadoPushAplicadoDao().inserir(
                            ResultadoPushAplicadoEntity(
                                usuarioDonoId = usuarioDonoId,
                                idOperacao = idOperacao,
                                idAtendimento = idAtendimento,
                                tipoResultado = tipoResultado,
                                fingerprint = fingerprint,
                                aplicadoEm = System.currentTimeMillis(),
                            ),
                        )
                        check(insercoes > 0L) { "Não foi possível confirmar a aplicação do resultado PUSH." }
                        ResultadoAplicacaoPush.Aplicado
                    }
                }
            }
        } catch (cancelamento: CancellationException) {
            throw cancelamento
        } catch (falha: Exception) {
            ResultadoAplicacaoPush.FalhaDePersistenciaLocal(falha)
        }
    }

    /**
     * Confirma o sucesso de um PUSH.
     *
     * Atualiza o atendimento com os dados retornados pelo servidor
     * e remove a operação concluída da fila, dentro de uma única transação.
     */
    suspend fun confirmarPushBemSucedido(
        usuarioDonoId: Int,
        idOperacao: String,
        idAtendimento: String,
        numeroProtocolo: String?,
        dadosJsonServidor: String,
        versaoBase: Int,
        syncSeqServidor: Long
    ) {
        require(usuarioDonoId > 0) {
            "O ID do usuário proprietário deve ser válido."
        }

        banco.withTransaction {
            // Confere se a operação existe e pertence ao atendimento informado.
            val operacao = operacaoDao.buscarPorId(
                usuarioDonoId = usuarioDonoId,
                idOperacao = idOperacao
            ) ?: error("Operação de sincronização não encontrada.")

            require(
                operacao.entidade == "atendimento" &&
                        operacao.id == idAtendimento
            ) {
                "A operação não corresponde ao atendimento informado."
            }

            // Atualiza o atendimento somente se ainda estiver pendente de envio.
            val atendimentosAtualizados =
                atendimentoDao.confirmarEnvioPendente(
                    usuarioDonoId = usuarioDonoId,
                    idAtendimento = idAtendimento,
                    numeroProtocolo = numeroProtocolo,
                    dadosJson = dadosJsonServidor,
                    versaoBase = versaoBase,
                    syncSeqServidor = syncSeqServidor
                )

            check(atendimentosAtualizados == 1) {
                "Não foi possível confirmar o atendimento pendente."
            }

            // Remove a operação somente depois da atualização bem-sucedida.
            val operacoesRemovidas = operacaoDao.removerPorId(
                usuarioDonoId = usuarioDonoId,
                idOperacao = idOperacao
            )

            check(operacoesRemovidas == 1) {
                "Não foi possível remover a operação concluída."
            }
        }
    }

    /**
     * Registra um conflito identificado durante o PUSH.
     *
     * Preserva o JSON local, armazena separadamente o registro recebido do servidor e atualiza os estados do atendimento e da operação de sincronização.
     *
     * Todas as alterações são realizadas em uma única transação Room.
     */
    suspend fun registrarConflitoPush(
        usuarioDonoId: Int,
        idOperacao: String,
        idAtendimento: String,
        registroServidorJson: String,
        versaoServidor: Int
    ) {
        require(usuarioDonoId > 0) {
            "O ID do usuário proprietário deve ser válido."
        }

        require(idOperacao.isNotBlank()) {
            "O ID da operação não pode estar vazio."
        }

        require(idAtendimento.isNotBlank()) {
            "O ID do atendimento não pode estar vazio."
        }

        require(registroServidorJson.isNotBlank()) {
            "O registro recebido do servidor não pode estar vazio."
        }

        require(versaoServidor >= 0) {
            "A versão do servidor não pode ser negativa."
        }

        banco.withTransaction {

            // 1. Recupera a operação de sincronização.
            val operacao = operacaoDao.buscarPorId(
                usuarioDonoId = usuarioDonoId,
                idOperacao = idOperacao
            ) ?: error("Operação de sincronização não encontrada.")

            // 2. Confere se a operação corresponde ao atendimento.
            require(
                operacao.entidade == "atendimento" &&
                        operacao.id == idAtendimento
            ) {
                "A operação não corresponde ao atendimento informado."
            }

            // 3. Recupera o atendimento local.
            val atendimento = atendimentoDao.buscarPorId(
                usuarioDonoId = usuarioDonoId,
                id = idAtendimento
            ) ?: error("Atendimento local não encontrado.")

            check(atendimento.statusLocal == SyncStatus.PENDENTE_ENVIO) {
                "O atendimento não está pendente de envio."
            }

            // 4. Gera um identificador determinístico para o conflito.
            val identificadorConflito = UUID.nameUUIDFromBytes(
                (
                        "$usuarioDonoId|" +
                                "$idAtendimento|" +
                                "${atendimento.dadosJson}|" +
                                "$registroServidorJson|" +
                                "${atendimento.versaoBase}|" +
                                "$versaoServidor"
                        ).toByteArray(Charsets.UTF_8)
            ).toString()

            // 5. Cria o registro de conflito preservando os dois JSONs.
            val conflito = SyncConflictEntity(
                idConflito = identificadorConflito,
                usuarioDonoId = usuarioDonoId,
                idAtendimento = idAtendimento,
                registroLocalJson = atendimento.dadosJson,
                registroServidorJson = registroServidorJson,
                versaoLocal = atendimento.versaoBase,
                versaoServidor = versaoServidor,
                dataIdentificacao = System.currentTimeMillis()
            )

            // 6. Persiste o conflito.
            banco.syncConflictDao().inserir(conflito)

            // 7. Atualiza o status do atendimento.
            val atendimentosAtualizados =
                atendimentoDao.marcarComoConflito(
                    usuarioDonoId = usuarioDonoId,
                    idAtendimento = idAtendimento
                )

            check(atendimentosAtualizados == 1) {
                "Não foi possível marcar o atendimento como conflito."
            }

            // 8. Atualiza o estado da operação na fila.
            val operacoesAtualizadas = operacaoDao.atualizarEstado(
                usuarioDonoId = usuarioDonoId,
                idOperacao = idOperacao,
                novoEstado = SyncOperationStatus.CONFLITO
            )

            check(operacoesAtualizadas == 1) {
                "Não foi possível atualizar o estado da operação."
            }
        }
    }

    /**
     * Registra uma rejeição ou resultado desconhecido recebido durante o PUSH.
     *
     * Preserva os dados locais, marca o atendimento como ERRO
     * e mantém a operação na fila para diagnóstico e tratamento posterior.
     *
     * Todas as alterações são realizadas em uma única transação Room.
     */
    suspend fun registrarErroPush(
        usuarioDonoId: Int,
        idOperacao: String,
        idAtendimento: String,
        resultado: ResultadoDaOperacao
    ) {
        require(usuarioDonoId > 0) {
            "O ID do usuário proprietário deve ser válido."
        }

        require(idOperacao.isNotBlank()) {
            "O ID da operação não pode estar vazio."
        }

        require(idAtendimento.isNotBlank()) {
            "O ID do atendimento não pode estar vazio."
        }

        // Converte somente resultados de erro em dados persistíveis.
        val dadosErro = when (resultado) {

            is ResultadoDaOperacao.Rejeitada -> {
                check(!(resultado.status == 409 && resultado.codigo == "operacao_reutilizada")) {
                    "409 operacao_reutilizada deve ser classificada como OperacaoReutilizada."
                }
                require(resultado.status in setOf(400, 403, 404, 409, 422)) {
                    "O status HTTP não corresponde a uma rejeição de operação prevista no contrato."
                }
                require(resultado.status != 409 || resultado.codigo == "duplicado") {
                    "409 deve ser classificado como duplicidade, conflito ou operação reutilizada."
                }

                val duplicadoSemRegistroVisivel =
                    resultado.status == 409 && resultado.codigo == "duplicado"

                DadosErroPush(
                    estadoOperacao = if (duplicadoSemRegistroVisivel) {
                        SyncOperationStatus.ERRO
                    } else {
                        SyncOperationStatus.REJEITADA
                    },
                    codigoErro = resultado.codigo,
                    mensagemErro = resultado.mensagem,
                    detalhesErroJson = resultado.erros
                        .takeIf { it.isNotEmpty() }
                        ?.let { JSONObject(it).toString() },
                    httpStatus = resultado.status
                )
            }

            ResultadoDaOperacao.OperacaoReutilizada -> DadosErroPush(
                estadoOperacao = SyncOperationStatus.ERRO,
                codigoErro = "operacao_reutilizada",
                mensagemErro = "A operação de sincronização foi reutilizada indevidamente.",
                detalhesErroJson = null,
                httpStatus = null
            )

            is ResultadoDaOperacao.Desconhecido -> DadosErroPush(
                estadoOperacao = SyncOperationStatus.ERRO,
                codigoErro = resultado.codigo,
                mensagemErro = "O servidor retornou um resultado incompatível com esta versão do aplicativo. Atualize o aplicativo e tente novamente.",
                detalhesErroJson = null,
                httpStatus = null
            )

            else -> error(
                "O resultado informado não corresponde a uma rejeição ou erro desconhecido."
            )
        }

        // Garante que o horário seja registrado uma única vez.
        val dataUltimoErro = System.currentTimeMillis()

        banco.withTransaction {

            // 1. Recupera a operação pertencente ao usuário.
            val operacao = operacaoDao.buscarPorId(
                usuarioDonoId = usuarioDonoId,
                idOperacao = idOperacao
            ) ?: error("Operação de sincronização não encontrada.")

            // 2. Confere se a operação corresponde ao atendimento informado.
            require(
                operacao.entidade == "atendimento" &&
                        operacao.id == idAtendimento
            ) {
                "A operação não corresponde ao atendimento informado."
            }

            // 3. Recupera o atendimento local.
            val atendimento = atendimentoDao.buscarPorId(
                usuarioDonoId = usuarioDonoId,
                id = idAtendimento
            ) ?: error("Atendimento local não encontrado.")

            check(atendimento.statusLocal == SyncStatus.PENDENTE_ENVIO) {
                "O atendimento não está pendente de envio."
            }

            // 4. Marca o atendimento como erro, preservando seus dados.
            val atendimentosAtualizados = atendimentoDao.marcarComoErro(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = idAtendimento
            )

            check(atendimentosAtualizados == 1) {
                "Não foi possível marcar o atendimento como erro."
            }

            // 5. Atualiza o resultado da operação e seus detalhes.
            val operacoesAtualizadas = operacaoDao.atualizarResultadoErro(
                usuarioDonoId = usuarioDonoId,
                idOperacao = idOperacao,
                novoEstado = dadosErro.estadoOperacao,
                codigoErro = dadosErro.codigoErro,
                mensagemErro = dadosErro.mensagemErro,
                detalhesErroJson = dadosErro.detalhesErroJson,
                httpStatus = dadosErro.httpStatus,
                dataUltimoErro = dataUltimoErro
            )

            check(operacoesAtualizadas == 1) {
                "Não foi possível registrar o resultado de erro da operação."
            }
        }
    }

    // ---------------------------------------------------------
    // CONSULTAS
    // ---------------------------------------------------------

    // Retorna um Flow que emite a lista de atendimentos do usuário proprietário.
    fun observarAtendimentos(
        usuarioDonoId: Int
    ): Flow<List<AtendimentoEntity>> {
        return atendimentoDao.listarTodos(usuarioDonoId)
    }

    // Retorna o atendimento específico do usuário proprietário, se existir.
    suspend fun buscarAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String
    ): AtendimentoEntity? {
        return atendimentoDao.buscarPorId(
            usuarioDonoId = usuarioDonoId,
            id = idAtendimento
        )
    }

    // Retorna o atendimento específico do usuário proprietário, se existir.
    fun observarAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Flow<AtendimentoEntity?> {
        return atendimentoDao.observarPorId(
            usuarioDonoId = usuarioDonoId,
            id = idAtendimento
        )
    }

    // ---------------------------------------------------------
    // DADOS RECEBIDOS DO SERVIDOR
    // ---------------------------------------------------------

    /**
     * Insere um atendimento recebido do servidor, se ainda não existir.
     */
    suspend fun inserirAtendimentoDoServidor(
        usuarioDonoId: Int,
        atendimento: AtendimentoEntity
    ): Long {
        exigirProprietarioCorreto(usuarioDonoId, atendimento)

        return atendimentoDao.inserirSeNaoExistir(atendimento)
    }

    /**
     * Atualiza um atendimento recebido do servidor.
     */
    suspend fun atualizarAtendimentoDoServidor(
        usuarioDonoId: Int,
        atendimento: AtendimentoEntity
    ): Int {
        exigirProprietarioCorreto(usuarioDonoId, atendimento)

        return atendimentoDao.atualizarSeSincronizado(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = atendimento.idAtendimento,
            numeroProtocolo = atendimento.numeroProtocolo,
            dadosJson = atendimento.dadosJson,
            origemRegistro = atendimento.origemRegistro,
            versaoBase = atendimento.versaoBase,
            syncSeqServidor = atendimento.syncSeqServidor,
            dataCriacaoLocal = atendimento.dataCriacaoLocal
        )
    }

    /**
     * Aplica uma página completa do PULL em uma única transação Room.
     *
     * Atendimentos, históricos e tombstones são confirmados juntos.
     * Se qualquer operação falhar, toda a página é revertida.
     */
    suspend fun aplicarPaginaCompletaDoPull(
        usuarioDonoId: Int,
        atendimentos: List<AtendimentoEntity>,
        historicos: List<HistoricoEntity>,
        idsRemovidos: List<String>
    ) {
        require(usuarioDonoId > 0) {
            "O ID do usuário proprietário deve ser válido."
        }

        // Valida os atendimentos recebidos.
        atendimentos.forEach { atendimento ->
            exigirProprietarioCorreto(usuarioDonoId, atendimento)

            require(atendimento.idAtendimento.isNotBlank()) {
                "O ID do atendimento não pode estar vazio."
            }

            require(atendimento.versaoBase >= 0) {
                "A versão do atendimento não pode ser negativa."
            }

            require(
                atendimento.syncSeqServidor == null ||
                        atendimento.syncSeqServidor >= 0L
            ) {
                "O sync_seq não pode ser negativo."
            }
        }

        // Valida os eventos de histórico.
        val idsAtendimentosDaPagina =
            atendimentos.map { it.idAtendimento }.toSet()

        historicos.forEach { evento ->
            require(evento.usuarioDonoId == usuarioDonoId) {
                "O evento de histórico não pertence ao usuário informado."
            }

            require(evento.idHistorico > 0L) {
                "O ID do histórico deve ser válido."
            }

            require(evento.idAtendimento.isNotBlank()) {
                "O ID do atendimento do histórico não pode estar vazio."
            }

            require(evento.idAtendimento in idsAtendimentosDaPagina) {
                "O histórico pertence a um atendimento que não está na página."
            }
        }

        // Valida os tombstones.
        idsRemovidos.forEach { id ->
            require(id.isNotBlank()) {
                "O ID do atendimento removido não pode estar vazio."
            }
        }

        // A página inteira é aplicada dentro de uma única transação.
        banco.withTransaction {

            val historicoDao = banco.historicoDao()

            // 1. Aplica atendimentos novos ou atualizados.
            atendimentos.forEach { atendimento ->
                val atendimentoServidor = atendimento.copy(
                    origemRegistro = OrigemRegistro.SERVIDOR,
                    statusLocal = SyncStatus.SINCRONIZADO
                )

                atendimentoDao.inserirSeNaoExistir(
                    atendimentoServidor
                )

                atendimentoDao.atualizarSeSincronizado(
                    usuarioDonoId = usuarioDonoId,
                    idAtendimento = atendimentoServidor.idAtendimento,
                    numeroProtocolo = atendimentoServidor.numeroProtocolo,
                    dadosJson = atendimentoServidor.dadosJson,
                    origemRegistro = atendimentoServidor.origemRegistro,
                    versaoBase = atendimentoServidor.versaoBase,
                    syncSeqServidor = atendimentoServidor.syncSeqServidor,
                    dataCriacaoLocal = atendimentoServidor.dataCriacaoLocal
                )
            }

            // 2. Aplica o histórico, ignorando eventos duplicados.
            if (historicos.isNotEmpty()) {
                historicoDao.inserirTodos(historicos)
            }

            // 3. Aplica os tombstones.
            // Somente registros sincronizados são removidos.
            idsRemovidos.forEach { idAtendimento ->
                atendimentoDao.excluirSeSincronizado(
                    usuarioDonoId = usuarioDonoId,
                    idAtendimento = idAtendimento
                )
            }
        }
    }

    /**
     * Mantém compatibilidade com a aplicação de páginas
     * que contêm somente atendimentos e históricos.
     */
    suspend fun aplicarPaginaDoPull(
        usuarioDonoId: Int,
        atendimentos: List<AtendimentoEntity>,
        historicos: List<HistoricoEntity>
    ) {
        aplicarPaginaCompletaDoPull(
            usuarioDonoId = usuarioDonoId,
            atendimentos = atendimentos,
            historicos = historicos,
            idsRemovidos = emptyList()
        )
    }

    /**
     * Mantém compatibilidade com a aplicação individual de tombstones.
     */
    suspend fun aplicarRemocaoDoPull(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Int {
        require(usuarioDonoId > 0) {
            "O ID do usuário proprietário deve ser válido."
        }

        require(idAtendimento.isNotBlank()) {
            "O ID do atendimento não pode estar vazio."
        }

        return banco.withTransaction {
            atendimentoDao.excluirSeSincronizado(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = idAtendimento
            )
        }
    }

    /**
     * Reconcilia os atendimentos locais após uma resincronização completa.
     *
     * Remove somente atendimentos sincronizados que não foram
     * encontrados em nenhuma página do PULL.
     *
     * Registros pendentes, em conflito e com erro são preservados.
     */
    suspend fun reconciliarResincronizacaoCompleta(
        usuarioDonoId: Int,
        idsEncontradosNoServidor: Set<String>
    ): Int {
        require(usuarioDonoId > 0) {
            "O ID do usuário proprietário deve ser válido."
        }

        require(idsEncontradosNoServidor.none { it.isBlank() }) {
            "A lista contém IDs de atendimentos inválidos."
        }

        // Reconcilia os atendimentos locais após uma resincronização completa.
        return banco.withTransaction {
            val idsLocaisSincronizados =
                atendimentoDao.listarIdsSincronizados(usuarioDonoId)

            val idsParaRemover = idsLocaisSincronizados.filterNot {
                it in idsEncontradosNoServidor
            }

            var quantidadeRemovida = 0

            idsParaRemover.forEach { idAtendimento ->
                quantidadeRemovida +=
                    atendimentoDao.excluirSeSincronizado(
                        usuarioDonoId = usuarioDonoId,
                        idAtendimento = idAtendimento
                    )
            }

            quantidadeRemovida
        }
    }

    // ---------------------------------------------------------
    // EXCLUSÕES CONTROLADAS
    // ---------------------------------------------------------

    // Exclui um atendimento somente quando ele está sincronizado,
    // não possui operação pendente e não possui conflito.
    suspend fun excluirAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Int {

        require(usuarioDonoId > 0) {
            "O ID do usuário proprietário deve ser válido."
        }

        return banco.withTransaction {

            val atendimento = atendimentoDao.buscarPorId(
                usuarioDonoId = usuarioDonoId,
                id = idAtendimento
            ) ?: return@withTransaction 0

            check(atendimento.statusLocal == SyncStatus.SINCRONIZADO) {
                "Não é possível excluir: o atendimento ainda não está sincronizado."
            }

            val operacoesPendentes = operacaoDao.contarOperacoesDoAtendimento(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = idAtendimento
            )

            check(operacoesPendentes == 0) {
                "Não é possível excluir: existe uma operação de sincronização associada."
            }

            val conflitos = banco.syncConflictDao()
                .contarConflitosDoAtendimento(
                    usuarioDonoId = usuarioDonoId,
                    idAtendimento = idAtendimento
                )

            check(conflitos == 0) {
                "Não é possível excluir: o atendimento possui conflito de sincronização."
            }

            val removidos = atendimentoDao.excluirSeSincronizado(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = idAtendimento
            )
            check(removidos == 1) { "Não é possível excluir: existem dados locais pendentes." }
            removidos
        }
    }

    // Exclui todos os atendimentos somente quando todos estiverem sincronizados e não houver operações ou conflitos associados.
    suspend fun excluirAtendimentosDoUsuario(
        usuarioDonoId: Int
    ): Int {

        // Valida se o ID do usuário proprietário é válido.
        require(usuarioDonoId > 0) {
            "O ID do usuário proprietário deve ser válido."
        }

        return banco.withTransaction { // Inicia uma transação para garantir consistência durante a exclusão.

            // Verifica se existem atendimentos não sincronizados para o usuário.
            val naoSincronizados =
                atendimentoDao.contarAtendimentosNaoSincronizados(usuarioDonoId)

            // Se houver atendimentos não sincronizados, lança uma exceção com uma mensagem apropriada.
            check(naoSincronizados == 0) {
                "Não é possível excluir todos: existem atendimentos não sincronizados."
            }

            // Verifica se existem operações de sincronização pendentes para o usuário.
            val operacoes =
                operacaoDao.contarOperacoesDeAtendimentoDoUsuario(usuarioDonoId)

            // Se houver operações pendentes, lança uma exceção com uma mensagem apropriada.
            check(operacoes == 0) {
                "Não é possível excluir todos: existem operações de sincronização pendentes."
            }

            // Verifica se existem conflitos de sincronização para o usuário.
            val conflitos = banco.syncConflictDao()
                .contarConflitosDoUsuario(usuarioDonoId)

            // Se houver conflitos, lança uma exceção com uma mensagem apropriada.
            check(conflitos == 0) {
                "Não é possível excluir todos: existem conflitos de sincronização."
            }

            val ids = atendimentoDao.listarIdsSincronizados(usuarioDonoId)
            val removidos = ids.sumOf { atendimentoDao.excluirSeSincronizado(usuarioDonoId, it) }
            check(removidos == ids.size) {
                "Não é possível excluir todos: existem atendimentos com dados locais pendentes."
            }
            removidos
        }
    }

    // ---------------------------------------------------------
    // VALIDAÇÃO DE PROPRIEDADE
    // ---------------------------------------------------------

    // Verifica se o atendimento pertence ao usuário proprietário correto, lançando uma exceção se não for o caso.
    private fun exigirProprietarioCorreto(
        usuarioDonoId: Int,
        atendimento: AtendimentoEntity
    ) {
        require(usuarioDonoId > 0) {
            "O ID do usuário proprietário deve ser válido."
        }

        require(atendimento.usuarioDonoId == usuarioDonoId) {
            "O atendimento não pertence ao usuário informado."
        }
    }

    // Data e hora em formato ISO 8601, em UTC.
    private fun dataAtualIso8601(): String {
        return SimpleDateFormat(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            Locale.US
        ).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }.format(Date())
    }
}
