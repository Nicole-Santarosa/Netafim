package com.example.netafim.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface AssinaturaLocalDao {

    @Query("""
        SELECT * FROM ASSINATURA_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        AND tipoAssinante = :tipoAssinante
        LIMIT 1
    """)
    suspend fun buscarAtual(
        usuarioDonoId: Int,
        idAtendimento: String,
        tipoAssinante: String,
    ): AssinaturaLocalEntity?

    @Query("""
        SELECT * FROM ASSINATURA_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        ORDER BY tipoAssinante
    """)
    suspend fun listarPorAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String,
    ): List<AssinaturaLocalEntity>

    // A restrição UNIQUE por atendimento e tipo faz a nova captura substituir a vigente.
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun substituir(assinatura: AssinaturaLocalEntity)

    @Query("""
        UPDATE ASSINATURA_LOCAL
        SET status = :statusInvalidada
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        AND status != :statusInvalidada
    """)
    suspend fun invalidarDoAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String,
        statusInvalidada: String = StatusAssinaturaLocal.INVALIDADA,
    ): Int

    @Query("""
        UPDATE ASSINATURA_LOCAL
        SET status = :statusInvalidada
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        AND tipoAssinante = :tipoAssinante
        AND status != :statusInvalidada
    """)
    suspend fun invalidarAtual(
        usuarioDonoId: Int,
        idAtendimento: String,
        tipoAssinante: String,
        statusInvalidada: String = StatusAssinaturaLocal.INVALIDADA,
    ): Int
}
