package com.example.netafim.core.sincronizacao

import com.example.netafim.core.modelo.FalhaDeTransporte

// Tipos que este módulo devolve. Eles espelham os do contrato do core (ResultadoDaOperacao, PaginaDoPull e
// ItemDoPull), com uma diferença: em vez de um Atendimento já montado (RegistroDoServidor), carregam o
// registro do servidor como JSON (RegistroBruto). Montar o Atendimento e gravar no aparelho é da camada local,
// que guarda esse JSON como está. Assim este módulo não precisa decidir nenhuma regra de mapeamento de campo.

/**
 * Um registro de atendimento como o servidor mandou.
 *
 * [json] é o objeto inteiro do registro, reescrito a partir do JSON lido: tem as mesmas chaves e os mesmos
 * valores do original (inclusive os nulos), mas não é necessariamente idêntico em bytes (espaços e a forma de
 * escrever números podem mudar). É o texto que a camada local guarda.
 *
 * Os outros três campos são lidos do próprio registro, porque a camada local precisa deles sem abrir o JSON:
 * [idAtendimento] (id_atendimento), [versao] (versao, que vira a versão esperada do próximo envio) e [syncSeq]
 * (sync_seq, a posição na ordem do servidor). O sync.md garante os três no detalhe (seção 3.4, "registro:
 * detalhe completo, com historico, versao, sync_seq") e no tombstone (seção 2, linha 93), então nenhum aceita
 * nulo: registro sem algum deles é tratado como resposta que o app não entende.
 */
data class RegistroBruto(
    val json: String,
    val idAtendimento: String,
    val versao: Int,
    val syncSeq: Long,
)

/**
 * O resultado de UMA operação do push, com os mesmos casos do ResultadoDaOperacao do core. Cada caso pede um
 * tratamento diferente da camada local (sync.md, seção 4, tabela do PUSH), por isso nenhum é misturado com
 * outro.
 */
sealed interface RespostaDaOperacao {

    /** resultado "criado" (201): o atendimento foi gravado; [registro] é o detalhe completo novo. */
    data class Criado(val registro: RegistroBruto) : RespostaDaOperacao

    /** resultado "atualizado" (200): a alteração foi aplicada; [registro] traz a versão e o sync_seq novos. */
    data class Atualizado(val registro: RegistroBruto) : RespostaDaOperacao

    /**
     * resultado "duplicado" com comparacao "igual" (200): a criação já tinha sido aplicada, normalmente numa
     * tentativa cuja resposta se perdeu. É sucesso idempotente (sync.md, linha 208); [registro] é o atual do
     * servidor.
     */
    data class DuplicadoIgual(val registro: RegistroBruto) : RespostaDaOperacao

    /**
     * resultado "duplicado" com comparacao "diferente" (409): o mesmo id de atendimento já existe com outro
     * conteúdo. É conflito (sync.md, linha 209). [registroDoServidor] vem de registro_servidor, e a versão
     * atual do servidor está em registroDoServidor.versao, porque o sync.md não manda versao_atual neste
     * caso. [mensagem] é o erro.detail.
     */
    data class DuplicidadeComConteudoDiferente(
        val registroDoServidor: RegistroBruto,
        val mensagem: String,
    ) : RespostaDaOperacao

    /**
     * resultado "conflito_de_versao" (409): a versao_esperada não bate com a do servidor (sync.md, linha
     * 210). [versaoAtualDoServidor] é o erro.versao_atual e [registroDoServidor] vem de registro_servidor.
     */
    data class ConflitoDeVersao(
        val versaoAtualDoServidor: Int,
        val registroDoServidor: RegistroBruto,
    ) : RespostaDaOperacao

    /**
     * resultado "rejeitado" (sync.md, linhas 211 e 215 a 224). Mesmos campos do Rejeitada do core: [status] é
     * o código HTTP equivalente (400, 403, 404, 409 ou 422), [codigo] é o erro.codigo (nulo na validação por
     * campo, que vem sem código), [mensagem] é o erro.detail e [erros] liga cada campo a uma mensagem só. Quando
     * o servidor manda mais de uma mensagem para o mesmo campo, elas são juntadas, como pede o comentário do
     * Rejeitada no core (Sincronizacao.kt, linha 130).
     *
     * Inclui o 409 "duplicado" sem registro (criação com id que o usuário não enxerga, sync.md linha 223).
     */
    data class Rejeitada(
        val status: Int,
        val codigo: String?,
        val mensagem: String,
        val erros: Map<String, String>,
    ) : RespostaDaOperacao

    /**
     * rejeitado 409 com codigo "operacao_reutilizada": o mesmo id_operacao chegou com outro conteúdo ou de
     * outro usuário (sync.md, linha 388). O servidor ainda não devolve isso, porque depende da migração 020,
     * mas o contrato já prevê e por isso o caso é reconhecido aqui.
     */
    data object OperacaoReutilizada : RespostaDaOperacao

    /**
     * Um resultado que este app não sabe ler: um valor de resultado novo, ou um item sem os campos que o caso
     * exige. [codigo] é o valor do campo resultado como veio (texto vazio quando nem isso veio), para
     * diagnóstico. Nunca vira exceção.
     */
    data class Desconhecido(val codigo: String) : RespostaDaOperacao
}

/**
 * Uma página do pull no formato que o servidor manda hoje (sync.md, seção 2): [itens] em ordem crescente de
 * sync_seq, [cursor] (o maior sync_seq da página, ou o próprio desde quando a página vem vazia) e [temMais]
 * (tem_mais). A página seguinte se pede com desde igual a [cursor] enquanto [temMais] for verdadeiro (regra 5,
 * linha 107).
 */
data class PaginaBruta(
    val itens: List<ItemBruto>,
    val cursor: Long,
    val temMais: Boolean,
)

/** Um item de uma página do pull. */
sealed interface ItemBruto {

    /** Atendimento novo ou alterado (removido false): o [registro] é o detalhe completo, com historico. */
    data class Atualizado(val registro: RegistroBruto) : ItemBruto

    /**
     * Tombstone (removido true): o atendimento foi excluído no servidor. Só traz [idAtendimento], [versao] e
     * [syncSeq] (sync.md, linha 93).
     */
    data class Removido(
        val idAtendimento: String,
        val versao: Int,
        val syncSeq: Long,
    ) : ItemBruto

    /**
     * Item de outra entidade. Hoje o servidor só manda "atendimento", mas o campo entidade está reservado para
     * evidência e agendamento em versões futuras (sync.md, linha 89). Em vez de recusar a página inteira, o
     * item chega aqui com a [entidade] e o [json] do item inteiro, e a camada local decide o que fazer.
     */
    data class OutraEntidade(val entidade: String, val json: String) : ItemBruto
}

/**
 * O que uma chamada à API devolve: o [Sucesso] com o valor lido, ou a [Falha] com o motivo. Falha esperada
 * (rede, sessão, lote recusado) nunca vira exceção, para quem chama tratar tudo com um when.
 *
 * No push, a falha pode ser também uma FalhaDoLote, que é um subtipo de FalhaDeTransporte.
 */
sealed interface ResultadoDaChamada<out T> {
    data class Sucesso<out T>(val valor: T) : ResultadoDaChamada<T>
    data class Falha(val falha: FalhaDeTransporte) : ResultadoDaChamada<Nothing>
}
