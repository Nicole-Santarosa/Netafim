package com.example.netafim.feature.relatorio

import com.example.netafim.feature.relatorio.data.RelatorioRepositorio
import com.example.netafim.feature.relatorio.model.EtapaEvidencia
import com.example.netafim.feature.relatorio.model.EtapaRelatorio
import com.example.netafim.feature.relatorio.model.EvidenciaItem
import com.example.netafim.feature.relatorio.model.MotivoAtendimento
import com.example.netafim.feature.relatorio.model.OrigemCapturaEvidencia
import com.example.netafim.feature.relatorio.model.RelatorioRascunho
import com.example.netafim.feature.relatorio.model.TipoEvidencia
import com.example.netafim.feature.relatorio.ui.RelatorioViewModel
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class RelatorioViewModelTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    private fun criarArquivoValido(nome: String, conteudo: ByteArray = "conteudo-valido".toByteArray()): File {
        val f = tempFolder.newFile(nome)
        f.writeBytes(conteudo)
        return f
    }

    private fun criarVm(repo: RelatorioRepositorio): RelatorioViewModel =
        RelatorioViewModel(
            repositorio = repo,
            escopoAssincrono = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        )

    private class FakeRelatorioRepositorio : RelatorioRepositorio {
        var modo: Modo = Modo.SUCESSO
        var chamadasSalvar: Int = 0
        var ultimoSalvo: RelatorioRascunho? = null
        var rascunhoRecuperado: RelatorioRascunho? = null
        var bloqueio: CompletableDeferred<Result<Unit>>? = null
        var entrouEmSalvar: CompletableDeferred<Unit>? = null

        enum class Modo { SUCESSO, FALHA_RETORNO, EXCECAO, BLOQUEADO }

        override suspend fun salvarRelatorio(rascunho: RelatorioRascunho): Result<Unit> {
            chamadasSalvar++
            ultimoSalvo = rascunho
            rascunhoRecuperado = rascunho
            entrouEmSalvar?.complete(Unit)
            return when (modo) {
                Modo.SUCESSO -> Result.success(Unit)
                Modo.FALHA_RETORNO -> Result.failure(IOException("Falha ao gravar localmente"))
                Modo.EXCECAO -> throw RuntimeException("Erro inesperado na persistência")
                Modo.BLOQUEADO -> bloqueio?.await() ?: Result.success(Unit)
            }
        }

        override suspend fun recuperarRelatorio(idAtendimento: String): Result<RelatorioRascunho?> =
            Result.success(rascunhoRecuperado)
    }

    private fun evidenciaReal(
        id: String,
        etapa: EtapaEvidencia,
        arquivo: File,
        tipo: TipoEvidencia = TipoEvidencia.FOTO,
        origem: OrigemCapturaEvidencia = if (tipo == TipoEvidencia.DOCUMENTO) {
            OrigemCapturaEvidencia.ANEXO
        } else {
            OrigemCapturaEvidencia.CAMERA_APP
        },
        disponivel: Boolean = true
    ): EvidenciaItem = EvidenciaItem(
        id = id,
        etapa = etapa,
        tipo = tipo,
        origemCaptura = origem,
        caminhoLocal = arquivo.absolutePath,
        nomeArquivo = arquivo.name,
        mimeType = when (tipo) {
            TipoEvidencia.DOCUMENTO -> "application/pdf"
            TipoEvidencia.VIDEO -> "video/mp4"
            TipoEvidencia.FOTO -> "image/jpeg"
        },
        tamanhoBytes = arquivo.length(),
        disponivel = disponivel
    )

    @Test
    fun entregaTecnicaAvancaSemConstatacoesEExigeAtividadesPlanoConclusaoEAssinaturaEspecialista() {
        val repo = FakeRelatorioRepositorio()
        val vm = criarVm(repo)
        val assEsp = criarArquivoValido("esp_entrega.png")

        vm.atualizarMotivo(MotivoAtendimento.ENTREGA_TECNICA)
        assertTrue(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.ATIVIDADES, vm.uiState.value.etapaAtual)

        assertFalse(vm.avancarEtapa())
        vm.atualizarAtividadesExecutadas("Instalação de gotejadores concluída")
        assertTrue(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.PLANO_ACAO, vm.uiState.value.etapaAtual)

        vm.atualizarPlanoAcao("Revisão em 15 dias")
        assertFalse(vm.avancarEtapa())
        vm.atualizarConclusaoVisita("Entrega técnica realizada")
        assertTrue(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.ASSINATURA, vm.uiState.value.etapaAtual)

        vm.salvarRelatorio()
        assertFalse(vm.uiState.value.salvoComSucesso)

        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "Especialista")
        vm.salvarRelatorio()
        assertTrue(vm.uiState.value.salvoComSucesso)
        assertFalse(vm.uiState.value.rascunho.assinaturaCliente.confirmada)
    }

    @Test
    fun programacaoFeirasExigeEvidenciaGeralConclusaoEAssinaturaEspecialistaSemCliente() {
        val repo = FakeRelatorioRepositorio()
        val vm = criarVm(repo)
        val evGeral = criarArquivoValido("feira.jpg")
        val assEsp = criarArquivoValido("esp_feira.png")

        vm.atualizarMotivo(MotivoAtendimento.PROGRAMACAO_FEIRAS)
        assertTrue(vm.avancarEtapa())
        assertTrue(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.PLANO_ACAO, vm.uiState.value.etapaAtual)

        vm.atualizarConclusaoVisita("Participação concluída")
        assertFalse(vm.avancarEtapa())

        vm.adicionarEvidencia(evidenciaReal("ev-feira", EtapaEvidencia.GERAL, evGeral))
        assertTrue(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.ASSINATURA, vm.uiState.value.etapaAtual)

        vm.salvarRelatorio()
        assertFalse(vm.uiState.value.salvoComSucesso)

        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "Especialista")
        vm.salvarRelatorio()
        assertTrue(vm.uiState.value.salvoComSucesso)
    }

    @Test
    fun treinamentoValidaCamposEQuantidadeMaiorQueZero() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val evGeral = criarArquivoValido("trein.jpg")

        vm.atualizarMotivo(MotivoAtendimento.TREINAMENTO)
        assertFalse(vm.avancarEtapa())

        vm.atualizarTipoTreinamento("Operação/Manutenção")
        vm.atualizarLocalTreinamento("Fazenda Bela Vista")
        vm.atualizarQtdPessoasTreinadas("0")
        assertFalse(vm.avancarEtapa())

        vm.atualizarQtdPessoasTreinadas("-3")
        assertFalse(vm.avancarEtapa())

        vm.atualizarQtdPessoasTreinadas("abc")
        assertFalse(vm.avancarEtapa())

        vm.atualizarQtdPessoasTreinadas("8")
        assertTrue(vm.avancarEtapa())
        assertTrue(vm.avancarEtapa())

        vm.atualizarConclusaoVisita("Treinamento encerrado")
        vm.adicionarEvidencia(evidenciaReal("ev-trein", EtapaEvidencia.GERAL, evGeral))
        assertTrue(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.ASSINATURA, vm.uiState.value.etapaAtual)
    }

    @Test
    fun digitalFarmingValidaCamposObrigatorios() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val evConst = criarArquivoValido("df_const.jpg")

        vm.atualizarMotivo(MotivoAtendimento.DIGITAL_FARMING)
        assertFalse(vm.avancarEtapa())

        vm.atualizarTipoAtendimento("Presencial")
        vm.atualizarDescricaoConstatacoes("Falha de comunicação no nó")
        assertFalse(vm.avancarEtapa())

        vm.adicionarEvidencia(evidenciaReal("ev-df", EtapaEvidencia.CONSTATACAO, evConst))
        assertTrue(vm.avancarEtapa())

        assertFalse(vm.avancarEtapa())
        vm.atualizarAtividadesExecutadas("Reconfiguração de antena")
        assertTrue(vm.avancarEtapa())

        assertFalse(vm.avancarEtapa())
        vm.atualizarPlanoAcao("Monitorar sinal por 7 dias")
        vm.atualizarConclusaoVisita("Telemetria normalizada")
        assertTrue(vm.avancarEtapa())
    }

    @Test
    fun duvidasValidaTipoAtendimentoConstatacaoEvidenciaEConclusao() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val evConst = criarArquivoValido("duv_const.jpg")

        vm.atualizarMotivo(MotivoAtendimento.DUVIDAS)
        assertFalse(vm.avancarEtapa())

        vm.atualizarTipoAtendimento("Online")
        vm.atualizarDescricaoConstatacoes("Dúvida sobre programação de pulso")
        vm.adicionarEvidencia(evidenciaReal("ev-duv", EtapaEvidencia.CONSTATACAO, evConst))
        assertTrue(vm.avancarEtapa())
        assertTrue(vm.avancarEtapa())

        assertFalse(vm.avancarEtapa())
        vm.atualizarConclusaoVisita("Dúvida esclarecida")
        assertTrue(vm.avancarEtapa())
    }

    @Test
    fun posVendaValidaConstatacaoEvidenciaAtividadesPlanoEConclusao() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val evConst = criarArquivoValido("pos_const.jpg")

        vm.atualizarMotivo(MotivoAtendimento.POS_VENDA)
        assertFalse(vm.avancarEtapa())

        vm.atualizarDescricaoConstatacoes("Queda de pressão na linha principal")
        vm.adicionarEvidencia(evidenciaReal("ev-pos", EtapaEvidencia.CONSTATACAO, evConst))
        assertTrue(vm.avancarEtapa())

        assertFalse(vm.avancarEtapa())
        vm.atualizarAtividadesExecutadas("Lavagem de filtro e aferição")
        assertTrue(vm.avancarEtapa())

        assertFalse(vm.avancarEtapa())
        vm.atualizarPlanoAcao("Trocar elemento filtrante")
        vm.atualizarConclusaoVisita("Sistema operando")
        assertTrue(vm.avancarEtapa())
    }

    @Test
    fun evidenciaDeAtividadeNaoSubstituiConstatacaoERemocaoExigeNovaValidacao() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val evAtividade = criarArquivoValido("ativ.mp4", "video-bytes".toByteArray())
        val evConstatacao = criarArquivoValido("const.jpg", "foto-bytes".toByteArray())

        vm.atualizarMotivo(MotivoAtendimento.POS_VENDA)
        vm.atualizarDescricaoConstatacoes("Pressão baixa")
        vm.adicionarEvidencia(
            evidenciaReal(
                id = "ev-ativ",
                etapa = EtapaEvidencia.ATIVIDADE,
                arquivo = evAtividade,
                tipo = TipoEvidencia.VIDEO,
                origem = OrigemCapturaEvidencia.CAMERA_APP
            )
        )
        assertFalse(vm.avancarEtapa())

        vm.adicionarEvidencia(
            evidenciaReal(
                id = "ev-const",
                etapa = EtapaEvidencia.CONSTATACAO,
                arquivo = evConstatacao,
                tipo = TipoEvidencia.FOTO,
                origem = OrigemCapturaEvidencia.CAMERA_APP
            )
        )
        assertTrue(vm.avancarEtapa())

        vm.removerEvidencia("ev-const")
        vm.selecionarEtapa(EtapaRelatorio.CONSTATACOES)
        assertFalse(vm.avancarEtapa())
    }

    @Test
    fun evidenciasVaziasInexistentesIndisponiveisEAssinaturasIndependentesSaoTratadas() {
        val repo = FakeRelatorioRepositorio()
        val vm = criarVm(repo)
        val pdfVazio = criarArquivoValido("vazio.pdf", ByteArray(0))
        val anexoPdfValido = criarArquivoValido("manual.pdf", "%PDF-1.4\nconteudo".toByteArray())
        val assEsp = criarArquivoValido("esp.png")
        val assCli = criarArquivoValido("cli.png")
        val arquivoInexistente = File(tempFolder.root, "nao_existe.png").absolutePath

        vm.atualizarMotivo(MotivoAtendimento.PROGRAMACAO_FEIRAS)
        vm.atualizarConclusaoVisita("OK")

        vm.adicionarEvidencia(evidenciaReal("ev-vazio", EtapaEvidencia.ANEXO_EXTRA, pdfVazio, TipoEvidencia.DOCUMENTO))
        val itemVazioNoEstado = vm.uiState.value.rascunho.evidencias.first { it.id == "ev-vazio" }
        assertFalse(itemVazioNoEstado.disponivel)
        assertEquals("Evidência sem arquivo válido ou indisponível.", vm.uiState.value.mensagemErro)

        vm.adicionarEvidencia(evidenciaReal("ev-pdf", EtapaEvidencia.ANEXO_EXTRA, anexoPdfValido, TipoEvidencia.DOCUMENTO))
        assertTrue(vm.avancarEtapa())

        vm.confirmarAssinaturaEspecialista(arquivoInexistente, "Especialista")
        assertFalse(vm.uiState.value.rascunho.assinaturaEspecialista.confirmada)

        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "Especialista")
        vm.confirmarAssinaturaCliente(assCli.absolutePath, "Cliente")
        vm.limparAssinaturaCliente()

        assertTrue(vm.uiState.value.rascunho.assinaturaEspecialista.confirmada)
        assertEquals(assEsp.absolutePath, vm.uiState.value.rascunho.assinaturaEspecialista.caminhoImagemLocal)
        assertFalse(vm.uiState.value.rascunho.assinaturaCliente.confirmada)
        assertNull(vm.uiState.value.rascunho.assinaturaCliente.caminhoImagemLocal)
    }

    @Test
    fun persistenciaFalhaExcecaoBloqueioSimultaneoERecuperacao() {
        val repo = FakeRelatorioRepositorio()
        val vm = criarVm(repo)
        val evGeral = criarArquivoValido("ev_persist.jpg")
        val assEsp = criarArquivoValido("esp_persist.png")

        vm.iniciarRelatorio("rel-1", "at-1", "OS-100", "28/11/2026", "programacao_feiras")
        vm.atualizarConclusaoVisita("Concluído")
        vm.adicionarEvidencia(evidenciaReal("ev-1", EtapaEvidencia.GERAL, evGeral))
        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "Técnico")
        vm.selecionarEtapa(EtapaRelatorio.ASSINATURA)

        repo.modo = FakeRelatorioRepositorio.Modo.FALHA_RETORNO
        vm.salvarRelatorio()
        assertFalse(vm.uiState.value.salvoComSucesso)
        assertNotNull(vm.uiState.value.mensagemErro)

        repo.modo = FakeRelatorioRepositorio.Modo.EXCECAO
        vm.salvarRelatorio()
        assertFalse(vm.uiState.value.salvoComSucesso)
        assertNotNull(vm.uiState.value.mensagemErro)

        val entrou = CompletableDeferred<Unit>()
        val bloqueio = CompletableDeferred<Result<Unit>>()
        repo.entrouEmSalvar = entrou
        repo.bloqueio = bloqueio
        repo.modo = FakeRelatorioRepositorio.Modo.BLOQUEADO
        val chamadasAntes = repo.chamadasSalvar

        vm.salvarRelatorio()
        assertTrue(entrou.isCompleted)
        vm.salvarRelatorio()
        assertEquals(chamadasAntes + 1, repo.chamadasSalvar)
        assertTrue(vm.uiState.value.salvando)

        runBlocking { bloqueio.complete(Result.success(Unit)) }
        assertFalse(vm.uiState.value.salvando)
        assertTrue(vm.uiState.value.salvoComSucesso)

        val vmRecuperacao = criarVm(repo)
        vmRecuperacao.carregarRascunhoExistente("at-1")
        assertTrue(vmRecuperacao.uiState.value.rascunho.assinaturaEspecialista.confirmada)
    }
}