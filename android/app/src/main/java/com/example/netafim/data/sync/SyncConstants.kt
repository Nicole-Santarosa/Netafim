package com.example.netafim.data.sync

/**
 * Entidades contempladas pela sincronização na versão 1.
 */
object SyncEntityType {
    const val ATENDIMENTO = "atendimento"
    const val EVIDENCIA = "evidencia"
    // Identifica operações de rascunho e finalização do relatório.
    const val RELATORIO = "relatorio"
}

/**
 * Tipos de operações que podem ser enviadas ao servidor.
 *
 * A distinção dos resultados detalhados PUSH pertence ao fluxo que aplica a resposta; a fila persiste estados operacionais.
 */
object SyncOperationType {
    const val CRIAR = "criar"
    const val ATUALIZAR = "atualizar"
    // Finalização depende dos registros de evidência confirmados pelo servidor.
    const val FINALIZAR_RELATORIO = "finalizar_relatorio"
}
