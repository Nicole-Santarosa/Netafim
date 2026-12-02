package com.example.netafim.data.repository

import androidx.room.withTransaction
import com.example.netafim.data.local.EvidenciaSyncEntity
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.sync.EvidenciaUploadStatus
import com.example.netafim.data.sync.SyncEntityType
import com.example.netafim.data.sync.SyncOperationEntity
import com.example.netafim.data.sync.SyncOperationType
import com.example.netafim.data.sync.SyncOperationStatus

/**
 * Persiste o registro remoto da evidência e o upload do arquivo como etapas independentes.
 */
class EvidenciaSyncRepository(
    private val banco: NetafimDatabase
) {

    private val evidenciaDao = banco.evidenciaSyncDao()
    private val operacaoDao = banco.syncOperationDao()

    /** Insere os metadados locais e sua operação de registro na mesma transação. */
    suspend fun registrarLocalmente(
        evidencia: EvidenciaSyncEntity,
        operacaoRegistro: SyncOperationEntity
    ) {
        require(evidencia.usuarioDonoId > 0) {
            "O ID do usuário proprietário deve ser válido."
        }
        require(evidencia.idAtendimento.isNotBlank() && evidencia.idEvidencia.isNotBlank()) {
            "Os identificadores do atendimento e da evidência não podem ser vazios."
        }
        require(evidencia.metadadosJson.isNotBlank()) {
            "Os metadados da evidência não podem ser vazios."
        }
        require(operacaoRegistro.usuarioDonoId == evidencia.usuarioDonoId) {
            "A operação de registro deve pertencer ao mesmo usuário da evidência."
        }
        require(operacaoRegistro.idAtendimento == evidencia.idAtendimento) {
            "A operação deve apontar para o atendimento da evidência."
        }
        require(
            operacaoRegistro.entidade == SyncEntityType.EVIDENCIA &&
                operacaoRegistro.tipo == SyncOperationType.CRIAR &&
                operacaoRegistro.id == evidencia.idEvidencia &&
                operacaoRegistro.idOperacao == evidencia.idOperacaoRegistro
        ) {
            "A operação deve registrar os metadados desta evidência."
        }

        banco.withTransaction {
            evidenciaDao.inserir(evidencia)
            operacaoDao.inserir(operacaoRegistro)
        }
    }

    /**
     * Mantém a evidência pendente e bloqueia operações posteriores do atendimento quando o
     * registro é recusado ou entra em conflito. O estado terminal evita retry automático.
     */
    suspend fun registrarFalhaRegistroMetadados(
        usuarioDonoId: Int,
        idOperacaoRegistro: String,
        novoEstado: String
    ): Boolean {
        require(usuarioDonoId > 0 && idOperacaoRegistro.isNotBlank()) {
            "O usuário e a operação de registro devem ser válidos."
        }
        require(
            novoEstado in setOf(
                SyncOperationStatus.CONFLITO,
                SyncOperationStatus.REJEITADA,
                SyncOperationStatus.ERRO
            )
        ) {
            "O estado deve representar uma falha sem retry automático."
        }
        return banco.withTransaction {
            val operacao = operacaoDao.buscarPorId(usuarioDonoId, idOperacaoRegistro)
                ?: return@withTransaction false
            check(
                operacao.entidade == SyncEntityType.EVIDENCIA &&
                    operacao.tipo == SyncOperationType.CRIAR &&
                    !operacao.idAtendimento.isNullOrBlank()
            ) {
                "A operação não registra metadados de evidência."
            }
            val evidencia = evidenciaDao.buscarPorId(usuarioDonoId, operacao.id)
                ?: error("A evidência local da operação não foi encontrada.")
            check(evidencia.idOperacaoRegistro == idOperacaoRegistro) {
                "A operação não corresponde à evidência local."
            }
            val atualizadas = operacaoDao.atualizarEstado(
                usuarioDonoId,
                idOperacaoRegistro,
                novoEstado
            )
            check(atualizadas == 1) {
                "Não foi possível preservar a falha do registro de evidência."
            }
            true
        }
    }

    /**
     * Confirma após validar 201 com o mesmo ID e metadados, ou 200 idempotente com conteúdo igual.
     * A camada de comunicação valida a resposta; o status HTTP não é interpretado aqui.
     */
    suspend fun confirmarRegistroNoServidor(
        usuarioDonoId: Int,
        idOperacaoRegistro: String,
        idEvidenciaConfirmado: String,
        registroServidorJson: String
    ): Boolean {
        require(usuarioDonoId > 0) {
            "O ID do usuário proprietário deve ser válido."
        }
        require(idOperacaoRegistro.isNotBlank() && idEvidenciaConfirmado.isNotBlank()) {
            "Os identificadores da operação e da evidência não podem ser vazios."
        }
        require(registroServidorJson.isNotBlank()) {
            "A confirmação deve preservar o registro retornado pelo servidor."
        }

        return banco.withTransaction {
            val operacao = operacaoDao.buscarPorId(usuarioDonoId, idOperacaoRegistro)
                ?: return@withTransaction false

            check(
                operacao.entidade == SyncEntityType.EVIDENCIA &&
                    operacao.tipo == SyncOperationType.CRIAR &&
                    operacao.id == idEvidenciaConfirmado
            ) {
                "A resposta precisa confirmar o mesmo registro de evidência enviado."
            }

            val evidencia = evidenciaDao.buscarPorId(usuarioDonoId, idEvidenciaConfirmado)
                ?: error("A evidência local da operação não foi encontrada.")
            check(evidencia.idOperacaoRegistro == idOperacaoRegistro) {
                "A operação não corresponde à evidência local."
            }

            val atualizadas = evidenciaDao.confirmarRegistroNoServidor(
                usuarioDonoId = usuarioDonoId,
                idEvidencia = idEvidenciaConfirmado,
                idOperacaoRegistro = idOperacaoRegistro,
                registroServidorJson = registroServidorJson
            )
            check(atualizadas == 1) {
                "Não foi possível persistir a confirmação do registro da evidência."
            }

            val removidas = operacaoDao.removerPorId(usuarioDonoId, idOperacaoRegistro)
            check(removidas == 1) {
                "Não foi possível remover a operação de registro confirmada."
            }
            true
        }
    }

    /**
     * Enfileira a finalização com o atendimento associado. A consulta da fila a mantém bloqueada
     * enquanto houver metadados de evidência sem confirmação do servidor.
     */
    suspend fun agendarFinalizacaoRelatorio(operacao: SyncOperationEntity) {
        require(operacao.usuarioDonoId > 0 && operacao.id.isNotBlank()) {
            "O usuário e o relatório da operação devem ser válidos."
        }
        require(!operacao.idAtendimento.isNullOrBlank()) {
            "A finalização precisa identificar o atendimento do relatório."
        }
        require(
            operacao.entidade == SyncEntityType.RELATORIO &&
                operacao.tipo == SyncOperationType.FINALIZAR_RELATORIO
        ) {
            "A operação deve finalizar um relatório."
        }
        operacaoDao.inserir(operacao)
    }

    /**
     * Registra o sucesso somente após HTTP 200 validado pela camada de comunicação. Não altera
     * status nem tentativas do upload da evidência.
     */
    suspend fun confirmarFinalizacaoRelatorio(
        usuarioDonoId: Int,
        idOperacaoFinalizacao: String
    ): Boolean {
        require(usuarioDonoId > 0 && idOperacaoFinalizacao.isNotBlank()) {
            "O usuário e a operação de finalização devem ser válidos."
        }
        return banco.withTransaction {
            val operacao = operacaoDao.buscarPorId(usuarioDonoId, idOperacaoFinalizacao)
                ?: return@withTransaction false
            check(
                operacao.entidade == SyncEntityType.RELATORIO &&
                    operacao.tipo == SyncOperationType.FINALIZAR_RELATORIO &&
                    !operacao.idAtendimento.isNullOrBlank()
            ) {
                "A operação informada não finaliza um relatório válido."
            }
            check(
                evidenciaDao.contarRegistrosNaoConfirmados(
                    usuarioDonoId,
                    operacao.idAtendimento
                ) == 0
            ) {
                "Não é possível concluir com metadados de evidência pendentes."
            }
            val removidas = operacaoDao.removerPorId(usuarioDonoId, idOperacaoFinalizacao)
            check(removidas == 1) {
                "Não foi possível remover a finalização confirmada."
            }
            true
        }
    }

    /**
     * Zero pendências significa que todo metadado local foi confirmado. O estado do arquivo não
     * participa dessa regra.
     */
    suspend fun podeFinalizarRelatorio(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Boolean {
        validarConsulta(usuarioDonoId, idAtendimento)
        return evidenciaDao.contarRegistrosNaoConfirmados(usuarioDonoId, idAtendimento) == 0
    }

    /** Inicia uma tentativa de upload somente depois da confirmação dos metadados. */
    suspend fun iniciarUpload(
        usuarioDonoId: Int,
        idEvidencia: String
    ): Boolean {
        require(usuarioDonoId > 0 && idEvidencia.isNotBlank()) {
            "O usuário e a evidência devem ser válidos."
        }
        return evidenciaDao.iniciarUpload(usuarioDonoId, idEvidencia) == 1
    }

    /** Atualiza somente o status do upload; as tentativas existentes permanecem intactas. */
    suspend fun atualizarStatusUpload(
        usuarioDonoId: Int,
        idEvidencia: String,
        novoStatus: String
    ): Boolean {
        require(usuarioDonoId > 0 && idEvidencia.isNotBlank()) {
            "O usuário e a evidência devem ser válidos."
        }
        require(novoStatus in setOf(
            EvidenciaUploadStatus.PENDENTE,
            EvidenciaUploadStatus.EM_PROCESSAMENTO,
            EvidenciaUploadStatus.ENVIADO,
            EvidenciaUploadStatus.ERRO
        )) {
            "O status do upload não é reconhecido."
        }
        return evidenciaDao.atualizarStatusUpload(
            usuarioDonoId = usuarioDonoId,
            idEvidencia = idEvidencia,
            statusUpload = novoStatus
        ) == 1
    }

    suspend fun obterEvidenciasDoAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String
    ): List<EvidenciaSyncEntity> {
        validarConsulta(usuarioDonoId, idAtendimento)
        return evidenciaDao.listarPorAtendimento(usuarioDonoId, idAtendimento)
    }

    private fun validarConsulta(usuarioDonoId: Int, idAtendimento: String) {
        require(usuarioDonoId > 0) {
            "O ID do usuário proprietário deve ser válido."
        }
        require(idAtendimento.isNotBlank()) {
            "O ID do atendimento não pode ser vazio."
        }
    }
}
