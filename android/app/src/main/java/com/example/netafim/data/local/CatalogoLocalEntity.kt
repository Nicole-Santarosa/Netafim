package com.example.netafim.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.ForeignKey
import androidx.room.Index

/** Cultura selecionável na abertura de um atendimento, mantida no catálogo local. */
@Entity(tableName = "CULTURA_LOCAL")
data class CulturaLocalEntity(
    @PrimaryKey val id: Int,
    val nome: String,
)

/** Distribuidor que pode ser escolhido na abertura; distribuidores inativos não são exibidos. */
@Entity(tableName = "DISTRIBUIDOR_LOCAL")
data class DistribuidorLocalEntity(
    @PrimaryKey val id: Int,
    val nome: String,
    val ativo: Boolean,
)

@Entity(
    tableName = "CATEGORIA_PROBLEMA_LOCAL",
    indices = [
        Index(value = ["aplicavelA", "ordem"])
    ]
)
data class CategoriaProblemaLocalEntity(
    @PrimaryKey
    val id: Int,

    val nome: String,

    val aplicavelA: String,

    val ordem: Int,
)

@Entity(
    tableName = "SUBCATEGORIA_PROBLEMA_LOCAL",
    primaryKeys = ["categoriaId", "id"],
    foreignKeys = [
        ForeignKey(
            entity = CategoriaProblemaLocalEntity::class,
            parentColumns = ["id"],
            childColumns = ["categoriaId"],
            onDelete = ForeignKey.CASCADE,
        )
    ],
    indices = [
        Index(value = ["categoriaId", "ordem"])
    ]
)
data class SubcategoriaProblemaLocalEntity(
    val id: Int,

    val categoriaId: Int,

    val descricao: String,

    val ordem: Int,
)
