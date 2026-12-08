package com.example.netafim.data.repository

import com.example.netafim.core.modelo.ResultadoDaOperacao
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.security.MessageDigest

/** Representação estável do resultado estruturado e do snapshot bruto recebido do servidor. */
internal object FingerprintResultadoPush {
    fun calcular(
        idAtendimento: String,
        resultado: ResultadoDaOperacao,
        registroServidorJson: String?,
    ): Pair<String, String> {
        val tipo = when (resultado) {
            is ResultadoDaOperacao.Criado -> "Criado"
            is ResultadoDaOperacao.Atualizado -> "Atualizado"
            is ResultadoDaOperacao.DuplicadoIgual -> "DuplicadoIgual"
            is ResultadoDaOperacao.DuplicidadeComConteudoDiferente -> "DuplicidadeComConteudoDiferente"
            is ResultadoDaOperacao.ConflitoDeVersao -> "ConflitoDeVersao"
            is ResultadoDaOperacao.Rejeitada -> "Rejeitada"
            ResultadoDaOperacao.OperacaoReutilizada -> "OperacaoReutilizada"
            is ResultadoDaOperacao.Desconhecido -> "Desconhecido"
        }
        val respostaTipada = when (resultado) {
            is ResultadoDaOperacao.Criado -> resultado.toString()
            is ResultadoDaOperacao.Atualizado -> resultado.toString()
            is ResultadoDaOperacao.DuplicadoIgual -> resultado.toString()
            is ResultadoDaOperacao.DuplicidadeComConteudoDiferente -> resultado.toString()
            is ResultadoDaOperacao.ConflitoDeVersao -> resultado.toString()
            is ResultadoDaOperacao.Rejeitada -> {
                // Ordenar o mapa impede que a ordem de iteração altere a identidade semântica da resposta.
                val erros = resultado.erros.entries.sortedBy { it.key }.joinToString(",", "{", "}") {
                    "${texto(it.key)}:${texto(it.value)}"
                }
                "Rejeitada(status=${resultado.status},codigo=${texto(resultado.codigo)}," +
                    "mensagem=${texto(resultado.mensagem)},erros=$erros)"
            }
            ResultadoDaOperacao.OperacaoReutilizada -> "OperacaoReutilizada"
            is ResultadoDaOperacao.Desconhecido -> "Desconhecido(codigo=${texto(resultado.codigo)})"
        }
        val snapshotCanonico = registroServidorJson?.let(::canonicalizarJson) ?: "null"
        val semantica = """{"idAtendimento":${texto(idAtendimento)},"tipo":${texto(tipo)},"resultado":${texto(respostaTipada)},"registro":$snapshotCanonico}"""
        val digest = MessageDigest.getInstance("SHA-256").digest(semantica.toByteArray(Charsets.UTF_8))
        return tipo to digest.joinToString(separator = "") { byte -> "%02x".format(byte) }
    }

    private fun canonicalizarJson(json: String): String = canonicalizar(JSONObject(json))

    private fun canonicalizar(valor: Any?): String = when {
        valor == null || valor === JSONObject.NULL -> "null"
        valor is JSONObject -> valor.keys().asSequence().toList().sorted().joinToString(",", "{", "}") { chave ->
            "${JSONObject.quote(chave)}:${canonicalizar(valor.get(chave))}"
        }
        valor is JSONArray -> (0 until valor.length()).joinToString(",", "[", "]") { indice ->
            canonicalizar(valor.get(indice))
        }
        valor is String -> JSONObject.quote(valor)
        valor is Number -> runCatching {
            BigDecimal(valor.toString()).stripTrailingZeros().toPlainString()
        }.getOrElse { valor.toString() }
        else -> valor.toString()
    }

    private fun texto(valor: String?): String = valor?.let(JSONObject::quote) ?: "null"
}
