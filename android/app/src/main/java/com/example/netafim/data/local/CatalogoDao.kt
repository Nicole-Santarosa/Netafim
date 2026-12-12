package com.example.netafim.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

/** Leitura e substituição dos catálogos persistidos no aparelho. */
@Dao
interface CatalogoDao {
    @Query("SELECT * FROM CULTURA_LOCAL ORDER BY nome COLLATE NOCASE")
    fun observarCulturas(): Flow<List<CulturaLocalEntity>>

    @Query("SELECT * FROM DISTRIBUIDOR_LOCAL WHERE ativo = 1 ORDER BY nome COLLATE NOCASE")
    fun observarDistribuidoresAtivos(): Flow<List<DistribuidorLocalEntity>>

    @Query("SELECT * FROM CATEGORIA_PROBLEMA_LOCAL ORDER BY ordem")
    fun observarCategoriasProblema(): Flow<List<CategoriaProblemaLocalEntity>>

    @Query("SELECT * FROM SUBCATEGORIA_PROBLEMA_LOCAL ORDER BY categoriaId, ordem, descricao COLLATE NOCASE")
    fun observarSubcategoriasProblema(): Flow<List<SubcategoriaProblemaLocalEntity>>

    @Query("SELECT * FROM CULTURA_LOCAL WHERE id IN (:ids)")
    suspend fun buscarCulturas(ids: List<Int>): List<CulturaLocalEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun inserirCulturas(culturas: List<CulturaLocalEntity>)

    @Query("DELETE FROM CULTURA_LOCAL")
    suspend fun excluirCulturas()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun inserirDistribuidores(distribuidores: List<DistribuidorLocalEntity>)

    @Query("DELETE FROM DISTRIBUIDOR_LOCAL")
    suspend fun excluirDistribuidores()

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun inserirCategoriasProblema(categorias: List<CategoriaProblemaLocalEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun inserirSubcategoriasProblema(subcategorias: List<SubcategoriaProblemaLocalEntity>)

    @Query("DELETE FROM SUBCATEGORIA_PROBLEMA_LOCAL")
    suspend fun excluirSubcategoriasProblema()

    @Query("DELETE FROM CATEGORIA_PROBLEMA_LOCAL")
    suspend fun excluirCategoriasProblema()
}
