package com.example.netafim.data.local

import androidx.room.Entity
import androidx.room.PrimaryKey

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
