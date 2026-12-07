package com.example.netafim.core.sincronizacao

import com.example.netafim.core.modelo.RegistroDoServidor
import com.example.netafim.core.modelo.ResultadoDaOperacao

// Passa a resposta de uma operação do push do formato deste módulo (RespostaDaOperacao, com o registro em
// JSON) para o formato do core (ResultadoDaOperacao, com o registro já convertido em RegistroDoServidor). A
// camada local precisa das duas coisas: o resultado do core, para decidir o estado do registro, e o JSON
// bruto, que é o que ela guarda no dadosJson.

/** Código usado quando o servidor mandou um registro que o app não consegue converter. */
const val CODIGO_REGISTRO_ILEGIVEL = "registro_ilegivel"

/**
 * O resultado no formato do core e o [registroJson] do mesmo registro, como o servidor mandou. O JSON só
 * existe nos casos que trazem registro (Criado, Atualizado, DuplicadoIgual, DuplicidadeComConteudoDiferente e
 * ConflitoDeVersao); nos outros é nulo.
 */
data class ResultadoComRegistro(
    val resultado: ResultadoDaOperacao,
    val registroJson: String?,
)

/**
 * Converte caso a caso, mantendo os campos. Se o registro de um caso que traz registro não puder ser
 * convertido em RegistroDoServidor, o resultado vira ResultadoDaOperacao.Desconhecido("registro_ilegivel"),
 * sem JSON. Assim a camada local trata como um resultado que o app não entende (registro em ERRO, sem reenvio
 * automático e nunca como sucesso, conforme o KDoc do Desconhecido no core), em vez de gravar um registro que
 * ela não conseguiria mostrar.
 */
fun RespostaDaOperacao.paraResultadoDaOperacao(): ResultadoComRegistro = when (this) {
    is RespostaDaOperacao.Criado -> comRegistro(registro) { ResultadoDaOperacao.Criado(it) }
    is RespostaDaOperacao.Atualizado -> comRegistro(registro) { ResultadoDaOperacao.Atualizado(it) }
    is RespostaDaOperacao.DuplicadoIgual -> comRegistro(registro) { ResultadoDaOperacao.DuplicadoIgual(it) }
    is RespostaDaOperacao.DuplicidadeComConteudoDiferente -> comRegistro(registroDoServidor) {
        ResultadoDaOperacao.DuplicidadeComConteudoDiferente(it, mensagem)
    }
    is RespostaDaOperacao.ConflitoDeVersao -> comRegistro(registroDoServidor) {
        ResultadoDaOperacao.ConflitoDeVersao(versaoAtualDoServidor, it)
    }
    is RespostaDaOperacao.Rejeitada -> ResultadoComRegistro(
        ResultadoDaOperacao.Rejeitada(status, codigo, mensagem, erros),
        registroJson = null,
    )
    RespostaDaOperacao.OperacaoReutilizada -> ResultadoComRegistro(ResultadoDaOperacao.OperacaoReutilizada, null)
    is RespostaDaOperacao.Desconhecido -> ResultadoComRegistro(ResultadoDaOperacao.Desconhecido(codigo), null)
}

// Converte o registro e monta o caso com ele, levando junto o JSON bruto. Registro ilegível vira Desconhecido.
private fun comRegistro(
    bruto: RegistroBruto,
    montar: (RegistroDoServidor) -> ResultadoDaOperacao,
): ResultadoComRegistro {
    val registro = bruto.paraRegistroDoServidor()
        ?: return ResultadoComRegistro(ResultadoDaOperacao.Desconhecido(CODIGO_REGISTRO_ILEGIVEL), null)
    return ResultadoComRegistro(montar(registro), bruto.json)
}
