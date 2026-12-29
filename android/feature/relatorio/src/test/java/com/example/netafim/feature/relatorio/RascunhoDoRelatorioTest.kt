package com.example.netafim.feature.relatorio

import com.example.netafim.feature.relatorio.data.RelatorioRepositorio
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
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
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
        var segurarGravacao: CompletableDeferred<Unit>? = null
        var erroGravacao: IOException? = null

        override suspend fun salvarRelatorio(rascunho: RelatorioRascunho): Result<Unit> {
            segurarGravacao?.await()
            completos++
            return Result.success(Unit)
        }
        override suspend fun salvarRascunho(rascunho: RelatorioRascunho): Result<Unit> {
            segurarGravacao?.await()
            erroGravacao?.let { return Result.failure(it) }
            rascunhos += rascunho
            return Result.success(Unit)
        }

        // Controles para os testes de recuperação. Sem usá-los, a leitura devolve o rascunho
        // configurado em "recuperado", na hora.
        // Quando verdadeiro, a leitura devolve Result.failure em vez do rascunho.
        var falhaAoRecuperar = false

        // Quando preenchido, a leitura espera este sinal antes de devolver o resultado.
        var segurarLeitura: CompletableDeferred<Unit>? = null

        // Só vale junto com segurarLeitura. Quando verdadeiro, a espera pelo sinal não é
        // interrompida pelo cancelamento: a leitura só termina quando o teste libera o sinal, mesmo
        // que o job dela já tenha sido cancelado. Imita um repositório que conclui a leitura
        // (por exemplo, uma consulta ao banco já em curso) e devolve o resultado depois do
        // cancelamento. Sem isso, com o escopo Unconfined, o cancelamento retomaria a leitura antiga
        // na hora, antes de a nova começar, e os testes não provariam que o resultado velho é
        // descartado.
        var ignorarCancelamento = false

        override suspend fun recuperarRelatorio(idAtendimento: String): Result<RelatorioRascunho?> {
            // O resultado e o sinal são capturados na entrada: cada leitura mantém o que valia
            // quando começou, mesmo que o teste mude os controles para a leitura seguinte.
            val resultado: Result<RelatorioRascunho?> =
                if (falhaAoRecuperar) {
                    Result.failure(IOException("Falha ao ler o rascunho"))
                } else {
                    Result.success(recuperado)
                }
            val sinal = segurarLeitura
            val ignoraCancelamento = ignorarCancelamento
            if (sinal != null) {
                if (ignoraCancelamento) {
                    // A espera continua mesmo cancelada: só termina quando o sinal chega.
                    withContext(NonCancellable) { sinal.await() }
                } else {
                    // O runCatching engole o cancelamento de propósito: imita um repositório que
                    // devolve a leitura cancelada como um resultado comum, e o ViewModel precisa
                    // ignorá-la.
                    runCatching { sinal.await() }
                }
            }
            return resultado
        }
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
    fun rascunhoAntigoRecebePreSelecaoSomenteDepoisDaLeituraDosTipos() = runBlocking {
        val repo = Repositorio(rascunhoGravadoSemTipos().copy(tiposTreinamentoConfirmados = false))
        val vm = vm(repo)
        vm.treinamentoPreenchido()
        val tipos = CompletableDeferred<List<Int>>()
        val job = vm.carregarRascunhoExistente("at-1") { tipos.await() }
        assertTrue(vm.uiState.value.salvamentoAutomaticoBloqueado)
        vm.salvarRascunho()
        assertTrue(repo.rascunhos.isEmpty())
        tipos.complete(listOf(20))
        job.join()
        assertEquals(setOf(20), vm.uiState.value.rascunho.tiposTreinamentoIds)
        assertFalse(vm.uiState.value.rascunho.tiposTreinamentoConfirmados)
        assertTrue(vm.uiState.value.rascunhoRecuperado)
    }

    @Test
    fun erroNaLeituraDosTiposMantemGravacaoBloqueada() = runBlocking {
        val repo = Repositorio()
        val vm = vm(repo)
        vm.treinamentoPreenchido()
        vm.carregarRascunhoExistente("at-1") { throw IOException("Tipos indisponíveis") }.join()
        assertTrue(vm.uiState.value.salvamentoAutomaticoBloqueado)
        assertEquals("Tipos indisponíveis", vm.uiState.value.mensagemErro)
        vm.salvarRascunho()
        assertTrue(repo.rascunhos.isEmpty())
    }

    @Test
    fun gravacoesEmEsperaDescartamSnapshotsAntigosEExibemFalhas() {
        val sinal = CompletableDeferred<Unit>()
        val repo = Repositorio().apply { segurarGravacao = sinal }
        val vm = vm(repo)
        vm.treinamentoPreenchido()
        vm.salvarRascunho()
        vm.atualizarLocalTreinamento("Intermediário")
        vm.salvarRascunho()
        vm.atualizarLocalTreinamento("Mais recente")
        vm.salvarRascunho()
        sinal.complete(Unit)
        assertEquals(listOf("Fazenda Boa Vista", "Mais recente"), repo.rascunhos.map { it.localTreinamento })
        repo.erroGravacao = IOException("Falha na gravação")
        vm.salvarRascunho()
        assertEquals("Falha na gravação", vm.uiState.value.mensagemErro)
        assertFalse(vm.uiState.value.salvoComSucesso)
    }

    @Test
    fun resultadoDoSalvamentoFinalNaoConfirmaUmaEdicaoPosterior() {
        val sinal = CompletableDeferred<Unit>()
        val repo = Repositorio().apply { segurarGravacao = sinal }
        val vm = vm(repo)
        vm.definirUsuario(UsuarioDoRelatorio(1, "Ana Souza", true), null)
        vm.treinamentoComTipoMarcado()
        vm.planoDeAcaoPreenchido()
        vm.confirmarAssinaturaEspecialista(arquivoValido("esp.png").absolutePath, "Ana Souza")
        vm.confirmarAssinaturaCliente(arquivoValido("cli.png").absolutePath, "Cliente")
        vm.salvarRelatorio()
        assertTrue(vm.uiState.value.salvando)
        vm.atualizarConclusaoVisita("Mudança durante a gravação")
        sinal.complete(Unit)
        assertFalse(vm.uiState.value.salvando)
        assertFalse(vm.uiState.value.salvoComSucesso)
        assertEquals("Mudança durante a gravação", vm.uiState.value.rascunho.conclusaoVisita)
    }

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

    // ---------------------------------------------- recuperação que falha ou está em andamento
    // Se a leitura do rascunho gravado falha (ou ainda não terminou), o estado em tela é o inicial.
    // Gravar esse estado por cima do rascunho que existe o apagaria, então o salvamento
    // automático (avançar, voltar e sair da tela) fica bloqueado até a leitura dar certo.

    // Treinamento com um tipo marcado, o que torna válido avançar a partir de Constatações.
    private fun RelatorioViewModel.treinamentoComTipoMarcado() {
        treinamentoPreenchido()
        alternarTipoTreinamento(10)
    }

    private fun rascunhoGravado(idRelatorio: String) = RelatorioRascunho(
        idRelatorio = idRelatorio,
        idAtendimento = "at-1",
        motivo = MotivoAtendimento.TREINAMENTO,
        tiposTreinamentoIds = setOf(10),
        tiposTreinamentoConfirmados = true,
        localTreinamento = "Fazenda Boa Vista",
        qtdPessoasTreinadas = "8"
    )

    @Test
    fun falhaNaRecuperacaoNaoSobrescreveORascunhoSalvoPeloAvanco() = runBlocking {
        val repo = Repositorio().apply { falhaAoRecuperar = true }
        val vm = vm(repo)
        vm.treinamentoComTipoMarcado()
        vm.carregarRascunhoExistente("at-1").join()

        assertTrue(vm.avancarEtapa())

        assertTrue(repo.rascunhos.isEmpty())
    }

    @Test
    fun falhaNaRecuperacaoNaoSobrescreveORascunhoSalvoPeloRetorno() = runBlocking {
        val repo = Repositorio().apply { falhaAoRecuperar = true }
        val vm = vm(repo)
        vm.treinamentoComTipoMarcado()
        vm.carregarRascunhoExistente("at-1").join()
        vm.selecionarEtapa(EtapaRelatorio.PLANO_ACAO)

        vm.voltarEtapa()

        assertEquals(EtapaRelatorio.CONSTATACOES, vm.uiState.value.etapaAtual)
        assertTrue(repo.rascunhos.isEmpty())
    }

    @Test
    fun falhaNaRecuperacaoNaoSobrescreveORascunhoSalvoAoSairDaTela() = runBlocking {
        val repo = Repositorio().apply { falhaAoRecuperar = true }
        val vm = vm(repo)
        vm.treinamentoComTipoMarcado()
        vm.carregarRascunhoExistente("at-1").join()

        // Sair da tela (app em segundo plano) chama salvarRascunho direto.
        vm.salvarRascunho()

        assertTrue(repo.rascunhos.isEmpty())
    }

    @Test
    fun falhaNaRecuperacaoMostraOAvisoEMantemOErro() = runBlocking {
        val vm = vm(Repositorio().apply { falhaAoRecuperar = true })
        vm.treinamentoPreenchido()

        vm.carregarRascunhoExistente("at-1").join()

        assertEquals(RelatorioViewModel.MENSAGEM_RASCUNHO_NAO_RECUPERADO, vm.uiState.value.mensagemAviso)
        assertEquals("Falha ao ler o rascunho", vm.uiState.value.mensagemErro)
        assertTrue(vm.uiState.value.salvamentoAutomaticoBloqueado)
    }

    @Test
    fun recuperacaoComSucessoLiberaOSalvamento() = runBlocking {
        val repo = Repositorio(recuperado = rascunhoGravado("id-gravado"))
        val vm = vm(repo)
        vm.treinamentoPreenchido()

        vm.carregarRascunhoExistente("at-1").join()
        vm.salvarRascunho()

        assertFalse(vm.uiState.value.salvamentoAutomaticoBloqueado)
        assertEquals(1, repo.rascunhos.size)
        assertEquals("id-gravado", repo.rascunhos.last().idRelatorio)
    }

    @Test
    fun recuperacaoSemRascunhoLiberaOSalvamento() = runBlocking {
        val repo = Repositorio(recuperado = null)
        val vm = vm(repo)
        vm.treinamentoPreenchido()

        vm.carregarRascunhoExistente("at-1").join()
        vm.salvarRascunho()

        assertFalse(vm.uiState.value.salvamentoAutomaticoBloqueado)
        assertEquals(1, repo.rascunhos.size)
    }

    @Test
    fun recuperacaoEmAndamentoNaoEhSobrescrita() = runBlocking {
        val leitura = CompletableDeferred<Unit>()
        val repo = Repositorio().apply { segurarLeitura = leitura }
        val vm = vm(repo)
        vm.treinamentoComTipoMarcado()

        val job = vm.carregarRascunhoExistente("at-1")
        // A leitura ainda não terminou: nada pode ser gravado.
        assertTrue(vm.uiState.value.salvamentoAutomaticoBloqueado)
        vm.salvarRascunho()
        assertTrue(vm.avancarEtapa())
        assertTrue(repo.rascunhos.isEmpty())

        leitura.complete(Unit)
        job.join()

        assertFalse(vm.uiState.value.salvamentoAutomaticoBloqueado)
        vm.salvarRascunho()
        assertEquals(1, repo.rascunhos.size)
    }

    @Test
    fun falhaNaRecuperacaoNaoAplicaOsTiposDaAbertura() = runBlocking {
        val vm = vm(Repositorio().apply { falhaAoRecuperar = true })
        vm.treinamentoPreenchido()
        vm.carregarRascunhoExistente("at-1").join()

        vm.definirTiposDaAbertura(listOf(10))

        assertTrue(vm.uiState.value.rascunho.tiposTreinamentoIds.isEmpty())
    }

    @Test
    fun novaTentativaBemSucedidaDepoisDeFalhaLiberaOSalvamentoELimpaOAviso() = runBlocking {
        val repo = Repositorio(recuperado = rascunhoGravado("id-gravado")).apply { falhaAoRecuperar = true }
        val vm = vm(repo)
        vm.treinamentoPreenchido()
        vm.carregarRascunhoExistente("at-1").join()
        assertTrue(vm.uiState.value.salvamentoAutomaticoBloqueado)

        repo.falhaAoRecuperar = false
        vm.carregarRascunhoExistente("at-1").join()
        vm.salvarRascunho()

        assertFalse(vm.uiState.value.salvamentoAutomaticoBloqueado)
        assertNull(vm.uiState.value.mensagemAviso)
        assertEquals(1, repo.rascunhos.size)
    }

    @Test
    fun duasRecuperacoesSeguidasMantemOCampoCoerente() = runBlocking {
        val primeira = CompletableDeferred<Unit>()
        // A primeira leitura ignora o cancelamento: ela só termina quando o teste a libera, depois
        // de a segunda já ter terminado, que é a ordem em que um resultado velho chegaria tarde.
        val repo = Repositorio(recuperado = rascunhoGravado("id-primeira")).apply {
            segurarLeitura = primeira
            ignorarCancelamento = true
        }
        val vm = vm(repo)
        vm.treinamentoPreenchido()
        val jobDaPrimeira = vm.carregarRascunhoExistente("at-1")

        // A segunda leitura cancela a primeira e traz outro rascunho, sem esperar sinal nenhum.
        repo.segurarLeitura = null
        repo.ignorarCancelamento = false
        repo.recuperado = rascunhoGravado("id-segunda")
        vm.carregarRascunhoExistente("at-1").join()
        assertEquals("id-segunda", vm.uiState.value.rascunho.idRelatorio)
        assertFalse(vm.uiState.value.salvamentoAutomaticoBloqueado)

        // Só agora a primeira termina, devolvendo o rascunho antigo.
        primeira.complete(Unit)
        jobDaPrimeira.join()

        // O resultado da primeira não é aplicado, e o campo termina desligado.
        assertEquals("id-segunda", vm.uiState.value.rascunho.idRelatorio)
        assertFalse(vm.uiState.value.salvamentoAutomaticoBloqueado)
    }

    @Test
    fun primeiraRecuperacaoCanceladaQueFalhariaNaoReligaOBloqueio() = runBlocking {
        val primeira = CompletableDeferred<Unit>()
        // A primeira leitura vai falhar, mas só depois de liberada, e ignora o cancelamento.
        val repo = Repositorio().apply {
            falhaAoRecuperar = true
            segurarLeitura = primeira
            ignorarCancelamento = true
        }
        val vm = vm(repo)
        vm.treinamentoPreenchido()
        val jobDaPrimeira = vm.carregarRascunhoExistente("at-1")

        // A segunda dá certo e termina antes de a primeira ser solta.
        repo.falhaAoRecuperar = false
        repo.segurarLeitura = null
        repo.ignorarCancelamento = false
        repo.recuperado = rascunhoGravado("id-segunda")
        vm.carregarRascunhoExistente("at-1").join()
        assertFalse(vm.uiState.value.salvamentoAutomaticoBloqueado)

        // A primeira, já cancelada, devolve falha ao ser solta e mesmo assim é ignorada: o bloqueio
        // não religa e nenhuma mensagem de falha aparece.
        primeira.complete(Unit)
        jobDaPrimeira.join()

        assertFalse(vm.uiState.value.salvamentoAutomaticoBloqueado)
        assertNull(vm.uiState.value.mensagemAviso)
        assertNull(vm.uiState.value.mensagemErro)
    }

    @Test
    fun avisoDeFalhaNaRecuperacaoSobreviveANavegacao() = runBlocking {
        val vm = vm(Repositorio().apply { falhaAoRecuperar = true })
        vm.treinamentoComTipoMarcado()
        vm.carregarRascunhoExistente("at-1").join()
        assertEquals(RelatorioViewModel.MENSAGEM_RASCUNHO_NAO_RECUPERADO, vm.uiState.value.mensagemAviso)

        // Avançar, escolher uma etapa e voltar limpam a mensagem de erro, mas o aviso de que o
        // preenchimento não está sendo gravado precisa continuar na tela.
        assertTrue(vm.avancarEtapa())
        assertEquals(RelatorioViewModel.MENSAGEM_RASCUNHO_NAO_RECUPERADO, vm.uiState.value.mensagemAviso)
        assertNull(vm.uiState.value.mensagemErro)

        vm.selecionarEtapa(EtapaRelatorio.ASSINATURA)
        assertEquals(RelatorioViewModel.MENSAGEM_RASCUNHO_NAO_RECUPERADO, vm.uiState.value.mensagemAviso)

        vm.voltarEtapa()
        assertEquals(RelatorioViewModel.MENSAGEM_RASCUNHO_NAO_RECUPERADO, vm.uiState.value.mensagemAviso)
        assertTrue(vm.uiState.value.salvamentoAutomaticoBloqueado)
    }

    @Test
    fun salvarRelatorioFinalContinuaLivreComOCampoLigado() = runBlocking {
        val repo = Repositorio().apply { falhaAoRecuperar = true }
        val vm = vm(repo)
        vm.definirUsuario(UsuarioDoRelatorio(1, "Ana Souza", daNetafimOuDistribuidor = true), null)
        vm.treinamentoComTipoMarcado()
        vm.carregarRascunhoExistente("at-1").join()
        assertTrue(vm.uiState.value.salvamentoAutomaticoBloqueado)
        vm.planoDeAcaoPreenchido()
        vm.confirmarAssinaturaEspecialista(arquivoValido("esp.png").absolutePath, "Ana Souza")
        vm.confirmarAssinaturaCliente(arquivoValido("cli.png").absolutePath, "Cliente")

        vm.salvarRelatorio()

        assertEquals(1, repo.completos)
        assertTrue(vm.uiState.value.salvoComSucesso)
    }

    @Test
    fun iniciarRelatorioDeixaOCampoDesligadoECancelaARecuperacaoAnterior() = runBlocking {
        val leitura = CompletableDeferred<Unit>()
        // A leitura do at-1 ignora o cancelamento: só termina quando é solta, depois do início do
        // relatório do at-2.
        val repo = Repositorio(recuperado = rascunhoGravado("id-do-at-1")).apply {
            segurarLeitura = leitura
            ignorarCancelamento = true
        }
        val vm = vm(repo)
        vm.treinamentoPreenchido()
        val job = vm.carregarRascunhoExistente("at-1")
        assertTrue(vm.uiState.value.salvamentoAutomaticoBloqueado)

        vm.iniciarRelatorio("", "at-2", "OS-2", "2026-12-18", "treinamento")
        assertFalse(vm.uiState.value.salvamentoAutomaticoBloqueado)
        leitura.complete(Unit)
        job.join()

        // A leitura do atendimento anterior não aplica nada no relatório novo.
        assertFalse(vm.uiState.value.salvamentoAutomaticoBloqueado)
        assertFalse(vm.uiState.value.rascunhoRecuperado)
        assertEquals("at-2", vm.uiState.value.rascunho.idAtendimento)
    }

}
