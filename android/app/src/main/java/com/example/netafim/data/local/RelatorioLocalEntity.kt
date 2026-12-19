package com.example.netafim.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index

/** Rascunho e estado de sincronização do relatório pertencente a um atendimento. */
@Entity(
    tableName = "RELATORIO_LOCAL",
    primaryKeys = ["usuarioDonoId", "idRelatorio"],
    indices = [
        Index(value = ["usuarioDonoId", "idAtendimento"], unique = true),
    ],
    foreignKeys = [
        ForeignKey(
            entity = AtendimentoEntity::class,
            parentColumns = ["usuarioDonoId", "idAtendimento"],
            childColumns = ["usuarioDonoId", "idAtendimento"],
        ),
    ],
)
data class RelatorioLocalEntity(
    val usuarioDonoId: Int,
    val idRelatorio: String,
    val idAtendimento: String,
    val dadosJson: String,
    val statusServidor: String = StatusServidorRelatorio.RASCUNHO,
    val statusSincronizacao: String = StatusSincronizacaoRelatorio.LOCAL,
    val versaoBase: Int? = null,
    val syncSeqServidor: Long? = null,
    val dataCriacaoLocal: Long,
    val dataAtualizacaoLocal: Long,
)

/** Estados do relatório remoto, independentes do estado da fila local. */
object StatusServidorRelatorio {
    const val RASCUNHO = "RASCUNHO"
    const val FINALIZADO = "FINALIZADO"
}

/** Estados locais usados para preparar a integração futura com a fila existente. */
object StatusSincronizacaoRelatorio {
    const val LOCAL = "LOCAL"
    const val PENDENTE_ENVIO = "PENDENTE_ENVIO"
    const val EM_PROCESSAMENTO = "EM_PROCESSAMENTO"
    const val SINCRONIZADO = "SINCRONIZADO"
    const val ERRO = "ERRO"
    const val CONFLITO = "CONFLITO"
}
