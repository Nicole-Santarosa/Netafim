package com.example.netafim.core.sincronizacao

import com.example.netafim.core.modelo.IdDaOperacao
import kotlinx.serialization.json.JsonObject

/** Única entidade que o push aceita na v1 (sync.md, seção 3.1, campo entidade). */
const val ENTIDADE_ATENDIMENTO = "atendimento"

/**
 * O tipo de uma operação do push, com o [codigo] exatamente como vai no JSON (sync.md, seção 3.1, campo
 * tipo).
 */
enum class TipoDaOperacao(val codigo: String) {
    CRIAR("criar"),
    ATUALIZAR("atualizar"),
}

/**
 * Uma operação do lote do push, com os mesmos campos do corpo descrito no sync.md (seção 3.1):
 *
 * - [idOperacao]: o UUID gerado no app quando o usuário fez a ação. Vai igual em todo reenvio da mesma
 *   operação, nunca um novo (sync.md, tabela da seção 3.1). É ele que liga cada resultado à operação.
 * - [tipo]: criar ou atualizar.
 * - [idAtendimento]: o UUID do atendimento, também gerado no app.
 * - [versaoEsperada]: só em atualizar, a última versão que o app recebeu do servidor. Em criar fica nulo e
 *   não vai no JSON (o servidor ignoraria de qualquer forma).
 * - [payload]: os campos da operação. Em criar, o corpo inteiro do POST /atendimentos (seção 3.2); em
 *   atualizar, só os campos que o PATCH aceita (seção 3.3). Este módulo não confere o conteúdo: quem valida
 *   é o servidor, e um payload errado volta como resultado rejeitado só daquela operação.
 * - [entidade]: sempre "atendimento" na v1. Fica como campo para o corpo seguir o contrato à risca.
 */
data class OperacaoDoPush(
    val idOperacao: IdDaOperacao,
    val tipo: TipoDaOperacao,
    val idAtendimento: String,
    val versaoEsperada: Int?,
    val payload: JsonObject,
    val entidade: String = ENTIDADE_ATENDIMENTO,
)
