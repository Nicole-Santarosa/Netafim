package com.example.netafim.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

@Dao
interface RelatorioLocalDao {

    @Query("""
        SELECT * FROM RELATORIO_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND idAtendimento = :idAtendimento
        LIMIT 1
    """)
    suspend fun buscarPorAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String,
    ): RelatorioLocalEntity?

    @Query("""
        SELECT * FROM RELATORIO_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND idRelatorio = :idRelatorio
        LIMIT 1
    """)
    suspend fun buscarPorId(
        usuarioDonoId: Int,
        idRelatorio: String,
    ): RelatorioLocalEntity?

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun inserir(relatorio: RelatorioLocalEntity)

    @Update
    suspend fun atualizar(relatorio: RelatorioLocalEntity): Int
}
