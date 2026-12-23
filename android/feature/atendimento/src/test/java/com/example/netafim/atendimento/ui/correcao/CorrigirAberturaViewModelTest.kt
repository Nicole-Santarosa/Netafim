package com.example.netafim.atendimento.ui.correcao

import com.example.netafim.atendimento.dominio.AlteracoesDaSelecao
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
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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

    // ---- catálogo que mudou durante a correção

    @Test
    fun escolherUmSubitemTiraOParAntigoSemSubitemEACorrecaoSalvaComOParNovo() = runTest {
        // A categoria 10 não tinha subitens quando a abertura foi feita, e o par antigo ficou sem subitem. Hoje tem dois.
        val categoria = bombeamento.copy(
            subcategorias = listOf(SubcategoriaDeProblema(101, "Sucção"), SubcategoriaDeProblema(102, "Pressão")),
        )
        repositorio.definirCategoriasDeProblema(listOf(categoria))
        repositorio.definirAberturaParaCorrecao(
            aberturaDe(MotivoAtendimento.POS_VENDA).copy(problemas = listOf(ProblemaDaSolicitacao(10, null))),
        )
        val viewModel = CorrigirAberturaViewModel("atend-1", repositorio)
        manterColetando(viewModel.catalogo)
        assertEquals(setOf(ProblemaDaSolicitacao(10, null)), viewModel.problemas.value)

        viewModel.alternarProblema(ProblemaDaSolicitacao(10, 101))

        // O par antigo sai: sobraria escondido, porque a tela só desenha os subitens, e o repositório recusaria tudo.
        assertEquals(setOf(ProblemaDaSolicitacao(10, 101)), viewModel.problemas.value)
        // Marcar outro subitem acumula, e desmarcar tira só o que foi tocado.
        viewModel.alternarProblema(ProblemaDaSolicitacao(10, 102))
        assertEquals(setOf(ProblemaDaSolicitacao(10, 101), ProblemaDaSolicitacao(10, 102)), viewModel.problemas.value)
        viewModel.alternarProblema(ProblemaDaSolicitacao(10, 102))
        assertEquals(setOf(ProblemaDaSolicitacao(10, 101)), viewModel.problemas.value)

        viewModel.salvar()

        assertTrue(viewModel.salvou.value)
        assertEquals(listOf<List<ProblemaDaSolicitacao>?>(listOf(ProblemaDaSolicitacao(10, 101))), repositorio.correcoesSalvas)
    }

    @Test
    fun categoriaRemovidaDoCatalogoBarraOSalvarAteRevisarASelecao() = runTest {
        val outra = CategoriaDeProblema(11, "Filtragem", MotivoAtendimento.POS_VENDA, emptyList())
        repositorio.definirCategoriasDeProblema(listOf(bombeamento, outra))
        repositorio.definirAberturaParaCorrecao(
            aberturaDe(MotivoAtendimento.POS_VENDA).copy(
                problemas = listOf(ProblemaDaSolicitacao(10, null), ProblemaDaSolicitacao(11, null)),
            ),
        )
        val viewModel = CorrigirAberturaViewModel("atend-1", repositorio)
        manterColetando(viewModel.catalogo)
        manterColetando(viewModel.alteracoesNaSelecao)
        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)

        // A sincronização tira o Bombeamento com a correção aberta.
        repositorio.definirCategoriasDeProblema(listOf(outra))

        assertEquals(AlteracoesDaSelecao(categoriasRemovidas = 1), viewModel.alteracoesNaSelecao.value)
        viewModel.salvar()
        assertEquals(CampoInvalidoDaCorrecao.CATALOGO_ALTERADO, viewModel.campoInvalido.value)
        assertFalse(viewModel.salvou.value)
        assertTrue(repositorio.correcoesSalvas.isEmpty())

        viewModel.revisarSelecao()

        assertEquals(setOf(ProblemaDaSolicitacao(11, null)), viewModel.problemas.value)
        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)
        assertNull(viewModel.campoInvalido.value)
        viewModel.salvar()
        assertTrue(viewModel.salvou.value)
        assertEquals(listOf<List<ProblemaDaSolicitacao>?>(listOf(ProblemaDaSolicitacao(11, null))), repositorio.correcoesSalvas)
    }

    // ---- categoria que passou a ter subitens e limite de problemas

    // A tem subitens agora e foi gravada como par sem subitem, de quando não tinha. B é uma categoria válida já com
    // subitem escolhido, que precisa continuar de pé no que a pessoa fizer com A.
    private val categoriaA = CategoriaDeProblema(
        10,
        "Bombeamento",
        MotivoAtendimento.POS_VENDA,
        listOf(SubcategoriaDeProblema(101, "Sucção"), SubcategoriaDeProblema(102, "Pressão")),
    )
    private val categoriaB = CategoriaDeProblema(
        11,
        "Filtragem",
        MotivoAtendimento.POS_VENDA,
        listOf(SubcategoriaDeProblema(111, "Tela suja")),
    )

    private fun TestScope.correcaoComAPendente(): CorrigirAberturaViewModel {
        repositorio.definirCategoriasDeProblema(listOf(categoriaA, categoriaB))
        repositorio.definirAberturaParaCorrecao(
            aberturaDe(MotivoAtendimento.POS_VENDA).copy(
                problemas = listOf(ProblemaDaSolicitacao(10, null), ProblemaDaSolicitacao(11, 111)),
            ),
        )
        val viewModel = CorrigirAberturaViewModel("atend-1", repositorio)
        manterColetando(viewModel.catalogo)
        manterColetando(viewModel.alteracoesNaSelecao)
        manterColetando(viewModel.categoriasComSubitemPendente)
        manterColetando(viewModel.precisaDeRevisao)
        return viewModel
    }

    @Test
    fun categoriaQuePassouATerSubitensFicaPendenteBarraOSalvarEARevisaoTiraOParAntigo() = runTest {
        val viewModel = correcaoComAPendente()

        // Não há alteração do catálogo no sentido de item removido: a pendência é outra, e só a correção a enxerga.
        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)
        assertEquals(setOf(10), viewModel.categoriasComSubitemPendente.value)
        assertTrue(viewModel.precisaDeRevisao.value)

        // Mesmo só com a descrição mudada, o repositório recusaria a seleção gravada: a pessoa revisa antes.
        viewModel.alterarDescricao("Vazamento no cavalete, de novo")
        viewModel.salvar()
        assertEquals(CampoInvalidoDaCorrecao.CATALOGO_ALTERADO, viewModel.campoInvalido.value)
        assertTrue(repositorio.correcoesSalvas.isEmpty())

        viewModel.revisarSelecao()

        assertEquals(setOf(ProblemaDaSolicitacao(11, 111)), viewModel.problemas.value)
        assertEquals(emptySet<Int>(), viewModel.categoriasComSubitemPendente.value)
        assertFalse(viewModel.precisaDeRevisao.value)
        assertNull(viewModel.campoInvalido.value)
        viewModel.salvar()
        assertTrue(viewModel.salvou.value)
        assertEquals(listOf<List<ProblemaDaSolicitacao>?>(listOf(ProblemaDaSolicitacao(11, 111))), repositorio.correcoesSalvas)
    }

    @Test
    fun escolherUmSubitemDaCategoriaPendenteResolveSemOBotao() = runTest {
        val viewModel = correcaoComAPendente()
        viewModel.salvar()
        assertEquals(CampoInvalidoDaCorrecao.CATALOGO_ALTERADO, viewModel.campoInvalido.value)

        viewModel.alternarProblema(ProblemaDaSolicitacao(10, 101))

        // A pendência some e o erro de salvar some com ela, sem tocar em Atualizar seleção.
        assertEquals(emptySet<Int>(), viewModel.categoriasComSubitemPendente.value)
        assertFalse(viewModel.precisaDeRevisao.value)
        assertNull(viewModel.campoInvalido.value)
        viewModel.salvar()
        assertTrue(viewModel.salvou.value)
        assertEquals(
            setOf(ProblemaDaSolicitacao(10, 101), ProblemaDaSolicitacao(11, 111)),
            repositorio.correcoesSalvas.single()?.toSet(),
        )
    }

    @Test
    fun soACategoriaPendenteFicaVaziaDepoisDeRevisarEOSalvarPedeOsProblemas() = runTest {
        repositorio.definirCategoriasDeProblema(listOf(categoriaA))
        repositorio.definirAberturaParaCorrecao(
            aberturaDe(MotivoAtendimento.POS_VENDA).copy(problemas = listOf(ProblemaDaSolicitacao(10, null))),
        )
        val viewModel = CorrigirAberturaViewModel("atend-1", repositorio)
        manterColetando(viewModel.catalogo)
        manterColetando(viewModel.categoriasComSubitemPendente)
        manterColetando(viewModel.precisaDeRevisao)
        assertEquals(setOf(10), viewModel.categoriasComSubitemPendente.value)

        viewModel.revisarSelecao()

        assertEquals(emptySet<ProblemaDaSolicitacao>(), viewModel.problemas.value)
        assertFalse(viewModel.precisaDeRevisao.value)
        viewModel.salvar()
        assertEquals(CampoInvalidoDaCorrecao.PROBLEMAS, viewModel.campoInvalido.value)
        assertTrue(repositorio.correcoesSalvas.isEmpty())
    }

    // Uma categoria com 31 subitens, para marcar mais pares do que o limite sem precisar de 31 categorias.
    private fun TestScope.correcaoComMuitosSubitens(): CorrigirAberturaViewModel {
        val muitos = CategoriaDeProblema(
            12,
            "Controlador",
            MotivoAtendimento.POS_VENDA,
            (1..31).map { SubcategoriaDeProblema(200 + it, "Subitem $it") },
        )
        repositorio.definirCategoriasDeProblema(listOf(muitos))
        repositorio.definirAberturaParaCorrecao(aberturaDe(MotivoAtendimento.POS_VENDA))
        val viewModel = CorrigirAberturaViewModel("atend-1", repositorio)
        manterColetando(viewModel.catalogo)
        manterColetando(viewModel.alteracoesNaSelecao)
        return viewModel
    }

    @Test
    fun maisDeTrintaProblemasBarramOSalvarEDesmarcarUmLibera() = runTest {
        val viewModel = correcaoComMuitosSubitens()
        (1..31).forEach { viewModel.alternarProblema(ProblemaDaSolicitacao(12, 200 + it)) }

        viewModel.salvar()

        assertEquals(CampoInvalidoDaCorrecao.PROBLEMAS_DEMAIS, viewModel.campoInvalido.value)
        assertFalse(viewModel.salvou.value)
        assertTrue(repositorio.correcoesSalvas.isEmpty())

        // Voltar ao limite apaga o erro na hora, e o salvar seguinte passa com 30.
        viewModel.alternarProblema(ProblemaDaSolicitacao(12, 231))
        assertNull(viewModel.campoInvalido.value)
        viewModel.salvar()
        assertTrue(viewModel.salvou.value)
        assertEquals(30, repositorio.correcoesSalvas.single()?.size)
    }

    @Test
    fun exatamenteTrintaProblemasSalvam() = runTest {
        val viewModel = correcaoComMuitosSubitens()
        (1..30).forEach { viewModel.alternarProblema(ProblemaDaSolicitacao(12, 200 + it)) }

        viewModel.salvar()

        assertTrue(viewModel.salvou.value)
        assertEquals(30, repositorio.correcoesSalvas.single()?.size)
    }

    @Test
    fun semMudancaNoCatalogoACorrecaoNaoAvisaENaoMexeNosProblemas() = runTest {
        repositorio.definirCategoriasDeProblema(listOf(bombeamento))
        repositorio.definirAberturaParaCorrecao(
            aberturaDe(MotivoAtendimento.POS_VENDA).copy(problemas = listOf(ProblemaDaSolicitacao(10, null))),
        )
        val viewModel = CorrigirAberturaViewModel("atend-1", repositorio)
        manterColetando(viewModel.catalogo)
        manterColetando(viewModel.alteracoesNaSelecao)

        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)
        viewModel.revisarSelecao()
        assertEquals(setOf(ProblemaDaSolicitacao(10, null)), viewModel.problemas.value)
        viewModel.salvar()
        assertTrue(viewModel.salvou.value)
        // Sem mexer nos problemas o repositório recebe nulo, como sempre.
        assertEquals(listOf<List<ProblemaDaSolicitacao>?>(null), repositorio.correcoesSalvas)
    }

    @Test
    fun enquantoOCatalogoCarregaACorrecaoNaoAvisa() = runTest {
        repositorio.segurarCatalogoDeProblemas(MotivoAtendimento.POS_VENDA)
        repositorio.definirAberturaParaCorrecao(
            aberturaDe(MotivoAtendimento.POS_VENDA).copy(problemas = listOf(ProblemaDaSolicitacao(10, null))),
        )
        val viewModel = CorrigirAberturaViewModel("atend-1", repositorio)
        manterColetando(viewModel.catalogo)
        manterColetando(viewModel.alteracoesNaSelecao)

        assertEquals(EstadoDoCatalogoNaTela.Carregando, viewModel.catalogo.value.estado(MotivoAtendimento.POS_VENDA))
        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)
        viewModel.salvar()
        assertTrue(viewModel.salvou.value)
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
