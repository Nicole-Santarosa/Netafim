package com.example.netafim.data.local

import androidx.room.Entity
import androidx.room.ForeignKey

/** Associação dos tipos selecionados, com exclusão lógica para preservar alterações offline. */
@Entity(
    tableName = "ATENDIMENTO_TIPO_TREINAMENTO_LOCAL",
    primaryKeys = ["usuarioDonoId", "idAtendimento", "idTipoTreinamento"],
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
data class AtendimentoTipoTreinamentoLocalEntity(
    val usuarioDonoId: Int,
    val idAtendimento: String,
    val idTipoTreinamento: Int,
    val ativo: Boolean,
    val alteradoLocalmente: Boolean,
    val dataAtualizacaoLocal: Long,
)
