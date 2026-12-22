package com.example.netafim.ui

import com.example.netafim.core.modelo.CoordenadorDeSincronizacao
import com.example.netafim.core.modelo.Cultura
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.SubcategoriaDeProblema
import com.example.netafim.core.modelo.MotivoDaResincronizacaoCompleta
import com.example.netafim.core.modelo.ResultadoDoCiclo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogoDoAppTest {

    @Test
    fun `le as culturas da resposta do servidor`() {
        val culturas = lerCulturas("""[{"id_cultura": 2, "nome": " Café "}, {"id_cultura": 1, "nome": "Soja"}]""")
        assertEquals(listOf(Cultura(2, "Café"), Cultura(1, "Soja")), culturas)
    }

    @Test
    fun `ignora itens sem id positivo ou sem nome`() {
        val culturas = lerCulturas(
            """[{"id_cultura": 0, "nome": "Zero"}, {"id_cultura": 3, "nome": "  "}, {"nome": "Sem id"}, 7, {"id_cultura": 4, "nome": "Milho"}]""",
        )
        assertEquals(listOf(Cultura(4, "Milho")), culturas)
    }

    @Test(expected = IllegalArgumentException::class)
    fun `resposta que nao e lista nao vira catalogo`() {
        lerCulturas("""{"detail": "erro"}""")
    }

    @Test
    fun `le categorias e subcategorias pelos campos do contrato e preserva a ordem`() {
        val categorias = lerProblemas(
            """[
                {"id_categoria": 10, "nome": "Pragas", "aplicavel_a": "pos_venda", "ordem": 2, "subcategorias": [
                    {"id_subcategoria": 101, "descricao": "Lagarta", "ordem": 1}
                ]},
                {"id_categoria": 11, "nome": "Gestão", "aplicavel_a": "digital_farming", "ordem": 1, "subcategorias": []}
            ]""",
        )

        assertEquals(
            listOf(
                CategoriaDeProblema(10, "Pragas", MotivoAtendimento.POS_VENDA, listOf(SubcategoriaDeProblema(101, "Lagarta"))),
                CategoriaDeProblema(11, "Gestão", MotivoAtendimento.DIGITAL_FARMING, emptyList()),
            ),
            categorias,
        )
    }

    @Test
    fun `resposta de problemas parcialmente invalida nao vira catalogo parcial`() {
        val resultado = runCatching {
            lerProblemas(
                """[
                    {"id_categoria": 10, "nome": "Pragas", "aplicavel_a": "pos_venda", "subcategorias": []},
                    {"id_categoria": 11, "nome": "Sem motivo", "subcategorias": []}
                ]""",
            )
        }

        assertTrue(resultado.isFailure)
    }

    @Test
    fun `atualizar problemas grava o catalogo recebido`() = runBlocking {
        var gravadas: List<CategoriaDeProblema>? = null
        val categorias = listOf(CategoriaDeProblema(12, "Nutrição", MotivoAtendimento.POS_VENDA, emptyList()))
        CatalogoDeProblemasDoApp(
            buscarProblemas = { """[{"id_categoria":12,"nome":"Nutrição","aplicavel_a":"pos_venda","ordem":1,"subcategorias":[]}]""" },
            gravarProblemas = { gravadas = it },
        ).atualizar()
        assertEquals(categorias, gravadas)
    }

    @Test
    fun `resposta vazia de problemas nao substitui o catalogo`() = runBlocking {
        var gravou = false
        CatalogoDeProblemasDoApp(
            buscarProblemas = { "[]" },
            gravarProblemas = { gravou = true },
        ).atualizar()

        assertFalse(gravou)
    }

    @Test
    fun `resposta incompatível de problemas nao chama a persistencia`() = runBlocking {
        var gravou = false
        val resultado = runCatching {
            CatalogoDeProblemasDoApp(
                buscarProblemas = {
                    """[{"id_categoria":10,"nome":"Válida","aplicavel_a":"pos_venda","subcategorias":[]},{"id_categoria":11,"nome":"Incompatível","aplicavel_a":"outro","subcategorias":[]}]"""
                },
                gravarProblemas = { gravou = true },
            ).atualizar()
        }

        assertTrue(resultado.isFailure)
        assertFalse(gravou)
    }

    @Test
    fun `erro ao atualizar culturas nao impede tentativa do catalogo de problemas`() = runBlocking {
        val erroCulturas = IllegalStateException("Falha no catálogo de culturas")
        var atualizouProblemas = false

        val erro = runCatching {
            atualizarCatalogosIndependentemente(
                atualizarCulturas = { throw erroCulturas },
                atualizarProblemas = { atualizouProblemas = true },
            )
        }.exceptionOrNull()

        assertTrue(atualizouProblemas)
        assertEquals(erroCulturas, erro)
    }

    @Test
    fun `atualizar grava o que veio do servidor`() = runBlocking {
        var gravado: List<Cultura>? = null
        CatalogoDoApp(buscarCulturas = { """[{"id_cultura": 5, "nome": "Uva"}]""" }, gravarCulturas = { gravado = it })
            .atualizar()
        assertEquals(listOf(Cultura(5, "Uva")), gravado)
    }

    @Test
    fun `falha do catalogo nao muda o resultado da sincronizacao`() {
        var chamadas = 0
        val sincronizacao = SincronizacaoDoApp(
            coordenador = { CoordenadorFalso },
            escopo = CoroutineScope(Dispatchers.Unconfined),
            usuarioAtual = { 1 },
            depoisDoCiclo = { chamadas++; error("sem rede") },
        )
        sincronizacao.sincronizar()
        assertEquals(1, chamadas)
        assertTrue(sincronizacao.estado.value is EstadoDaSincronizacao.Terminou)
    }

    private object CoordenadorFalso : CoordenadorDeSincronizacao {
        override suspend fun sincronizar(): ResultadoDoCiclo = ResultadoDoCiclo.Concluido(0, 0)
        override suspend fun resincronizarTudo(motivo: MotivoDaResincronizacaoCompleta): ResultadoDoCiclo =
            ResultadoDoCiclo.Concluido(0, 0)
    }

    @Test
    fun `trocar de conta cancela o ciclo da conta anterior antes de comecar outro`() = runBlocking {
        val liberarPrimeiro = CompletableDeferred<Unit>()
        val donos = mutableListOf<Int>()
        var usuario = 1
        val coordenador = object : CoordenadorDeSincronizacao {
            override suspend fun sincronizar(): ResultadoDoCiclo {
                donos += usuario
                if (usuario == 1) liberarPrimeiro.await()
                return ResultadoDoCiclo.Concluido(0, 0)
            }
            override suspend fun resincronizarTudo(motivo: MotivoDaResincronizacaoCompleta) = sincronizar()
        }
        val escopo = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sincronizacao = SincronizacaoDoApp({ coordenador }, escopo, usuarioAtual = { usuario })

        sincronizacao.trocarDeSessao(1)
        withTimeout(2_000) { while (donos.isEmpty()) yield() }
        sincronizacao.trocarDeSessao(1) // mesma conta com ciclo rodando: ignorado
        usuario = 2
        sincronizacao.trocarDeSessao(2)
        withTimeout(2_000) {
            sincronizacao.estado.first { it is EstadoDaSincronizacao.Terminou }
        }
        assertEquals(listOf(1, 2), donos)
        assertFalse(liberarPrimeiro.isCompleted) // o ciclo da conta 1 não terminou: foi cancelado
        escopo.cancel()
    }

    @Test
    fun `sair da conta cancela o ciclo e volta ao estado inicial`() = runBlocking {
        val nuncaLibera = CompletableDeferred<Unit>()
        val coordenador = object : CoordenadorDeSincronizacao {
            override suspend fun sincronizar(): ResultadoDoCiclo {
                nuncaLibera.await()
                return ResultadoDoCiclo.Concluido(0, 0)
            }
            override suspend fun resincronizarTudo(motivo: MotivoDaResincronizacaoCompleta) = sincronizar()
        }
        val escopo = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sincronizacao = SincronizacaoDoApp({ coordenador }, escopo, usuarioAtual = { 1 })
        sincronizacao.trocarDeSessao(1)
        withTimeout(2_000) { sincronizacao.estado.first { it == EstadoDaSincronizacao.Sincronizando } }
        sincronizacao.trocarDeSessao(null)
        assertEquals(EstadoDaSincronizacao.NuncaRodou, sincronizacao.estado.value)
        escopo.cancel()
    }

    @Test
    fun `pedido sem conta nao cancela o ciclo que esta rodando`() = runBlocking {
        val liberar = CompletableDeferred<Unit>()
        var chamadas = 0
        var usuario: Int? = 1
        val coordenador = object : CoordenadorDeSincronizacao {
            override suspend fun sincronizar(): ResultadoDoCiclo {
                chamadas++
                liberar.await()
                return ResultadoDoCiclo.Concluido(0, 0)
            }
            override suspend fun resincronizarTudo(motivo: MotivoDaResincronizacaoCompleta) = sincronizar()
        }
        val escopo = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val sincronizacao = SincronizacaoDoApp({ coordenador }, escopo, usuarioAtual = { usuario })
        sincronizacao.trocarDeSessao(1)
        withTimeout(2_000) { while (chamadas == 0) yield() }

        // Como um aviso de rede que chega enquanto a sessão não está disponível.
        usuario = null
        sincronizacao.sincronizar()
        assertEquals(EstadoDaSincronizacao.Sincronizando, sincronizacao.estado.value)

        // Se o ciclo da conta 1 tivesse sido cancelado, o estado voltaria a NuncaRodou e nunca chegaria a Terminou.
        liberar.complete(Unit)
        withTimeout(2_000) { sincronizacao.estado.first { it is EstadoDaSincronizacao.Terminou } }
        assertEquals(1, chamadas)
        escopo.cancel()
    }

    @Test
    fun `sem conta logada o botao sincronizar nao faz nada`() {
        var chamadas = 0
        val sincronizacao = SincronizacaoDoApp(
            coordenador = { chamadas++; CoordenadorFalso },
            escopo = CoroutineScope(Dispatchers.Unconfined),
            usuarioAtual = { null },
        )
        sincronizacao.sincronizar()
        assertEquals(0, chamadas)
        assertEquals(EstadoDaSincronizacao.NuncaRodou, sincronizacao.estado.value)
    }

    // ---- situação da busca do catálogo de problemas

    private val umaCategoria = """[{"id_categoria":12,"nome":"Nutrição","aplicavel_a":"pos_venda","subcategorias":[]}]"""

    @Test
    fun `a busca comeca sem resultado e so conclui com itens depois de gravar`() = runBlocking {
        lateinit var catalogo: CatalogoDeProblemasDoApp
        var estadoAoGravar: EstadoDaBuscaDoCatalogoDeProblemas? = null
        catalogo = CatalogoDeProblemasDoApp(
            buscarProblemas = { umaCategoria },
            gravarProblemas = { estadoAoGravar = catalogo.estadoDaBusca.value },
        )
        assertEquals(EstadoDaBuscaDoCatalogoDeProblemas.Buscando, catalogo.estadoDaBusca.value)

        catalogo.atualizar()

        assertEquals(EstadoDaBuscaDoCatalogoDeProblemas.Buscando, estadoAoGravar)
        assertEquals(EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaComItens, catalogo.estadoDaBusca.value)
    }

    @Test
    fun `resposta sem itens conclui a busca sem gravar`() = runBlocking {
        var gravou = false
        val catalogo = CatalogoDeProblemasDoApp(buscarProblemas = { "[]" }, gravarProblemas = { gravou = true })

        catalogo.atualizar()

        assertEquals(EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaSemItens, catalogo.estadoDaBusca.value)
        assertFalse(gravou)
    }

    @Test
    fun `erro na busca ou na gravacao vira falha e segue para quem chamou`() = runBlocking {
        val erro = IllegalStateException("sem rede")
        val naBusca = CatalogoDeProblemasDoApp(buscarProblemas = { throw erro }, gravarProblemas = {})
        val naGravacao = CatalogoDeProblemasDoApp(buscarProblemas = { umaCategoria }, gravarProblemas = { throw erro })

        for (catalogo in listOf(naBusca, naGravacao)) {
            assertEquals(erro, runCatching { catalogo.atualizar() }.exceptionOrNull())
            assertEquals(EstadoDaBuscaDoCatalogoDeProblemas.Falhou, catalogo.estadoDaBusca.value)
        }
    }

    @Test
    fun `nova tentativa mantem o ultimo resultado ate terminar`() = runBlocking {
        var resposta: suspend () -> String = { error("sem rede") }
        val catalogo = CatalogoDeProblemasDoApp(buscarProblemas = { resposta() }, gravarProblemas = {})
        runCatching { catalogo.atualizar() }

        val servidor = CompletableDeferred<String>()
        resposta = { servidor.await() }
        val tentativa = launch(Dispatchers.Unconfined) { catalogo.atualizar() }
        assertEquals(EstadoDaBuscaDoCatalogoDeProblemas.Falhou, catalogo.estadoDaBusca.value)

        servidor.complete(umaCategoria)
        tentativa.join()
        assertEquals(EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaComItens, catalogo.estadoDaBusca.value)
    }

    @Test
    fun `cancelamento deixa o estado como estava e nunca vira falha`() = runBlocking {
        var resposta: suspend () -> String = { CompletableDeferred<String>().await() }
        val catalogo = CatalogoDeProblemasDoApp(buscarProblemas = { resposta() }, gravarProblemas = {})

        // Na primeira tentativa, o estado anterior é não ter resultado.
        launch(Dispatchers.Unconfined) { catalogo.atualizar() }.cancelAndJoin()
        assertEquals(EstadoDaBuscaDoCatalogoDeProblemas.Buscando, catalogo.estadoDaBusca.value)

        resposta = { umaCategoria }
        catalogo.atualizar()
        // Aqui o cancelamento chega como erro de rede, que é o que uma chamada interrompida pode devolver.
        resposta = {
            try {
                CompletableDeferred<String>().await()
            } catch (_: Exception) {
                error("conexão fechada")
            }
        }
        launch(Dispatchers.Unconfined) { catalogo.atualizar() }.cancelAndJoin()
        assertEquals(EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaComItens, catalogo.estadoDaBusca.value)
    }

    @Test
    fun `reiniciar a busca volta ao comeco`() = runBlocking {
        val catalogo = CatalogoDeProblemasDoApp(buscarProblemas = { "[]" }, gravarProblemas = {})
        catalogo.atualizar()

        catalogo.reiniciarBusca()

        assertEquals(EstadoDaBuscaDoCatalogoDeProblemas.Buscando, catalogo.estadoDaBusca.value)
    }

    @Test
    fun `so a troca de conta reinicia a busca e sempre antes do ciclo novo`() {
        val eventos = mutableListOf<String>()
        val sincronizacao = SincronizacaoDoApp(
            coordenador = { eventos += "ciclo"; CoordenadorFalso },
            escopo = CoroutineScope(Dispatchers.Unconfined),
            usuarioAtual = { 1 },
            aoTrocarDeConta = { eventos += "troca" },
        )

        sincronizacao.trocarDeSessao(null) // app aberto sem conta: ninguém saiu nem entrou
        assertEquals(emptyList<String>(), eventos)
        sincronizacao.trocarDeSessao(1)
        assertEquals(listOf("troca", "ciclo"), eventos)

        // A mesma conta de novo, pelo botão e pela navegação: há ciclo novo, mas não há troca.
        eventos.clear()
        sincronizacao.sincronizar()
        sincronizacao.trocarDeSessao(1)
        assertEquals(listOf("ciclo", "ciclo"), eventos)

        eventos.clear()
        sincronizacao.trocarDeSessao(2)
        sincronizacao.trocarDeSessao(null)
        assertEquals(listOf("troca", "ciclo", "troca"), eventos)
    }
}
