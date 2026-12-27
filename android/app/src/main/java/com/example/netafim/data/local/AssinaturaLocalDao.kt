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

    // A pasta de assinaturas é comum às contas. A verificação de referências não expõe dados de outra conta.
    @Query("""
        SELECT EXISTS (SELECT 1 FROM ASSINATURA_LOCAL WHERE caminhoImagemLocal = :caminho)
            OR EXISTS (SELECT 1 FROM EVIDENCIA_SYNC WHERE caminhoLocal = :caminho)
    """)
    suspend fun arquivoEmUso(caminho: String): Boolean

    @Query("""
        SELECT EXISTS (SELECT 1 FROM ASSINATURA_LOCAL
            WHERE caminhoImagemLocal = :caminho AND usuarioDonoId != :usuarioDonoId)
    """)
    suspend fun arquivoDeOutroUsuario(caminho: String, usuarioDonoId: Int): Boolean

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
