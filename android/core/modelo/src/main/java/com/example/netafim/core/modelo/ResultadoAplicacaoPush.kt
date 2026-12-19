package com.example.netafim.core.modelo

/** Resultado local da aplicação durável de uma resposta individual do PUSH. */
sealed interface ResultadoAplicacaoPush {
    /** O resultado foi persistido pela primeira vez junto com o estado do atendimento e da fila. */
    data object Aplicado : ResultadoAplicacaoPush

    /** A mesma resposta semântica já havia sido persistida para esta operação. */
    data object JaAplicado : ResultadoAplicacaoPush

    /** A resposta recebida é obsoleta e não deve ser aplicada. */
    data object RespostaObsoleta : ResultadoAplicacaoPush

    /** A operação já tem outro resultado persistido; o resultado anterior permanece intacto. */
    data class ResultadoDivergenteParaOperacao(val idOperacao: String) : ResultadoAplicacaoPush

    /** A transação local falhou e pode ser recuperada pelo coordenador sem marcar a resposta como aplicada. */
    data class FalhaDePersistenciaLocal(val causa: Throwable) : ResultadoAplicacaoPush
}
