package com.example.netafim.feature.relatorio

import com.example.netafim.feature.relatorio.data.RelatorioRepositorio
import com.example.netafim.feature.relatorio.data.RelatorioRepositorioImpl
import com.example.netafim.feature.relatorio.model.EstadoCatalogoTiposTreinamento
import com.example.netafim.feature.relatorio.model.EtapaEvidencia
import com.example.netafim.feature.relatorio.model.EtapaRelatorio
import com.example.netafim.feature.relatorio.model.EvidenciaItem
import com.example.netafim.feature.relatorio.model.MotivoAtendimento
import com.example.netafim.feature.relatorio.model.OpcaoTipoTreinamento
import com.example.netafim.feature.relatorio.model.OrigemCapturaEvidencia
import com.example.netafim.feature.relatorio.model.RelatorioRascunho
import com.example.netafim.feature.relatorio.model.TipoEvidencia
import com.example.netafim.feature.relatorio.model.UsuarioDoRelatorio
import com.example.netafim.feature.relatorio.ui.RelatorioViewModel
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Rascunho no aparelho: idRelatorio, gravação sem validação, recuperação e tipos da abertura. */
class RascunhoDoRelatorioTest {

    // Pasta temporária para os arquivos de evidência e de assinatura dos testes de fluxo completo.
    @get:Rule
    val tempFolder = TemporaryFolder()

    private class Repositorio(var recuperado: RelatorioRascunho? = null) : RelatorioRepositorio {
        val rascunhos = mutableListOf<RelatorioRascunho>()
        var completos = 0
        override suspend fun salvarRelatorio(rascunho: RelatorioRascunho): Result<Unit> {
            completos++
            return Result.success(Unit)
        }
        override suspend fun salvarRascunho(rascunho: RelatorioRascunho): Result<Unit> {
            rascunhos += rascunho
            return Result.success(Unit)
        }
        override suspend fun recuperarRelatorio(idAtendimento: String) = Result.success(recuperado)
    }

    private val catalogo = EstadoCatalogoTiposTreinamento.Disponivel(
        listOf(OpcaoTipoTreinamento(10, "Agronômico"), OpcaoTipoTreinamento(20, "Digital Farming"))
    )

    private fun vm(repo: RelatorioRepositorio, ids: Iterator<String> = listOf("id-1", "id-2").iterator()) =
        RelatorioViewModel(
            repositorio = repo,
            escopoAssincrono = CoroutineScope(Dispatchers.Unconfined + SupervisorJob()),
            gerarIdRelatorio = { ids.next() }
        )

    private fun RelatorioViewModel.treinamentoPreenchido() {
        definirCatalogoTiposTreinamento(catalogo)
        iniciarRelatorio("", "at-1", "OS-1", "2026-12-18", "treinamento")
        atualizarLocalTreinamento("Fazenda Boa Vista")
        atualizarQtdPessoasTreinadas("8")
    }

    @Test
    fun geraOIdDoRelatorioUmaVezSo() {
        val vm = vm(Repositorio())
        vm.iniciarRelatorio("", "at-1", "OS-1", "2026-12-18", "duvidas")
        assertEquals("id-1", vm.uiState.value.rascunho.idRelatorio)

        // Iniciar de novo (tela recriada) mantém o mesmo id.
        vm.iniciarRelatorio("", "at-1", "OS-1", "2026-12-18", "duvidas")
        assertEquals("id-1", vm.uiState.value.rascunho.idRelatorio)

        // Id vindo de fora tem preferência.
        val outro = vm(Repositorio())
        outro.iniciarRelatorio("id-externo", "at-2", "OS-2", "2026-12-18", "duvidas")
        assertEquals("id-externo", outro.uiState.value.rascunho.idRelatorio)
    }

    @Test
    fun trocaDeEtapaGravaORascunhoSemValidar() {
        val repo = Repositorio()
        val vm = vm(repo)
        vm.treinamentoPreenchido()
        vm.alternarTipoTreinamento(10)

        assertTrue(vm.avancarEtapa())
        assertEquals(1, repo.rascunhos.size)
        assertEquals(setOf(10), repo.rascunhos.last().tiposTreinamentoIds)
        assertEquals("id-1", repo.rascunhos.last().idRelatorio)

        vm.voltarEtapa()
        assertEquals(2, repo.rascunhos.size)

        // Gravar o rascunho direto (app em segundo plano) não exige nada preenchido.
        vm.atualizarLocalTreinamento("")
        vm.salvarRascunho()
        assertEquals(3, repo.rascunhos.size)
        assertEquals("", repo.rascunhos.last().localTreinamento)
        assertEquals(0, repo.completos)
    }

    @Test
    fun semAtendimentoNaoGravaRascunho() {
        val repo = Repositorio()
        val vm = vm(repo)
        vm.salvarRascunho()
        assertTrue(repo.rascunhos.isEmpty())
    }

    @Test
    fun recuperaORascunhoComOProprioId() = runBlocking {
        val gravado = RelatorioRascunho(
            idRelatorio = "id-gravado",
            idAtendimento = "at-1",
            motivo = MotivoAtendimento.TREINAMENTO,
            tiposTreinamentoIds = setOf(20),
            tiposTreinamentoConfirmados = true,
            localTreinamento = "Fazenda Boa Vista",
            qtdPessoasTreinadas = "8"
        )
        val vm = vm(Repositorio(recuperado = gravado))
        vm.definirCatalogoTiposTreinamento(catalogo)
        vm.iniciarRelatorio("", "at-1", "OS-1", "2026-12-18", "treinamento")

        vm.carregarRascunhoExistente("at-1").join()
        // Tipos da abertura não passam por cima do que o rascunho já tem.
        vm.definirTiposDaAbertura(listOf(10))

        val rascunho = vm.uiState.value.rascunho
        assertEquals("id-gravado", rascunho.idRelatorio)
        assertEquals(setOf(20), rascunho.tiposTreinamentoIds)
        assertTrue(vm.avancarEtapa())
    }

    @Test
    fun tiposDaAberturaEntramMarcadosEPrecisamDeConfirmacao() {
        val repo = Repositorio()
        val vm = vm(repo)
        vm.treinamentoPreenchido()

        vm.definirTiposDaAbertura(listOf(10, 20, 999))
        assertEquals(setOf(10, 20), vm.uiState.value.rascunho.tiposTreinamentoIds)
        assertFalse(vm.uiState.value.rascunho.tiposTreinamentoConfirmados)

        assertFalse(vm.avancarEtapa())
        assertEquals(RelatorioViewModel.MENSAGEM_CONFIRMAR_TIPOS_TREINAMENTO, vm.uiState.value.mensagemErro)
        assertEquals(EtapaRelatorio.CONSTATACOES, vm.uiState.value.etapaAtual)

        vm.confirmarTiposTreinamento()
        assertTrue(vm.uiState.value.rascunho.tiposTreinamentoConfirmados)
        assertNull(vm.uiState.value.mensagemErro)
        assertTrue(vm.avancarEtapa())
    }

    @Test
    fun ajustarASelecaoTambemConfirma() {
        val vm = vm(Repositorio())
        vm.treinamentoPreenchido()
        vm.definirTiposDaAbertura(listOf(10, 20))

        // Só Agronômico foi ministrado.
        vm.alternarTipoTreinamento(20)

        assertEquals(setOf(10), vm.uiState.value.rascunho.tiposTreinamentoIds)
        assertTrue(vm.uiState.value.rascunho.tiposTreinamentoConfirmados)
        assertTrue(vm.avancarEtapa())
    }

    @Test
    fun confirmarSemTiposNaoFazNada() {
        val vm = vm(Repositorio())
        vm.treinamentoPreenchido()
        vm.confirmarTiposTreinamento()
        assertFalse(vm.uiState.value.rascunho.tiposTreinamentoConfirmados)
    }

    // ---------------------------------------------------------------- confirmação dos tipos
    // O botão de confirmar só existe na etapa Constatações. Por isso a confirmação é exigida ao
    // sair dela e no salvamento final, e não em toda chamada de avancarEtapa().

    private fun arquivoValido(nome: String): File =
        tempFolder.newFile(nome).apply { writeBytes("conteudo-valido".toByteArray()) }

    // Deixa a etapa de plano de ação (conclusão da visita e evidência geral) pronta para avançar.
    private fun RelatorioViewModel.planoDeAcaoPreenchido() {
        val foto = arquivoValido("geral.jpg")
        atualizarConclusaoVisita("Treinamento realizado")
        adicionarEvidencia(
            EvidenciaItem(
                id = "ev-geral",
                etapa = EtapaEvidencia.GERAL,
                tipo = TipoEvidencia.FOTO,
                origemCaptura = OrigemCapturaEvidencia.CAMERA_APP,
                caminhoLocal = foto.absolutePath,
                nomeArquivo = foto.name,
                mimeType = "image/jpeg",
                tamanhoBytes = foto.length()
            )
        )
    }

    @Test
    fun avancarEmEtapaPosteriorComTiposNaoConfirmadosNaoEBloqueado() {
        val vm = vm(Repositorio())
        vm.treinamentoPreenchido()
        vm.definirTiposDaAbertura(listOf(10))
        assertFalse(vm.uiState.value.rascunho.tiposTreinamentoConfirmados)
        vm.planoDeAcaoPreenchido()

        vm.selecionarEtapa(EtapaRelatorio.PLANO_ACAO)
        assertTrue(vm.avancarEtapa())

        assertEquals(EtapaRelatorio.ASSINATURA, vm.uiState.value.etapaAtual)
        assertNull(vm.uiState.value.mensagemErro)
    }

    @Test
    fun sairDeConstatacoesSemConfirmarEhRecusadoEAEtapaNaoMuda() {
        val vm = vm(Repositorio())
        vm.treinamentoPreenchido()
        vm.definirTiposDaAbertura(listOf(10))

        assertFalse(vm.avancarEtapa())

        assertEquals(RelatorioViewModel.MENSAGEM_CONFIRMAR_TIPOS_TREINAMENTO, vm.uiState.value.mensagemErro)
        assertEquals(EtapaRelatorio.CONSTATACOES, vm.uiState.value.etapaAtual)
    }

    @Test
    fun salvarRelatorioSemConfirmarEhRecusadoEORepositorioNaoEChamado() {
        val repo = Repositorio()
        val vm = vm(repo)
        vm.treinamentoPreenchido()
        vm.definirTiposDaAbertura(listOf(10))
        vm.planoDeAcaoPreenchido()
        vm.selecionarEtapa(EtapaRelatorio.ASSINATURA)

        vm.salvarRelatorio()

        // O repositório conta as chamadas a salvarRelatorio em "completos".
        assertEquals(0, repo.completos)
        assertFalse(vm.uiState.value.salvoComSucesso)
        assertEquals(
            RelatorioViewModel.MENSAGEM_VOLTAR_E_CONFIRMAR_TIPOS_TREINAMENTO,
            vm.uiState.value.mensagemErro
        )
    }

    @Test
    fun fluxoCompletoComTiposDaAberturaConfirmaEChegaAAssinatura() {
        val repo = Repositorio()
        val vm = vm(repo)
        vm.definirUsuario(UsuarioDoRelatorio(1, "Ana Souza", daNetafimOuDistribuidor = true), null)
        vm.treinamentoPreenchido()
        vm.definirTiposDaAbertura(listOf(10))

        // Em Constatações, sem confirmar, o avanço é recusado.
        assertFalse(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.CONSTATACOES, vm.uiState.value.etapaAtual)

        vm.confirmarTiposTreinamento()
        assertTrue(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.PLANO_ACAO, vm.uiState.value.etapaAtual)

        vm.planoDeAcaoPreenchido()
        assertTrue(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.ASSINATURA, vm.uiState.value.etapaAtual)

        vm.confirmarAssinaturaEspecialista(arquivoValido("esp.png").absolutePath, "Ana Souza")
        vm.confirmarAssinaturaCliente(arquivoValido("cli.png").absolutePath, "Cliente")
        vm.salvarRelatorio()

        assertEquals(1, repo.completos)
        assertTrue(vm.uiState.value.salvoComSucesso)
    }

    // ------------------------------------------------- rascunho recuperado com seleção vazia
    private fun rascunhoGravadoSemTipos() = RelatorioRascunho(
        idRelatorio = "id-gravado",
        idAtendimento = "at-1",
        motivo = MotivoAtendimento.TREINAMENTO,
        tiposTreinamentoIds = emptySet(),
        tiposTreinamentoConfirmados = true,
        localTreinamento = "Fazenda Boa Vista",
        qtdPessoasTreinadas = "8"
    )

    @Test
    fun rascunhoRecuperadoComSelecaoVaziaNaoReaplicaOsTiposDaAbertura() = runBlocking {
        val vm = vm(Repositorio(recuperado = rascunhoGravadoSemTipos()))
        vm.treinamentoPreenchido()

        vm.carregarRascunhoExistente("at-1").join()
        vm.definirTiposDaAbertura(listOf(10))

        assertTrue(vm.uiState.value.rascunho.tiposTreinamentoIds.isEmpty())
        assertTrue(vm.uiState.value.rascunho.tiposTreinamentoConfirmados)
    }

    @Test
    fun semRascunhoOsTiposDaAberturaEntram() = runBlocking {
        val vm = vm(Repositorio(recuperado = null))
        vm.treinamentoPreenchido()

        vm.carregarRascunhoExistente("at-1").join()
        vm.definirTiposDaAbertura(listOf(10))

        assertEquals(setOf(10), vm.uiState.value.rascunho.tiposTreinamentoIds)
        assertFalse(vm.uiState.value.rascunho.tiposTreinamentoConfirmados)
    }

    @Test
    fun rascunhoRecuperadoVazioPermiteMarcarUmTipoDepois() = runBlocking {
        val vm = vm(Repositorio(recuperado = rascunhoGravadoSemTipos()))
        vm.treinamentoPreenchido()
        vm.carregarRascunhoExistente("at-1").join()
        vm.definirTiposDaAbertura(listOf(10))

        vm.alternarTipoTreinamento(20)

        assertEquals(setOf(20), vm.uiState.value.rascunho.tiposTreinamentoIds)
        assertTrue(vm.uiState.value.rascunho.tiposTreinamentoConfirmados)
    }

    @Test
    fun iniciarRelatorioZeraOIndicadorDeRascunhoRecuperado() = runBlocking {
        val vm = vm(Repositorio(recuperado = rascunhoGravadoSemTipos()))
        vm.treinamentoPreenchido()
        vm.carregarRascunhoExistente("at-1").join()
        assertTrue(vm.uiState.value.rascunhoRecuperado)

        vm.iniciarRelatorio("", "at-2", "OS-2", "2026-12-18", "treinamento")

        assertFalse(vm.uiState.value.rascunhoRecuperado)
    }

    @Test
    fun repositorioProvisorioNaoTemRascunhoEFalhaAoGravar() = runBlocking {
        val repo = RelatorioRepositorioImpl()
        assertNull(repo.recuperarRelatorio("at-1").getOrThrow())
        assertTrue(repo.salvarRascunho(RelatorioRascunho()).isFailure)
        assertTrue(repo.salvarRelatorio(RelatorioRascunho()).isFailure)
    }
}
