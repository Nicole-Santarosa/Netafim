package com.example.netafim.core.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CabecalhoNetafimTest {
    @Test
    fun `sem notificacoes nao mostra o ponto`() {
        assertFalse(mostraPontoDeNotificacao(0))
        assertFalse(mostraPontoDeNotificacao(-1))
    }

    @Test
    fun `com notificacao sem ler mostra o ponto`() {
        assertTrue(mostraPontoDeNotificacao(1))
        assertTrue(mostraPontoDeNotificacao(150))
    }
}
