package com.example.netafim.core.sincronizacao

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

// Formato dos corpos no fio, com os nomes do sync.md. Ficam internos: quem usa o módulo trabalha com
// OperacaoDoPush, RespostaDaOperacao e PaginaBruta.

/**
 * Configuração única de JSON do módulo. ignoreUnknownKeys deixa o app aceitar campos que um servidor mais novo
 * passe a mandar, sem quebrar; explicitNulls = false faz um campo nulo não ir no corpo (é assim que a
 * versao_esperada some na operação de criar) e deixa um campo ausente ser lido como nulo.
 */
internal val jsonDaSincronizacao = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

/** Corpo do POST /sync/push (sync.md, seção 3.1). */
@Serializable
internal data class CorpoDoPushDto(
    val operacoes: List<OperacaoDto>,
)

/** Uma operação do corpo do push, campo a campo como na tabela da seção 3.1. */
@Serializable
internal data class OperacaoDto(
    @SerialName("id_operacao") val idOperacao: String,
    val entidade: String,
    val tipo: String,
    @SerialName("id_atendimento") val idAtendimento: String,
    // Só em atualizar. Nulo não vai no JSON por causa do explicitNulls = false.
    @SerialName("versao_esperada") val versaoEsperada: Int? = null,
    val payload: JsonObject,
)

/**
 * Um item de "resultados" na resposta do push (sync.md, seção 3.4). Todos os campos aceitam ausência, porque
 * cada caso traz um conjunto diferente e a decisão do que é obrigatório fica no interpretador. registro e
 * registro_servidor ficam como JsonElement para o JSON do registro ser guardado inteiro, sem perder campo.
 */
@Serializable
internal data class ResultadoDto(
    @SerialName("id_operacao") val idOperacao: String? = null,
    @SerialName("id_atendimento") val idAtendimento: String? = null,
    val resultado: String? = null,
    val status: Int? = null,
    val comparacao: String? = null,
    val registro: JsonElement? = null,
    @SerialName("registro_servidor") val registroServidor: JsonElement? = null,
    val erro: ErroDto? = null,
)

/**
 * O erro de uma operação (sync.md, seção 1, "Erros por operação", e seção 3.4): codigo, detail, campos na
 * validação por campo e versao_atual no conflito de versão. campos fica como JsonElement porque o servidor
 * manda uma lista de mensagens por campo e, em campos compostos, pode mandar objetos aninhados.
 */
@Serializable
internal data class ErroDto(
    val codigo: String? = null,
    val detail: String? = null,
    val campos: JsonElement? = null,
    @SerialName("versao_atual") val versaoAtual: Int? = null,
)

/** Converte a operação pública no formato do fio. */
internal fun OperacaoDoPush.paraDto() = OperacaoDto(
    idOperacao = idOperacao.valor,
    entidade = entidade,
    tipo = tipo.codigo,
    idAtendimento = idAtendimento,
    versaoEsperada = versaoEsperada,
    payload = payload,
)
