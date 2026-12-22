package com.example.netafim.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/** Referência local ao PNG de uma assinatura atual do atendimento. */
@Entity(
    tableName = "ASSINATURA_LOCAL",
    primaryKeys = ["usuarioDonoId", "idAssinatura"],
    indices = [
        Index(value = ["usuarioDonoId", "idAtendimento", "tipoAssinante"], unique = true),
    ],
    foreignKeys = [
        ForeignKey(
            entity = AtendimentoEntity::class,
            parentColumns = ["usuarioDonoId", "idAtendimento"],
            childColumns = ["usuarioDonoId", "idAtendimento"],
            onDelete = ForeignKey.NO_ACTION,
            onUpdate = ForeignKey.NO_ACTION,
        ),
    ],
)
data class AssinaturaLocalEntity(
    val usuarioDonoId: Int,
    val idAssinatura: String,
    val idAtendimento: String,
    val tipoAssinante: String,
    val caminhoImagemLocal: String,
    val nomeAssinante: String,
    val status: String,
    val dataHoraCaptura: String?,
    val formaAssinatura: String,
    val dataCriacaoLocal: Long,
)

object StatusAssinaturaLocal {
    const val LOCAL = "LOCAL"
    const val PENDENTE_ENVIO = "PENDENTE_ENVIO"
    const val SINCRONIZADA = "SINCRONIZADA"
    const val INVALIDADA = "INVALIDADA"
}
