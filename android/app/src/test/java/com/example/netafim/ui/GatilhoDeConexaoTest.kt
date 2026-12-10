package com.example.netafim.ui

import org.junit.Assert.assertEquals
import org.junit.Test

// Regra de quando a volta da internet dispara uma sincronização. Cada teste conta quantas vezes a ação foi chamada.
class GatilhoDeConexaoTest {

    private var disparos = 0

    private fun gatilho(temInternetNoInicio: Boolean) = GatilhoDeConexao(temInternetNoInicio) { disparos++ }

    @Test
    fun `comeca com internet e recebe com internet nao dispara`() {
        // É o aviso que o Android manda logo depois do registro, repetindo o estado atual.
        gatilho(temInternetNoInicio = true).atualizar(true)
        assertEquals(0, disparos)
    }

    @Test
    fun `comeca sem internet e recebe com internet dispara uma vez`() {
        gatilho(temInternetNoInicio = false).atualizar(true)
        assertEquals(1, disparos)
    }

    @Test
    fun `recebe com internet varias vezes seguidas dispara so uma vez`() {
        val gatilho = gatilho(temInternetNoInicio = false)
        repeat(4) { gatilho.atualizar(true) }
        assertEquals(1, disparos)
    }

    @Test
    fun `com sem com dispara de novo na segunda volta`() {
        val gatilho = gatilho(temInternetNoInicio = true)
        gatilho.atualizar(false)
        gatilho.atualizar(true)
        assertEquals(1, disparos)
        gatilho.atualizar(false)
        gatilho.atualizar(true)
        assertEquals(2, disparos)
    }

    @Test
    fun `comeca sem internet e recebe sem internet nao dispara`() {
        gatilho(temInternetNoInicio = false).atualizar(false)
        assertEquals(0, disparos)
    }
}
