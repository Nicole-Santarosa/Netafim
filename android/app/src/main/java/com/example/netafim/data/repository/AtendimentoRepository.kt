package com.example.netafim.data.repository

import androidx.room.withTransaction
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.local.AtendimentoEntity
import com.example.netafim.data.local.SyncStatus
import com.example.netafim.data.local.OrigemRegistro
import com.example.netafim.data.local.HistoricoEntity
import com.example.netafim.data.sync.SyncOperationEntity
import com.example.netafim.data.sync.SyncOperationStatus
import com.example.netafim.data.sync.SyncConflictEntity
import com.example.netafim.data.sync.ResultadoPushAplicadoEntity
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.CancellationException
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import com.example.netafim.core.modelo.ResultadoDaOperacao
import com.example.netafim.core.modelo.ResultadoAplicacaoPush
import org.json.JSONObject

// Camada intermediária entre o aplicativo e o banco de dados local.
class AtendimentoRepository(
    // O banco de dados local do aplicativo.
    private val banco: NetafimDatabase
) {

    private val atendimentoDao = banco.atendimentoDao() // O DAO para operações de atendimento.

    private val operacaoDao = banco.syncOperationDao() // O DAO para operações de sincronização.

    private data class DadosErroPush(
        val estadoOperacao: String,
        val codigoErro: String?,
        val mensagemErro: String,
        val detalhesErroJson: String?,
        val httpStatus: Int?
    )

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
                val resultadoAnterior = banco.resultadoPushAplicadoDao().buscar(usuarioDonoId, idOperacao)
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

            atendimentoDao.excluirPorId(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = idAtendimento
            )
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

            atendimentoDao.excluirTodosDoUsuario(usuarioDonoId) // Exclui todos os atendimentos do usuário, já que todas as condições foram atendidas.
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
