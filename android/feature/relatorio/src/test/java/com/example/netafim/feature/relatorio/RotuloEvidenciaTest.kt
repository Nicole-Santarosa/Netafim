package com.example.netafim.feature.relatorio

import com.example.netafim.feature.relatorio.model.TipoEvidencia
import com.example.netafim.feature.relatorio.ui.etapas.rotuloEvidencia
import org.junit.Assert.assertEquals
import org.junit.Test

class RotuloEvidenciaTest {

    @Test
    fun rotuloEvidenciaNumeraPorTipo() {
        assertEquals("Foto 1", rotuloEvidencia(TipoEvidencia.FOTO, 1))
        assertEquals("Foto 2", rotuloEvidencia(TipoEvidencia.FOTO, 2))
        assertEquals("Vídeo 1", rotuloEvidencia(TipoEvidencia.VIDEO, 1))
        assertEquals("PDF 3", rotuloEvidencia(TipoEvidencia.DOCUMENTO, 3))
    }

    @Test
    fun rotuloEvidenciaUsaONomeDoTipo() {
        assertEquals("Foto", rotuloEvidencia(TipoEvidencia.FOTO, 1).substringBefore(" "))
        assertEquals("Vídeo", rotuloEvidencia(TipoEvidencia.VIDEO, 1).substringBefore(" "))
        assertEquals("PDF", rotuloEvidencia(TipoEvidencia.DOCUMENTO, 1).substringBefore(" "))
    }
}
