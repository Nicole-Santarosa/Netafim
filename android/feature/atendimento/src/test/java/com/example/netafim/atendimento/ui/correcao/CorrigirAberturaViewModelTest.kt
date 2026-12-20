package com.example.netafim.atendimento.ui.correcao

import com.example.netafim.atendimento.dominio.EstadoDoCatalogoNaTela
import com.example.netafim.atendimento.ui.lista.RepositorioDeAtendimentosFalso
import com.example.netafim.atendimento.ui.lista.SessaoFalsa
import com.example.netafim.atendimento.ui.lista.manterColetando
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.DadosParaCorrigirAbertura
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.ProblemaDaSolicitacao
import com.example.netafim.core.modelo.SubcategoriaDeProblema
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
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

    // ---- estados do catálogo de problemas

    private val bombeamento = CategoriaDeProblema(
        id = 10,
        nome = "Bombeamento",
        aplicavelA = MotivoAtendimento.POS_VENDA,
        subcategorias = emptyList(),
    )

    private fun aberturaDe(motivo: MotivoAtendimento) = DadosParaCorrigirAbertura(
        motivo = motivo,
        descricao = "Vazamento no cavalete",
        problemas = emptyList(),
        diagnostico = "Informe os problemas.",
    )

    @Test
    fun semCatalogoOEstadoSegueABusca() = runTest {
        val busca = MutableStateFlow(EstadoDaBuscaDoCatalogoDeProblemas.Buscando)
        repositorio.definirAberturaParaCorrecao(aberturaDe(MotivoAtendimento.POS_VENDA))
        val viewModel = CorrigirAberturaViewModel("atend-1", repositorio, busca)
        manterColetando(viewModel.catalogo)
        fun estado() = viewModel.catalogo.value.estado(MotivoAtendimento.POS_VENDA)

        assertEquals(EstadoDoCatalogoNaTela.Carregando, estado())
        busca.value = EstadoDaBuscaDoCatalogoDeProblemas.Falhou
        assertEquals(EstadoDoCatalogoNaTela.Indisponivel, estado())
        busca.value = EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaSemItens
        assertEquals(EstadoDoCatalogoNaTela.Vazio, estado())
        busca.value = EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaComItens
        assertEquals(EstadoDoCatalogoNaTela.Carregando, estado())
        repositorio.definirCategoriasDeProblema(listOf(bombeamento))
        assertEquals(EstadoDoCatalogoNaTela.Disponivel, estado())
    }

    @Test
    fun antesDeOBancoResponderFicaCarregando() = runTest {
        repositorio.definirCategoriasDeProblema(listOf(bombeamento))
        repositorio.segurarCatalogoDeProblemas(MotivoAtendimento.POS_VENDA, MotivoAtendimento.DIGITAL_FARMING)
        val busca = MutableStateFlow(EstadoDaBuscaDoCatalogoDeProblemas.Falhou)
        val viewModel = CorrigirAberturaViewModel("atend-1", repositorio, busca)
        manterColetando(viewModel.catalogo)

        assertEquals(EstadoDoCatalogoNaTela.Carregando, viewModel.catalogo.value.estado(MotivoAtendimento.POS_VENDA))

        repositorio.segurarCatalogoDeProblemas()
        assertEquals(EstadoDoCatalogoNaTela.Disponivel, viewModel.catalogo.value.estado(MotivoAtendimento.POS_VENDA))
        // Catálogo guardado sem nada de Digital Farming: vazio de verdade, mesmo com a busca falhando.
        assertEquals(EstadoDoCatalogoNaTela.Vazio, viewModel.catalogo.value.estado(MotivoAtendimento.DIGITAL_FARMING))
    }

    @Test
    fun semInformacaoDaBuscaESemCatalogoFicaIndisponivel() = runTest {
        val viewModel = CorrigirAberturaViewModel("atend-1", repositorio)
        manterColetando(viewModel.catalogo)

        assertEquals(EstadoDoCatalogoNaTela.Indisponivel, viewModel.catalogo.value.estado(MotivoAtendimento.POS_VENDA))
    }

    // A falta do catálogo não muda a regra de salvar: quem já tinha problema pode corrigir só a descrição, e quem não
    // tinha continua barrado.
    @Test
    fun semCatalogoARegraDeSalvarContinuaAMesma() = runTest {
        repositorio.definirAberturaParaCorrecao(aberturaDe(MotivoAtendimento.POS_VENDA))
        val semProblema = CorrigirAberturaViewModel("atend-1", repositorio)
        semProblema.salvar()
        assertEquals(CampoInvalidoDaCorrecao.PROBLEMAS, semProblema.campoInvalido.value)

        repositorio.definirAberturaParaCorrecao(
            aberturaDe(MotivoAtendimento.POS_VENDA).copy(problemas = listOf(ProblemaDaSolicitacao(10, null))),
        )
        val comProblema = CorrigirAberturaViewModel("atend-1", repositorio)
        comProblema.salvar()
        assertTrue(comProblema.salvou.value)
    }
}
