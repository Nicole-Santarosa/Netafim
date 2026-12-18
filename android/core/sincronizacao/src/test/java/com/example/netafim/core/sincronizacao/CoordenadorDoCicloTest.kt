package com.example.netafim.core.sincronizacao

import com.example.netafim.core.modelo.FalhaDePersistenciaLocal
import com.example.netafim.core.modelo.FalhaDeTransporte
import com.example.netafim.core.modelo.IdDaOperacao
import com.example.netafim.core.modelo.MotivoDaResincronizacaoCompleta
import com.example.netafim.core.modelo.ResultadoDaOperacao
import com.example.netafim.core.modelo.ResultadoDoCiclo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

// Testes do coordenador do ciclo com falsos das quatro pontas (transporte, fila, aplicação local e cursor),
// sem rede nem banco. Os falsos guardam tudo o que receberam, para cada teste conferir a ordem das chamadas e
// o que ficou na fila e no cursor.
@OptIn(ExperimentalCoroutinesApi::class)
class CoordenadorDoCicloTest {

    private val usuario = 7

    // ------------------------------------------------------------------ dados de exemplo

    private fun idOperacao(n: Int) = IdDaOperacao("0b6f0000-0000-4000-8000-%012d".format(n))
    private fun idAtendimento(n: Int) = "7c1e0000-0000-4000-8000-%012d".format(n)

    // feitoEm com o número embutido, para a ordem alfabética ser a ordem numérica.
    private fun operacao(n: Int, payload: String = """{"motivo": "duvidas"}""") = OperacaoNaFila(
        idOperacao = idOperacao(n),
        tipo = TipoDaOperacao.CRIAR,
        idAtendimento = idAtendimento(n),
        versaoEsperada = null,
        payloadJson = payload,
        feitoEm = "2026-11-02T10:%02d:%02d-03:00".format(n / 60, n % 60),
    )

    private fun registro(idAtendimento: String, syncSeq: Long = 1) = RegistroBruto(
        json = """
            {"id_atendimento": "$idAtendimento", "numero_protocolo": "OS-0001", "origem": "netafim",
             "motivo": "duvidas", "status": "aberto", "data_abertura": "2026-11-02T11:03:11-03:00",
             "versao": 1, "sync_seq": $syncSeq, "historico": []}
        """.trimIndent(),
        idAtendimento = idAtendimento,
        versao = 1,
        syncSeq = syncSeq,
    )

    private fun atualizado(n: Int) = ItemBruto.Atualizado(registro(idAtendimento(n), n.toLong()))

    private fun pagina(cursor: Long, temMais: Boolean, vararg itens: ItemBruto) =
        ResultadoDaChamada.Sucesso(PaginaBruta(itens.toList(), cursor, temMais))

    // ------------------------------------------------------------------ falsos

    private class TransporteFalso : TransporteDeSincronizacao {
        val lotes = mutableListOf<List<OperacaoDoPush>>()
        val desdes = mutableListOf<Long>()
        val limites = mutableListOf<Int>()

        // Resposta do push. O padrão responde Criado para cada operação, com o registro do atendimento dela.
        var aoEnviar: (List<OperacaoDoPush>) -> ResultadoDaChamada<List<RespostaDaOperacao>> = { lote ->
            ResultadoDaChamada.Sucesso(lote.map { RespostaDaOperacao.Criado(registroDe(it.idAtendimento)) })
        }

        // Quando preenchido, o envio espera o portão abrir. Serve para o teste de ciclos simultâneos.
        var portao: CompletableDeferred<Unit>? = null

        // Páginas do pull, na ordem. Sem página na fila, devolve uma página vazia no próprio desde.
        val paginas = ArrayDeque<ResultadoDaChamada<PaginaBruta>>()

        override suspend fun enviarLote(operacoes: List<OperacaoDoPush>): ResultadoDaChamada<List<RespostaDaOperacao>> {
            lotes += operacoes
            portao?.await()
            return aoEnviar(operacoes)
        }

        override suspend fun buscarPagina(desde: Long, limite: Int): ResultadoDaChamada<PaginaBruta> {
            desdes += desde
            limites += limite
            return paginas.removeFirstOrNull() ?: ResultadoDaChamada.Sucesso(PaginaBruta(emptyList(), desde, false))
        }

        companion object {
            fun registroDe(idAtendimento: String) = RegistroBruto(
                json = """
                    {"id_atendimento": "$idAtendimento", "numero_protocolo": "OS-0001", "origem": "netafim",
                     "motivo": "duvidas", "status": "aberto", "data_abertura": "2026-11-02T11:03:11-03:00"}
                """.trimIndent(),
                idAtendimento = idAtendimento,
                versao = 1,
                syncSeq = 1,
            )
        }
    }

    // Fila em memória. O estado de cada operação é texto, como no Room, e cada chamada fica registrada.
    private class FilaFalsa(operacoes: List<OperacaoNaFila>) : FilaDeOperacoes {
        val operacoes = operacoes.associateBy { it.idOperacao }
        val estados = operacoes.associate { it.idOperacao to "pendente" }.toMutableMap()
        val tentativas = mutableMapOf<IdDaOperacao, Int>()
        var chamadasDePendentes = 0

        // Quando preenchido, marcar esta operação em processamento lança exceção, como um Room com defeito.
        var falharAoMarcar: IdDaOperacao? = null

        override suspend fun pendentes(usuarioDonoId: Int): List<OperacaoNaFila> {
            chamadasDePendentes++
            return operacoes.values.filter { estados[it.idOperacao] == "pendente" }
        }

        override suspend fun marcarEmProcessamento(usuarioDonoId: Int, idOperacao: IdDaOperacao) {
            if (idOperacao == falharAoMarcar) throw IllegalStateException("fila indisponível")
            estados[idOperacao] = "em_processamento"
        }

        // Espelha a fila real (SyncOperationRepository e SyncOperationDao): só volta para pendente, somando uma
        // tentativa, a operação que está em processamento. Em qualquer outro estado a real não altera nenhuma
        // linha e lança IllegalStateException, então a falsa faz o mesmo. Assim um teste não passa por causa de
        // uma devolução que no aparelho seria recusada.
        override suspend fun devolverParaPendente(usuarioDonoId: Int, idOperacao: IdDaOperacao) {
            check(estados[idOperacao] == "em_processamento") {
                "A operação não está em processamento para o usuário informado."
            }
            estados[idOperacao] = "pendente"
            tentativas[idOperacao] = (tentativas[idOperacao] ?: 0) + 1
        }

        override suspend fun marcarErro(usuarioDonoId: Int, idOperacao: IdDaOperacao) {
            estados[idOperacao] = "erro"
        }

        // Chamado pela aplicação falsa quando o resultado é gravado: a operação sai da fila, como na real.
        fun concluir(idOperacao: IdDaOperacao) {
            estados[idOperacao] = "concluida"
        }
    }

    private class AplicacaoFalsa(private val fila: FilaFalsa) : AplicacaoLocal {
        val resultados = mutableListOf<Pair<OperacaoNaFila, ResultadoDaOperacao>>()
        val jsons = mutableListOf<String?>()
        val paginas = mutableListOf<List<ItemBruto>>()
        val reconciliacoes = mutableListOf<Set<String>>()

        // Resposta da aplicação de cada operação do push. O padrão é Aplicado.
        var aoAplicar: (OperacaoNaFila) -> ResultadoDaAplicacaoLocal = { ResultadoDaAplicacaoLocal.Aplicado }

        // Número da página (a partir de 0) em que a gravação lança exceção.
        var falharNaPagina: Int? = null

        override suspend fun aplicarResultadoDoPush(
            usuarioDonoId: Int,
            operacao: OperacaoNaFila,
            resultado: ResultadoDaOperacao,
            registroJson: String?,
        ): ResultadoDaAplicacaoLocal {
            resultados += operacao to resultado
            jsons += registroJson
            val resposta = aoAplicar(operacao)
            if (resposta == ResultadoDaAplicacaoLocal.Aplicado || resposta == ResultadoDaAplicacaoLocal.JaAplicado) {
                fila.concluir(operacao.idOperacao)
            }
            return resposta
        }

        private var tentativasDePagina = 0

        override suspend fun aplicarPaginaDoPull(usuarioDonoId: Int, itens: List<ItemBruto>) {
            if (tentativasDePagina++ == falharNaPagina) throw IllegalStateException("disco cheio")
            paginas += itens
        }

        override suspend fun reconciliar(usuarioDonoId: Int, idsNoServidor: Set<String>) {
            reconciliacoes += idsNoServidor
        }
    }

    private class CursorFalso(var valor: Long = 0) : CursorDoPull {
        val gravados = mutableListOf<Long>()
        var reiniciado = false

        override suspend fun obter(usuarioDonoId: Int) = valor

        override suspend fun atualizar(usuarioDonoId: Int, cursor: Long) {
            valor = cursor
            gravados += cursor
        }

        override suspend fun reiniciar(usuarioDonoId: Int) {
            valor = 0
            reiniciado = true
        }
    }

    private val transporte = TransporteFalso()
    private var fila = FilaFalsa(emptyList())
    private var aplicacao = AplicacaoFalsa(fila)
    private val cursor = CursorFalso()
    private var usuarioLogado: Int? = usuario

    private fun comFila(vararg operacoes: OperacaoNaFila) {
        fila = FilaFalsa(operacoes.toList())
        aplicacao = AplicacaoFalsa(fila)
    }

    private fun coordenador() = CoordenadorDoCiclo(transporte, fila, aplicacao, cursor, { usuarioLogado })

    // ------------------------------------------------------------------ sessão

    @Test
    fun semUsuarioDevolveSessaoInvalidaSemTocarEmNada() = runTest {
        comFila(operacao(1))
        usuarioLogado = null
        assertEquals(ResultadoDoCiclo.Interrompido(FalhaDeTransporte.SessaoInvalida), coordenador().sincronizar())
        assertEquals(0, fila.chamadasDePendentes)
        assertTrue(transporte.desdes.isEmpty())
    }

    // ------------------------------------------------------------------ PUSH

    @Test
    fun pushEPullComSucesso() = runTest {
        comFila(operacao(1), operacao(2))
        transporte.paginas += pagina(10, false, atualizado(1), atualizado(2))

        val resultado = coordenador().sincronizar()

        assertEquals(ResultadoDoCiclo.Concluido(operacoesProcessadas = 2, itensAplicados = 2), resultado)
        assertEquals(1, transporte.lotes.size)
        // Cada resultado chegou à camada local já no formato do core e com o JSON do registro.
        assertTrue(aplicacao.resultados.all { it.second is ResultadoDaOperacao.Criado })
        assertTrue(aplicacao.jsons.all { it != null })
        assertEquals(listOf(10L), cursor.gravados)
    }

    @Test
    fun falhaDeRedeNoPushNaoFazPullEDevolveAsOperacoesParaPendente() = runTest {
        comFila(operacao(1), operacao(2))
        transporte.aoEnviar = { ResultadoDaChamada.Falha(FalhaDeTransporte.SemComunicacao) }

        val resultado = coordenador().sincronizar()

        assertEquals(ResultadoDoCiclo.Interrompido(FalhaDeTransporte.SemComunicacao), resultado)
        assertTrue(transporte.desdes.isEmpty())
        assertEquals(listOf("pendente", "pendente"), fila.estados.values.toList())
        assertEquals(1, fila.tentativas[idOperacao(1)])
        assertTrue(aplicacao.resultados.isEmpty())
    }

    @Test
    fun rejeicaoIndividualNaoImpedeOPull() = runTest {
        comFila(operacao(1), operacao(2))
        transporte.aoEnviar = { lote ->
            ResultadoDaChamada.Sucesso(
                listOf(
                    RespostaDaOperacao.Rejeitada(422, "regra_de_negocio", "Recusado.", emptyMap()),
                    RespostaDaOperacao.Criado(TransporteFalso.registroDe(lote[1].idAtendimento)),
                ),
            )
        }

        val resultado = coordenador().sincronizar()

        // A rejeitada também conta como processada: recebeu resultado individual do servidor.
        assertEquals(ResultadoDoCiclo.Concluido(2, 0), resultado)
        assertEquals(1, transporte.desdes.size)
        assertEquals(
            ResultadoDaOperacao.Rejeitada(422, "regra_de_negocio", "Recusado.", emptyMap()),
            aplicacao.resultados[0].second,
        )
        assertEquals(null, aplicacao.jsons[0])
    }

    @Test
    fun falhaLocalInterrompeEDevolveAsRestantesParaPendente() = runTest {
        comFila(operacao(1), operacao(2), operacao(3))
        aplicacao.aoAplicar = { operacao ->
            if (operacao.idOperacao == idOperacao(2)) {
                ResultadoDaAplicacaoLocal.FalhaLocal("banco travado")
            } else {
                ResultadoDaAplicacaoLocal.Aplicado
            }
        }

        val resultado = coordenador().sincronizar()

        assertEquals(
            ResultadoDoCiclo.FalhouNoAparelho(FalhaDePersistenciaLocal.AoAplicarResultado(idOperacao(2), "banco travado")),
            resultado,
        )
        assertEquals("concluida", fila.estados[idOperacao(1)])
        assertEquals("pendente", fila.estados[idOperacao(2)])
        assertEquals("pendente", fila.estados[idOperacao(3)])
        // A terceira nem chegou a ser aplicada, e não houve PULL.
        assertEquals(2, aplicacao.resultados.size)
        assertTrue(transporte.desdes.isEmpty())
    }

    @Test
    fun resultadoDivergenteMarcaErroESegue() = runTest {
        comFila(operacao(1), operacao(2))
        aplicacao.aoAplicar = { operacao ->
            if (operacao.idOperacao == idOperacao(1)) {
                ResultadoDaAplicacaoLocal.ResultadoDivergente
            } else {
                ResultadoDaAplicacaoLocal.Aplicado
            }
        }

        val resultado = coordenador().sincronizar()

        assertEquals(ResultadoDoCiclo.Concluido(2, 0), resultado)
        assertEquals("erro", fila.estados[idOperacao(1)])
        assertEquals("concluida", fila.estados[idOperacao(2)])
    }

    @Test
    fun respostaObsoletaNaoDevolveAOperacaoEContinuaOCiclo() = runTest {
        comFila(operacao(1), operacao(2), operacao(3), operacao(4))
        aplicacao.aoAplicar = { operacao ->
            when (operacao.idOperacao) {
                // A camada local só responde RespostaObsoleta quando a operação não está mais em processamento.
                // Aqui ela já tinha ido para erro por outro caminho antes de a resposta do servidor chegar.
                idOperacao(1) -> {
                    fila.estados[idOperacao(1)] = "erro"
                    ResultadoDaAplicacaoLocal.RespostaObsoleta
                }
                // A terceira não consegue ser gravada no aparelho, o que faz o coordenador parar o lote.
                idOperacao(3) -> ResultadoDaAplicacaoLocal.FalhaLocal("banco travado")
                else -> ResultadoDaAplicacaoLocal.Aplicado
            }
        }

        val resultado = coordenador().sincronizar()

        // O ciclo não para por causa da obsoleta: a segunda é aplicada normalmente e a parada vem da terceira.
        assertEquals(
            ResultadoDoCiclo.FalhouNoAparelho(FalhaDePersistenciaLocal.AoAplicarResultado(idOperacao(3), "banco travado")),
            resultado,
        )
        assertEquals(3, aplicacao.resultados.size)
        assertEquals("concluida", fila.estados[idOperacao(2)])
        // A obsoleta sai da lista das que ficaram sem resultado, então o coordenador não a devolve para pendente:
        // o estado continua o que a camada local deixou e nenhuma tentativa é somada. Se ela fosse devolvida, a
        // fila falsa lançaria exceção, porque a operação não está em processamento.
        assertEquals("erro", fila.estados[idOperacao(1)])
        assertEquals(null, fila.tentativas[idOperacao(1)])
        // A terceira, que falhou, e a quarta, que nem chegou a ser aplicada, voltam para pendente com uma tentativa.
        assertEquals("pendente", fila.estados[idOperacao(3)])
        assertEquals("pendente", fila.estados[idOperacao(4)])
        assertEquals(1, fila.tentativas[idOperacao(3)])
        assertEquals(1, fila.tentativas[idOperacao(4)])
        assertTrue(transporte.desdes.isEmpty())
    }

    @Test
    fun centoEVinteOperacoesViramLotesDe50e50e20() = runTest {
        comFila(*(1..120).map { operacao(it) }.toTypedArray())

        val resultado = coordenador().sincronizar()

        assertEquals(listOf(50, 50, 20), transporte.lotes.map { it.size })
        assertEquals(ResultadoDoCiclo.Concluido(120, 0), resultado)
    }

    @Test
    fun operacoesSaemEmOrdemDeFeitoEm() = runTest {
        comFila(operacao(3), operacao(1), operacao(2))

        coordenador().sincronizar()

        assertEquals(
            listOf(idOperacao(1), idOperacao(2), idOperacao(3)),
            transporte.lotes.single().map { it.idOperacao },
        )
    }

    @Test
    fun payloadIlegivelMarcaErroESaiDoLote() = runTest {
        comFila(operacao(1, payload = "não é json"), operacao(2), operacao(3, payload = "[1, 2]"))

        val resultado = coordenador().sincronizar()

        assertEquals(listOf(idOperacao(2)), transporte.lotes.single().map { it.idOperacao })
        assertEquals("erro", fila.estados[idOperacao(1)])
        assertEquals("erro", fila.estados[idOperacao(3)])
        assertEquals(ResultadoDoCiclo.Concluido(1, 0), resultado)
    }

    @Test
    fun operacaoVaiParaORedeComOsCamposDaFila() = runTest {
        comFila(operacao(1).copy(tipo = TipoDaOperacao.ATUALIZAR, versaoEsperada = 4))

        coordenador().sincronizar()

        val enviada = transporte.lotes.single().single()
        assertEquals(TipoDaOperacao.ATUALIZAR, enviada.tipo)
        assertEquals(4, enviada.versaoEsperada)
        assertEquals(idAtendimento(1), enviada.idAtendimento)
        assertEquals("duvidas", enviada.payload["motivo"]?.jsonPrimitive?.content)
    }

    @Test
    fun excecaoAoAplicarASegundaOperacaoDevolveSoAsQueFicaramSemResultado() = runTest {
        comFila(operacao(1), operacao(2), operacao(3))
        aplicacao.aoAplicar = { operacao ->
            if (operacao.idOperacao == idOperacao(2)) throw IllegalStateException("banco fechado")
            ResultadoDaAplicacaoLocal.Aplicado
        }

        val resultado = coordenador().sincronizar()

        assertEquals(
            ResultadoDoCiclo.FalhouNoAparelho(FalhaDePersistenciaLocal.AoAplicarResultado(idOperacao(2), "banco fechado")),
            resultado,
        )
        // A primeira já tinha o resultado gravado e não é tocada; a segunda e a terceira voltam para a fila.
        assertEquals("concluida", fila.estados[idOperacao(1)])
        assertEquals(null, fila.tentativas[idOperacao(1)])
        assertEquals("pendente", fila.estados[idOperacao(2)])
        assertEquals("pendente", fila.estados[idOperacao(3)])
        assertEquals(1, fila.tentativas[idOperacao(2)])
        assertEquals(1, fila.tentativas[idOperacao(3)])
        assertTrue(transporte.desdes.isEmpty())
    }

    @Test
    fun excecaoAoMarcarEmProcessamentoDevolveAsMarcadasEPara() = runTest {
        comFila(operacao(1), operacao(2), operacao(3))
        fila.falharAoMarcar = idOperacao(2)

        val resultado = coordenador().sincronizar()

        assertEquals(
            ResultadoDoCiclo.FalhouNoAparelho(
                FalhaDePersistenciaLocal.AoAplicarResultado(idOperacao(2), "fila indisponível"),
            ),
            resultado,
        )
        // A primeira chegou a ser marcada em processamento, então o coordenador a devolve para pendente e a fila
        // soma uma tentativa. A segunda é a que falhou ao ser marcada: ela nunca saiu de pendente, não entra na
        // lista das que ficaram sem resultado e por isso não é devolvida nem ganha tentativa (a fila real
        // recusaria a devolução de uma operação que não está em processamento). A terceira nem chegou a ser
        // tratada: continua pendente, sem tentativa.
        assertEquals("pendente", fila.estados[idOperacao(1)])
        assertEquals("pendente", fila.estados[idOperacao(2)])
        assertEquals("pendente", fila.estados[idOperacao(3)])
        assertEquals(1, fila.tentativas[idOperacao(1)])
        assertEquals(null, fila.tentativas[idOperacao(2)])
        assertEquals(null, fila.tentativas[idOperacao(3)])
        assertTrue(transporte.lotes.isEmpty())
        assertTrue(transporte.desdes.isEmpty())
    }

    @Test
    fun excecaoInesperadaNoEnvioDevolveOLoteInteiroEPara() = runTest {
        comFila(operacao(1), operacao(2, payload = "não é json"), operacao(3))
        transporte.aoEnviar = { throw IllegalStateException("conversão quebrou") }

        val resultado = coordenador().sincronizar()

        assertEquals(
            ResultadoDoCiclo.FalhouNoAparelho(
                FalhaDePersistenciaLocal.AoAplicarResultado(idOperacao(1), "conversão quebrou"),
            ),
            resultado,
        )
        assertEquals("pendente", fila.estados[idOperacao(1)])
        assertEquals("pendente", fila.estados[idOperacao(3)])
        // A de payload ilegível já tinha ido para erro, que é estado definido: não volta para pendente.
        assertEquals("erro", fila.estados[idOperacao(2)])
        assertTrue(aplicacao.resultados.isEmpty())
        assertTrue(transporte.desdes.isEmpty())
    }

    // ------------------------------------------------------------------ PULL

    @Test
    fun primeiraPaginaComSobreposicaoDe1000ESeguintesNoCursorDaPagina() = runTest {
        cursor.valor = 5000
        transporte.paginas += pagina(5200, true, atualizado(1))
        transporte.paginas += pagina(5400, false, atualizado(2))

        val resultado = coordenador().sincronizar()

        assertEquals(listOf(4000L, 5200L), transporte.desdes)
        assertEquals(listOf(200, 200), transporte.limites)
        assertEquals(listOf(5200L, 5400L), cursor.gravados)
        assertEquals(ResultadoDoCiclo.Concluido(0, 2), resultado)
    }

    @Test
    fun sobreposicaoNaoDeixaODesdeFicarNegativo() = runTest {
        cursor.valor = 300
        coordenador().sincronizar()
        assertEquals(listOf(0L), transporte.desdes)
    }

    @Test
    fun cursorSoAvancaDepoisDeAplicarAPagina() = runTest {
        transporte.paginas += pagina(10, true, atualizado(1))
        transporte.paginas += pagina(20, false, atualizado(2))
        aplicacao.falharNaPagina = 1

        val resultado = coordenador().sincronizar()

        // A primeira página foi aplicada e gravou o cursor; a segunda falhou e o cursor ficou no 10.
        assertEquals(
            ResultadoDoCiclo.FalhouNoAparelho(FalhaDePersistenciaLocal.AoAplicarPagina("disco cheio")),
            resultado,
        )
        assertEquals(listOf(10L), cursor.gravados)
    }

    @Test
    fun falhaAoAplicarAPrimeiraPaginaNaoMexeNoCursor() = runTest {
        cursor.valor = 50
        transporte.paginas += pagina(60, false, atualizado(1))
        aplicacao.falharNaPagina = 0

        val resultado = coordenador().sincronizar()

        assertTrue(resultado is ResultadoDoCiclo.FalhouNoAparelho)
        assertTrue(cursor.gravados.isEmpty())
        assertEquals(50L, cursor.valor)
    }

    @Test
    fun falhaDeTransporteNoPullMantemOCursor() = runTest {
        cursor.valor = 50
        transporte.paginas += ResultadoDaChamada.Falha(FalhaDeTransporte.SessaoInvalida)

        val resultado = coordenador().sincronizar()

        assertEquals(ResultadoDoCiclo.Interrompido(FalhaDeTransporte.SessaoInvalida), resultado)
        assertTrue(cursor.gravados.isEmpty())
    }

    @Test
    fun outraEntidadeEIgnoradaETombstoneEAplicado() = runTest {
        val removido = ItemBruto.Removido(idAtendimento(9), versao = 3, syncSeq = 12)
        transporte.paginas += pagina(12, false, atualizado(1), ItemBruto.OutraEntidade("evidencia", "{}"), removido)

        val resultado = coordenador().sincronizar()

        assertEquals(listOf(atualizado(1), removido), aplicacao.paginas.single())
        assertEquals(ResultadoDoCiclo.Concluido(0, 2), resultado)
    }

    @Test
    fun pullIncrementalNaoReconcilia() = runTest {
        transporte.paginas += pagina(10, false, atualizado(1))
        coordenador().sincronizar()
        assertTrue(aplicacao.reconciliacoes.isEmpty())
    }

    @Test
    fun paginaComTemMaisECursorIgualAoDesdeNaoEAplicadaNemGravaOCursor() = runTest {
        // Cursor 1500 com sobreposição: o desde pedido é 500, e a página volta com o mesmo 500.
        cursor.valor = 1500
        transporte.paginas += pagina(500, true, atualizado(1))

        val resultado = coordenador().sincronizar()

        assertEquals(ResultadoDoCiclo.Interrompido(FalhaDeTransporte.SemComunicacao), resultado)
        assertEquals(1, transporte.desdes.size)
        assertTrue(aplicacao.paginas.isEmpty())
        assertTrue(cursor.gravados.isEmpty())
        assertEquals(1500L, cursor.valor)
    }

    // ------------------------------------------------------------------ resincronização completa

    @Test
    fun resincronizacaoVoltaOCursorAZeroEReconciliaSoNoFim() = runTest {
        comFila(operacao(1))
        cursor.valor = 9000
        transporte.paginas += pagina(10, true, atualizado(1), ItemBruto.Removido(idAtendimento(5), 2, 8))
        transporte.paginas += pagina(20, false, atualizado(2))

        val resultado = coordenador().resincronizarTudo(MotivoDaResincronizacaoCompleta.MANUAL)

        // O PUSH vem antes, o cursor volta a 0, a primeira página começa em 0 e as seguintes no cursor.
        assertEquals(1, transporte.lotes.size)
        assertTrue(cursor.reiniciado)
        assertEquals(listOf(0L, 10L), transporte.desdes)
        assertEquals(listOf(10L, 20L), cursor.gravados)
        // Só os atualizados contam como presentes no servidor; o removido não.
        assertEquals(listOf(setOf(idAtendimento(1), idAtendimento(2))), aplicacao.reconciliacoes)
        assertEquals(ResultadoDoCiclo.Concluido(1, 3), resultado)
    }

    @Test
    fun resincronizacaoNaoReconciliaSeFalharNoMeio() = runTest {
        transporte.paginas += pagina(10, true, atualizado(1))
        transporte.paginas += ResultadoDaChamada.Falha(FalhaDeTransporte.SemComunicacao)

        val resultado = coordenador().resincronizarTudo(MotivoDaResincronizacaoCompleta.MAIS_DE_SETE_DIAS_SEM_SINCRONIZAR)

        assertEquals(ResultadoDoCiclo.Interrompido(FalhaDeTransporte.SemComunicacao), resultado)
        assertTrue(aplicacao.reconciliacoes.isEmpty())
    }

    @Test
    fun resincronizacaoNaoReconciliaSeAGravacaoDaPaginaFalhar() = runTest {
        transporte.paginas += pagina(10, false, atualizado(1))
        aplicacao.falharNaPagina = 0

        val resultado = coordenador().resincronizarTudo(MotivoDaResincronizacaoCompleta.MUDANCA_DE_VERSAO_DO_CONTRATO)

        assertTrue(resultado is ResultadoDoCiclo.FalhouNoAparelho)
        assertTrue(aplicacao.reconciliacoes.isEmpty())
    }

    @Test
    fun resincronizacaoComPaginaQueNaoAndaNaoAplicaNemReconcilia() = runTest {
        // Na resincronização o desde é 0, e a página volta com cursor 0 e temMais verdadeiro.
        transporte.paginas += pagina(0, true, atualizado(1))

        val resultado = coordenador().resincronizarTudo(MotivoDaResincronizacaoCompleta.MANUAL)

        assertEquals(ResultadoDoCiclo.Interrompido(FalhaDeTransporte.SemComunicacao), resultado)
        assertEquals(listOf(0L), transporte.desdes)
        assertTrue(aplicacao.paginas.isEmpty())
        assertTrue(cursor.gravados.isEmpty())
        assertTrue(aplicacao.reconciliacoes.isEmpty())
    }

    @Test
    fun resincronizacaoNaoFazPullSeOPushFalhar() = runTest {
        comFila(operacao(1))
        cursor.valor = 9000
        transporte.aoEnviar = { ResultadoDaChamada.Falha(FalhaDeTransporte.SemComunicacao) }

        coordenador().resincronizarTudo(MotivoDaResincronizacaoCompleta.MANUAL)

        assertTrue(transporte.desdes.isEmpty())
        assertEquals(9000L, cursor.valor)
    }

    // ------------------------------------------------------------------ concorrência

    @Test
    fun duasChamadasSimultaneasNaoSeSobrepoem() = runTest {
        comFila(operacao(1))
        val portao = CompletableDeferred<Unit>()
        transporte.portao = portao
        val coordenador = coordenador()

        launch { coordenador.sincronizar() }
        launch { coordenador.sincronizar() }
        runCurrent()

        // O primeiro ciclo está parado no envio; o segundo espera a trava e nem leu a fila.
        assertEquals(1, fila.chamadasDePendentes)
        assertEquals(1, transporte.lotes.size)

        portao.complete(Unit)
        advanceUntilIdle()

        // O segundo rodou depois e não achou nada pendente: a operação não foi enviada duas vezes.
        assertEquals(2, fila.chamadasDePendentes)
        assertEquals(1, transporte.lotes.size)
        assertEquals(2, transporte.desdes.size)
    }
}
