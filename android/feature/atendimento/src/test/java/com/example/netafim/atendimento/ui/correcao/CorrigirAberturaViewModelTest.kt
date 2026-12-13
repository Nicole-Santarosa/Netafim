package com.example.netafim.atendimento.ui.correcao

import com.example.netafim.atendimento.ui.lista.RepositorioDeAtendimentosFalso
import com.example.netafim.atendimento.ui.lista.SessaoFalsa
import com.example.netafim.atendimento.ui.lista.manterColetando
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.DadosParaCorrigirAbertura
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.SubcategoriaDeProblema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CorrigirAberturaViewModelTest {

    private val sessao = SessaoFalsa(SessaoFalsa.umUsuario())
    private val repositorio = RepositorioDeAtendimentosFalso(sessao)

    @Before
    fun antes() {
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun depois() {
        Dispatchers.resetMain()
    }

    @Test
    fun observaApenasCategoriasAplicaveisAoMotivoDaAbertura() = runTest {
        val posVenda = CategoriaDeProblema(
            id = 10,
            nome = "Bombeamento",
            aplicavelA = MotivoAtendimento.POS_VENDA,
            subcategorias = listOf(SubcategoriaDeProblema(101, "Sucção")),
        )
        val digital = CategoriaDeProblema(
            id = 20,
            nome = "Controlador",
            aplicavelA = MotivoAtendimento.DIGITAL_FARMING,
            subcategorias = listOf(SubcategoriaDeProblema(201, "Sem sinal")),
        )
        repositorio.definirCategoriasDeProblema(listOf(posVenda, digital))
        repositorio.definirAberturaParaCorrecao(
            DadosParaCorrigirAbertura(
                motivo = MotivoAtendimento.DIGITAL_FARMING,
                descricao = "",
                problemas = emptyList(),
                diagnostico = "Informe os problemas.",
            ),
        )

        val viewModel = CorrigirAberturaViewModel("atend-1", repositorio)
        manterColetando(viewModel.categorias)

        assertEquals(listOf(digital), viewModel.categorias.value)
    }

    @Test
    fun retornaListaVaziaQuandoMotivoNaoPossuiCatalogoDeProblemas() = runTest {
        repositorio.definirCategoriasDeProblema(
            listOf(
                CategoriaDeProblema(
                    id = 10,
                    nome = "Bombeamento",
                    aplicavelA = MotivoAtendimento.POS_VENDA,
                    subcategorias = emptyList(),
                ),
            ),
        )
        repositorio.definirAberturaParaCorrecao(
            DadosParaCorrigirAbertura(
                motivo = MotivoAtendimento.DUVIDAS,
                descricao = "",
                problemas = emptyList(),
                diagnostico = "Informe a descrição.",
            ),
        )

        val viewModel = CorrigirAberturaViewModel("atend-2", repositorio)
        manterColetando(viewModel.categorias)

        assertTrue(viewModel.categorias.value.isEmpty())
    }
}
