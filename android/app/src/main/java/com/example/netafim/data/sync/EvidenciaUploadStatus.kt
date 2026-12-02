package com.example.netafim.data.sync

/** Estados do upload do arquivo, independentes da confirmação dos metadados da evidência. */
object EvidenciaUploadStatus {
    const val PENDENTE = "pendente"
    const val EM_PROCESSAMENTO = "em_processamento"
    const val ENVIADO = "enviado"
    const val ERRO = "erro"
}
