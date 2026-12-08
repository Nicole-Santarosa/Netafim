package com.example.netafim.notificacoes.dados

import com.example.netafim.acesso.dados.ErrosHttp
import com.example.netafim.acesso.dominio.Resultado
import com.example.netafim.notificacoes.dominio.Notificacao
import com.example.netafim.notificacoes.dominio.RepositorioNotificacoes
import java.time.Instant
import java.time.OffsetDateTime
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json

/** Notificações pela API autenticada (com o token da sessão e a renovação do módulo de acesso). */
class RepositorioNotificacoesRemoto(
    private val api: NotificacoesApi,
    private val json: Json,
) : RepositorioNotificacoes {

    private val _naoLidas = MutableStateFlow<Int?>(null)
    override val naoLidas: StateFlow<Int?> = _naoLidas.asStateFlow()

    /** Ids não lidos da última leitura: marcar uma que já estava lida não muda a contagem. */
    private var idsNaoLidos: Set<Int> = emptySet()

    override suspend fun listar(): Resultado<List<Notificacao>> = executar {
        val itens = mutableListOf<NotificacaoDto>()
        var pagina = 1
        while (true) {
            val resposta = api.notificacoes(pagina)
            itens += resposta.results
            if (resposta.next == null) break
            pagina++
        }
        itens.map { it.paraNotificacao() }.also { lista ->
            idsNaoLidos = lista.filterNot { it.lida }.map { it.id }.toSet()
            _naoLidas.value = idsNaoLidos.size
        }
    }

    override suspend fun marcarComoLida(id: Int): Resultado<Notificacao> = executar {
        api.marcarComoLida(id).paraNotificacao()
    }.also { resultado ->
        if (resultado is Resultado.Sucesso && id in idsNaoLidos) {
            idsNaoLidos = idsNaoLidos - id
            _naoLidas.value = idsNaoLidos.size
        }
    }

    private inline fun <T> executar(bloco: () -> T): Resultado<T> = try {
        Resultado.Sucesso(bloco())
    } catch (erro: CancellationException) {
        throw erro
    } catch (erro: Exception) {
        Resultado.Falha(ErrosHttp.mapear(erro, json))
    }
}

internal fun NotificacaoDto.paraNotificacao() = Notificacao(
    id = idNotificacao,
    idAtendimento = idAtendimento,
    tipo = tipo,
    mensagem = mensagem,
    lida = lida,
    dataCriacao = dataCriacao?.let { lerData(it) },
)

/** O DRF manda ISO 8601 com fuso (ex.: `2026-12-02T19:01:39.558883-03:00` ou `...Z`). */
internal fun lerData(texto: String): Instant? =
    runCatching { OffsetDateTime.parse(texto).toInstant() }.getOrNull()
