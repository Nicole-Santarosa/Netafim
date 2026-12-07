package com.example.netafim.core.sincronizacao

import com.example.netafim.core.modelo.Atendimento
import com.example.netafim.core.modelo.ConflitoDoAtendimento
import com.example.netafim.core.modelo.Cultura
import com.example.netafim.core.modelo.EventoDoHistorico
import com.example.netafim.core.modelo.ItemDeAtendimento
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.OrigemAtendimento
import com.example.netafim.core.modelo.RegistroDoServidor
import com.example.netafim.core.modelo.SituacaoDeSincronizacao
import com.example.netafim.core.modelo.SituacaoDoProjeto
import com.example.netafim.core.modelo.StatusAtendimento
import com.example.netafim.core.modelo.TipoVenda
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.time.OffsetDateTime
import java.time.format.DateTimeParseException

// Converte o registro de atendimento que o servidor manda (o JSON do detalhe, que é o mesmo do pull, do push e
// da resposta do PATCH, com a chave "historico") no Atendimento do :core:modelo. É aqui que fica a regra de
// mapeamento campo a campo que o RegistroBruto deixou de propósito para depois.
//
// O formato do registro é o do AtendimentoDetalheSerializer do back-end mais a chave historico (sync.md,
// seção 2: "O registro completo tem exatamente as chaves do detalhe, mais historico"). Campos que o core não
// usa (prioridade, contato_solicitante, ids de cliente e distribuidor, datas de controle e outros) são
// ignorados, assim como qualquer chave nova que um servidor mais recente passe a mandar.

/** O que a conversão de um registro devolve. Ela nunca lança exceção: um registro ruim vira [Falhou]. */
sealed interface ConversaoDoRegistro {

    /** O registro foi lido inteiro e virou o [atendimento]. */
    data class Convertido(val atendimento: Atendimento) : ConversaoDoRegistro

    /** O registro não pôde ser lido. O [motivo] diz qual campo estava ausente, com tipo errado ou ilegível. */
    data class Falhou(val motivo: String) : ConversaoDoRegistro
}

/**
 * Converte o [json] de um registro de atendimento no Atendimento do core.
 *
 * [sincronizacao], [conflito] e [erroDeEnvio] não vêm do servidor: são o estado local do registro (o
 * statusLocal do Room, o conflito guardado e a mensagem da última rejeição). O padrão é o de uma cópia que
 * acabou de chegar do servidor: SINCRONIZADO, sem conflito e sem erro, como pede o KDoc do RegistroDoServidor.
 *
 * Campo obrigatório ausente, com tipo errado ou com data ilegível devolve [ConversaoDoRegistro.Falhou] com o
 * nome do campo. Os obrigatórios são id_atendimento, origem, motivo, status e data_abertura, que o servidor
 * sempre manda (nenhum deles aceita nulo no banco).
 */
fun converterRegistro(
    json: String,
    sincronizacao: SituacaoDeSincronizacao = SituacaoDeSincronizacao.SINCRONIZADO,
    conflito: ConflitoDoAtendimento? = null,
    erroDeEnvio: String? = null,
): ConversaoDoRegistro {
    val objeto = try {
        jsonDaSincronizacao.parseToJsonElement(json) as? JsonObject
    } catch (e: SerializationException) {
        null
    } ?: return ConversaoDoRegistro.Falhou("O registro não é um objeto JSON.")

    // Os leitores abaixo lançam CampoIlegivel no primeiro campo ruim. A exceção não sai daqui: vira Falhou.
    return try {
        ConversaoDoRegistro.Convertido(montarAtendimento(objeto, sincronizacao, conflito, erroDeEnvio))
    } catch (e: CampoIlegivel) {
        ConversaoDoRegistro.Falhou(e.message)
    }
}

/**
 * Monta o RegistroDoServidor do core a partir do registro bruto: o atendimento convertido (em SINCRONIZADO,
 * sem conflito e sem erro), a versao e o sync_seq já lidos pelo interpretador e o histórico do próprio
 * atendimento. Devolve nulo quando o JSON não pode ser convertido; o motivo, quando for preciso, sai de
 * [converterRegistro].
 */
fun RegistroBruto.paraRegistroDoServidor(): RegistroDoServidor? {
    val convertido = converterRegistro(json) as? ConversaoDoRegistro.Convertido ?: return null
    val atendimento = convertido.atendimento
    return RegistroDoServidor(
        atendimento = atendimento,
        versao = versao,
        syncSeq = syncSeq,
        historico = atendimento.historico,
    )
}

// Separador do local. É a mesma pontuação da linhaDeLocal do :feature:atendimento.
private const val SEPARADOR_DO_LOCAL = " · "

private fun montarAtendimento(
    objeto: JsonObject,
    sincronizacao: SituacaoDeSincronizacao,
    conflito: ConflitoDoAtendimento?,
    erroDeEnvio: String?,
): Atendimento {
    // Campos de texto livres que aparecem em mais de um lugar do modelo.
    val nomeProdutor = objeto.textoOpcional("nome_produtor")?.trim()
    val nomeFazendaInformado = objeto.textoOpcional("nome_fazenda_informado")
    val cidade = objeto.textoOpcional("cidade")

    val item = ItemDeAtendimento(
        id = objeto.textoObrigatorio("id_atendimento"),
        // O protocolo é gerado pelo servidor. O model do back-end aceita texto vazio como padrão, então
        // vazio ou só espaços é tratado como "ainda sem protocolo", que no core é nulo.
        protocolo = objeto.textoOpcional("numero_protocolo")?.takeIf { it.isNotBlank() },
        // Código desconhecido vira DESCONHECIDO (deCodigo de cada enum): o registro não é descartado por
        // causa de um valor novo do servidor.
        motivo = MotivoAtendimento.deCodigo(objeto.textoObrigatorio("motivo")),
        status = StatusAtendimento.deCodigo(objeto.textoObrigatorio("status")),
        origem = OrigemAtendimento.deCodigo(objeto.textoObrigatorio("origem")),
        abertoEm = objeto.dataObrigatoria("data_abertura"),
        nomeCliente = nomeDoCliente(objeto, nomeProdutor),
        local = linhaDeLocal(nomeFazendaInformado, cidade),
        idTecnicoResponsavel = objeto.inteiroOpcional("id_tecnico_responsavel"),
        sincronizacao = sincronizacao,
    )

    return Atendimento(
        item = item,
        // O core não aceita produtor nulo, mas o servidor aceita (no cliente final o nome do produtor é
        // opcional). Sem nome, a tela recebe texto vazio.
        produtor = nomeProdutor.orEmpty(),
        nomeFazenda = nomeFazendaInformado?.takeIf { it.isNotBlank() },
        cidade = cidade?.takeIf { it.isNotBlank() },
        culturas = lerCulturas(objeto),
        situacaoProjeto = objeto.textoOpcional("situacao_projeto")?.let { SituacaoDoProjeto.deCodigo(it) },
        tipoVenda = objeto.textoOpcional("tipo_venda")?.let { TipoVenda.deCodigo(it) },
        historico = lerHistorico(objeto),
        conflito = conflito,
        erroDeEnvio = erroDeEnvio,
        idSolicitante = objeto.inteiroOpcional("id_solicitante"),
        dataConclusao = objeto.dataOpcional("data_conclusao"),
    )
}

// Nome que aparece nas listas. O certo seria o nome do cliente guardado no snapshot_cliente, mas o servidor
// ainda não preenche o snapshot (contrato atendimentos-openapi.yaml, "Hoje o servidor ainda não a
// preenche") e não há formato definido para ele. Por isso: usa o "nome" do snapshot se ele vier como objeto
// com esse texto; senão, o nome do produtor informado na abertura; senão, nulo. Um snapshot em outro formato
// é ignorado em vez de derrubar o registro, justamente porque o formato ainda não foi combinado.
private fun nomeDoCliente(objeto: JsonObject, nomeProdutor: String?): String? {
    val doSnapshot = ((objeto["snapshot_cliente"] as? JsonObject)?.get("nome") as? JsonPrimitive)
        ?.takeIf { it.isString }
        ?.content
        ?.trim()
    return doSnapshot?.takeIf { it.isNotEmpty() } ?: nomeProdutor?.takeIf { it.isNotEmpty() }
}

// Mesma regra da linhaDeLocal do :feature:atendimento (dominio/DetalheAtendimento.kt), copiada para cá porque
// este módulo não depende das telas: nome da fazenda e cidade sem espaços nas pontas, descartando o que ficar
// vazio, juntos com " · ". Nulo quando não sobra nada, para a tela esconder a linha.
private fun linhaDeLocal(nomeFazenda: String?, cidade: String?): String? =
    listOfNotNull(nomeFazenda, cidade)
        .map { it.trim() }
        .filter { it.isNotEmpty() }
        .takeIf { it.isNotEmpty() }
        ?.joinToString(SEPARADOR_DO_LOCAL)

// culturas: lista de {id_cultura, nome}, na ordem em que o servidor mandou (ele já ordena por nome e id).
// Ausente ou nula vira lista vazia. Um item sem id ou sem nome derruba o registro, com a posição no motivo.
private fun lerCulturas(objeto: JsonObject): List<Cultura> =
    objeto.listaOpcional("culturas").mapIndexed { posicao, elemento ->
        val campo = "culturas[$posicao]"
        val cultura = elemento as? JsonObject ?: throw CampoIlegivel("$campo não é um objeto.")
        Cultura(
            id = cultura.inteiroObrigatorio("id_cultura", "$campo.id_cultura"),
            nome = cultura.textoObrigatorio("nome", "$campo.nome"),
        )
    }

// historico: cada evento {id_historico, tipo_evento, valor_anterior, valor_novo, data_evento} vira um
// EventoDoHistorico, na ordem recebida (o servidor manda do mais antigo para o mais novo, com o id_historico
// desempatando). Ausente ou nulo vira lista vazia.
//
// O servidor também manda origem_evento (usuario ou sistema), mas o EventoDoHistorico do core não tem campo
// para ele, então esse valor não tem destino aqui. Ele continua no JSON que a camada local guarda.
//
// O tipo do evento fica como texto, porque o core trata tipo_evento como texto livre. valor_novo nunca é nulo
// no servidor, mas o core aceita nulo, então ele é lido como opcional.
private fun lerHistorico(objeto: JsonObject): List<EventoDoHistorico> =
    objeto.listaOpcional("historico").mapIndexed { posicao, elemento ->
        val campo = "historico[$posicao]"
        val evento = elemento as? JsonObject ?: throw CampoIlegivel("$campo não é um objeto.")
        EventoDoHistorico(
            id = evento.longoObrigatorio("id_historico", "$campo.id_historico"),
            tipo = evento.textoObrigatorio("tipo_evento", "$campo.tipo_evento"),
            valorAnterior = evento.textoOpcional("valor_anterior", "$campo.valor_anterior"),
            valorNovo = evento.textoOpcional("valor_novo", "$campo.valor_novo"),
            em = evento.dataObrigatoria("data_evento", "$campo.data_evento"),
        )
    }

// ------------------------------------------------------------------ leitores de campo

// Lançada por um leitor quando o campo não serve. Só existe dentro deste arquivo: converterRegistro a captura
// e devolve Falhou com a mensagem. Usar exceção aqui evita checar o retorno de cada campo um por um.
private class CampoIlegivel(override val message: String) : Exception(message)

// Os leitores exigem o tipo certo no JSON, como os do InterpretadorDeSincronizacao: número escrito como texto
// ("8") não vale como número, e vice-versa. Nos opcionais, ausente e null valem nulo, mas um valor presente
// com tipo errado derruba o registro: um registro malformado não pode passar por válido com dado faltando.
// O parâmetro "nome" é o que aparece no motivo da falha (por exemplo historico[2].data_evento).

private fun JsonObject.textoOpcional(chave: String, nome: String = chave): String? {
    val valor = this[chave]
    if (valor == null || valor is JsonNull) return null
    return (valor as? JsonPrimitive)?.takeIf { it.isString }?.content
        ?: throw CampoIlegivel("O campo $nome não é texto.")
}

private fun JsonObject.textoObrigatorio(chave: String, nome: String = chave): String =
    textoOpcional(chave, nome) ?: throw CampoIlegivel("O campo $nome está ausente.")

private fun JsonObject.inteiroOpcional(chave: String, nome: String = chave): Int? {
    val valor = this[chave]
    if (valor == null || valor is JsonNull) return null
    return (valor as? JsonPrimitive)?.takeIf { !it.isString }?.intOrNull
        ?: throw CampoIlegivel("O campo $nome não é um número inteiro.")
}

private fun JsonObject.inteiroObrigatorio(chave: String, nome: String = chave): Int =
    inteiroOpcional(chave, nome) ?: throw CampoIlegivel("O campo $nome está ausente.")

private fun JsonObject.longoObrigatorio(chave: String, nome: String = chave): Long {
    val valor = this[chave]
    if (valor == null || valor is JsonNull) throw CampoIlegivel("O campo $nome está ausente.")
    return (valor as? JsonPrimitive)?.takeIf { !it.isString }?.longOrNull
        ?: throw CampoIlegivel("O campo $nome não é um número inteiro.")
}

// Datas do servidor: ISO 8601 com o deslocamento do fuso do servidor, por exemplo 2026-11-02T11:03:11-03:00,
// com ou sem fração de segundo (sync.md, seção 0, "Datas e fuso"). O OffsetDateTime lê os dois formatos e
// também o Z, e o toInstant deixa a comparação por instante, como o sync.md pede.
private fun JsonObject.dataOpcional(chave: String, nome: String = chave): Instant? {
    val texto = textoOpcional(chave, nome) ?: return null
    return try {
        OffsetDateTime.parse(texto).toInstant()
    } catch (e: DateTimeParseException) {
        throw CampoIlegivel("O campo $nome não é uma data válida: $texto.")
    }
}

private fun JsonObject.dataObrigatoria(chave: String, nome: String = chave): Instant =
    dataOpcional(chave, nome) ?: throw CampoIlegivel("O campo $nome está ausente.")

private fun JsonObject.listaOpcional(chave: String): List<JsonElement> {
    val valor = this[chave]
    if (valor == null || valor is JsonNull) return emptyList()
    return valor as? JsonArray ?: throw CampoIlegivel("O campo $chave não é uma lista.")
}
