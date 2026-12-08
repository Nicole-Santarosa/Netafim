package com.example.netafim.data.sync

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncConflictDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun inserir(conflito: SyncConflictEntity)

    @Query("""
        SELECT * FROM CONFLITO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND idConflito = :idConflito
        LIMIT 1
    """)
    suspend fun buscarPorId(
        usuarioDonoId: Int,
        idConflito: String
    ): SyncConflictEntity?

    @Query("""
        SELECT * FROM CONFLITO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        ORDER BY dataIdentificacao DESC
    """)
    suspend fun listarPorAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String
    ): List<SyncConflictEntity>

    @Query("""
        SELECT * FROM CONFLITO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        ORDER BY dataIdentificacao DESC
        LIMIT 1
    """)
    fun observarMaisRecente(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Flow<SyncConflictEntity?>
    @Query("""
        DELETE FROM CONFLITO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND idConflito = :idConflito
    """)
    suspend fun removerPorId(
        usuarioDonoId: Int,
        idConflito: String
    ): Int

    @Query("""
        DELETE FROM CONFLITO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
    """)
    suspend fun removerPorAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Int

    // Verifica se existe conflito associado ao atendimento.
    @Query("""
        SELECT COUNT(*) FROM CONFLITO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
    """)
    suspend fun contarConflitosDoAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Int

    // Conta todos os conflitos registrados para o usuário.
    @Query("""
        SELECT COUNT(*) FROM CONFLITO_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
    """)
    suspend fun contarConflitosDoUsuario(
        usuarioDonoId: Int
    ): Int
}
