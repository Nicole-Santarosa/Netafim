package com.example.netafim.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

@Dao
interface RelatorioEspecialistaLocalDao {

    @Query("""
        SELECT * FROM RELATORIO_ESPECIALISTA_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND idRelatorio = :idRelatorio
        ORDER BY papel, idEspecialista
    """)
    suspend fun listarDoRelatorio(
        usuarioDonoId: Int,
        idRelatorio: String,
    ): List<RelatorioEspecialistaLocalEntity>

    @Query("""
        SELECT COUNT(*) FROM RELATORIO_ESPECIALISTA_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND idRelatorio = :idRelatorio
        AND papel = :papelResponsavel
    """)
    suspend fun contarResponsaveis(
        usuarioDonoId: Int,
        idRelatorio: String,
        papelResponsavel: String = PapelEspecialistaRelatorio.RESPONSAVEL,
    ): Int

    @Query("""
        DELETE FROM RELATORIO_ESPECIALISTA_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId
        AND idRelatorio = :idRelatorio
    """)
    suspend fun removerDoRelatorio(
        usuarioDonoId: Int,
        idRelatorio: String,
    ): Int

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun inserirTodos(especialistas: List<RelatorioEspecialistaLocalEntity>)
}
