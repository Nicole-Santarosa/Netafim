package com.example.netafim.atendimento.ui.abrir

import androidx.lifecycle.viewmodel.CreationExtras
import com.example.netafim.atendimento.dominio.AlteracoesDaSelecao
import com.example.netafim.atendimento.dominio.ErroAoSalvar
import com.example.netafim.atendimento.dominio.ErroCampo
import com.example.netafim.atendimento.dominio.EstadoDoCatalogoNaTela
import com.example.netafim.atendimento.dominio.FormularioAbertura
import com.example.netafim.atendimento.dominio.OrigemDaAbertura
import com.example.netafim.atendimento.dominio.comSubitemAlternado
import com.example.netafim.atendimento.dominio.comoSolicitacao
import com.example.netafim.atendimento.ui.lista.RepositorioDeAtendimentosFalso
import com.example.netafim.atendimento.ui.lista.SessaoFalsa
import com.example.netafim.atendimento.ui.lista.manterColetando
import com.example.netafim.core.modelo.AreaDoSetor
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.Cultura
import com.example.netafim.core.modelo.Distribuidor
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.OrigemAtendimento
import com.example.netafim.core.modelo.ProblemaDaSolicitacao
import com.example.netafim.core.modelo.ResultadoDaAcao
import com.example.netafim.core.modelo.SolicitacaoDeAbertura
import com.example.netafim.core.modelo.SubcategoriaDeProblema
import com.example.netafim.core.modelo.TipoVenda
import com.example.netafim.core.modelo.sessao.TipoDeOrganizacao
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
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
class AbrirAtendimentoViewModelTest {

    // Usuário de cliente da empresa 42, que é quem abre atendimento na maioria dos casos.
    private val sessao = SessaoFalsa(
        SessaoFalsa.umUsuario(id = 5, tipo = TipoDeOrganizacao.CLIENTE, idDaOrganizacao = 42),
    )
    private val repositorio = RepositorioDeAtendimentosFalso(sessao)

    // Valores fixos no lugar do UUID sorteado e da hora real, para o teste conferir o que foi enviado.
    private val idFixo = "00000000-0000-4000-8000-000000000001"
    private val instanteFixo = Instant.parse("2026-11-17T12:00:00Z")

    private val formularioValido = FormularioAbertura(
        motivo = MotivoAtendimento.POS_VENDA,
        culturas = setOf(1, 2),
        cidade = "Arealva",
        nomeFazenda = "Fazenda Boa Vista",
        contato = "14999990000",
        idDistribuidor = 3,
        // Obrigatório em todo atendimento: o formulário válido já traz o tipo de venda escolhido.
        tipoVenda = TipoVenda.PROJETO,
        // Pós-venda exige a descrição e ao menos um problema.
        descricao = "Vazamento no cavalete",
        problemas = setOf(ProblemaDaSolicitacao(3, 31)),
    )

    // Situação da busca do catálogo, que no app vem da sincronização. Começa como numa primeira instalação.
    private val estadoDaBusca = MutableStateFlow(EstadoDaBuscaDoCatalogoDeProblemas.Buscando)

    // Categoria e subitem do problema marcado no formularioValido: é o catálogo que o repositório falso entrega.
    private val cavalete = CategoriaDeProblema(
        id = 3,
        nome = "Cavalete",
        aplicavelA = MotivoAtendimento.POS_VENDA,
        subcategorias = listOf(SubcategoriaDeProblema(31, "Vazamento")),
    )

    @Before
    fun antes() {
        repositorio.definirCategoriasDeProblema(listOf(cavalete))
        // O viewModelScope roda no Dispatchers.Main, que não existe na JVM: troca por um de teste.
        Dispatchers.setMain(UnconfinedTestDispatcher())
    }

    @After
    fun depois() {
        Dispatchers.resetMain()
    }

    private fun criar() = AbrirAtendimentoViewModel(
        repositorio = repositorio,
        sessao = sessao,
        gerarId = { idFixo },
        relogio = { instanteFixo },
        estadoDaBusca = estadoDaBusca,
    )

    // O ViewModel com o catálogo sendo coletado, como fica com a tela aberta. Sem isso categorias.value fica vazio e
    // o envio de Pós-venda é barrado por falta de problema.
    private fun TestScope.criarColetando() = criar().also { manterColetando(it.categorias) }

    @Test
    fun estadoInicialTemFormularioVazioSemErrosNemEnvio() {
        val viewModel = criar()

        assertEquals(FormularioAbertura(), viewModel.formulario.value)
        assertTrue(viewModel.erros.value.valido)
        assertFalse(viewModel.enviando.value)
        assertNull(viewModel.erro.value)
        assertNull(viewModel.aberto.value)
    }

    @Test
    fun exibeOsCatalogosDeCulturasEDistribuidores() = runTest {
        repositorio.definirCulturas(listOf(Cultura(1, "Café"), Cultura(2, "Citrus")))
        repositorio.definirDistribuidores(listOf(Distribuidor(3, "Revenda Centro")))
        val viewModel = criar()
        manterColetando(viewModel.culturas)
        manterColetando(viewModel.distribuidores)

        assertEquals(listOf(Cultura(1, "Café"), Cultura(2, "Citrus")), viewModel.culturas.value)
        assertEquals(listOf(Distribuidor(3, "Revenda Centro")), viewModel.distribuidores.value)
    }

    @Test
    fun exibeApenasCategoriasAplicaveisAoMotivoSelecionado() = runTest {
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
        val viewModel = criar()
        manterColetando(viewModel.categorias)

        assertTrue(viewModel.categorias.value.isEmpty())

        viewModel.alterar(viewModel.formulario.value.copy(motivo = MotivoAtendimento.POS_VENDA))
        assertEquals(listOf(posVenda), viewModel.categorias.value)

        viewModel.alterar(viewModel.formulario.value.copy(motivo = MotivoAtendimento.DIGITAL_FARMING))
        assertEquals(listOf(digital), viewModel.categorias.value)

        viewModel.alterar(viewModel.formulario.value.copy(motivo = MotivoAtendimento.DUVIDAS))
        assertTrue(viewModel.categorias.value.isEmpty())
    }

    @Test
    fun alterarAtualizaOFormulario() {
        val viewModel = criar()

        viewModel.alterar(formularioValido)

        assertEquals(formularioValido, viewModel.formulario.value)
    }

    @Test
    fun formularioInvalidoExpoeOsErrosENaoChamaORepositorio() = runTest {
        val viewModel = criarColetando()

        viewModel.enviar()

        val erros = viewModel.erros.value
        assertEquals(ErroCampo.OBRIGATORIO, erros.motivo)
        assertEquals(ErroCampo.OBRIGATORIO, erros.cidade)
        assertEquals(ErroCampo.OBRIGATORIO, erros.nomeFazenda)
        assertEquals(ErroCampo.OBRIGATORIO, erros.culturas)
        assertEquals(ErroCampo.OBRIGATORIO, erros.tipoVenda)
        assertEquals(ErroCampo.OBRIGATORIO, erros.contato)
        assertTrue(repositorio.aberturas.isEmpty())
        assertFalse(viewModel.enviando.value)
        assertNull(viewModel.aberto.value)
    }

    @Test
    fun depoisDaPrimeiraTentativaOsErrosSomemConformeACorrecao() = runTest {
        val viewModel = criarColetando()
        viewModel.enviar()
        assertFalse(viewModel.erros.value.valido)

        viewModel.alterar(formularioValido)

        assertTrue(viewModel.erros.value.valido)
    }

    @Test
    fun antesDeTentarEnviarNaoMostraErroNenhum() {
        val viewModel = criar()

        // Mexer no formulário ainda incompleto não acende erro: só depois de tentar enviar.
        viewModel.alterar(FormularioAbertura(cidade = "Arealva"))

        assertTrue(viewModel.erros.value.valido)
    }

    @Test
    fun formularioValidoChamaORepositorioComIdEHoraInjetados() = runTest {
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)

        viewModel.enviar()

        val esperada = comoSolicitacao(
            formulario = formularioValido,
            id = idFixo,
            origem = OrigemDaAbertura(OrigemAtendimento.CLIENTE_FINAL, idCliente = 42, idDistribuidorOrigem = null),
            abertoEm = instanteFixo,
        )
        assertEquals(listOf(esperada), repositorio.aberturas)
        assertEquals(idFixo, repositorio.aberturas.single().id)
        assertEquals(instanteFixo, repositorio.aberturas.single().abertoEm)
        assertEquals(3, repositorio.aberturas.single().idDistribuidorOrigem)
    }

    // Formulários válidos do distribuidor e da Netafim: cada um só com os campos da sua origem.
    private val formularioDoDistribuidor = FormularioAbertura(
        motivo = MotivoAtendimento.DUVIDAS,
        culturas = setOf(2),
        cidade = "Bauru",
        contato = "14988880000",
        nomeProdutor = "José da Silva",
        tipoVenda = TipoVenda.VENDA_REGULAR,
        descricao = "Dúvida sobre a filtragem",
    )
    private val formularioDaNetafim = formularioDoDistribuidor.copy(
        nomeProdutor = "Maria Souza",
        areaSetor = AreaDoSetor.POS_VENDA,
    )

    @Test
    fun aOrigemExpostaSegueOTipoDoUsuario() = runTest {
        val viewModel = criar()
        manterColetando(viewModel.origem)
        assertEquals(
            OrigemDaAbertura(OrigemAtendimento.CLIENTE_FINAL, idCliente = 42, idDistribuidorOrigem = null),
            viewModel.origem.value,
        )

        sessao.entrarComo(SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.DISTRIBUIDOR, idDaOrganizacao = 7))
        assertEquals(
            OrigemDaAbertura(OrigemAtendimento.DISTRIBUIDOR, idCliente = null, idDistribuidorOrigem = 7),
            viewModel.origem.value,
        )

        sessao.entrarComo(SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.NETAFIM, idDaOrganizacao = null))
        assertEquals(
            OrigemDaAbertura(OrigemAtendimento.NETAFIM, idCliente = null, idDistribuidorOrigem = null),
            viewModel.origem.value,
        )
    }

    @Test
    fun aOrigemENulaSemUsuarioOuSemOrganizacao() = runTest {
        sessao.entrarComo(null)
        val viewModel = criar()
        manterColetando(viewModel.origem)
        assertNull(viewModel.origem.value)

        sessao.entrarComo(SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.CLIENTE, idDaOrganizacao = null))
        assertNull(viewModel.origem.value)

        sessao.entrarComo(SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.DISTRIBUIDOR, idDaOrganizacao = null))
        assertNull(viewModel.origem.value)
    }

    @Test
    fun usuarioDaNetafimMandaProdutorEArea() = runTest {
        sessao.entrarComo(SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.NETAFIM, idDaOrganizacao = null))
        val viewModel = criarColetando()
        viewModel.alterar(formularioDaNetafim)

        viewModel.enviar()

        val esperada = SolicitacaoDeAbertura(
            id = idFixo,
            origem = OrigemAtendimento.NETAFIM,
            motivo = MotivoAtendimento.DUVIDAS,
            idCliente = null,
            idDistribuidorOrigem = null,
            nomeProdutor = "Maria Souza",
            nomeFazenda = "",
            cidade = "Bauru",
            areaSetor = AreaDoSetor.POS_VENDA,
            contato = "14988880000",
            tipoVenda = TipoVenda.VENDA_REGULAR,
            culturas = setOf(2),
            abertoEm = instanteFixo,
            descricao = "Dúvida sobre a filtragem",
        )
        assertEquals(listOf(esperada), repositorio.aberturas)
    }

    @Test
    fun usuarioDeDistribuidorMandaProdutorEOProprioDistribuidor() = runTest {
        sessao.entrarComo(SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.DISTRIBUIDOR, idDaOrganizacao = 7))
        val viewModel = criarColetando()
        viewModel.alterar(formularioDoDistribuidor)

        viewModel.enviar()

        val esperada = SolicitacaoDeAbertura(
            id = idFixo,
            origem = OrigemAtendimento.DISTRIBUIDOR,
            motivo = MotivoAtendimento.DUVIDAS,
            idCliente = null,
            idDistribuidorOrigem = 7,
            nomeProdutor = "José da Silva",
            nomeFazenda = "",
            cidade = "Bauru",
            areaSetor = null,
            contato = "14988880000",
            tipoVenda = TipoVenda.VENDA_REGULAR,
            culturas = setOf(2),
            abertoEm = instanteFixo,
            descricao = "Dúvida sobre a filtragem",
        )
        assertEquals(listOf(esperada), repositorio.aberturas)
    }

    @Test
    fun formularioIncompletoDeCadaOrigemNaoChamaORepositorio() = runTest {
        // Distribuidor com o formulário do cliente: falta o nome do produtor.
        sessao.entrarComo(SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.DISTRIBUIDOR, idDaOrganizacao = 7))
        val doDistribuidor = criarColetando()
        doDistribuidor.alterar(formularioValido)
        doDistribuidor.enviar()
        assertEquals(ErroCampo.OBRIGATORIO, doDistribuidor.erros.value.nomeProdutor)
        // A fazenda e o distribuidor não são dele: não aparecem como erro.
        assertNull(doDistribuidor.erros.value.nomeFazenda)

        // Netafim com o formulário do distribuidor: falta a área.
        sessao.entrarComo(SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.NETAFIM, idDaOrganizacao = null))
        val daNetafim = criarColetando()
        daNetafim.alterar(formularioDoDistribuidor)
        daNetafim.enviar()
        assertEquals(ErroCampo.OBRIGATORIO, daNetafim.erros.value.areaSetor)

        // Cliente com o formulário da Netafim: falta a fazenda. O distribuidor é opcional e não é cobrado.
        sessao.entrarComo(SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.CLIENTE, idDaOrganizacao = 42))
        val doCliente = criarColetando()
        doCliente.alterar(formularioDaNetafim)
        doCliente.enviar()
        assertEquals(ErroCampo.OBRIGATORIO, doCliente.erros.value.nomeFazenda)
        assertNull(doCliente.erros.value.tipoVenda)

        assertTrue(repositorio.aberturas.isEmpty())
    }

    @Test
    fun clienteFinalSemDistribuidorAbreOAtendimentoSemDistribuidorDeOrigem() = runTest {
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido.copy(idDistribuidor = null))

        viewModel.enviar()

        // Sem distribuidor o envio segue: o atendimento nasce sem distribuidor de origem, com o tipo de venda
        // preenchido, e vai para a fila do Netafim Admin.
        assertTrue(viewModel.erros.value.valido)
        val solicitacao = repositorio.aberturas.single()
        assertNull(solicitacao.idDistribuidorOrigem)
        assertEquals(42, solicitacao.idCliente)
        assertEquals(TipoVenda.PROJETO, solicitacao.tipoVenda)
        assertEquals(idFixo, viewModel.aberto.value)
    }

    @Test
    fun semTipoDeVendaOEnvioEBarradoEmTodasAsOrigens() = runTest {
        val casos = listOf(
            SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.CLIENTE, idDaOrganizacao = 42) to formularioValido,
            SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.DISTRIBUIDOR, idDaOrganizacao = 7) to formularioDoDistribuidor,
            SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.NETAFIM, idDaOrganizacao = null) to formularioDaNetafim,
        )
        for ((usuario, formulario) in casos) {
            sessao.entrarComo(usuario)
            val viewModel = criarColetando()
            viewModel.alterar(formulario.copy(tipoVenda = null))

            viewModel.enviar()

            assertEquals(usuario.tipoDeOrganizacao.name, ErroCampo.OBRIGATORIO, viewModel.erros.value.tipoVenda)
            assertFalse(viewModel.enviando.value)
        }
        assertTrue(repositorio.aberturas.isEmpty())
    }

    @Test
    fun trocaDeOrigemLimpaOQueNaoValeNaNovaOrigemEZeraOsErros() = runTest {
        // Cliente final preenche tudo e tenta enviar com um erro para ter erros na tela.
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido.copy(nomeProdutor = "Sobra", cidade = ""))
        viewModel.enviar()
        assertFalse(viewModel.erros.value.valido)

        // A sessão passa a ser da Netafim: o distribuidor escolhido e a fazenda deixam de existir no estado e
        // os erros da origem anterior somem. Os campos comuns e o produtor (que a Netafim também usa) ficam.
        sessao.entrarComo(SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.NETAFIM, idDaOrganizacao = null))

        val formulario = viewModel.formulario.value
        assertNull(formulario.idDistribuidor)
        assertEquals("", formulario.nomeFazenda)
        assertEquals("Sobra", formulario.nomeProdutor)
        assertEquals(TipoVenda.PROJETO, formulario.tipoVenda)
        assertEquals(setOf(1, 2), formulario.culturas)
        assertTrue(viewModel.erros.value.valido)
    }

    @Test
    fun mudarDeSessaoSemMudarDeOrigemNaoLimpaOFormulario() = runTest {
        val viewModel = criar()
        viewModel.alterar(formularioValido)

        // Outro usuário de cliente (mesma origem, outra empresa): nada é descartado.
        sessao.entrarComo(SessaoFalsa.umUsuario(id = 6, tipo = TipoDeOrganizacao.CLIENTE, idDaOrganizacao = 43))

        assertEquals(formularioValido, viewModel.formulario.value)
    }

    @Test
    fun usuarioDeClienteAbreComoClienteFinalComAPropriaEmpresa() = runTest {
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)

        viewModel.enviar()

        val solicitacao = repositorio.aberturas.single()
        assertEquals(OrigemAtendimento.CLIENTE_FINAL, solicitacao.origem)
        assertEquals(42, solicitacao.idCliente)
    }

    @Test
    fun clienteSemOrganizacaoViraSemPermissaoSemChamarORepositorio() = runTest {
        sessao.entrarComo(SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.CLIENTE, idDaOrganizacao = null))
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)

        viewModel.enviar()

        assertEquals(ErroAoSalvar.SemPermissao, viewModel.erro.value)
        assertTrue(repositorio.aberturas.isEmpty())
        assertFalse(viewModel.enviando.value)
    }

    @Test
    fun sucessoSinalizaOAtendimentoAbertoComOIdGerado() = runTest {
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)

        viewModel.enviar()

        assertEquals(idFixo, viewModel.aberto.value)
        assertNull(viewModel.erro.value)
        assertFalse(viewModel.enviando.value)
    }

    @Test
    fun cadaResultadoDeFalhaViraOErroCertoESemSinalDeAberto() = runTest {
        val esperados = mapOf<ResultadoDaAcao, ErroAoSalvar>(
            ResultadoDaAcao.ConflitoDeVersao to ErroAoSalvar.ConflitoDeVersao,
            ResultadoDaAcao.SemPermissao to ErroAoSalvar.SemPermissao,
            ResultadoDaAcao.NaoEncontrado to ErroAoSalvar.NaoEncontrado,
            ResultadoDaAcao.FalhaDeRede to ErroAoSalvar.SemConexao,
            ResultadoDaAcao.RegraRecusada("distribuidor inativo") to
                ErroAoSalvar.RegraDeNegocio("distribuidor inativo"),
            ResultadoDaAcao.DadosInvalidos(mapOf("cidade" to "inválida")) to ErroAoSalvar.RegraDeNegocio(""),
        )
        esperados.forEach { (resultado, erro) ->
            repositorio.resultadoDaAbertura = resultado
            val viewModel = criarColetando()
            viewModel.alterar(formularioValido)

            viewModel.enviar()

            assertEquals(resultado.toString(), erro, viewModel.erro.value)
            assertNull(resultado.toString(), viewModel.aberto.value)
            assertFalse(resultado.toString(), viewModel.enviando.value)
        }
    }

    @Test
    fun reenvioDepoisDeErroMandaAMesmaSolicitacaoComOMesmoId() = runTest {
        // Um id diferente a cada chamada: se o ViewModel gerasse de novo, o segundo envio sairia com outro id.
        var chamadasDoGerador = 0
        val viewModel = AbrirAtendimentoViewModel(
            repositorio = repositorio,
            sessao = sessao,
            gerarId = { "id-${++chamadasDoGerador}" },
            relogio = { instanteFixo },
        )
        manterColetando(viewModel.categorias)
        viewModel.alterar(formularioValido)

        // A primeira tentativa falha.
        repositorio.resultadoDaAbertura = ResultadoDaAcao.FalhaDeRede
        viewModel.enviar()
        assertEquals(ErroAoSalvar.SemConexao, viewModel.erro.value)
        assertNull(viewModel.aberto.value)

        // A segunda tentativa dá certo.
        repositorio.resultadoDaAbertura = ResultadoDaAcao.Sucesso
        viewModel.enviar()

        assertEquals(2, repositorio.aberturas.size)
        assertEquals(repositorio.aberturas[0], repositorio.aberturas[1])
        assertEquals("id-1", repositorio.aberturas[1].id)
        assertEquals(1, chamadasDoGerador)
        assertEquals("id-1", viewModel.aberto.value)
    }

    @Test
    fun formularioInvalidoNaoLigaATravaDeEnvio() = runTest {
        val viewModel = criarColetando()

        viewModel.enviar()
        assertFalse(viewModel.enviando.value)
        assertTrue(repositorio.aberturas.isEmpty())

        // Corrigido o formulário, o envio acontece normalmente.
        viewModel.alterar(formularioValido)
        viewModel.enviar()

        assertEquals(1, repositorio.aberturas.size)
        assertEquals(idFixo, viewModel.aberto.value)
    }

    @Test
    fun clienteSemOrganizacaoNaoLigaATravaDeEnvio() = runTest {
        sessao.entrarComo(SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.CLIENTE, idDaOrganizacao = null))
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)
        viewModel.enviar()
        assertFalse(viewModel.enviando.value)

        // Entra um usuário com empresa: o envio passa.
        sessao.entrarComo(SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.CLIENTE, idDaOrganizacao = 42))
        viewModel.enviar()

        assertEquals(1, repositorio.aberturas.size)
    }

    @Test
    fun dispensarErroLimpaOAviso() = runTest {
        repositorio.resultadoDaAbertura = ResultadoDaAcao.FalhaDeRede
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)
        viewModel.enviar()
        assertEquals(ErroAoSalvar.SemConexao, viewModel.erro.value)

        viewModel.dispensarErro()

        assertNull(viewModel.erro.value)
    }

    @Test
    fun novoEnvioComSucessoLimpaOErroAnterior() = runTest {
        repositorio.resultadoDaAbertura = ResultadoDaAcao.FalhaDeRede
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)
        viewModel.enviar()
        assertEquals(ErroAoSalvar.SemConexao, viewModel.erro.value)

        repositorio.resultadoDaAbertura = ResultadoDaAcao.Sucesso
        viewModel.enviar()

        assertNull(viewModel.erro.value)
        assertEquals(idFixo, viewModel.aberto.value)
    }

    // Uma tentativa que para na validação não deixa na tela a recusa antiga do servidor: valem os erros dos campos.
    @Test
    fun novaTentativaBarradaNaValidacaoTambemLimpaOErroAnterior() = runTest {
        repositorio.resultadoDaAbertura = ResultadoDaAcao.FalhaDeRede
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)
        viewModel.enviar()
        assertEquals(ErroAoSalvar.SemConexao, viewModel.erro.value)

        viewModel.alterar(formularioValido.copy(cidade = ""))
        viewModel.enviar()

        assertNull(viewModel.erro.value)
        assertEquals(ErroCampo.OBRIGATORIO, viewModel.erros.value.cidade)
        assertEquals(1, repositorio.aberturas.size)
    }

    @Test
    fun envioDuploEnquantoEnviaEIgnorado() = runTest {
        val portao = CompletableDeferred<Unit>()
        repositorio.portao = portao
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)

        viewModel.enviar()
        assertTrue(viewModel.enviando.value)
        viewModel.enviar()
        assertEquals(1, repositorio.aberturas.size)

        portao.complete(Unit)
        assertFalse(viewModel.enviando.value)
        assertEquals(idFixo, viewModel.aberto.value)
    }

    @Test
    fun semUsuarioNaSessaoEnviarNaoFazNada() = runTest {
        sessao.entrarComo(null)
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)

        viewModel.enviar()

        assertTrue(repositorio.aberturas.isEmpty())
        assertNull(viewModel.aberto.value)
        assertNull(viewModel.erro.value)
        assertFalse(viewModel.enviando.value)
    }

    // ---- problemas conferidos com o catálogo

    @Test
    fun categoriaSemSubitemEscolhidoBarraOEnvio() = runTest {
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido.copy(problemas = setOf(ProblemaDaSolicitacao(3, null))))

        viewModel.enviar()

        assertEquals(ErroCampo.OBRIGATORIO, viewModel.erros.value.subitens)
        assertTrue(repositorio.aberturas.isEmpty())
        assertFalse(viewModel.enviando.value)
    }

    @Test
    fun escolherOSubitemDepoisDaTentativaLimpaOErro() = runTest {
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido.copy(problemas = setOf(ProblemaDaSolicitacao(3, null))))
        viewModel.enviar()
        assertEquals(ErroCampo.OBRIGATORIO, viewModel.erros.value.subitens)

        viewModel.alterar(viewModel.formulario.value.comSubitemAlternado(3, 31))

        assertNull(viewModel.erros.value.subitens)
        assertTrue(viewModel.erros.value.valido)
    }

    @Test
    fun oEnvioLevaOParEscolhido() = runTest {
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)

        viewModel.enviar()

        assertEquals(listOf(ProblemaDaSolicitacao(3, 31)), repositorio.aberturas.single().problemas)
    }

    @Test
    fun doisSubitensDaMesmaCategoriaVaoComoDoisPares() = runTest {
        val comDoisSubitens = cavalete.copy(
            subcategorias = cavalete.subcategorias + SubcategoriaDeProblema(32, "Entupimento"),
        )
        repositorio.definirCategoriasDeProblema(listOf(comDoisSubitens))
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido.comSubitemAlternado(3, 32))

        viewModel.enviar()

        assertEquals(
            listOf(ProblemaDaSolicitacao(3, 31), ProblemaDaSolicitacao(3, 32)),
            repositorio.aberturas.single().problemas,
        )
    }

    @Test
    fun catalogoVazioEmPosVendaBarraOEnvio() = runTest {
        repositorio.definirCategoriasDeProblema(emptyList())
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)

        viewModel.enviar()

        assertEquals(ErroCampo.OBRIGATORIO, viewModel.erros.value.problemas)
        assertTrue(repositorio.aberturas.isEmpty())
    }

    // ---- catálogo que muda durante o preenchimento

    // O cavalete como ficou depois de uma sincronização: o subitem Vazamento (31) saiu e entrou o Entupimento (32).
    private val cavaleteSemOVazamento = cavalete.copy(subcategorias = listOf(SubcategoriaDeProblema(32, "Entupimento")))

    @Test
    fun catalogoQueMudaDepoisDeMarcarMostraAAlteracaoEBarraOEnvio() = runTest {
        val viewModel = criarColetando()
        manterColetando(viewModel.alteracoesNaSelecao)
        viewModel.alterar(formularioValido)
        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)

        // A sincronização troca o catálogo com o formulário já preenchido.
        repositorio.definirCategoriasDeProblema(listOf(cavaleteSemOVazamento))

        // O aviso depende só do catálogo e da seleção, então já existe sem nenhuma tentativa de envio.
        assertEquals(AlteracoesDaSelecao(subitensRemovidos = 1), viewModel.alteracoesNaSelecao.value)
        assertFalse(viewModel.erros.value.catalogoAlterado)

        viewModel.enviar()

        assertTrue(repositorio.aberturas.isEmpty())
        assertTrue(viewModel.erros.value.catalogoAlterado)
        assertFalse(viewModel.enviando.value)
        // A seleção do formulário não foi mexida por trás: quem ajusta é a pessoa, pelo botão.
        assertEquals(formularioValido, viewModel.formulario.value)
    }

    @Test
    fun categoriaQueSaiuDoCatalogoTambemBarraOEnvio() = runTest {
        val viewModel = criarColetando()
        manterColetando(viewModel.alteracoesNaSelecao)
        val bombas = CategoriaDeProblema(4, "Bombas", MotivoAtendimento.POS_VENDA, emptyList())
        repositorio.definirCategoriasDeProblema(listOf(cavalete, bombas))
        viewModel.alterar(formularioValido.copy(problemas = setOf(ProblemaDaSolicitacao(3, 31), ProblemaDaSolicitacao(4, null))))
        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)

        repositorio.definirCategoriasDeProblema(listOf(cavalete))

        assertEquals(AlteracoesDaSelecao(categoriasRemovidas = 1), viewModel.alteracoesNaSelecao.value)
        viewModel.enviar()
        assertTrue(repositorio.aberturas.isEmpty())
        assertTrue(viewModel.erros.value.catalogoAlterado)
    }

    @Test
    fun revisarASelecaoDeixaACategoriaEsperandoOSubitemNovoEOEnvioSaiDepoisDeEscolher() = runTest {
        val viewModel = criarColetando()
        manterColetando(viewModel.alteracoesNaSelecao)
        viewModel.alterar(formularioValido)
        repositorio.definirCategoriasDeProblema(listOf(cavaleteSemOVazamento))
        viewModel.enviar()
        assertTrue(viewModel.erros.value.catalogoAlterado)

        viewModel.revisarSelecao()

        // As alterações somem e a categoria continua marcada, agora esperando o subitem do catálogo novo.
        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)
        assertEquals(setOf(ProblemaDaSolicitacao(3, null)), viewModel.formulario.value.problemas)
        assertFalse(viewModel.erros.value.catalogoAlterado)
        assertEquals(ErroCampo.OBRIGATORIO, viewModel.erros.value.subitens)
        assertEquals("Vazamento no cavalete", viewModel.formulario.value.descricao)
        viewModel.enviar()
        assertTrue(repositorio.aberturas.isEmpty())

        viewModel.alterar(viewModel.formulario.value.comSubitemAlternado(3, 32))
        viewModel.enviar()

        assertEquals(listOf(ProblemaDaSolicitacao(3, 32)), repositorio.aberturas.single().problemas)
    }

    @Test
    fun revisarASelecaoDeUmaCategoriaQueFicouSemSubitensJaDeixaEnviar() = runTest {
        val viewModel = criarColetando()
        manterColetando(viewModel.alteracoesNaSelecao)
        viewModel.alterar(formularioValido)
        repositorio.definirCategoriasDeProblema(listOf(cavalete.copy(subcategorias = emptyList())))
        assertEquals(AlteracoesDaSelecao(categoriasSemSubitens = 1), viewModel.alteracoesNaSelecao.value)

        viewModel.revisarSelecao()

        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)
        assertEquals(setOf(ProblemaDaSolicitacao(3, null)), viewModel.formulario.value.problemas)
        viewModel.enviar()
        // Exatamente o que a pessoa vê marcado depois de revisar: a categoria, sem subitem.
        assertEquals(listOf(ProblemaDaSolicitacao(3, null)), repositorio.aberturas.single().problemas)
    }

    @Test
    fun semTrocaDeCatalogoNaoHaAvisoEOEnvioSegueNormal() = runTest {
        val viewModel = criarColetando()
        manterColetando(viewModel.alteracoesNaSelecao)
        viewModel.alterar(formularioValido)

        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)

        viewModel.enviar()

        assertFalse(viewModel.erros.value.catalogoAlterado)
        assertEquals(listOf(ProblemaDaSolicitacao(3, 31)), repositorio.aberturas.single().problemas)
        // Revisar sem nada para revisar não mexe no formulário.
        viewModel.revisarSelecao()
        assertEquals(formularioValido, viewModel.formulario.value)
    }

    @Test
    fun motivoQueFicaSemCategoriasMostraOAvisoEOBotaoLimpaASelecao() = runTest {
        val controlador = CategoriaDeProblema(20, "Controlador", MotivoAtendimento.DIGITAL_FARMING, emptyList())
        repositorio.definirCategoriasDeProblema(listOf(cavalete, controlador))
        val viewModel = criarColetando()
        manterColetando(viewModel.catalogo)
        manterColetando(viewModel.alteracoesNaSelecao)
        viewModel.alterar(formularioValido)
        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)

        // A sincronização traz só as categorias de Digital Farming: Pós-venda fica sem nenhuma, e o outro motivo continua.
        repositorio.definirCategoriasDeProblema(listOf(controlador))

        assertEquals(EstadoDoCatalogoNaTela.Vazio, viewModel.catalogo.value.estado(MotivoAtendimento.POS_VENDA))
        assertEquals(AlteracoesDaSelecao(categoriasRemovidas = 1), viewModel.alteracoesNaSelecao.value)
        viewModel.enviar()
        assertTrue(repositorio.aberturas.isEmpty())
        assertTrue(viewModel.erros.value.catalogoAlterado)

        viewModel.revisarSelecao()

        // A seleção some e o aviso com ela. Quem barra o envio daí em diante é o catálogo vazio de sempre.
        assertEquals(emptySet<ProblemaDaSolicitacao>(), viewModel.formulario.value.problemas)
        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)
        assertFalse(viewModel.erros.value.catalogoAlterado)
        assertEquals(EstadoDoCatalogoNaTela.Vazio, viewModel.catalogo.value.estado(MotivoAtendimento.POS_VENDA))
        assertEquals("Vazamento no cavalete", viewModel.formulario.value.descricao)
        viewModel.enviar()
        assertTrue(repositorio.aberturas.isEmpty())
        assertEquals(ErroCampo.OBRIGATORIO, viewModel.erros.value.problemas)
    }

    @Test
    fun enquantoOCatalogoCarregaNadaMudaNemAvisa() = runTest {
        // O banco local ainda não respondeu: a seleção não tem com o que ser comparada.
        repositorio.segurarCatalogoDeProblemas(MotivoAtendimento.POS_VENDA)
        val viewModel = criarColetando()
        manterColetando(viewModel.catalogo)
        manterColetando(viewModel.alteracoesNaSelecao)
        viewModel.alterar(formularioValido)
        assertEquals(EstadoDoCatalogoNaTela.Carregando, viewModel.catalogo.value.estado(MotivoAtendimento.POS_VENDA))

        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)
        viewModel.enviar()
        assertTrue(repositorio.aberturas.isEmpty())
        assertFalse(viewModel.erros.value.catalogoAlterado)
        assertEquals(ErroCampo.OBRIGATORIO, viewModel.erros.value.problemas)
        viewModel.revisarSelecao()
        assertEquals(formularioValido, viewModel.formulario.value)
    }

    @Test
    fun comOCatalogoIndisponivelNadaMudaNemAvisa() = runTest {
        repositorio.definirCategoriasDeProblema(emptyList())
        estadoDaBusca.value = EstadoDaBuscaDoCatalogoDeProblemas.Falhou
        val viewModel = criarColetando()
        manterColetando(viewModel.catalogo)
        manterColetando(viewModel.alteracoesNaSelecao)
        viewModel.alterar(formularioValido)
        assertEquals(EstadoDoCatalogoNaTela.Indisponivel, viewModel.catalogo.value.estado(MotivoAtendimento.POS_VENDA))

        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)
        viewModel.enviar()
        assertTrue(repositorio.aberturas.isEmpty())
        assertFalse(viewModel.erros.value.catalogoAlterado)
        viewModel.revisarSelecao()
        assertEquals(formularioValido, viewModel.formulario.value)
    }

    @Test
    fun semCatalogoDisponivelNaoHaAlteracaoNemAviso() = runTest {
        repositorio.definirCategoriasDeProblema(emptyList())
        val viewModel = criarColetando()
        manterColetando(viewModel.alteracoesNaSelecao)

        viewModel.alterar(formularioValido)

        // Sem catálogo no aparelho não há com o que comparar: vale a mensagem de carregando ou indisponível.
        assertFalse(viewModel.alteracoesNaSelecao.value.houveAlteracao)
    }

    // ---- estados do catálogo de problemas

    private val controlador = CategoriaDeProblema(
        id = 20,
        nome = "Controlador",
        aplicavelA = MotivoAtendimento.DIGITAL_FARMING,
        subcategorias = listOf(SubcategoriaDeProblema(201, "Sem sinal")),
    )

    // O estado que a tela desenharia agora, pelo motivo que está no formulário.
    private fun AbrirAtendimentoViewModel.estadoNaTela() = catalogo.value.estado(formulario.value.motivo)

    @Test
    fun primeiraInstalacaoFicaCarregandoEBarraOEnvio() = runTest {
        repositorio.definirCategoriasDeProblema(emptyList())
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)
        assertEquals(EstadoDoCatalogoNaTela.Carregando, viewModel.estadoNaTela())

        viewModel.enviar()

        assertEquals(ErroCampo.OBRIGATORIO, viewModel.erros.value.problemas)
        assertTrue(repositorio.aberturas.isEmpty())
    }

    @Test
    fun antesDeOBancoResponderFicaCarregandoMesmoComABuscaTerminada() = runTest {
        repositorio.segurarCatalogoDeProblemas(MotivoAtendimento.POS_VENDA, MotivoAtendimento.DIGITAL_FARMING)
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)

        for (busca in EstadoDaBuscaDoCatalogoDeProblemas.entries) {
            estadoDaBusca.value = busca
            assertEquals(busca.name, EstadoDoCatalogoNaTela.Carregando, viewModel.estadoNaTela())
        }

        // Com só um dos motivos respondido ainda não dá para saber se existe catálogo.
        repositorio.segurarCatalogoDeProblemas(MotivoAtendimento.POS_VENDA)
        assertEquals(EstadoDoCatalogoNaTela.Carregando, viewModel.estadoNaTela())

        repositorio.segurarCatalogoDeProblemas()
        assertEquals(EstadoDoCatalogoNaTela.Disponivel, viewModel.estadoNaTela())
    }

    @Test
    fun buscaQueFalhaSemCatalogoFicaIndisponivelEBarraOEnvio() = runTest {
        repositorio.definirCategoriasDeProblema(emptyList())
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)

        estadoDaBusca.value = EstadoDaBuscaDoCatalogoDeProblemas.Falhou
        viewModel.enviar()

        assertEquals(EstadoDoCatalogoNaTela.Indisponivel, viewModel.estadoNaTela())
        assertEquals(ErroCampo.OBRIGATORIO, viewModel.erros.value.problemas)
        assertTrue(repositorio.aberturas.isEmpty())
    }

    @Test
    fun buscaConcluidaSemItensFicaVazioEBarraOEnvio() = runTest {
        repositorio.definirCategoriasDeProblema(emptyList())
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)

        estadoDaBusca.value = EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaSemItens
        viewModel.enviar()

        assertEquals(EstadoDoCatalogoNaTela.Vazio, viewModel.estadoNaTela())
        assertEquals(ErroCampo.OBRIGATORIO, viewModel.erros.value.problemas)
        assertTrue(repositorio.aberturas.isEmpty())
    }

    @Test
    fun buscaConcluidaComItensEsperaOBancoAvisar() = runTest {
        repositorio.definirCategoriasDeProblema(emptyList())
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)

        estadoDaBusca.value = EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaComItens
        assertEquals(EstadoDoCatalogoNaTela.Carregando, viewModel.estadoNaTela())

        repositorio.definirCategoriasDeProblema(listOf(cavalete))
        assertEquals(EstadoDoCatalogoNaTela.Disponivel, viewModel.estadoNaTela())
        viewModel.enviar()
        assertEquals(1, repositorio.aberturas.size)
    }

    @Test
    fun catalogoGravadoDispensaABusca() = runTest {
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido)

        // Só há categoria de Pós-venda: Digital Farming é um vazio de verdade, qualquer que seja a busca.
        for (busca in EstadoDaBuscaDoCatalogoDeProblemas.entries) {
            estadoDaBusca.value = busca
            assertEquals(busca.name, EstadoDoCatalogoNaTela.Disponivel, viewModel.estadoNaTela())
            assertEquals(
                busca.name,
                EstadoDoCatalogoNaTela.Vazio,
                viewModel.catalogo.value.estado(MotivoAtendimento.DIGITAL_FARMING),
            )
        }
    }

    @Test
    fun trocarDeMotivoNuncaPassaPorVazio() = runTest {
        repositorio.definirCategoriasDeProblema(listOf(cavalete, controlador))
        val viewModel = criar()
        // Tudo o que a tela poderia desenhar, na ordem, e não só o valor final de cada troca.
        val vistos = mutableListOf<EstadoDoCatalogoNaTela>()
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            combine(viewModel.formulario, viewModel.catalogo) { formulario, catalogo ->
                formulario.motivo?.let { catalogo.estado(it) }
            }.collect { estado -> if (estado != null) vistos += estado }
        }

        repeat(2) {
            for (motivo in listOf(MotivoAtendimento.POS_VENDA, MotivoAtendimento.DIGITAL_FARMING)) {
                viewModel.alterar(viewModel.formulario.value.copy(motivo = motivo))
                assertEquals(EstadoDoCatalogoNaTela.Disponivel, viewModel.estadoNaTela())
            }
        }

        assertEquals(List(4) { EstadoDoCatalogoNaTela.Disponivel }, vistos)
    }

    @Test
    fun semInformacaoDaBuscaESemCatalogoFicaIndisponivel() = runTest {
        repositorio.definirCategoriasDeProblema(emptyList())
        val viewModel = AbrirAtendimentoViewModel(repositorio, sessao)
        manterColetando(viewModel.catalogo)
        viewModel.alterar(formularioValido)

        assertEquals(EstadoDoCatalogoNaTela.Indisponivel, viewModel.estadoNaTela())
    }

    // ---- contato da sessão

    @Test
    fun telefoneDaSessaoDispensaOContatoDigitadoEVaiAparado() = runTest {
        sessao.entrarComo(
            SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.CLIENTE, idDaOrganizacao = 42, telefone = " 16988887777 "),
        )
        val viewModel = criarColetando()
        viewModel.alterar(formularioValido.copy(contato = ""))

        viewModel.enviar()

        assertNull(viewModel.erros.value.contato)
        assertEquals("16988887777", repositorio.aberturas.single().contato)
    }

    @Test
    fun telefoneQueNaoServeAindaExigeOContato() = runTest {
        for (telefone in listOf("   ", "1".repeat(21))) {
            sessao.entrarComo(
                SessaoFalsa.umUsuario(tipo = TipoDeOrganizacao.CLIENTE, idDaOrganizacao = 42, telefone = telefone),
            )
            val viewModel = criarColetando()
            viewModel.alterar(formularioValido.copy(contato = ""))

            viewModel.enviar()

            assertEquals(telefone, ErroCampo.OBRIGATORIO, viewModel.erros.value.contato)
        }
        assertTrue(repositorio.aberturas.isEmpty())
    }

    @Test
    fun trocaDeContaTrazOTelefoneDoNovoUsuarioComoContato() = runTest {
        val viewModel = criarColetando()
        manterColetando(viewModel.origem)
        viewModel.alterar(formularioValido.copy(contato = ""))
        assertNull(viewModel.origem.value?.contatoDaSessao)

        sessao.entrarComo(
            SessaoFalsa.umUsuario(
                id = 6,
                tipo = TipoDeOrganizacao.CLIENTE,
                idDaOrganizacao = 43,
                telefone = "16977776666",
            ),
        )
        assertEquals("16977776666", viewModel.origem.value?.contatoDaSessao)
        viewModel.enviar()

        assertEquals("16977776666", repositorio.aberturas.single().contato)
    }

    @Test
    fun aFabricaCriaOViewModelComOsPadroesDeProducao() {
        val viewModel = AbrirAtendimentoViewModel.fabrica(repositorio, sessao)
            .create(AbrirAtendimentoViewModel::class.java, CreationExtras.Empty)
        assertEquals(FormularioAbertura(), viewModel.formulario.value)
    }
}
