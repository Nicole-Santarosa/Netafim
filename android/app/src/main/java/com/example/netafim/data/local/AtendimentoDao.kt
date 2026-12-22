package com.example.netafim.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

// Camada responsável pelas operações de acesso aos atendimentos locais.
@Dao
interface AtendimentoDao {

    // ---------------------------------------------------------
    // GRAVAÇÕES REALIZADAS LOCALMENTE
    // ---------------------------------------------------------

    // Salva um atendimento criado ou editado pelo usuário.
    // A chave composta impede afetar a cópia de outro usuário.
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun salvarLocalmente(atendimento: AtendimentoEntity)

    // Atualiza uma cópia já localizada pela chave composta do usuário e do atendimento.
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun atualizarLocalmente(atendimento: AtendimentoEntity): Long

    // ---------------------------------------------------------
    // CONSULTAS
    // ---------------------------------------------------------

    // Observa somente os atendimentos pertencentes ao usuário informado.
    @Query("""
        SELECT * FROM ATENDIMENTO_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        ORDER BY dataCriacaoLocal DESC
    """)
    fun listarTodos(usuarioDonoId: Int): Flow<List<AtendimentoEntity>>

    // Busca um atendimento específico dentro da cópia do usuário.
    @Query("""
        SELECT * FROM ATENDIMENTO_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :id
        LIMIT 1
    """)
    suspend fun buscarPorId(
        usuarioDonoId: Int,
        id: String
    ): AtendimentoEntity?

    // Observa um atendimento específico do usuário.
    @Query("""
        SELECT * FROM ATENDIMENTO_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :id
        LIMIT 1
    """)
    fun observarPorId(
        usuarioDonoId: Int,
        id: String
    ): Flow<AtendimentoEntity?>

    /**
     * Retorna os IDs dos atendimentos sincronizados
     * pertencentes ao usuário informado.
     *
     * Utilizado na reconciliação de uma resincronização completa.
     */
    @Query("""
        SELECT idAtendimento
        FROM ATENDIMENTO_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND statusLocal = 'sincronizado'
    """)
    suspend fun listarIdsSincronizados(
        usuarioDonoId: Int
    ): List<String>

    // ---------------------------------------------------------
    // DADOS RECEBIDOS DO SERVIDOR
    // ---------------------------------------------------------

    // Insere um atendimento recebido do servidor somente se ele
    // ainda não existir para aquele usuário.
    // IGNORE evita substituir uma edição local existente.
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun inserirSeNaoExistir(atendimento: AtendimentoEntity): Long

    // Atualiza os dados recebidos do servidor somente quando:
    // 1. O atendimento pertence ao usuário informado.
    // 2. O registro local está sincronizado.
    // 3. A versão recebida OU o sync_seq recebido é mais recente.
    //
    // Registros pendentes, em conflito ou com erro não são sobrescritos.
    @Query("""
        UPDATE ATENDIMENTO_LOCAL
        SET
            numeroProtocolo = :numeroProtocolo,
            dadosJson = :dadosJson,
            origemRegistro = :origemRegistro,
            statusLocal = 'sincronizado',
            versaoBase = :versaoBase,
            syncSeqServidor = :syncSeqServidor,
            dataCriacaoLocal = :dataCriacaoLocal
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        AND statusLocal = 'sincronizado'
        AND (
            versaoBase < :versaoBase
            OR COALESCE(syncSeqServidor, 0) < COALESCE(:syncSeqServidor, 0)
        )
    """)
    suspend fun atualizarSeSincronizado(
        usuarioDonoId: Int,
        idAtendimento: String,
        numeroProtocolo: String?,
        dadosJson: String,
        origemRegistro: String,
        versaoBase: Int,
        syncSeqServidor: Long?,
        dataCriacaoLocal: Long
    ): Int

    // Confirma o sucesso do PUSH para um atendimento pendente.
    // Atualiza somente a cópia pertencente ao usuário informado e que ainda esteja com status PENDENTE_ENVIO.
    @Query("""
        UPDATE ATENDIMENTO_LOCAL
        SET
            numeroProtocolo = :numeroProtocolo,
            dadosJson = :dadosJson,
            origemRegistro = 'servidor',
            statusLocal = 'sincronizado',
            versaoBase = :versaoBase,
            syncSeqServidor = :syncSeqServidor
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        AND statusLocal = 'pendente_envio'
    """)
    suspend fun confirmarEnvioPendente(
        usuarioDonoId: Int,
        idAtendimento: String,
        numeroProtocolo: String?,
        dadosJson: String,
        versaoBase: Int,
        syncSeqServidor: Long
    ): Int

    // Marca um atendimento como conflito sem alterar seu conteúdo local.
    // Atualiza somente o registro pertencente ao usuário informado
    // que ainda esteja pendente de envio.
    @Query("""
        UPDATE ATENDIMENTO_LOCAL
        SET statusLocal = 'conflito'
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        AND statusLocal = 'pendente_envio'
    """)
    suspend fun marcarComoConflito(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Int

    // Marca um atendimento como erro após uma rejeição ou falha no PUSH.
    // Atualiza somente o registro pertencente ao usuário informado
    // que ainda esteja pendente de envio.
    @Query("""
        UPDATE ATENDIMENTO_LOCAL
        SET statusLocal = 'erro'
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        AND statusLocal = 'pendente_envio'
    """)
    suspend fun marcarComoErro(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Int

    // ---------------------------------------------------------
    // EXCLUSÕES CONTROLADAS
    // ---------------------------------------------------------

    /** Evita excluir atendimentos cujos dados do relatório ainda precisam ser preservados. */
    @Query("""
        SELECT COUNT(*) FROM ATENDIMENTO_LOCAL a
        WHERE a.usuarioDonoId = :usuarioDonoId
        AND (:idAtendimento IS NULL OR a.idAtendimento = :idAtendimento)
        AND (
            EXISTS (SELECT 1 FROM RELATORIO_LOCAL r
                WHERE r.usuarioDonoId = a.usuarioDonoId AND r.idAtendimento = a.idAtendimento)
            OR EXISTS (SELECT 1 FROM EVIDENCIA_SYNC e
                WHERE e.usuarioDonoId = a.usuarioDonoId AND e.idAtendimento = a.idAtendimento)
            OR EXISTS (SELECT 1 FROM ASSINATURA_LOCAL s
                WHERE s.usuarioDonoId = a.usuarioDonoId AND s.idAtendimento = a.idAtendimento)
            OR EXISTS (SELECT 1 FROM ATENDIMENTO_TIPO_TREINAMENTO_LOCAL t
                WHERE t.usuarioDonoId = a.usuarioDonoId AND t.idAtendimento = a.idAtendimento)
        )
    """)
    suspend fun contarComDadosDeRelatorio(usuarioDonoId: Int, idAtendimento: String? = null): Int

    // Remove somente um atendimento pertencente ao usuário informado.
    @Query("""
        DELETE FROM ATENDIMENTO_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        AND NOT EXISTS (
            SELECT 1 FROM EVIDENCIA_SYNC e
            WHERE e.usuarioDonoId = ATENDIMENTO_LOCAL.usuarioDonoId
            AND e.idAtendimento = ATENDIMENTO_LOCAL.idAtendimento
        )
    """)
    suspend fun excluirPorId(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Int

    // Remove somente os atendimentos do usuário informado.
    @Query("""
        DELETE FROM ATENDIMENTO_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND NOT EXISTS (
            SELECT 1 FROM EVIDENCIA_SYNC e
            WHERE e.usuarioDonoId = ATENDIMENTO_LOCAL.usuarioDonoId
            AND e.idAtendimento = ATENDIMENTO_LOCAL.idAtendimento
        )
    """)
    suspend fun excluirTodosDoUsuario(usuarioDonoId: Int): Int

    // Conta os atendimentos do usuário que ainda não estão sincronizados.
    @Query("""
        SELECT COUNT(*) FROM ATENDIMENTO_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND statusLocal != 'sincronizado'
    """)
    suspend fun contarAtendimentosNaoSincronizados(
        usuarioDonoId: Int
    ): Int

    /**
     * Aplica um tombstone recebido do servidor.
     *
     * Remove somente o atendimento do usuário informado
     * que esteja com status SINCRONIZADO.
     *
     * Registros pendentes, em conflito ou com erro são preservados.
     */
    @Query("""
        DELETE FROM ATENDIMENTO_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        AND statusLocal = 'sincronizado'
        AND NOT EXISTS (
            SELECT 1 FROM RELATORIO_LOCAL r
            WHERE r.usuarioDonoId = ATENDIMENTO_LOCAL.usuarioDonoId
            AND r.idAtendimento = ATENDIMENTO_LOCAL.idAtendimento
        )
        AND NOT EXISTS (
            SELECT 1 FROM EVIDENCIA_SYNC e
            WHERE e.usuarioDonoId = ATENDIMENTO_LOCAL.usuarioDonoId
            AND e.idAtendimento = ATENDIMENTO_LOCAL.idAtendimento
        )
        AND NOT EXISTS (
            SELECT 1 FROM ASSINATURA_LOCAL a
            WHERE a.usuarioDonoId = ATENDIMENTO_LOCAL.usuarioDonoId
            AND a.idAtendimento = ATENDIMENTO_LOCAL.idAtendimento
        )
        AND NOT EXISTS (
            SELECT 1 FROM ATENDIMENTO_TIPO_TREINAMENTO_LOCAL t
            WHERE t.usuarioDonoId = ATENDIMENTO_LOCAL.usuarioDonoId
            AND t.idAtendimento = ATENDIMENTO_LOCAL.idAtendimento
        )
    """)
    suspend fun excluirSeSincronizado(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Int
}
