package com.example.netafim.data.sync

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncOperationDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun inserir(operacao: SyncOperationEntity)

    // Um erro de evidência bloqueia as operações posteriores do mesmo atendimento; a própria
    // evidência mais antiga permanece elegível para envio. Finalizar exige confirmação de todas.
    @Query("""
        SELECT operacao.* FROM OPERACAO_SYNC AS operacao
        WHERE operacao.usuarioDonoId = :usuarioDonoId
        AND operacao.estado = :estado
        AND (
            operacao.idAtendimento IS NULL
            OR NOT EXISTS (
                SELECT 1 FROM EVIDENCIA_SYNC AS evidencia
                LEFT JOIN OPERACAO_SYNC AS registro
                    ON registro.usuarioDonoId = evidencia.usuarioDonoId
                    AND registro.idOperacao = evidencia.idOperacaoRegistro
                WHERE evidencia.usuarioDonoId = operacao.usuarioDonoId
                AND evidencia.idAtendimento = operacao.idAtendimento
                AND evidencia.registroConfirmadoNoServidor = 0
                AND evidencia.idOperacaoRegistro != operacao.idOperacao
                AND (
                    (operacao.entidade = 'relatorio' AND operacao.tipo = 'finalizar_relatorio')
                    OR (registro.rowid IS NOT NULL AND registro.rowid < operacao.rowid)
                )
            )
        )
        ORDER BY operacao.rowid ASC
    """)
    suspend fun listarPorEstado(
        usuarioDonoId: Int,
        estado: String
    ): List<SyncOperationEntity>

    @Query("""
        SELECT * FROM OPERACAO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND idOperacao = :idOperacao
        LIMIT 1
    """)
    suspend fun buscarPorId(
        usuarioDonoId: Int,
        idOperacao: String
    ): SyncOperationEntity?

    @Query("""
        SELECT * FROM OPERACAO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND entidade = 'atendimento'
        AND id = :idAtendimento
        ORDER BY rowid ASC
    """)
    suspend fun listarDoAtendimento(usuarioDonoId: Int, idAtendimento: String): List<SyncOperationEntity>

    @Query("""
        SELECT * FROM OPERACAO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND entidade = 'atendimento'
        AND id = :idAtendimento
        AND tipo = 'criar'
        ORDER BY rowid ASC
        LIMIT 1
    """)
    fun observarCriacaoDeAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String,
    ): Flow<SyncOperationEntity?>

    // O detalhe acompanha metadados de rejeições sem expor operações de outro usuário.
    @Query("""
        SELECT * FROM OPERACAO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND entidade = 'atendimento'
        AND id = :idAtendimento
        AND estado IN ('rejeitado', 'erro')
        ORDER BY rowid DESC
        LIMIT 1
    """)
    fun observarUltimaOperacaoComErro(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Flow<SyncOperationEntity?>

    @Query("""
        SELECT * FROM OPERACAO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND entidade = 'atendimento'
        AND id = :idAtendimento
        AND estado = 'conflito'
        ORDER BY rowid DESC
        LIMIT 1
    """)
    fun observarUltimaOperacaoEmConflito(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Flow<SyncOperationEntity?>

    // Só substitui o payload enquanto a operação ainda aguarda envio.
    @Query("""
        UPDATE OPERACAO_SYNC
        SET campos = :campos, versaoBase = :versaoBase
        WHERE usuarioDonoId = :usuarioDonoId
        AND idOperacao = :idOperacao
        AND estado = 'pendente'
    """)
    suspend fun atualizarPayloadPendente(
        usuarioDonoId: Int,
        idOperacao: String,
        campos: String,
        versaoBase: Int?
    ): Int
    // Atualiza a mesma operação de criação e só a reativa após uma correção explícita. Algumas
    // criações antigas não tinham idAtendimento preenchido; entidade + id ainda identificam o vínculo.
    @Query("""
        UPDATE OPERACAO_SYNC
        SET campos = :campos,
            estado = :estadoPendente,
            codigoErro = NULL,
            mensagemErro = NULL,
            detalhesErroJson = NULL,
            httpStatus = NULL,
            dataUltimoErro = NULL
        WHERE usuarioDonoId = :usuarioDonoId
        AND idOperacao = :idOperacao
        AND entidade = 'atendimento'
        AND id = :idAtendimento
        AND (idAtendimento IS NULL OR idAtendimento = :idAtendimento)
        AND tipo = 'criar'
        AND estado = :estadoAtual
        AND :estadoAtual IN ('pendente', 'rejeitado', 'erro')
    """)
    suspend fun reativarCriacaoComPayload(
        usuarioDonoId: Int,
        idOperacao: String,
        idAtendimento: String,
        campos: String,
        estadoAtual: String,
        estadoPendente: String
    ): Int
    @Query("""
        UPDATE OPERACAO_SYNC
        SET estado = :novoEstado
        WHERE usuarioDonoId = :usuarioDonoId
        AND idOperacao = :idOperacao
    """)
    suspend fun atualizarEstado(
        usuarioDonoId: Int,
        idOperacao: String,
        novoEstado: String
    ): Int

    // A transição condicional evita reabrir uma operação que já terminou enquanto uma resposta antiga chega.
    @Query("""
        UPDATE OPERACAO_SYNC
        SET estado = :novoEstado
        WHERE usuarioDonoId = :usuarioDonoId
        AND idOperacao = :idOperacao
        AND estado = :estadoAtual
    """)
    suspend fun atualizarEstadoSeAtual(
        usuarioDonoId: Int,
        idOperacao: String,
        estadoAtual: String,
        novoEstado: String
    ): Int

    // A tentativa só é contada quando a operação ainda está sendo processada e será reencaminhada.
    @Query("""
        UPDATE OPERACAO_SYNC
        SET estado = :pendente, tentativas = tentativas + 1
        WHERE usuarioDonoId = :usuarioDonoId
        AND idOperacao = :idOperacao
        AND estado = :emProcessamento
    """)
    suspend fun devolverParaPendente(
        usuarioDonoId: Int,
        idOperacao: String,
        emProcessamento: String,
        pendente: String
    ): Int

    // Salva o estado e os metadados de erro sem remover a operação da fila.
    @Query("""
        UPDATE OPERACAO_SYNC
        SET
            estado = :novoEstado,
            codigoErro = :codigoErro,
            mensagemErro = :mensagemErro,
            detalhesErroJson = :detalhesErroJson,
            httpStatus = :httpStatus,
            dataUltimoErro = :dataUltimoErro
        WHERE usuarioDonoId = :usuarioDonoId
        AND idOperacao = :idOperacao
    """)
    suspend fun atualizarResultadoErro(
        usuarioDonoId: Int,
        idOperacao: String,
        novoEstado: String,
        codigoErro: String?,
        mensagemErro: String?,
        detalhesErroJson: String?,
        httpStatus: Int?,
        dataUltimoErro: Long
    ): Int

    @Query("""
        UPDATE OPERACAO_SYNC
        SET estado = :estadoErro,
            codigoErro = :codigoErro,
            mensagemErro = :mensagemErro,
            detalhesErroJson = :detalhesErroJson,
            httpStatus = NULL,
            dataUltimoErro = :dataUltimoErro
        WHERE usuarioDonoId = :usuarioDonoId
        AND idOperacao = :idOperacao
        AND estado = :estadoPendente
    """)
    suspend fun registrarDataAberturaIndisponivel(
        usuarioDonoId: Int,
        idOperacao: String,
        codigoErro: String,
        mensagemErro: String,
        detalhesErroJson: String,
        dataUltimoErro: Long,
        estadoPendente: String,
        estadoErro: String,
    ): Int

    @Query("""
        UPDATE OPERACAO_SYNC
        SET tentativas = tentativas + 1
        WHERE usuarioDonoId = :usuarioDonoId
        AND idOperacao = :idOperacao
    """)
    suspend fun incrementarTentativas(
        usuarioDonoId: Int,
        idOperacao: String
    ): Int

    @Query("""
        DELETE FROM OPERACAO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND idOperacao = :idOperacao
    """)
    suspend fun removerPorId(
        usuarioDonoId: Int,
        idOperacao: String
    ): Int

    @Query("""
        SELECT COUNT(*) FROM OPERACAO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
    """)
    suspend fun contarOperacoes(
        usuarioDonoId: Int
    ): Int

    // Verifica se existe operação de sincronização associada a um atendimento específico.
    @Query("""
        SELECT COUNT(*) FROM OPERACAO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND entidade = 'atendimento'
        AND id = :idAtendimento
    """)
    suspend fun contarOperacoesDoAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Int

    // Conta todas as operações de atendimento do usuário.
    @Query("""
        SELECT COUNT(*) FROM OPERACAO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND entidade = 'atendimento'
    """)
    suspend fun contarOperacoesDeAtendimentoDoUsuario(
        usuarioDonoId: Int
    ): Int
}
