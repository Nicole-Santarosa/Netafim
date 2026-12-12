package com.example.netafim.feature.relatorio

import com.example.netafim.feature.relatorio.domain.idDoResponsavel
import com.example.netafim.feature.relatorio.model.UsuarioDoRelatorio
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class RegraDoResponsavelTest {

    private val daNetafimOuDistribuidor =
        UsuarioDoRelatorio(7, "Bruno Reis", daNetafimOuDistribuidor = true)
    private val cliente = UsuarioDoRelatorio(9, "Carlos Lima", daNetafimOuDistribuidor = false)

    @Test
    fun semTecnicoQuemEDaNetafimOuDistribuidorEOResponsavel() {
        assertEquals(7, idDoResponsavel("", daNetafimOuDistribuidor))
    }

    @Test
    fun semTecnicoClienteNaoEResponsavel() {
        assertNull(idDoResponsavel("", cliente))
    }

    @Test
    fun semTecnicoESemUsuarioNaoHaResponsavel() {
        assertNull(idDoResponsavel("", null))
    }

    @Test
    fun comTecnicoOResponsavelEOTecnicoQuemQuerQueEstejaLogado() {
        assertEquals(8, idDoResponsavel("8", daNetafimOuDistribuidor))
        assertEquals(8, idDoResponsavel("8", cliente))
        assertEquals(8, idDoResponsavel("8", null))
    }

    @Test
    fun idDeTecnicoInvalidoNaoValeComoSemTecnico() {
        assertNull(idDoResponsavel("abc", daNetafimOuDistribuidor))
    }
}
