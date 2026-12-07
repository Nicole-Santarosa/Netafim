package com.example.netafim.core.sincronizacao

import com.example.netafim.core.modelo.FalhaDeTransporte
import com.example.netafim.core.modelo.FalhaDoLote
import com.example.netafim.core.modelo.IdDaOperacao
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import java.util.concurrent.TimeUnit

// Testes do cliente contra um servidor HTTP falso (MockWebServer), que devolve as respostas no formato do
// docs/api/sync.md. Nada aqui fala com o servidor real. Cada teste confere o que o cliente envia (caminho,
// query e corpo) e o que ele entende da resposta.
class ClienteDeSincronizacaoTest {

    private lateinit var servidor: MockWebServer
    private lateinit var cliente: ClienteDeSincronizacao

    @Before
    fun subirServidor() {
        servidor = MockWebServer()
        servidor.start()
        cliente = clientePara(servidor)
    }

    @After
    fun derrubarServidor() {
        servidor.shutdown()
    }

    // Mesmo formato de base que o app usa (URL_API terminando em /api/v1/). O tempo de leitura curto deixa o
    // teste de tempo esgotado rápido.
    private fun clientePara(servidor: MockWebServer): ClienteDeSincronizacao {
        val http = OkHttpClient.Builder()
            .readTimeout(1, TimeUnit.SECONDS)
            .build()
        val retrofit = Retrofit.Builder()
            .baseUrl(servidor.url("/api/v1/"))
            .client(http)
            .build()
        return ClienteDeSincronizacao(retrofit)
    }

    private fun responder(status: Int, corpo: String) {
        servidor.enqueue(MockResponse().setResponseCode(status).setBody(corpo))
    }

    // ------------------------------------------------------------------ dados de exemplo

    private fun idOperacao(n: Int) = IdDaOperacao("0b6f0000-0000-4000-8000-%012d".format(n))
    private fun idAtendimento(n: Int) = "7c1e0000-0000-4000-8000-%012d".format(n)

    private fun criar(n: Int) = OperacaoDoPush(
        idOperacao = idOperacao(n),
        tipo = TipoDaOperacao.CRIAR,
        idAtendimento = idAtendimento(n),
        versaoEsperada = null,
        payload = buildJsonObject {
            put("id_atendimento", idAtendimento(n))
            put("origem", "cliente_final")
            put("motivo", "duvidas")
            put("tipo_venda", "projeto")
        },
    )

    private fun atualizar(n: Int, versao: Int) = OperacaoDoPush(
        idOperacao = idOperacao(n),
        tipo = TipoDaOperacao.ATUALIZAR,
        idAtendimento = idAtendimento(n),
        versaoEsperada = versao,
        payload = buildJsonObject { put("status", "cancelado") },
    )

    // Registro no formato do detalhe, com um campo nulo e listas aninhadas, para conferir que o JSON guardado
    // não perde nada.
    private fun registro(n: Int, versao: Int = 8, syncSeq: Long = 90431) = """
        {"id_atendimento": "${idAtendimento(n)}", "numero_protocolo": "OS-0042", "status": "aberto",
         "versao": $versao, "sync_seq": $syncSeq, "nome_produtor": null,
         "culturas": [{"id_cultura": 3, "nome": "Cafe"}],
         "historico": [{"id_historico": 501, "tipo_evento": "criado", "origem_evento": "usuario",
                        "valor_anterior": null, "valor_novo": "aberto",
                        "data_evento": "2026-11-02T11:03:11-03:00"}]}
    """.trimIndent()

    private fun resultado(n: Int, conteudo: String) =
        """{"id_operacao": "${idOperacao(n).valor}", "id_atendimento": "${idAtendimento(n)}", $conteudo}"""

    private fun resultados(vararg itens: String) = """{"resultados": [${itens.joinToString(",")}]}"""

    private fun mesmoJson(esperado: String, obtido: String) =
        assertEquals(Json.parseToJsonElement(esperado), Json.parseToJsonElement(obtido))

    private fun <T> sucesso(resultado: ResultadoDaChamada<T>): T {
        assertTrue("esperava sucesso, veio $resultado", resultado is ResultadoDaChamada.Sucesso)
        return (resultado as ResultadoDaChamada.Sucesso).valor
    }

    private fun falha(resultado: ResultadoDaChamada<*>): FalhaDeTransporte {
        assertTrue("esperava falha, veio $resultado", resultado is ResultadoDaChamada.Falha)
        return (resultado as ResultadoDaChamada.Falha).falha
    }

    private suspend fun enviarUma(conteudo: String): RespostaDaOperacao {
        responder(200, resultados(resultado(1, conteudo)))
        return sucesso(cliente.enviarLote(listOf(criar(1)))).single()
    }

    // ------------------------------------------------------------------ push: um teste por caso

    @Test
    fun criadoTrazORegistroComJsonEquivalenteAoOriginal() = runTest {
        val resposta = enviarUma(""""resultado": "criado", "status": 201, "registro": ${registro(1)}""")

        val criado = resposta as RespostaDaOperacao.Criado
        assertEquals(idAtendimento(1), criado.registro.idAtendimento)
        assertEquals(8, criado.registro.versao)
        assertEquals(90431L, criado.registro.syncSeq)
        mesmoJson(registro(1), criado.registro.json)
    }

    @Test
    fun atualizadoTrazORegistroNovo() = runTest {
        val resposta = enviarUma(""""resultado": "atualizado", "status": 200, "registro": ${registro(1, 9, 90500)}""")

        val atualizado = resposta as RespostaDaOperacao.Atualizado
        assertEquals(9, atualizado.registro.versao)
        assertEquals(90500L, atualizado.registro.syncSeq)
        mesmoJson(registro(1, 9, 90500), atualizado.registro.json)
    }

    @Test
    fun duplicadoComComparacaoIgualEhDuplicadoIgual() = runTest {
        val resposta = enviarUma(
            """"resultado": "duplicado", "status": 200, "comparacao": "igual", "registro": ${registro(1)}""",
        )

        val duplicado = resposta as RespostaDaOperacao.DuplicadoIgual
        mesmoJson(registro(1), duplicado.registro.json)
    }

    @Test
    fun duplicadoComComparacaoDiferenteEhDuplicidadeComORegistroDoServidor() = runTest {
        val resposta = enviarUma(
            """"resultado": "duplicado", "status": 409, "comparacao": "diferente",
               "erro": {"codigo": "duplicado", "detail": "Já existe um registro com esses dados."},
               "registro_servidor": ${registro(1, 5)}""",
        )

        val duplicidade = resposta as RespostaDaOperacao.DuplicidadeComConteudoDiferente
        assertEquals("Já existe um registro com esses dados.", duplicidade.mensagem)
        assertEquals(5, duplicidade.registroDoServidor.versao)
        mesmoJson(registro(1, 5), duplicidade.registroDoServidor.json)
    }

    @Test
    fun conflitoDeVersaoTrazAVersaoAtualEORegistroDoServidor() = runTest {
        val resposta = enviarUma(
            """"resultado": "conflito_de_versao", "status": 409,
               "erro": {"codigo": "conflito_de_versao", "detail": "Atualize e tente de novo.", "versao_atual": 8},
               "registro_servidor": ${registro(1)}""",
        )

        val conflito = resposta as RespostaDaOperacao.ConflitoDeVersao
        assertEquals(8, conflito.versaoAtualDoServidor)
        mesmoJson(registro(1), conflito.registroDoServidor.json)
    }

    @Test
    fun rejeitadoPorCampoJuntaAsMensagensDeCadaCampo() = runTest {
        val resposta = enviarUma(
            """"resultado": "rejeitado", "status": 400,
               "erro": {"detail": "Dados inválidos.",
                        "campos": {"tipo_venda": ["Informe o tipo de venda.", "Valor fora da lista."],
                                   "cidade": ["Informe a cidade."]}}""",
        )

        val rejeitada = resposta as RespostaDaOperacao.Rejeitada
        assertEquals(400, rejeitada.status)
        assertNull(rejeitada.codigo)
        assertEquals("Dados inválidos.", rejeitada.mensagem)
        assertEquals(
            mapOf(
                "tipo_venda" to "Informe o tipo de venda. Valor fora da lista.",
                "cidade" to "Informe a cidade.",
            ),
            rejeitada.erros,
        )
    }

    @Test
    fun rejeitadoComCodigoGuardaStatusCodigoEMensagem() = runTest {
        val resposta = enviarUma(
            """"resultado": "rejeitado", "status": 404, "erro": {"codigo": "nao_encontrado", "detail": "Não encontrado."}""",
        )

        assertEquals(
            RespostaDaOperacao.Rejeitada(404, "nao_encontrado", "Não encontrado.", emptyMap()),
            resposta,
        )
    }

    @Test
    fun rejeitado409DuplicadoSemRegistroContinuaRejeitada() = runTest {
        val resposta = enviarUma(
            """"resultado": "rejeitado", "status": 409,
               "erro": {"codigo": "duplicado", "detail": "Já existe um registro com esses dados."}""",
        )

        assertEquals(
            RespostaDaOperacao.Rejeitada(409, "duplicado", "Já existe um registro com esses dados.", emptyMap()),
            resposta,
        )
    }

    @Test
    fun rejeitado409OperacaoReutilizadaTemTipoProprio() = runTest {
        val resposta = enviarUma(
            """"resultado": "rejeitado", "status": 409,
               "erro": {"codigo": "operacao_reutilizada", "detail": "Operação reutilizada."}""",
        )

        assertEquals(RespostaDaOperacao.OperacaoReutilizada, resposta)
    }

    @Test
    fun resultadoQueOAppNaoConheceViraDesconhecido() = runTest {
        val resposta = enviarUma(""""resultado": "aplicado", "status": 200""")

        assertEquals(RespostaDaOperacao.Desconhecido("aplicado"), resposta)
    }

    @Test
    fun criadoSemRegistroViraDesconhecidoEmVezDeExcecao() = runTest {
        val resposta = enviarUma(""""resultado": "criado", "status": 201""")

        assertEquals(RespostaDaOperacao.Desconhecido("criado"), resposta)
    }

    @Test
    fun campoDesconhecidoECampoNuloNaoAtrapalhamALeitura() = runTest {
        // "comparacao" nulo e "aviso_novo" que o app não conhece: o criado continua sendo entendido.
        val resposta = enviarUma(
            """"resultado": "criado", "status": 201, "comparacao": null, "aviso_novo": {"x": 1},
               "registro": ${registro(1)}""",
        )

        assertTrue(resposta is RespostaDaOperacao.Criado)
    }

    // ------------------------------------------------------------------ push: lote

    @Test
    fun loteMistoDevolveUmResultadoPorOperacaoNaOrdemDoEnvio() = runTest {
        responder(
            200,
            resultados(
                resultado(1, """"resultado": "criado", "status": 201, "registro": ${registro(1)}"""),
                resultado(2, """"resultado": "rejeitado", "status": 422, "erro": {"codigo": "regra_de_negocio", "detail": "Transição inválida."}"""),
                resultado(3, """"resultado": "atualizado", "status": 200, "registro": ${registro(3)}"""),
            ),
        )

        val respostas = sucesso(cliente.enviarLote(listOf(criar(1), atualizar(2, 4), atualizar(3, 7))))

        assertEquals(3, respostas.size)
        assertTrue(respostas[0] is RespostaDaOperacao.Criado)
        assertEquals(RespostaDaOperacao.Rejeitada(422, "regra_de_negocio", "Transição inválida.", emptyMap()), respostas[1])
        assertEquals(idAtendimento(3), (respostas[2] as RespostaDaOperacao.Atualizado).registro.idAtendimento)
    }

    @Test
    fun corpoDoPushSegueOContratoEOmiteVersaoEsperadaNaCriacao() = runTest {
        responder(
            200,
            resultados(
                resultado(1, """"resultado": "criado", "status": 201, "registro": ${registro(1)}"""),
                resultado(2, """"resultado": "atualizado", "status": 200, "registro": ${registro(2)}"""),
            ),
        )

        cliente.enviarLote(listOf(criar(1), atualizar(2, 7)))

        val pedido = servidor.takeRequest()
        assertEquals("POST", pedido.method)
        assertEquals("/api/v1/sync/push", pedido.path)
        assertTrue(pedido.getHeader("Content-Type")!!.startsWith("application/json"))
        val operacoes = Json.parseToJsonElement(pedido.body.readUtf8()).jsonObject["operacoes"]!!
            .let { it as kotlinx.serialization.json.JsonArray }
        val primeira = operacoes[0].jsonObject
        assertEquals(
            setOf("id_operacao", "entidade", "tipo", "id_atendimento", "payload"),
            primeira.keys,
        )
        assertEquals(JsonPrimitive(idOperacao(1).valor), primeira["id_operacao"])
        assertEquals(JsonPrimitive("atendimento"), primeira["entidade"])
        assertEquals(JsonPrimitive("criar"), primeira["tipo"])
        assertEquals(criar(1).payload, primeira["payload"])
        val segunda = operacoes[1].jsonObject
        assertEquals(JsonPrimitive("atualizar"), segunda["tipo"])
        assertEquals(JsonPrimitive(7), segunda["versao_esperada"])
        assertEquals(buildJsonObject { put("status", "cancelado") }, segunda["payload"] as JsonObject)
    }

    @Test
    fun loteVazioFalhaSemChamarARede() = runTest {
        val falha = falha(cliente.enviarLote(emptyList()))

        assertTrue(falha is FalhaDoLote.LoteInvalido)
        assertEquals(0, servidor.requestCount)
    }

    @Test
    fun loteCom51OperacoesFalhaSemChamarARede() = runTest {
        val falha = falha(cliente.enviarLote((1..51).map { criar(it) }))

        assertTrue(falha is FalhaDoLote.LoteInvalido)
        assertEquals(0, servidor.requestCount)
    }

    @Test
    fun loteCom50OperacoesEhEnviado() = runTest {
        responder(
            200,
            resultados(*(1..50).map { resultado(it, """"resultado": "criado", "status": 201, "registro": ${registro(it)}""") }
                .toTypedArray()),
        )

        val respostas = sucesso(cliente.enviarLote((1..50).map { criar(it) }))

        assertEquals(50, respostas.size)
        assertEquals(1, servidor.requestCount)
    }

    @Test
    fun status400NoPushEhLoteInvalidoComAMensagemDoServidor() = runTest {
        responder(400, """{"operacoes": ["O lote aceita no máximo 50 operações."]}""")

        val falha = falha(cliente.enviarLote(listOf(criar(1))))

        assertEquals(FalhaDoLote.LoteInvalido("O lote aceita no máximo 50 operações."), falha)
    }

    @Test
    fun status401NoPushEhSessaoInvalida() = runTest {
        responder(401, """{"codigo": "token_invalido", "detail": "Token inválido."}""")

        assertEquals(FalhaDeTransporte.SessaoInvalida, falha(cliente.enviarLote(listOf(criar(1)))))
    }

    @Test
    fun outrosStatusNoPushSaoSemComunicacao() = runTest {
        for (status in listOf(403, 404, 405, 413, 415, 422, 500, 502, 503)) {
            responder(status, """{"detail": "erro"}""")

            assertEquals("status $status", FalhaDeTransporte.SemComunicacao, falha(cliente.enviarLote(listOf(criar(1)))))
        }
    }

    @Test
    fun servidorDesligadoNoPushEhSemComunicacao() = runTest {
        val desligado = MockWebServer().apply { start() }
        val clienteSemServidor = clientePara(desligado)
        desligado.shutdown()

        assertEquals(FalhaDeTransporte.SemComunicacao, falha(clienteSemServidor.enviarLote(listOf(criar(1)))))
    }

    @Test
    fun tempoEsgotadoNoPushEhSemComunicacao() = runTest {
        servidor.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))

        assertEquals(FalhaDeTransporte.SemComunicacao, falha(cliente.enviarLote(listOf(criar(1)))))
    }

    @Test
    fun status200ComCorpoIlegivelNoPushEhSemComunicacao() = runTest {
        for (corpo in listOf("<html>erro</html>", "", "[]", """{"resultados": "x"}""")) {
            responder(200, corpo)

            assertEquals("corpo $corpo", FalhaDeTransporte.SemComunicacao, falha(cliente.enviarLote(listOf(criar(1)))))
        }
    }

    @Test
    fun quantidadeDeResultadosDiferenteDoLoteEhSemComunicacao() = runTest {
        responder(200, resultados(resultado(1, """"resultado": "criado", "status": 201, "registro": ${registro(1)}""")))

        assertEquals(
            FalhaDeTransporte.SemComunicacao,
            falha(cliente.enviarLote(listOf(criar(1), criar(2)))),
        )
    }

    @Test
    fun idOperacaoForaDeOrdemEhSemComunicacao() = runTest {
        responder(
            200,
            resultados(
                resultado(2, """"resultado": "criado", "status": 201, "registro": ${registro(2)}"""),
                resultado(1, """"resultado": "criado", "status": 201, "registro": ${registro(1)}"""),
            ),
        )

        assertEquals(
            FalhaDeTransporte.SemComunicacao,
            falha(cliente.enviarLote(listOf(criar(1), criar(2)))),
        )
    }

    // ------------------------------------------------------------------ pull

    private fun pagina(cursor: Long, temMais: Boolean, vararg itens: String) =
        """{"itens": [${itens.joinToString(",")}], "cursor": $cursor, "tem_mais": $temMais}"""

    private fun itemAtualizado(n: Int, syncSeq: Long) =
        """{"entidade": "atendimento", "removido": false, "registro": ${registro(n, syncSeq = syncSeq)}}"""

    private fun itemRemovido(n: Int, syncSeq: Long) =
        """{"entidade": "atendimento", "removido": true,
            "registro": {"id_atendimento": "${idAtendimento(n)}", "versao": 3, "sync_seq": $syncSeq}}"""

    @Test
    fun pullEnviaDesdeELimiteESemCursor() = runTest {
        responder(200, pagina(120, false))

        cliente.buscarPagina(desde = 120, limite = 200)

        val pedido = servidor.takeRequest()
        assertEquals("GET", pedido.method)
        assertEquals("/api/v1/sync/pull", pedido.requestUrl!!.encodedPath)
        assertEquals("120", pedido.requestUrl!!.queryParameter("desde"))
        assertEquals("200", pedido.requestUrl!!.queryParameter("limite"))
        assertEquals(setOf("desde", "limite"), pedido.requestUrl!!.queryParameterNames)
    }

    @Test
    fun pullComVariasPaginasSegueOCursorAteTemMaisFalso() = runTest {
        responder(200, pagina(90431, true, itemAtualizado(1, 90431)))
        responder(200, pagina(90433, false, itemRemovido(2, 90433)))

        val primeira = sucesso(cliente.buscarPagina(desde = 0, limite = 1))
        assertTrue(primeira.temMais)
        assertEquals(90431L, primeira.cursor)

        val segunda = sucesso(cliente.buscarPagina(desde = primeira.cursor, limite = 1))
        assertFalse(segunda.temMais)
        assertEquals(90433L, segunda.cursor)

        assertEquals("0", servidor.takeRequest().requestUrl!!.queryParameter("desde"))
        assertEquals("90431", servidor.takeRequest().requestUrl!!.queryParameter("desde"))
    }

    @Test
    fun paginaVaziaDevolveOCursorRecebido() = runTest {
        responder(200, pagina(500, false))

        val pagina = sucesso(cliente.buscarPagina(desde = 500, limite = 200))

        assertEquals(PaginaBruta(emptyList(), 500, false), pagina)
    }

    @Test
    fun itemAtualizadoEItemRemovidoSaoLidosNaOrdem() = runTest {
        responder(200, pagina(90433, false, itemAtualizado(1, 90431), itemRemovido(2, 90433)))

        val itens = sucesso(cliente.buscarPagina(desde = 0, limite = 200)).itens

        val atualizado = itens[0] as ItemBruto.Atualizado
        assertEquals(idAtendimento(1), atualizado.registro.idAtendimento)
        mesmoJson(registro(1, syncSeq = 90431), atualizado.registro.json)
        assertEquals(ItemBruto.Removido(idAtendimento(2), 3, 90433), itens[1])
    }

    @Test
    fun itemDeOutraEntidadeChegaSemDerrubarAPagina() = runTest {
        val evidencia = """{"entidade": "evidencia", "removido": false, "registro": {"id": 1}}"""
        responder(200, pagina(10, false, evidencia))

        val item = sucesso(cliente.buscarPagina(desde = 0, limite = 200)).itens.single() as ItemBruto.OutraEntidade

        assertEquals("evidencia", item.entidade)
        mesmoJson(evidencia, item.json)
    }

    @Test
    fun pullComCampoDesconhecidoECampoNulo() = runTest {
        val corpo = """{"itens": [${itemAtualizado(1, 7)}], "cursor": 7, "tem_mais": false, "versao_contrato": null,
                        "extra": {"a": 1}}"""
        responder(200, corpo)

        val pagina = sucesso(cliente.buscarPagina(desde = 0, limite = 200))

        assertEquals(1, pagina.itens.size)
        // O nome_produtor nulo do registro continua no JSON guardado.
        val guardado = Json.parseToJsonElement((pagina.itens[0] as ItemBruto.Atualizado).registro.json).jsonObject
        assertTrue(guardado.containsKey("nome_produtor"))
    }

    @Test
    fun limiteForaDaFaixaEDesdeNegativoFalhamSemChamarARede() = runTest {
        for ((desde, limite) in listOf(0L to 0, 0L to 501, -1L to 200)) {
            val falha = falha(cliente.buscarPagina(desde, limite))

            assertTrue("desde $desde, limite $limite", falha is FalhaDeTransporte.PedidoRecusado)
        }
        assertEquals(0, servidor.requestCount)
    }

    @Test
    fun limitesDaFaixaSaoAceitos() = runTest {
        responder(200, pagina(0, false))
        responder(200, pagina(0, false))

        sucesso(cliente.buscarPagina(desde = 0, limite = 1))
        sucesso(cliente.buscarPagina(desde = 0, limite = 500))
    }

    @Test
    fun status400NoPullEhPedidoRecusadoComAMensagemDoServidor() = runTest {
        responder(400, """{"desde": ["Informe um número inteiro."]}""")

        assertEquals(
            FalhaDeTransporte.PedidoRecusado("Informe um número inteiro."),
            falha(cliente.buscarPagina(desde = 0, limite = 200)),
        )
    }

    @Test
    fun status400SemCorpoLegivelUsaMensagemPadrao() = runTest {
        responder(400, "<html>Bad Request</html>")

        val falha = falha(cliente.buscarPagina(desde = 0, limite = 200)) as FalhaDeTransporte.PedidoRecusado

        assertEquals("O servidor recusou o pedido de sincronização.", falha.mensagem)
    }

    @Test
    fun status401NoPullEhSessaoInvalida() = runTest {
        responder(401, """{"detail": "As credenciais de autenticação não foram fornecidas."}""")

        assertEquals(FalhaDeTransporte.SessaoInvalida, falha(cliente.buscarPagina(desde = 0, limite = 200)))
    }

    @Test
    fun outrosStatusNoPullSaoSemComunicacao() = runTest {
        for (status in listOf(403, 404, 405, 415, 422, 500, 502, 503)) {
            responder(status, """{"detail": "erro"}""")

            assertEquals("status $status", FalhaDeTransporte.SemComunicacao, falha(cliente.buscarPagina(0, 200)))
        }
    }

    @Test
    fun servidorDesligadoNoPullEhSemComunicacao() = runTest {
        val desligado = MockWebServer().apply { start() }
        val clienteSemServidor = clientePara(desligado)
        desligado.shutdown()

        assertEquals(FalhaDeTransporte.SemComunicacao, falha(clienteSemServidor.buscarPagina(0, 200)))
    }

    @Test
    fun status200ComCorpoIlegivelNoPullEhSemComunicacao() = runTest {
        val ilegiveis = listOf(
            "não é json",
            """{"itens": [], "tem_mais": false}""",
            """{"itens": [], "cursor": "10", "tem_mais": false}""",
            """{"itens": [{"entidade": "atendimento", "removido": false, "registro": {"id_atendimento": "x"}}],
                "cursor": 1, "tem_mais": false}""",
        )
        for (corpo in ilegiveis) {
            responder(200, corpo)

            assertEquals("corpo $corpo", FalhaDeTransporte.SemComunicacao, falha(cliente.buscarPagina(0, 200)))
        }
    }
}
