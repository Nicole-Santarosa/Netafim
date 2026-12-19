package com.example.netafim.data.local

import androidx.room.Entity
import androidx.room.Index
import com.example.netafim.data.sync.EvidenciaUploadStatus

/**
 * Mantém separados o registro de metadados confirmado pelo servidor e o estado do upload do arquivo.
 * A finalização consulta apenas registroConfirmadoNoServidor; statusUpload e tentativasUpload são independentes.
 */
@Entity(
    tableName = "EVIDENCIA_SYNC",
    primaryKeys = ["usuarioDonoId", "idEvidencia"],
    indices = [
        Index(value = ["usuarioDonoId", "idAtendimento"]),
        Index(value = ["usuarioDonoId", "idOperacaoRegistro"], unique = true)
    ]
)
data class EvidenciaSyncEntity(
    val usuarioDonoId: Int,
    val idAtendimento: String,
    val idEvidencia: String,
    val idOperacaoRegistro: String,
    val metadadosJson: String,
    val registroConfirmadoNoServidor: Boolean = false,
    val registroServidorJson: String? = null,
    val statusUpload: String = EvidenciaUploadStatus.PENDENTE,
    val tentativasUpload: Int = 0,
    // Mantém o arquivo privado local sem depender do formato dos metadados JSON.
    val caminhoLocal: String? = null
)
