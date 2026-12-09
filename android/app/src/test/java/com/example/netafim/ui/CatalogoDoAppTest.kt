package com.example.netafim.ui

import com.example.netafim.core.modelo.CoordenadorDeSincronizacao
import com.example.netafim.core.modelo.Cultura
import com.example.netafim.core.modelo.MotivoDaResincronizacaoCompleta
import com.example.netafim.core.modelo.ResultadoDoCiclo
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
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
}
