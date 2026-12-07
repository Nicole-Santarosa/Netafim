package com.example.netafim.core.sincronizacao

import com.example.netafim.core.modelo.FalhaDeTransporte
import com.example.netafim.core.modelo.FalhaDoLote
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.Retrofit
import java.io.IOException

/** Tamanho máximo do lote do push (sync.md, linha 161). */
const val MAXIMO_DE_OPERACOES_POR_LOTE = 50

/** Faixa do parâmetro limite do pull (sync.md, linha 43). */
val FAIXA_DO_LIMITE_DO_PULL = 1..500

/**
 * Faz as duas chamadas da sincronização. Recebe o [retrofit] pronto, que deve ser o autenticado do módulo de
 * acesso (AcessoGrafo.retrofitAutenticado): ele já põe o token e já tenta renovar a sessão no 401, então aqui
 * não há nada de autenticação. O Retrofit não precisa de conversor, porque este cliente escreve e lê o JSON
 * sozinho.
 *
 * As duas funções nunca lançam exceção por falha esperada: devolvem ResultadoDaChamada. Cancelamento da
 * corrotina continua propagando normalmente. Não há nova tentativa nem cursor aqui: repetir, esperar e guardar
 * a posição é do coordenador do ciclo, na camada local.
 *
 * Implementa TransporteDeSincronizacao para o CoordenadorDoCiclo poder ser testado com um transporte falso.
 */
class ClienteDeSincronizacao(retrofit: Retrofit) : TransporteDeSincronizacao {

    private val api: SyncApi = retrofit.create(SyncApi::class.java)

    /**
     * Envia um lote de operações ao POST /sync/push e devolve um resultado por operação, na ordem do lote.
     *
     * O lote precisa ter de 1 a [MAXIMO_DE_OPERACOES_POR_LOTE] operações (sync.md, linha 161). Fora disso a
     * falha é local, FalhaDoLote.LoteInvalido, e nada é enviado: o servidor recusaria o lote inteiro do mesmo
     * jeito, e não faz sentido gastar a chamada.
     */
    override suspend fun enviarLote(operacoes: List<OperacaoDoPush>): ResultadoDaChamada<List<RespostaDaOperacao>> {
        if (operacoes.size !in 1..MAXIMO_DE_OPERACOES_POR_LOTE) {
            return ResultadoDaChamada.Falha(
                FalhaDoLote.LoteInvalido(
                    "O lote precisa ter de 1 a $MAXIMO_DE_OPERACOES_POR_LOTE operações, e tem ${operacoes.size}.",
                ),
            )
        }
        val corpo = jsonDaSincronizacao
            .encodeToString(CorpoDoPushDto.serializer(), CorpoDoPushDto(operacoes.map { it.paraDto() }))
            .toRequestBody(TIPO_JSON)
        val ids = operacoes.map { it.idOperacao }
        return chamar({ api.push(corpo) }) { status, texto ->
            InterpretadorDeSincronizacao.interpretarPush(status, texto, ids)
        }
    }

    /**
     * Pede uma página ao GET /sync/pull, com os atendimentos de sync_seq maior que [desde], no máximo [limite].
     *
     * Valida antes de chamar a rede as mesmas faixas que o servidor valida (sync.md, linhas 42 e 43): desde a
     * partir de 0 e limite de 1 a 500. Fora delas a falha é local, FalhaDeTransporte.PedidoRecusado, igual ao
     * que o 400 do servidor viraria. A sobreposição do cursor (desde = max(0, cursor - 1000), linha 102) é
     * responsabilidade de quem chama.
     */
    override suspend fun buscarPagina(desde: Long, limite: Int): ResultadoDaChamada<PaginaBruta> {
        if (desde < 0) {
            return ResultadoDaChamada.Falha(
                FalhaDeTransporte.PedidoRecusado("O desde do pull não pode ser negativo, e é $desde."),
            )
        }
        if (limite !in FAIXA_DO_LIMITE_DO_PULL) {
            return ResultadoDaChamada.Falha(
                FalhaDeTransporte.PedidoRecusado(
                    "O limite do pull precisa ficar entre ${FAIXA_DO_LIMITE_DO_PULL.first} e " +
                        "${FAIXA_DO_LIMITE_DO_PULL.last}, e é $limite.",
                ),
            )
        }
        return chamar({ api.pull(desde, limite) }) { status, texto ->
            InterpretadorDeSincronizacao.interpretarPull(status, texto)
        }
    }

    /**
     * Faz a chamada, lê o corpo (o de sucesso ou o de erro, conforme o status) e entrega os dois ao
     * interpretador. Erro de entrada e saída, que inclui servidor fora do ar, conexão recusada e tempo
     * esgotado, vira SemComunicacao (sync.md, linha 287): a fila e o cursor ficam como estão.
     */
    private suspend fun <T> chamar(
        requisicao: suspend () -> Response<ResponseBody>,
        interpretar: (status: Int, corpo: String?) -> ResultadoDaChamada<T>,
    ): ResultadoDaChamada<T> = try {
        val resposta = requisicao()
        val corpo = (if (resposta.isSuccessful) resposta.body() else resposta.errorBody())?.use { it.string() }
        interpretar(resposta.code(), corpo)
    } catch (e: IOException) {
        ResultadoDaChamada.Falha(FalhaDeTransporte.SemComunicacao)
    }

    private companion object {
        val TIPO_JSON = "application/json".toMediaType()
    }
}
