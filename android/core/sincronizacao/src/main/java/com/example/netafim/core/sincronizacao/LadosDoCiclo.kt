package com.example.netafim.core.sincronizacao

import com.example.netafim.core.modelo.IdDaOperacao
import com.example.netafim.core.modelo.ResultadoDaOperacao

// As duas pontas que o CoordenadorDoCiclo junta: o transporte (a rede) e a camada local (fila, Room e cursor).
// Aqui ficam só as interfaces. O transporte de verdade é o ClienteDeSincronizacao; a camada local é
// implementada no :app, sobre o Room e o DataStore, que este módulo não conhece. Ter as interfaces aqui deixa
// o coordenador inteiro testável na JVM com falsos.
//
// Todo método da camada local é suspend, porque grava ou lê do Room e do DataStore.

/** As duas chamadas da sincronização, com as mesmas assinaturas e regras do ClienteDeSincronizacao. */
interface TransporteDeSincronizacao {
    suspend fun enviarLote(operacoes: List<OperacaoDoPush>): ResultadoDaChamada<List<RespostaDaOperacao>>
    suspend fun buscarPagina(desde: Long, limite: Int): ResultadoDaChamada<PaginaBruta>
}

/**
 * Uma operação guardada na fila do aparelho, com o que é preciso para montar a OperacaoDoPush.
 *
 * - [idOperacao]: o UUID gerado quando o usuário fez a ação, o mesmo em todo reenvio.
 * - [tipo]: criar ou atualizar.
 * - [idAtendimento]: o atendimento a que a operação se refere.
 * - [versaoEsperada]: a versão que o app tinha ao alterar; nula em criar.
 * - [payloadJson]: os campos da operação como texto JSON, como a fila guarda.
 * - [feitoEm]: quando o usuário fez a ação, em ISO 8601. Define a ordem de envio.
 */
data class OperacaoNaFila(
    val idOperacao: IdDaOperacao,
    val tipo: TipoDaOperacao,
    val idAtendimento: String,
    val versaoEsperada: Int?,
    val payloadJson: String,
    val feitoEm: String,
)

/** A fila de operações do aparelho, do usuário dono [usuarioDonoId] em todos os métodos. */
interface FilaDeOperacoes {

    /**
     * As operações prontas para envio (estado pendente). A ordem não importa: o coordenador ordena por
     * feitoEm. Operações em erro, conflito ou em processamento não entram.
     */
    suspend fun pendentes(usuarioDonoId: Int): List<OperacaoNaFila>

    /**
     * Marca a operação como em processamento antes de ela ir para a rede. Serve para uma operação que está
     * no meio do envio não ser pega de novo. Se o app morrer nesse meio tempo, cabe à camada local devolver
     * essas operações para pendente quando o app abrir de novo.
     */
    suspend fun marcarEmProcessamento(usuarioDonoId: Int, idOperacao: IdDaOperacao)

    /**
     * Volta a operação para pendente e soma uma tentativa. Usado quando o envio não teve resposta (falha de
     * transporte) ou quando o resultado não pôde ser gravado no aparelho: a mesma operação, com o mesmo id,
     * vai de novo no próximo ciclo (sync.md, regra de reenvio com o mesmo id_operacao).
     */
    suspend fun devolverParaPendente(usuarioDonoId: Int, idOperacao: IdDaOperacao)

    /**
     * Marca a operação como erro, fora da fila de envio, sem reenvio automático. Usado quando a operação não
     * pode ser enviada (payload ilegível) ou quando o resultado que voltou diverge do já aplicado para o
     * mesmo id.
     */
    suspend fun marcarErro(usuarioDonoId: Int, idOperacao: IdDaOperacao)
}

/**
 * Como terminou a aplicação local do resultado de uma operação do push. Corresponde um para um ao
 * ResultadoAplicacaoPush da camada local (PR 68, que ainda não está na main): Aplicado, JaAplicado,
 * ResultadoDivergenteParaOperacao, FalhaDePersistenciaLocal e RespostaObsoleta. A ligação no :app faz essa correspondência,
 * para este módulo não depender de um tipo que ainda não existe na main.
 */
sealed interface ResultadoDaAplicacaoLocal {

    /** O resultado foi gravado agora. */
    data object Aplicado : ResultadoDaAplicacaoLocal

    /** O mesmo resultado já tinha sido gravado antes para esta operação (reaplicação sem efeito). */
    data object JaAplicado : ResultadoDaAplicacaoLocal

    /**
     * A resposta chegou depois que a operação deixou de estar em processamento.
     * Nenhuma alteração local deve ser feita.
     */
    data object RespostaObsoleta : ResultadoDaAplicacaoLocal

    /** Já existe um resultado diferente gravado para esta mesma operação. Indica defeito, não se reaplica. */
    data object ResultadoDivergente : ResultadoDaAplicacaoLocal

    /** O aparelho não conseguiu gravar. [causa] descreve o erro para diagnóstico. */
    data class FalhaLocal(val causa: String) : ResultadoDaAplicacaoLocal
}

/** O que a camada local faz com o que o servidor entregou. */
interface AplicacaoLocal {

    /**
     * Grava o [resultado] da [operacao] no aparelho: no sucesso, troca a cópia local pelo registro do servidor
     * e tira a operação da fila; no conflito, guarda o registro do servidor e marca CONFLITO; na rejeição ou
     * no desconhecido, marca ERRO (sync.md, seção 4, tabela do PUSH). [registroJson] é o JSON do registro
     * como o servidor mandou, que é o que o Room guarda no dadosJson; é nulo nos casos sem registro.
     * Não lança exceção: falha de gravação volta como FalhaLocal.
     */
    suspend fun aplicarResultadoDoPush(
        usuarioDonoId: Int,
        operacao: OperacaoNaFila,
        resultado: ResultadoDaOperacao,
        registroJson: String?,
    ): ResultadoDaAplicacaoLocal

    /**
     * Grava uma página do pull numa transação só: atendimentos novos ou alterados (com o histórico) e os
     * removidos (tombstones), sem sobrescrever registro em PENDENTE_DE_ENVIO nem em CONFLITO. Em falha, lança
     * exceção e nada da página fica gravado; o coordenador então não avança o cursor.
     */
    suspend fun aplicarPaginaDoPull(usuarioDonoId: Int, itens: List<ItemBruto>)

    /**
     * Ao fim da resincronização completa, remove as cópias em SINCRONIZADO cujo id não está em
     * [idsNoServidor] e preserva PENDENTE_DE_ENVIO, CONFLITO e ERRO (KDoc de MotivoDaResincronizacaoCompleta,
     * passo 7). Em falha, lança exceção.
     */
    suspend fun reconciliar(usuarioDonoId: Int, idsNoServidor: Set<String>)
}

/** A posição do pull, guardada por usuário (o DataStore da camada local). */
interface CursorDoPull {

    /** O último cursor gravado, ou 0 quando o usuário nunca sincronizou. */
    suspend fun obter(usuarioDonoId: Int): Long

    /** Grava o cursor depois de uma página aplicada. */
    suspend fun atualizar(usuarioDonoId: Int, cursor: Long)

    /** Volta o cursor a 0, para a resincronização completa. */
    suspend fun reiniciar(usuarioDonoId: Int)
}
