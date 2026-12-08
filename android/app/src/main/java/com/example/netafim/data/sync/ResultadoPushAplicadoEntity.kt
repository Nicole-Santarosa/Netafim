package com.example.netafim.data.sync

import androidx.room.Entity
import androidx.room.Index

/** Registro durável que permite reconhecer uma resposta PUSH reaplicada após reinício do app. */
@Entity(
    tableName = "RESULTADO_PUSH_APLICADO",
    primaryKeys = ["usuarioDonoId", "idOperacao"],
    indices = [Index(value = ["usuarioDonoId", "idAtendimento"])],
)
data class ResultadoPushAplicadoEntity(
    // Identifica o proprietário da operação para manter os resultados isolados entre contas.
    val usuarioDonoId: Int,
    // O UUID original da operação é a chave de idempotência local.
    val idOperacao: String,
    // O atendimento relacionado é guardado para auditoria e validação de correspondência.
    val idAtendimento: String,
    // Preserva qual caso do contrato foi aplicado, sem colapsar resultados distintos.
    val tipoResultado: String,
    // SHA-256 da representação semântica canônica da resposta completa.
    val fingerprint: String,
    // Momento em que o resultado e as alterações locais foram confirmados juntos.
    val aplicadoEm: Long,
)
