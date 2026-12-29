package com.example.netafim.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface EvidenciaSyncDao {

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun inserir(evidencia: EvidenciaSyncEntity)

    @Query("""
        SELECT * FROM EVIDENCIA_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND idEvidencia = :idEvidencia
        LIMIT 1
    """)
    suspend fun buscarPorId(
        usuarioDonoId: Int,
        idEvidencia: String
    ): EvidenciaSyncEntity?

    @Query("""
        SELECT * FROM EVIDENCIA_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        ORDER BY idEvidencia ASC
    """)
    suspend fun listarPorAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String
    ): List<EvidenciaSyncEntity>

    // Atualiza somente a referência ao arquivo; o JSON pode já refletir um registro confirmado no servidor.
    @Query("""
        UPDATE EVIDENCIA_SYNC
        SET caminhoLocal = COALESCE(:caminhoLocal, caminhoLocal)
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        AND idEvidencia = :idEvidencia
    """)
    suspend fun atualizarDadosLocais(
        usuarioDonoId: Int,
        idAtendimento: String,
        idEvidencia: String,
        caminhoLocal: String?,
    ): Int

    // Conta somente metadados ainda não confirmados; o estado do upload não interfere na finalização.
    @Query("""
        SELECT COUNT(*) FROM EVIDENCIA_SYNC
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        AND registroConfirmadoNoServidor = 0
    """)
    suspend fun contarRegistrosNaoConfirmados(
        usuarioDonoId: Int,
        idAtendimento: String
    ): Int

    @Query("""
        UPDATE EVIDENCIA_SYNC
        SET registroConfirmadoNoServidor = 1,
            registroServidorJson = :registroServidorJson
        WHERE usuarioDonoId = :usuarioDonoId
        AND idEvidencia = :idEvidencia
        AND idOperacaoRegistro = :idOperacaoRegistro
        AND registroConfirmadoNoServidor = 0
    """)
    suspend fun confirmarRegistroNoServidor(
        usuarioDonoId: Int,
        idEvidencia: String,
        idOperacaoRegistro: String,
        registroServidorJson: String
    ): Int

    // Cada tentativa de upload incrementa seu contador sem alterar o registro de metadados.
    @Query("""
        UPDATE EVIDENCIA_SYNC
        SET statusUpload = 'em_processamento',
            tentativasUpload = tentativasUpload + 1
        WHERE usuarioDonoId = :usuarioDonoId
        AND idEvidencia = :idEvidencia
        AND registroConfirmadoNoServidor = 1
    """)
    suspend fun iniciarUpload(
        usuarioDonoId: Int,
        idEvidencia: String
    ): Int

    // Atualiza o status do upload sem zerar nem incrementar as tentativas.
    @Query("""
        UPDATE EVIDENCIA_SYNC
        SET statusUpload = :statusUpload
        WHERE usuarioDonoId = :usuarioDonoId
        AND idEvidencia = :idEvidencia
    """)
    suspend fun atualizarStatusUpload(
        usuarioDonoId: Int,
        idEvidencia: String,
        statusUpload: String
    ): Int
}
