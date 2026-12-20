package com.example.netafim.atendimento.dominio

import com.example.netafim.atendimento.dominio.EstadoDoCatalogoNaTela.Carregando
import com.example.netafim.atendimento.dominio.EstadoDoCatalogoNaTela.Disponivel
import com.example.netafim.atendimento.dominio.EstadoDoCatalogoNaTela.Indisponivel
import com.example.netafim.atendimento.dominio.EstadoDoCatalogoNaTela.Vazio
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas.Buscando
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaComItens
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaSemItens
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas.Falhou
import com.example.netafim.core.modelo.MotivoAtendimento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CatalogoDeProblemasNaTelaTest {

    private val posVenda = CategoriaDeProblema(1, "Bombeamento", MotivoAtendimento.POS_VENDA, emptyList())

    // Todas as situações da busca, mais o nulo de quem não informou.
    private val buscas: List<EstadoDaBuscaDoCatalogoDeProblemas?> =
        EstadoDaBuscaDoCatalogoDeProblemas.entries + null

    @Test
    fun semCatalogoGravadoQuemDecideEABusca() {
        val esperados = mapOf(
            Buscando to Carregando,
            ConcluidaComItens to Carregando,
            ConcluidaSemItens to Vazio,
            Falhou to Indisponivel,
            null to Indisponivel,
        )
        for (busca in buscas) {
            assertEquals("$busca", esperados[busca], estadoDoCatalogo(emptyList(), false, busca))
        }
    }

    @Test
    fun comCatalogoGravadoABuscaNaoMudaNada() {
        for (busca in buscas) {
            assertEquals("$busca", Disponivel, estadoDoCatalogo(listOf(posVenda), true, busca))
            assertEquals("$busca", Vazio, estadoDoCatalogo(emptyList(), true, busca))
        }
    }

    @Test
    fun antesDeOBancoResponderESempreCarregando() {
        for (busca in buscas) {
            assertEquals("$busca", Carregando, estadoDoCatalogo(null, null, busca))
            assertEquals("$busca", Carregando, estadoDoCatalogo(null, true, busca))
            assertEquals("$busca", Carregando, estadoDoCatalogo(emptyList(), null, busca))
        }
    }

    @Test
    fun oRetratoRespondePeloMotivoPerguntado() {
        val catalogo = CatalogoDeProblemasNaTela(listOf(posVenda), Falhou)

        assertEquals(listOf(posVenda), catalogo.categorias(MotivoAtendimento.POS_VENDA))
        assertEquals(Disponivel, catalogo.estado(MotivoAtendimento.POS_VENDA))
        assertTrue(catalogo.categorias(MotivoAtendimento.DIGITAL_FARMING).isEmpty())
        assertEquals(Vazio, catalogo.estado(MotivoAtendimento.DIGITAL_FARMING))
    }

    @Test
    fun oRetratoInicialECarregandoESemCategorias() {
        val catalogo = CatalogoDeProblemasNaTela()

        assertEquals(Carregando, catalogo.estado(MotivoAtendimento.POS_VENDA))
        assertTrue(catalogo.categorias(MotivoAtendimento.POS_VENDA).isEmpty())
    }
}
