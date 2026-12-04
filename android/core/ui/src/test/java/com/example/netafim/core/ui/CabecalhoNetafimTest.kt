package com.example.netafim.core.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CabecalhoNetafimTest {
    @Test
    fun `sem notificacoes nao mostra contador`() {
        assertNull(textoDoContador(0))
        assertNull(textoDoContador(-1))
    }

    @Test
    fun `mostra o numero ate 99 e 99+ acima`() {
        assertEquals("1", textoDoContador(1))
        assertEquals("99", textoDoContador(99))
        assertEquals("99+", textoDoContador(100))
    }
}
