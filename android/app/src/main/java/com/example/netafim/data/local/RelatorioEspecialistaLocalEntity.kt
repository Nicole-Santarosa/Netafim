package com.example.netafim.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/** Associação normalizada dos especialistas que participam do relatório. */
@Entity(
    tableName = "RELATORIO_ESPECIALISTA_LOCAL",
    primaryKeys = ["usuarioDonoId", "idRelatorio", "idEspecialista"],
    indices = [
        Index(value = ["usuarioDonoId", "idRelatorio"]),
    ],
    foreignKeys = [
        ForeignKey(
            entity = RelatorioLocalEntity::class,
            parentColumns = ["usuarioDonoId", "idRelatorio"],
            childColumns = ["usuarioDonoId", "idRelatorio"],
            onDelete = ForeignKey.NO_ACTION,
            onUpdate = ForeignKey.NO_ACTION,
        ),
    ],
)
data class RelatorioEspecialistaLocalEntity(
    val usuarioDonoId: Int,
    val idRelatorio: String,
    val idEspecialista: Int,
    val papel: String,
)

object PapelEspecialistaRelatorio {
    const val RESPONSAVEL = "responsavel"
    const val APOIO = "apoio"
}
