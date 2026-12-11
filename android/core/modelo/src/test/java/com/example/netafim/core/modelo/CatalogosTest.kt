package com.example.netafim.core.modelo

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

// Regras da categoria do catálogo de problemas: em qual motivo ela pode valer e a categoria sem subitem.
class CatalogosTest {

    private fun categoria(
        aplicavelA: MotivoAtendimento,
        subcategorias: List<SubcategoriaDeProblema> = listOf(SubcategoriaDeProblema(10, "Sucção")),
    ) = CategoriaDeProblema(id = 1, nome = "Bombeamento", aplicavelA = aplicavelA, subcategorias = subcategorias)

    @Test
    fun categoriaDePosVendaEDeDigitalFarmingSaoAceitas() {
        // Prova que os dois motivos com catálogo de problemas no banco criam a categoria normalmente.
        for (motivo in listOf(MotivoAtendimento.POS_VENDA, MotivoAtendimento.DIGITAL_FARMING)) {
            assertEquals(motivo, categoria(motivo).aplicavelA)
        }
    }

    @Test
    fun categoriaDeOutroMotivoERecusada() {
        // Prova que nenhum outro motivo, nem o DESCONHECIDO de um código que o app não reconhece, vira categoria.
        val recusados = listOf(
            MotivoAtendimento.DUVIDAS,
            MotivoAtendimento.ENTREGA_TECNICA,
            MotivoAtendimento.TREINAMENTO,
            MotivoAtendimento.PROGRAMACAO_FEIRAS,
            MotivoAtendimento.DESCONHECIDO,
        )
        for (motivo in recusados) {
            val erro = assertThrows(IllegalArgumentException::class.java) { categoria(motivo) }
            assertEquals("A categoria de problema só se aplica aos motivos Pós-venda e Digital Farming.", erro.message)
        }
    }

    @Test
    fun categoriaSemSubitemEAceita() {
        // Prova que a lista vazia é um estado válido: é assim que o catálogo diz que a categoria não tem subitem.
        assertTrue(categoria(MotivoAtendimento.POS_VENDA, subcategorias = emptyList()).subcategorias.isEmpty())
    }

    @Test
    fun ordemDosSubitensEPreservada() {
        // Prova que o modelo guarda os subitens na ordem em que chegam da API, sem reordenar.
        val subitens = listOf(SubcategoriaDeProblema(3, "Válvula de ar"), SubcategoriaDeProblema(1, "Falta de pressão"))
        assertEquals(subitens, categoria(MotivoAtendimento.POS_VENDA, subcategorias = subitens).subcategorias)
    }
}
