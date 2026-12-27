package com.example.netafim.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Transaction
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

    /** Uma associação inativa também pode representar uma exclusão ainda não enviada. */
    @Query("""
        SELECT COUNT(*) FROM ATENDIMENTO_LOCAL a
        WHERE a.usuarioDonoId = :usuarioDonoId
        AND a.idAtendimento = :idAtendimento
        AND (
            EXISTS (SELECT 1 FROM RELATORIO_LOCAL r
                WHERE r.usuarioDonoId = a.usuarioDonoId AND r.idAtendimento = a.idAtendimento
                AND r.statusSincronizacao != 'SINCRONIZADO')
            OR EXISTS (SELECT 1 FROM EVIDENCIA_SYNC e
                WHERE e.usuarioDonoId = a.usuarioDonoId AND e.idAtendimento = a.idAtendimento
                AND (e.registroConfirmadoNoServidor = 0 OR e.statusUpload != 'enviado'))
            OR EXISTS (SELECT 1 FROM ASSINATURA_LOCAL s
                WHERE s.usuarioDonoId = a.usuarioDonoId AND s.idAtendimento = a.idAtendimento
                AND s.status != 'SINCRONIZADA')
            OR EXISTS (SELECT 1 FROM ATENDIMENTO_TIPO_TREINAMENTO_LOCAL t
                WHERE t.usuarioDonoId = a.usuarioDonoId AND t.idAtendimento = a.idAtendimento
                AND t.alteradoLocalmente = 1)
        )
    """)
    suspend fun contarComPendenciasDeRelatorio(usuarioDonoId: Int, idAtendimento: String): Int

    @Query("""
        SELECT EXISTS (
            SELECT 1 FROM ATENDIMENTO_LOCAL a
            WHERE a.usuarioDonoId = :usuarioDonoId AND a.idAtendimento = :idAtendimento
            AND a.statusLocal = 'sincronizado'
            AND NOT EXISTS (SELECT 1 FROM OPERACAO_SYNC o
                WHERE o.usuarioDonoId = a.usuarioDonoId AND
                (o.idAtendimento = a.idAtendimento OR (o.entidade = 'atendimento' AND o.id = a.idAtendimento)))
            AND NOT EXISTS (SELECT 1 FROM CONFLITO_SYNC c
                WHERE c.usuarioDonoId = a.usuarioDonoId AND c.idAtendimento = a.idAtendimento)
        )
    """)
    suspend fun podeRemoverAtendimento(usuarioDonoId: Int, idAtendimento: String): Boolean

    @Query("""
        DELETE FROM RELATORIO_ESPECIALISTA_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND idRelatorio IN (
            SELECT idRelatorio FROM RELATORIO_LOCAL
            WHERE usuarioDonoId = :usuarioDonoId AND idAtendimento = :idAtendimento
        )
    """)
    suspend fun excluirEspecialistas(usuarioDonoId: Int, idAtendimento: String)

    @Query("DELETE FROM RELATORIO_LOCAL WHERE usuarioDonoId = :usuarioDonoId AND idAtendimento = :idAtendimento")
    suspend fun excluirRelatorio(usuarioDonoId: Int, idAtendimento: String)

    @Query("DELETE FROM ASSINATURA_LOCAL WHERE usuarioDonoId = :usuarioDonoId AND idAtendimento = :idAtendimento")
    suspend fun excluirAssinaturas(usuarioDonoId: Int, idAtendimento: String)

    @Query("""
        DELETE FROM ATENDIMENTO_TIPO_TREINAMENTO_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId AND idAtendimento = :idAtendimento
    """)
    suspend fun excluirTiposTreinamento(usuarioDonoId: Int, idAtendimento: String)

    @Query("DELETE FROM EVIDENCIA_SYNC WHERE usuarioDonoId = :usuarioDonoId AND idAtendimento = :idAtendimento")
    suspend fun excluirEvidencias(usuarioDonoId: Int, idAtendimento: String)

    @Query("DELETE FROM HISTORICO_LOCAL WHERE usuarioDonoId = :usuarioDonoId AND idAtendimento = :idAtendimento")
    suspend fun excluirHistorico(usuarioDonoId: Int, idAtendimento: String)

    @Query("DELETE FROM ATENDIMENTO_LOCAL WHERE usuarioDonoId = :usuarioDonoId AND idAtendimento = :idAtendimento")
    suspend fun excluirAtendimentoSincronizado(usuarioDonoId: Int, idAtendimento: String): Int

    // Conta os atendimentos do usuário que ainda não estão sincronizados.
    @Query("""
        SELECT COUNT(*) FROM ATENDIMENTO_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND statusLocal != 'sincronizado'
    """)
    suspend fun contarAtendimentosNaoSincronizados(
        usuarioDonoId: Int
    ): Int

    /** Tombstone e full-PULL removem a cópia local na ordem das chaves estrangeiras. */
    @Transaction
    suspend fun excluirSeSincronizado(usuarioDonoId: Int, idAtendimento: String): Int {
        if (!podeRemoverAtendimento(usuarioDonoId, idAtendimento) ||
            contarComPendenciasDeRelatorio(usuarioDonoId, idAtendimento) != 0
        ) return 0

        excluirEspecialistas(usuarioDonoId, idAtendimento)
        excluirRelatorio(usuarioDonoId, idAtendimento)
        excluirAssinaturas(usuarioDonoId, idAtendimento)
        excluirTiposTreinamento(usuarioDonoId, idAtendimento)
        excluirEvidencias(usuarioDonoId, idAtendimento)
        excluirHistorico(usuarioDonoId, idAtendimento)
        return excluirAtendimentoSincronizado(usuarioDonoId, idAtendimento)
    }
}
