package com.example.netafim.atendimento.dominio

import com.example.netafim.atendimento.ui.lista.atendimentoDeTeste
import com.example.netafim.core.modelo.Atendimento
import com.example.netafim.core.modelo.StatusAtendimento
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Test

class DetalheDoTecnicoTest {

    @Test
    fun podeIniciarSoParaAgendado() {
        StatusAtendimento.entries.forEach { status ->
            assertEquals(status.name, status == StatusAtendimento.AGENDADO, podeIniciar(status))
        }
    }

    @Test
    fun semAcaoDoAppNaoHaCallbackDoRelatorio() {
        assertNull(callbackParaPreencherRelatorio(atendimentoDeTeste(), null) { true })
    }

    @Test
    fun quandoARegraNegaNaoHaCallbackDoRelatorio() {
        assertNull(callbackParaPreencherRelatorio(atendimentoDeTeste(), {}) { false })
    }

    @Test
    fun quandoARegraPermiteOCallbackEntregaOMesmoAtendimento() {
        val atendimento = atendimentoDeTeste(status = StatusAtendimento.EM_ATENDIMENTO)
        val consultados = mutableListOf<Atendimento>()
        val abertos = mutableListOf<Atendimento>()

        val callback = callbackParaPreencherRelatorio(atendimento, { abertos += it }) {
            consultados += it
            true
        }

        // Montar o callback não abre nada: o relatório só abre no toque.
        assertSame(atendimento, consultados.single())
        assertEquals(0, abertos.size)
        callback!!.invoke()
        assertSame(atendimento, abertos.single())
    }

    @Test
    fun listaVaziaNaoTemTexto() {
        assertNull(culturasEmTexto(emptyList()))
    }

    @Test
    fun umaCulturaFicaSemVirgula() {
        assertEquals("Citrus", culturasEmTexto(listOf("Citrus")))
    }

    @Test
    fun variasCulturasSaoJuntasComVirgula() {
        assertEquals("Citrus, Soja, Milho", culturasEmTexto(listOf("Citrus", "Soja", "Milho")))
    }

    @Test
    fun espacosNasPontasSaoAparados() {
        assertEquals("Citrus, Soja", culturasEmTexto(listOf("  Citrus ", "Soja\t")))
    }

    @Test
    fun itensVaziosOuSoDeEspacosSaoIgnorados() {
        assertEquals("Citrus, Milho", culturasEmTexto(listOf("", "Citrus", "   ", "Milho")))
    }

    @Test
    fun listaSoDeItensVaziosNaoTemTexto() {
        assertNull(culturasEmTexto(listOf("", "  ", "\t")))
    }
}
