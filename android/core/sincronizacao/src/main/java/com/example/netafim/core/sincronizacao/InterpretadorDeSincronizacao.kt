package com.example.netafim.core.sincronizacao

import com.example.netafim.core.modelo.FalhaDeTransporte
import com.example.netafim.core.modelo.FalhaDoLote
import com.example.netafim.core.modelo.IdDaOperacao
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

/**
 * Traduz o status HTTP e o corpo de uma resposta da sincronização para os tipos do módulo. Não faz rede nem
 * guarda estado: recebe o que chegou e devolve o que aquilo significa. Fica separado do cliente para cada
 * regra do sync.md poder ser testada sem servidor.
 *
 * Regra geral da resposta inteira (sync.md, seção 1 e tabelas da seção 4):
 * - 200 é o único status de sucesso das duas rotas. O corpo é lido; se não der para ler, conta como falha de
 *   comunicação.
 * - 400 no push é o lote recusado inteiro (FalhaDoLote.LoteInvalido, linha 161); 400 no pull é pedido com
 *   desde ou limite inválido (FalhaDeTransporte.PedidoRecusado, linha 45).
 * - 401 é sessão inválida (linhas 29 e 288). A renovação do token já foi tentada pelo OkHttp autenticado do
 *   módulo de acesso; se o 401 chegou até aqui, a renovação não resolveu.
 * - Qualquer outro status é FalhaDeTransporte.SemComunicacao: a fila e o cursor ficam como estão e a próxima
 *   tentativa repete o pedido. O SemComunicacao do core não tem campo para o motivo, então o status que causou
 *   a falha não é devolvido; o core não foi alterado para isso.
 */
object InterpretadorDeSincronizacao {

    /**
     * Interpreta a resposta do POST /sync/push. [idsEnviados] são os id_operacao do lote, na ordem em que
     * foram enviados: servem para conferir que a resposta corresponde ao lote.
     *
     * Num 200, devolve um RespostaDaOperacao por operação, na mesma ordem do envio (sync.md, linha 187). Se a
     * lista de resultados não tiver o mesmo tamanho do lote, ou se algum id_operacao devolvido não bater com o
     * da mesma posição, a resposta não dá para correlacionar com segurança e vale como SemComunicacao: nenhuma
     * operação é dada como concluída e o lote é reenviado depois, o que é seguro pela idempotência (seção
     * 3.6).
     */
    fun interpretarPush(
        status: Int,
        corpo: String?,
        idsEnviados: List<IdDaOperacao>,
    ): ResultadoDaChamada<List<RespostaDaOperacao>> = when (status) {
        200 -> lerResultadosDoPush(corpo, idsEnviados)
        400 -> ResultadoDaChamada.Falha(
            FalhaDoLote.LoteInvalido(mensagemDoErro(corpo, "O servidor recusou o lote de sincronização.")),
        )
        401 -> ResultadoDaChamada.Falha(FalhaDeTransporte.SessaoInvalida)
        else -> ResultadoDaChamada.Falha(FalhaDeTransporte.SemComunicacao)
    }

    /**
     * Interpreta a resposta do GET /sync/pull. Num 200, a página é lida inteira ou não é lida: um item que não
     * dá para entender derruba a página toda como SemComunicacao, porque a camada local aplica a página numa
     * transação só e só depois avança o cursor (sync.md, linha 295). Aplicar meia página e avançar o cursor
     * perderia o item ruim de vez.
     */
    fun interpretarPull(status: Int, corpo: String?): ResultadoDaChamada<PaginaBruta> = when (status) {
        200 -> lerPagina(corpo)?.let { ResultadoDaChamada.Sucesso(it) }
            ?: ResultadoDaChamada.Falha(FalhaDeTransporte.SemComunicacao)
        400 -> ResultadoDaChamada.Falha(
            FalhaDeTransporte.PedidoRecusado(
                mensagemDoErro(corpo, "O servidor recusou o pedido de sincronização."),
            ),
        )
        401 -> ResultadoDaChamada.Falha(FalhaDeTransporte.SessaoInvalida)
        else -> ResultadoDaChamada.Falha(FalhaDeTransporte.SemComunicacao)
    }

    /**
     * Traduz UM item de "resultados" do push para RespostaDaOperacao, seguindo a tabela da seção 3.4 do
     * sync.md. Nunca lança: o que não se encaixa em nenhum caso, ou que chega sem o que o caso exige, vira
     * Desconhecido com o valor de "resultado" recebido.
     */
    fun interpretarResultado(item: JsonElement): RespostaDaOperacao {
        val dto = try {
            jsonDaSincronizacao.decodeFromJsonElement(ResultadoDto.serializer(), item)
        } catch (e: SerializationException) {
            return RespostaDaOperacao.Desconhecido(resultadoInformado(item))
        } catch (e: IllegalArgumentException) {
            return RespostaDaOperacao.Desconhecido(resultadoInformado(item))
        }
        val resultado = dto.resultado ?: return RespostaDaOperacao.Desconhecido("")

        val resposta: RespostaDaOperacao? = when (resultado) {
            // Sucessos: o detalhe novo vem em "registro".
            "criado" -> lerRegistro(dto.registro)?.let { RespostaDaOperacao.Criado(it) }
            "atualizado" -> lerRegistro(dto.registro)?.let { RespostaDaOperacao.Atualizado(it) }

            // O mesmo valor "duplicado" cobre dois casos opostos, separados pelo campo comparacao (linhas 208
            // e 209). No igual o registro vem em "registro"; no diferente, em "registro_servidor".
            "duplicado" -> when (dto.comparacao) {
                "igual" -> lerRegistro(dto.registro)?.let { RespostaDaOperacao.DuplicadoIgual(it) }
                "diferente" -> lerRegistro(dto.registroServidor)?.let {
                    RespostaDaOperacao.DuplicidadeComConteudoDiferente(it, dto.erro?.detail.orEmpty())
                }
                else -> null
            }

            // Conflito de versão: versao_atual vem dentro de erro e o registro atual em registro_servidor
            // (linha 210). Se a versao_atual faltar, vale a do próprio registro do servidor, que é a mesma
            // informação: o registro é o atual, então a versão dele é a versão atual.
            "conflito_de_versao" -> lerRegistro(dto.registroServidor)?.let {
                RespostaDaOperacao.ConflitoDeVersao(dto.erro?.versaoAtual ?: it.versao, it)
            }

            "rejeitado" -> lerRejeicao(dto)

            else -> null
        }
        return resposta ?: RespostaDaOperacao.Desconhecido(resultado)
    }

    // ---------------------------------------------------------------- push

    private fun lerResultadosDoPush(
        corpo: String?,
        idsEnviados: List<IdDaOperacao>,
    ): ResultadoDaChamada<List<RespostaDaOperacao>> {
        val semComunicacao = ResultadoDaChamada.Falha(FalhaDeTransporte.SemComunicacao)
        val resultados = lerObjeto(corpo)?.get("resultados") as? JsonArray ?: return semComunicacao
        if (resultados.size != idsEnviados.size) return semComunicacao

        // O servidor devolve o id_operacao como recebeu (sync.md, linha 154). Um id diferente na mesma posição
        // quer dizer que a ordem não é confiável. A comparação ignora maiúsculas porque UUID é o mesmo valor
        // escrito de qualquer jeito. Item sem id_operacao legível segue para o interpretador, que decide.
        resultados.forEachIndexed { posicao, item ->
            val devolvido = ((item as? JsonObject)?.get("id_operacao") as? JsonPrimitive)
                ?.takeIf { it.isString }?.content
            if (devolvido != null && !devolvido.equals(idsEnviados[posicao].valor, ignoreCase = true)) {
                return semComunicacao
            }
        }
        return ResultadoDaChamada.Sucesso(resultados.map(::interpretarResultado))
    }

    /**
     * Rejeição de uma operação. O 409 com codigo operacao_reutilizada tem tipo próprio (sync.md, linha 388);
     * todo o resto, inclusive o 409 duplicado sem registro, é Rejeitada. Sem status não dá para montar a
     * Rejeitada, então o item fica como Desconhecido.
     */
    private fun lerRejeicao(dto: ResultadoDto): RespostaDaOperacao? {
        val status = dto.status ?: return null
        val erro = dto.erro
        if (status == 409 && erro?.codigo == "operacao_reutilizada") {
            return RespostaDaOperacao.OperacaoReutilizada
        }
        return RespostaDaOperacao.Rejeitada(
            status = status,
            codigo = erro?.codigo,
            mensagem = erro?.detail.orEmpty(),
            erros = juntarMensagensPorCampo(erro?.campos),
        )
    }

    /**
     * O servidor manda erro.campos como {"campo": ["mensagem 1", "mensagem 2"]} (sync.md, linha 217), e em
     * campos compostos pode aninhar listas e objetos. O Rejeitada do core guarda uma mensagem por campo, então
     * todas as mensagens de um campo são juntadas com um espaço, na ordem em que vieram. Campo sem nenhuma
     * mensagem de texto fica de fora.
     */
    private fun juntarMensagensPorCampo(campos: JsonElement?): Map<String, String> {
        val objeto = campos as? JsonObject ?: return emptyMap()
        return objeto.mapNotNull { (campo, valor) ->
            textosDe(valor).joinToString(" ").takeIf { it.isNotBlank() }?.let { campo to it }
        }.toMap()
    }

    // ---------------------------------------------------------------- pull

    private fun lerPagina(corpo: String?): PaginaBruta? {
        val raiz = lerObjeto(corpo) ?: return null
        val itens = raiz["itens"] as? JsonArray ?: return null
        val cursor = longo(raiz["cursor"]) ?: return null
        val temMais = booleano(raiz["tem_mais"]) ?: return null
        val lidos = itens.map { lerItem(it) ?: return null }
        return PaginaBruta(itens = lidos, cursor = cursor, temMais = temMais)
    }

    /**
     * Um item do pull (sync.md, linhas 88 a 93): entidade, removido e registro. Com removido true, o registro é
     * o tombstone (só id, versao e sync_seq); com false, é o detalhe completo. Devolve nulo quando falta algo
     * obrigatório, e aí a página inteira é recusada.
     */
    private fun lerItem(elemento: JsonElement): ItemBruto? {
        val item = elemento as? JsonObject ?: return null
        val entidade = texto(item["entidade"]) ?: return null
        if (entidade != ENTIDADE_ATENDIMENTO) {
            return ItemBruto.OutraEntidade(entidade, escrever(item))
        }
        val removido = booleano(item["removido"]) ?: return null
        val registro = lerRegistro(item["registro"]) ?: return null
        return if (removido) {
            ItemBruto.Removido(registro.idAtendimento, registro.versao, registro.syncSeq)
        } else {
            ItemBruto.Atualizado(registro)
        }
    }

    // ---------------------------------------------------------------- comum

    /**
     * Lê um registro de atendimento: tira id_atendimento, versao e sync_seq e guarda o objeto inteiro como
     * texto. Devolve nulo se não for um objeto ou se faltar um dos três, que o sync.md garante.
     */
    private fun lerRegistro(elemento: JsonElement?): RegistroBruto? {
        val objeto = elemento as? JsonObject ?: return null
        val idAtendimento = texto(objeto["id_atendimento"]) ?: return null
        val versao = inteiro(objeto["versao"]) ?: return null
        val syncSeq = longo(objeto["sync_seq"]) ?: return null
        return RegistroBruto(
            json = escrever(objeto),
            idAtendimento = idAtendimento,
            versao = versao,
            syncSeq = syncSeq,
        )
    }

    /**
     * Mensagem de um 400 do lote ou do pull, que vem no formato padrão do DRF ({"campo": ["mensagem"]}, sync.md
     * linhas 31 e 45). Junta todos os textos do corpo. Se o corpo não for JSON ou não tiver texto, usa o
     * [padrao], para não repassar ao usuário uma página de erro do servidor.
     */
    private fun mensagemDoErro(corpo: String?, padrao: String): String {
        val objeto = lerObjeto(corpo) ?: return padrao
        return textosDe(objeto).joinToString(" ").ifBlank { padrao }
    }

    /** Todos os textos de um valor JSON, percorrendo listas e objetos, na ordem em que aparecem. */
    private fun textosDe(valor: JsonElement): List<String> = when (valor) {
        is JsonNull -> emptyList()
        is JsonPrimitive -> listOf(valor.content)
        is JsonArray -> valor.flatMap(::textosDe)
        is JsonObject -> valor.values.flatMap(::textosDe)
    }

    /** O valor do campo "resultado" de um item, quando ele existe e é texto, para o Desconhecido. */
    private fun resultadoInformado(item: JsonElement): String =
        texto((item as? JsonObject)?.get("resultado")).orEmpty()

    /** Lê o corpo como objeto JSON. Corpo vazio, que não é JSON ou que não é objeto devolve nulo. */
    private fun lerObjeto(corpo: String?): JsonObject? {
        if (corpo.isNullOrBlank()) return null
        return try {
            jsonDaSincronizacao.parseToJsonElement(corpo) as? JsonObject
        } catch (e: SerializationException) {
            null
        }
    }

    private fun escrever(elemento: JsonElement): String =
        jsonDaSincronizacao.encodeToString(JsonElement.serializer(), elemento)

    // Leitores de campo. Exigem o tipo certo no JSON: um número escrito como texto ("8") não é aceito como
    // número, e vice-versa, para um registro malformado não passar por válido.
    private fun texto(valor: JsonElement?): String? =
        (valor as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun inteiro(valor: JsonElement?): Int? =
        (valor as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull

    private fun longo(valor: JsonElement?): Long? =
        (valor as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull

    private fun booleano(valor: JsonElement?): Boolean? =
        (valor as? JsonPrimitive)?.takeIf { !it.isString }?.booleanOrNull
}
