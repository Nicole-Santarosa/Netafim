package com.example.netafim.data.repository

import com.example.netafim.data.sync.SyncOperationDao
import com.example.netafim.data.sync.SyncOperationEntity

class SyncOperationRepository(
    private val syncOperationDao: SyncOperationDao
) {

    /**
     * Registra uma nova operação na fila de sincronização.
     */
    suspend fun registrarOperacao(operacao: SyncOperationEntity) {
        require(operacao.usuarioDonoId > 0) {
            "O ID do usuário deve ser maior que zero."
        }

        require(operacao.idOperacao.isNotBlank()) {
            "O ID da operação não pode ser vazio."
        }

        syncOperationDao.inserir(operacao)
    }

    /**
     * Busca uma operação pelo usuário proprietário e pelo ID da operação.
     */
    suspend fun buscarOperacao(
        usuarioDonoId: Int,
        idOperacao: String
    ): SyncOperationEntity? {
        validarUsuario(usuarioDonoId)
        validarIdOperacao(idOperacao)

        return syncOperationDao.buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = idOperacao
        )
    }

    /**
     * Lista as operações de determinado estado pertencentes ao usuário.
     * A ordenação FIFO é realizada pelo DAO.
     */
    suspend fun listarOperacoesPorEstado(
        usuarioDonoId: Int,
        estado: String
    ): List<SyncOperationEntity> {
        validarUsuario(usuarioDonoId)

        require(estado.isNotBlank()) {
            "O estado da operação não pode ser vazio."
        }

        return syncOperationDao.listarPorEstado(
            usuarioDonoId = usuarioDonoId,
            estado = estado
        )
    }

    /**
     * Incrementa a quantidade de tentativas de uma operação.
     * Retorna true quando uma operação foi encontrada e atualizada.
     */
    suspend fun incrementarTentativas(
        usuarioDonoId: Int,
        idOperacao: String
    ): Boolean {
        validarUsuario(usuarioDonoId)
        validarIdOperacao(idOperacao)

        return syncOperationDao.incrementarTentativas(
            usuarioDonoId = usuarioDonoId,
            idOperacao = idOperacao
        ) > 0
    }

    /**
     * Atualiza o estado de uma operação.
     * Retorna true quando uma operação foi encontrada e atualizada.
     */
    suspend fun atualizarEstado(
        usuarioDonoId: Int,
        idOperacao: String,
        novoEstado: String
    ): Boolean {
        validarUsuario(usuarioDonoId)
        validarIdOperacao(idOperacao)

        require(novoEstado.isNotBlank()) {
            "O novo estado não pode ser vazio."
        }

        return syncOperationDao.atualizarEstado(
            usuarioDonoId = usuarioDonoId,
            idOperacao = idOperacao,
            novoEstado = novoEstado
        ) > 0
    }

    /**
     * Remove uma operação após a confirmação de que o resultado
     * da sincronização foi persistido localmente.
     */
    suspend fun removerAposConfirmacaoPersistida(
        usuarioDonoId: Int,
        idOperacao: String
    ): Boolean {
        validarUsuario(usuarioDonoId)
        validarIdOperacao(idOperacao)

        return syncOperationDao.removerPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = idOperacao
        ) > 0
    }

    /**
     * Conta todas as operações pertencentes ao usuário.
     */
    suspend fun contarOperacoes(usuarioDonoId: Int): Int {
        validarUsuario(usuarioDonoId)

        return syncOperationDao.contarOperacoes(usuarioDonoId)
    }

    private fun validarUsuario(usuarioDonoId: Int) {
        require(usuarioDonoId > 0) {
            "O ID do usuário deve ser maior que zero."
        }
    }

    private fun validarIdOperacao(idOperacao: String) {
        require(idOperacao.isNotBlank()) {
            "O ID da operação não pode ser vazio."
        }
    }
}
