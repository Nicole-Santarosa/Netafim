package com.example.netafim.feature.relatorio

import com.example.netafim.feature.relatorio.data.RelatorioRepositorio
import com.example.netafim.feature.relatorio.domain.ValidadorRelatorio
import com.example.netafim.feature.relatorio.model.AssinaturaRegistro
import com.example.netafim.feature.relatorio.model.EstadoCatalogoTiposTreinamento
import com.example.netafim.feature.relatorio.model.EtapaEvidencia
import com.example.netafim.feature.relatorio.model.EtapaRelatorio
import com.example.netafim.feature.relatorio.model.EvidenciaItem
import com.example.netafim.feature.relatorio.model.FormaAssinatura
import com.example.netafim.feature.relatorio.model.MotivoAtendimento
import com.example.netafim.feature.relatorio.model.OpcaoTipoTreinamento
import com.example.netafim.feature.relatorio.model.OrigemCapturaEvidencia
import com.example.netafim.feature.relatorio.model.RelatorioRascunho
import com.example.netafim.feature.relatorio.model.TipoAtendimento
import com.example.netafim.feature.relatorio.model.TipoEvidencia
import com.example.netafim.feature.relatorio.model.UsuarioDoRelatorio
import com.example.netafim.feature.relatorio.ui.RelatorioViewModel
import java.io.File
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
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
        ).apply { definirUsuario(usuarioResponsavel, null) }

    // Usuário logado dos testes; sem técnico atribuído, é o especialista responsável.
    private val usuarioResponsavel = UsuarioDoRelatorio(1, "Ana Souza", daNetafimOuDistribuidor = true)

    private fun tecnico(id: Int, nome: String) =
        UsuarioDoRelatorio(id, nome, daNetafimOuDistribuidor = true)

    private fun cliente(id: Int, nome: String) =
        UsuarioDoRelatorio(id, nome, daNetafimOuDistribuidor = false)

    // Instante fixo usado como relógio nos testes da data e hora da assinatura.
    private val instanteFixo: Instant = Instant.parse("2026-12-04T13:05:00Z")

    private fun criarVmComRelogioFixo(repo: RelatorioRepositorio): RelatorioViewModel =
        RelatorioViewModel(
            repositorio = repo,
            escopoAssincrono = CoroutineScope(Dispatchers.Unconfined + SupervisorJob()),
            relogio = { instanteFixo }
        ).apply { definirUsuario(usuarioResponsavel, null) }

    private class FakeRelatorioRepositorio : RelatorioRepositorio {
        var modo: Modo = Modo.SUCESSO
        var chamadasSalvar: Int = 0
        var ultimoSalvo: RelatorioRascunho? = null
        var rascunhoRecuperado: RelatorioRascunho? = null
        var bloqueio: CompletableDeferred<Result<Unit>>? = null
        var entrouEmSalvar: CompletableDeferred<Unit>? = null
        var recuperacaoBloqueada: CompletableDeferred<Result<RelatorioRascunho?>>? = null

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

        var rascunhosSalvos = mutableListOf<RelatorioRascunho>()

        override suspend fun salvarRascunho(rascunho: RelatorioRascunho): Result<Unit> {
            rascunhosSalvos += rascunho
            entrouEmSalvar?.complete(Unit)
            return Result.success(Unit)
        }

        override suspend fun recuperarRelatorio(idAtendimento: String): Result<RelatorioRascunho?> =
            recuperacaoBloqueada?.await() ?: Result.success(rascunhoRecuperado)
    }

    @Test
    fun salvaRascunhoIncompletoSomenteDepoisDaRecuperacao() = runBlocking {
        val escopo = CoroutineScope(coroutineContext + SupervisorJob())
        val recuperacao = CompletableDeferred<Result<RelatorioRascunho?>>()
        val salvou = CompletableDeferred<Unit>()
        val repo = FakeRelatorioRepositorio().apply {
            recuperacaoBloqueada = recuperacao
            entrouEmSalvar = salvou
        }
        try {
            val vm = RelatorioViewModel(repo, escopoAssincrono = escopo)
            vm.iniciarRelatorio("", "at-1", "OS-1", "", "pos_venda")
            vm.carregarRascunhoExistente("at-1")
            vm.atualizarDescricaoConstatacoes("Constatação parcial")
            delay(500)
            assertEquals(0, repo.chamadasSalvar)
            recuperacao.complete(Result.success(null))
            withTimeout(5_000) { salvou.await() }
            assertEquals("Constatação parcial", repo.rascunhosSalvos.last().descricaoConstatacoes)
            assertEquals("", repo.rascunhosSalvos.last().planoAcao)
        } finally {
            escopo.cancel()
        }
    }

    @Test
    fun editarTextoInvalidaAssinaturasEcatalogoAusentePreservaTipos() {
        val vm = criarVm(FakeRelatorioRepositorio())
        vm.iniciarRelatorio("", "at-1", "OS-1", "", "treinamento", setOf(71, 93))
        vm.definirOpcoesTipoTreinamento(emptyList())
        assertEquals(setOf(71, 93), vm.uiState.value.rascunho.tiposTreinamentoIds)
        vm.confirmarAssinaturaCliente(criarArquivoValido("cliente.png").absolutePath, "Cliente")
        assertTrue(vm.uiState.value.rascunho.assinaturaCliente.confirmada)
        vm.atualizarDescricaoConstatacoes("Texto alterado")
        assertFalse(vm.uiState.value.rascunho.assinaturaCliente.confirmada)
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

    // Entrega Técnica no seed: atividades, evidência de atividade, plano, conclusão e as
    // duas assinaturas. Constatações não são exigidas.
    @Test
    fun entregaTecnicaAvancaSemConstatacoesEExigeAtividadesEvidenciaPlanoConclusaoEAsDuasAssinaturas() {
        val repo = FakeRelatorioRepositorio()
        val vm = criarVm(repo)
        val evAtividade = criarArquivoValido("entrega_ativ.jpg")
        val assEsp = criarArquivoValido("esp_entrega.png")
        val assCli = criarArquivoValido("cli_entrega.png")

        // Entrega Técnica não tem constatações no formulário: começa nas atividades.
        vm.atualizarMotivo(MotivoAtendimento.ENTREGA_TECNICA)
        assertEquals(EtapaRelatorio.ATIVIDADES, vm.uiState.value.etapaAtual)

        assertFalse(vm.avancarEtapa())
        vm.atualizarAtividadesExecutadas("Instalação de gotejadores concluída")
        // Só o texto não basta: falta a foto ou vídeo da etapa de atividades.
        assertFalse(vm.avancarEtapa())
        vm.adicionarEvidencia(evidenciaReal("ev-entrega", EtapaEvidencia.ATIVIDADE, evAtividade))
        assertTrue(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.PLANO_ACAO, vm.uiState.value.etapaAtual)

        vm.atualizarPlanoAcao("Revisão em 15 dias")
        assertFalse(vm.avancarEtapa())
        vm.atualizarConclusaoVisita("Entrega técnica realizada")
        assertTrue(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.ASSINATURA, vm.uiState.value.etapaAtual)

        vm.salvarRelatorio()
        assertFalse(vm.uiState.value.salvoComSucesso)

        // Com só a assinatura do especialista ainda não salva: o cliente também assina.
        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "Especialista")
        vm.salvarRelatorio()
        assertFalse(vm.uiState.value.salvoComSucesso)

        vm.confirmarAssinaturaCliente(assCli.absolutePath, "Cliente")
        vm.salvarRelatorio()
        assertTrue(vm.uiState.value.salvoComSucesso)
        assertTrue(vm.uiState.value.rascunho.assinaturaCliente.confirmada)
    }

    @Test
    fun programacaoFeirasExigeEvidenciaGeralConclusaoEAssinaturaEspecialistaSemCliente() {
        val repo = FakeRelatorioRepositorio()
        val vm = criarVm(repo)
        val evGeral = criarArquivoValido("feira.jpg")
        val assEsp = criarArquivoValido("esp_feira.png")

        // Feiras não tem constatações nem atividades no formulário: começa na conclusão.
        vm.atualizarMotivo(MotivoAtendimento.PROGRAMACAO_FEIRAS)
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

    // Nomes do cadastro oficial com ids de teste: no app os ids vêm sempre do servidor, e o
    // módulo nunca fixa tipos nem ids.
    private val opcoesDeExemplo = listOf(
        OpcaoTipoTreinamento(10, "Agronômico"),
        OpcaoTipoTreinamento(20, "Digital Farming"),
        OpcaoTipoTreinamento(30, "Manutenção Preventiva")
    )

    // Deixa o ViewModel em Treinamento com local e quantidade válidos, para os testes de tipo
    // olharem só a regra dos tipos.
    private fun vmTreinamentoPreenchido(
        repo: RelatorioRepositorio,
        opcoes: List<OpcaoTipoTreinamento> = opcoesDeExemplo
    ): RelatorioViewModel {
        val vm = criarVm(repo)
        vm.definirOpcoesTipoTreinamento(opcoes)
        vm.atualizarMotivo(MotivoAtendimento.TREINAMENTO)
        vm.atualizarLocalTreinamento("Fazenda Bela Vista")
        vm.atualizarQtdPessoasTreinadas("8")
        return vm
    }

    @Test
    fun treinamentoExigeAoMenosUmTipoSelecionado() {
        val vm = vmTreinamentoPreenchido(FakeRelatorioRepositorio())

        // Sem nenhum tipo marcado a etapa não avança e a mensagem pede ao menos um.
        assertFalse(vm.avancarEtapa())
        assertEquals("Selecione ao menos um tipo de treinamento.", vm.uiState.value.mensagemErro)
        assertEquals(EtapaRelatorio.CONSTATACOES, vm.uiState.value.etapaAtual)

        // Marcar e desmarcar volta ao estado vazio e continua bloqueando.
        vm.alternarTipoTreinamento(10)
        vm.alternarTipoTreinamento(10)
        assertTrue(vm.uiState.value.rascunho.tiposTreinamentoIds.isEmpty())
        assertFalse(vm.avancarEtapa())

        vm.alternarTipoTreinamento(20)
        assertTrue(vm.avancarEtapa())
    }

    @Test
    fun treinamentoAceitaVariosTipos() {
        val vm = vmTreinamentoPreenchido(FakeRelatorioRepositorio())

        vm.alternarTipoTreinamento(10)
        vm.alternarTipoTreinamento(30)
        assertEquals(setOf(10, 30), vm.uiState.value.rascunho.tiposTreinamentoIds)
        assertTrue(vm.avancarEtapa())

        // Descartar da lista um id marcado também o tira do rascunho.
        vm.definirOpcoesTipoTreinamento(listOf(OpcaoTipoTreinamento(10, "Agronômico")))
        assertEquals(setOf(10), vm.uiState.value.rascunho.tiposTreinamentoIds)
    }

    @Test
    fun tipoTreinamentoForaDaListaRecebidaEhRecusado() {
        val vm = vmTreinamentoPreenchido(FakeRelatorioRepositorio())
        vm.alternarTipoTreinamento(10)
        val antes = vm.uiState.value

        vm.alternarTipoTreinamento(999)

        assertEquals(setOf(10), vm.uiState.value.rascunho.tiposTreinamentoIds)
        assertEquals(antes, vm.uiState.value)
    }

    @Test
    fun listaDeTiposVaziaImpedeAvancoEmTreinamento() {
        val repo = FakeRelatorioRepositorio()
        val vm = vmTreinamentoPreenchido(repo, opcoes = emptyList())
        val mensagem = RelatorioViewModel.MENSAGEM_LISTA_TIPOS_TREINAMENTO_INDISPONIVEL
        assertEquals(
            "A lista de tipos de treinamento não está disponível. O relatório de treinamento não pode avançar.",
            mensagem
        )

        assertFalse(vm.avancarEtapa())
        assertEquals(mensagem, vm.uiState.value.mensagemErro)
        assertEquals(EtapaRelatorio.CONSTATACOES, vm.uiState.value.etapaAtual)

        val chamadasAntes = repo.chamadasSalvar
        vm.salvarRelatorio()
        assertEquals(mensagem, vm.uiState.value.mensagemErro)
        assertFalse(vm.uiState.value.salvoComSucesso)
        assertFalse(vm.uiState.value.salvando)
        // O repositório não pode ter sido chamado.
        assertEquals(chamadasAntes, repo.chamadasSalvar)
        assertEquals(0, repo.chamadasSalvar)
    }

    @Test
    fun catalogoCarregandoImpedeAvancoSemPerderOsTiposMarcados() {
        val repo = FakeRelatorioRepositorio()
        val vm = vmTreinamentoPreenchido(repo)
        vm.alternarTipoTreinamento(10)
        vm.alternarTipoTreinamento(20)

        // O catálogo volta a carregar (ex.: app reaberto): a escolha continua guardada.
        vm.definirCatalogoTiposTreinamento(EstadoCatalogoTiposTreinamento.Carregando)
        assertEquals(setOf(10, 20), vm.uiState.value.rascunho.tiposTreinamentoIds)
        assertTrue(vm.uiState.value.opcoesTipoTreinamento.isEmpty())

        assertFalse(vm.avancarEtapa())
        assertEquals(
            RelatorioViewModel.MENSAGEM_LISTA_TIPOS_TREINAMENTO_CARREGANDO,
            vm.uiState.value.mensagemErro
        )
        vm.salvarRelatorio()
        assertEquals(0, repo.chamadasSalvar)

        // Catálogo indisponível também mantém a escolha e bloqueia.
        vm.definirCatalogoTiposTreinamento(EstadoCatalogoTiposTreinamento.Indisponivel)
        assertEquals(setOf(10, 20), vm.uiState.value.rascunho.tiposTreinamentoIds)
        assertFalse(vm.avancarEtapa())
        assertEquals(
            RelatorioViewModel.MENSAGEM_LISTA_TIPOS_TREINAMENTO_INDISPONIVEL,
            vm.uiState.value.mensagemErro
        )

        // Quando o catálogo chega, os mesmos tipos aparecem marcados e a etapa avança.
        vm.definirCatalogoTiposTreinamento(EstadoCatalogoTiposTreinamento.Disponivel(opcoesDeExemplo))
        assertEquals(setOf(10, 20), vm.uiState.value.rascunho.tiposTreinamentoIds)
        assertNull(vm.uiState.value.mensagemAviso)
        assertTrue(vm.avancarEtapa())
    }

    @Test
    fun rascunhoRecuperadoAntesDoCatalogoGuardaOsTiposEDescartaOsInexistentes() {
        val repo = FakeRelatorioRepositorio().apply {
            rascunhoRecuperado = RelatorioRascunho(
                idAtendimento = "at-1",
                motivo = MotivoAtendimento.TREINAMENTO,
                tiposTreinamentoIds = setOf(10, 30, 999),
                tiposTreinamentoConfirmados = true,
                localTreinamento = "Fazenda Bela Vista",
                qtdPessoasTreinadas = "8"
            )
        }
        val vm = criarVm(repo)

        // Recuperado offline, antes de o catálogo carregar: nada é descartado ainda.
        vm.carregarRascunhoExistente("at-1")
        assertEquals(setOf(10, 30, 999), vm.uiState.value.rascunho.tiposTreinamentoIds)
        assertFalse(vm.avancarEtapa())

        // O catálogo chega: o id que não existe no cadastro sai, com aviso, e os outros ficam.
        vm.definirCatalogoTiposTreinamento(EstadoCatalogoTiposTreinamento.Disponivel(opcoesDeExemplo))
        assertEquals(setOf(10, 30), vm.uiState.value.rascunho.tiposTreinamentoIds)
        assertEquals(
            RelatorioViewModel.MENSAGEM_TIPO_TREINAMENTO_DESCARTADO,
            vm.uiState.value.mensagemAviso
        )
        assertFalse(vm.uiState.value.rascunho.tiposTreinamentoConfirmados)
        assertFalse(vm.avancarEtapa())
        vm.confirmarTiposTreinamento()
        assertTrue(vm.avancarEtapa())
    }

    @Test
    fun rascunhoRecuperadoDepoisDoCatalogoJaVemFiltrado() {
        val repo = FakeRelatorioRepositorio().apply {
            rascunhoRecuperado = RelatorioRascunho(
                idAtendimento = "at-1",
                motivo = MotivoAtendimento.TREINAMENTO,
                tiposTreinamentoIds = setOf(20, 999)
            )
        }
        val vm = criarVm(repo)
        vm.definirCatalogoTiposTreinamento(EstadoCatalogoTiposTreinamento.Disponivel(opcoesDeExemplo))

        vm.carregarRascunhoExistente("at-1")

        assertEquals(setOf(20), vm.uiState.value.rascunho.tiposTreinamentoIds)
        assertEquals(
            RelatorioViewModel.MENSAGEM_TIPO_TREINAMENTO_DESCARTADO,
            vm.uiState.value.mensagemAviso
        )
    }

    @Test
    fun treinamentoValidaCamposEQuantidadeMaiorQueZero() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val evGeral = criarArquivoValido("trein.jpg")

        vm.definirOpcoesTipoTreinamento(opcoesDeExemplo)
        vm.atualizarMotivo(MotivoAtendimento.TREINAMENTO)
        assertFalse(vm.avancarEtapa())

        vm.alternarTipoTreinamento(10)
        vm.atualizarLocalTreinamento("Fazenda Bela Vista")
        vm.atualizarQtdPessoasTreinadas("0")
        assertFalse(vm.avancarEtapa())

        vm.atualizarQtdPessoasTreinadas("-3")
        assertFalse(vm.avancarEtapa())

        vm.atualizarQtdPessoasTreinadas("abc")
        assertFalse(vm.avancarEtapa())

        vm.atualizarQtdPessoasTreinadas("8")
        // Treinamento não tem atividades no formulário: vai direto para a conclusão.
        assertTrue(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.PLANO_ACAO, vm.uiState.value.etapaAtual)

        vm.atualizarConclusaoVisita("Treinamento encerrado")
        vm.adicionarEvidencia(evidenciaReal("ev-trein", EtapaEvidencia.GERAL, evGeral))
        assertTrue(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.ASSINATURA, vm.uiState.value.etapaAtual)
    }

    @Test
    fun digitalFarmingValidaCamposObrigatorios() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val evConst = criarArquivoValido("df_const.jpg")
        val evAtiv = criarArquivoValido("df_ativ.jpg")

        vm.atualizarMotivo(MotivoAtendimento.DIGITAL_FARMING)
        assertFalse(vm.avancarEtapa())

        vm.atualizarTipoAtendimento(TipoAtendimento.PRESENCIAL)
        vm.atualizarDescricaoConstatacoes("Falha de comunicação no nó")
        assertFalse(vm.avancarEtapa())

        vm.adicionarEvidencia(evidenciaReal("ev-df", EtapaEvidencia.CONSTATACAO, evConst))
        assertTrue(vm.avancarEtapa())

        assertFalse(vm.avancarEtapa())
        vm.atualizarAtividadesExecutadas("Reconfiguração de antena")
        // Digital Farming também exige evidência das atividades (seed, linha 3460).
        assertFalse(vm.avancarEtapa())
        vm.adicionarEvidencia(evidenciaReal("ev-df-ativ", EtapaEvidencia.ATIVIDADE, evAtiv))
        assertTrue(vm.avancarEtapa())

        assertFalse(vm.avancarEtapa())
        vm.atualizarPlanoAcao("Monitorar sinal por 7 dias")
        vm.atualizarConclusaoVisita("Telemetria normalizada")
        assertTrue(vm.avancarEtapa())
    }

    @Test
    fun tipoAtendimentoUsaCodigosDoContrato() {
        assertEquals("online", TipoAtendimento.ONLINE.codigoBanco)
        assertEquals("presencial", TipoAtendimento.PRESENCIAL.codigoBanco)
    }

    @Test
    fun digitalFarmingSemTipoAtendimentoSelecionadoNaoAvanca() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val evConst = criarArquivoValido("df_sem_tipo.jpg")

        vm.atualizarMotivo(MotivoAtendimento.DIGITAL_FARMING)
        // Tudo da etapa preenchido, menos o tipo de atendimento.
        vm.atualizarDescricaoConstatacoes("Falha de comunicação no nó")
        vm.adicionarEvidencia(evidenciaReal("ev-df-sem-tipo", EtapaEvidencia.CONSTATACAO, evConst))

        assertFalse(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.CONSTATACOES, vm.uiState.value.etapaAtual)
        assertEquals(
            "Informe o tipo de atendimento para ${MotivoAtendimento.DIGITAL_FARMING.titulo}.",
            vm.uiState.value.mensagemErro
        )
    }

    @Test
    fun duvidasValidaTipoAtendimentoConstatacaoEvidenciaEConclusao() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val evConst = criarArquivoValido("duv_const.jpg")

        vm.atualizarMotivo(MotivoAtendimento.DUVIDAS)
        assertFalse(vm.avancarEtapa())

        vm.atualizarTipoAtendimento(TipoAtendimento.ONLINE)
        vm.atualizarDescricaoConstatacoes("Dúvida sobre programação de pulso")
        vm.adicionarEvidencia(evidenciaReal("ev-duv", EtapaEvidencia.CONSTATACAO, evConst))
        // Dúvidas não tem atividades no formulário: vai direto para a conclusão.
        assertTrue(vm.avancarEtapa())
        assertEquals(EtapaRelatorio.PLANO_ACAO, vm.uiState.value.etapaAtual)

        assertFalse(vm.avancarEtapa())
        vm.atualizarConclusaoVisita("Dúvida esclarecida")
        assertTrue(vm.avancarEtapa())
    }

    @Test
    fun posVendaValidaConstatacaoEvidenciaAtividadesPlanoEConclusao() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val evConst = criarArquivoValido("pos_const.jpg")
        val evAtiv = criarArquivoValido("pos_ativ.jpg")

        vm.atualizarMotivo(MotivoAtendimento.POS_VENDA)
        assertFalse(vm.avancarEtapa())

        vm.atualizarDescricaoConstatacoes("Queda de pressão na linha principal")
        vm.adicionarEvidencia(evidenciaReal("ev-pos", EtapaEvidencia.CONSTATACAO, evConst))
        assertTrue(vm.avancarEtapa())

        assertFalse(vm.avancarEtapa())
        vm.atualizarAtividadesExecutadas("Lavagem de filtro e aferição")
        // Pós-venda também exige evidência das atividades (seed, linha 3480).
        assertFalse(vm.avancarEtapa())
        vm.adicionarEvidencia(evidenciaReal("ev-pos-ativ", EtapaEvidencia.ATIVIDADE, evAtiv))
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
        assertTrue(vm.uiState.value.rascunho.evidencias.first { it.id == "ev-pdf" }.disponivel)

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

    // ---------------------------------------------------------------------------------
    // Alinhamento com o banco: os testes abaixo chamam o ValidadorRelatorio direto, a
    // partir de um rascunho que já cumpre tudo, e tiram ou trocam uma peça por vez. Assim
    // cada teste mostra exatamente qual regra do banco está sendo garantida.
    // ---------------------------------------------------------------------------------

    // Rascunho que passa na finalização para qualquer motivo: todos os textos preenchidos,
    // uma foto da câmera em cada etapa (constatação, atividade e geral) e as duas
    // assinaturas confirmadas com arquivo real.
    private fun rascunhoCompleto(motivo: MotivoAtendimento): RelatorioRascunho {
        val assEsp = criarArquivoValido("esp_${motivo.codigoBanco}.png")
        val assCli = criarArquivoValido("cli_${motivo.codigoBanco}.png")
        return RelatorioRascunho(
            motivo = motivo,
            tipoAtendimento = TipoAtendimento.PRESENCIAL,
            tiposTreinamentoIds = setOf(10),
            localTreinamento = "Fazenda Bela Vista",
            qtdPessoasTreinadas = "10",
            descricaoConstatacoes = "Constatação registrada",
            atividadesExecutadas = "Atividade registrada",
            planoAcao = "Plano registrado",
            conclusaoVisita = "Visita concluída",
            evidencias = listOf(
                evidenciaReal("c-${motivo.codigoBanco}", EtapaEvidencia.CONSTATACAO, criarArquivoValido("c_${motivo.codigoBanco}.jpg")),
                evidenciaReal("a-${motivo.codigoBanco}", EtapaEvidencia.ATIVIDADE, criarArquivoValido("a_${motivo.codigoBanco}.jpg")),
                evidenciaReal("g-${motivo.codigoBanco}", EtapaEvidencia.GERAL, criarArquivoValido("g_${motivo.codigoBanco}.jpg"))
            ),
            assinaturaEspecialista = AssinaturaRegistro("especialista", assEsp.absolutePath, "Especialista", true),
            assinaturaCliente = AssinaturaRegistro("cliente", assCli.absolutePath, "Cliente", true)
        )
    }

    // Garante que o rascunho base é aceito em todos os motivos; sem isso os testes
    // seguintes poderiam falhar por outro motivo que não o da regra testada.
    @Test
    fun rascunhoCompletoFinalizaEmTodosOsMotivos() {
        for (motivo in MotivoAtendimento.entries) {
            assertNull(motivo.name, ValidadorRelatorio.validarFinalizacao(rascunhoCompleto(motivo)))
        }
    }

    // (a) Evidência de atividade obrigatória em Digital Farming, Entrega Técnica e
    // Pós-venda (seed, linhas 3460, 3472 e 3480; banco confere etapa 'atividade', linha 1813).
    @Test
    fun evidenciaDeAtividadeEObrigatoriaEmDigitalFarmingEntregaTecnicaEPosVenda() {
        val exigem = listOf(
            MotivoAtendimento.DIGITAL_FARMING,
            MotivoAtendimento.ENTREGA_TECNICA,
            MotivoAtendimento.POS_VENDA
        )
        for (motivo in exigem) {
            val completo = rascunhoCompleto(motivo)
            val semAtividade = completo.copy(
                evidencias = completo.evidencias.filterNot { it.etapa == EtapaEvidencia.ATIVIDADE }
            )
            assertEquals(
                motivo.name,
                "Adicione ao menos uma evidência válida das atividades.",
                ValidadorRelatorio.validarFinalizacao(semAtividade)
            )
        }
    }

    // (b) Assinatura do cliente obrigatória em todos os motivos, menos Programação de Feiras
    // (seed, linhas 3464, 3470, 3476, 3484 e 3494; banco confere na linha 1825).
    @Test
    fun assinaturaDoClienteEObrigatoriaEmTodosOsMotivosMenosFeiras() {
        val exigem = MotivoAtendimento.entries - MotivoAtendimento.PROGRAMACAO_FEIRAS
        for (motivo in exigem) {
            val semCliente = rascunhoCompleto(motivo).copy(
                assinaturaCliente = AssinaturaRegistro("cliente", null)
            )
            assertEquals(
                motivo.name,
                "A assinatura do cliente com arquivo válido é obrigatória para este motivo.",
                ValidadorRelatorio.validarFinalizacao(semCliente)
            )
        }
    }

    // (c) Programação de Feiras finaliza sem a assinatura do cliente: o seed não tem
    // assinatura_cliente para esse motivo (linhas 3485 a 3487, "a confirmar com a Netafim").
    @Test
    fun programacaoFeirasFinalizaSemAssinaturaDoCliente() {
        val semCliente = rascunhoCompleto(MotivoAtendimento.PROGRAMACAO_FEIRAS).copy(
            assinaturaCliente = AssinaturaRegistro("cliente", null)
        )
        assertNull(ValidadorRelatorio.validarFinalizacao(semCliente))
    }

    // (d) PDF em anexo extra não substitui a evidência geral em Feiras e Treinamento:
    // o banco só conta etapa 'geral' (linha 1817) e PDF só existe em anexo_extra (linhas 641 a 643).
    @Test
    fun pdfEmAnexoExtraNaoValeComoEvidenciaGeral() {
        val pdf = criarArquivoValido("anexo.pdf", "%PDF-1.4\nconteudo".toByteArray())
        for (motivo in listOf(MotivoAtendimento.PROGRAMACAO_FEIRAS, MotivoAtendimento.TREINAMENTO)) {
            val completo = rascunhoCompleto(motivo)
            val soComPdf = completo.copy(
                evidencias = completo.evidencias.filterNot { it.etapa == EtapaEvidencia.GERAL } +
                    evidenciaReal("pdf-${motivo.codigoBanco}", EtapaEvidencia.ANEXO_EXTRA, pdf, TipoEvidencia.DOCUMENTO)
            )
            assertNotNull(motivo.name, ValidadorRelatorio.validarEtapa(EtapaRelatorio.PLANO_ACAO, soComPdf))
        }
    }

    // (e) Evidência que o banco recusaria não conta para a obrigatoriedade. Cada item abaixo
    // fere um CHECK da tabela evidencia e é o único item da etapa exigida.
    @Test
    fun evidenciaIncompativelComOBancoNaoConta() {
        val foto = criarArquivoValido("incompat.jpg")
        val pdf = criarArquivoValido("incompat.pdf", "%PDF-1.4\nconteudo".toByteArray())

        // Pós-venda exige evidência de constatação.
        val base = rascunhoCompleto(MotivoAtendimento.POS_VENDA)
        val semConstatacao = base.evidencias.filterNot { it.etapa == EtapaEvidencia.CONSTATACAO }
        val invalidasNaConstatacao = listOf(
            // ck_evid_origem_tipo: foto só pode vir da câmera do app.
            evidenciaReal("foto-anexo", EtapaEvidencia.CONSTATACAO, foto, origem = OrigemCapturaEvidencia.ANEXO),
            // ck_evid_documento: documento só na etapa anexo_extra.
            evidenciaReal("pdf-constatacao", EtapaEvidencia.CONSTATACAO, pdf, TipoEvidencia.DOCUMENTO),
            // ck_evid_mime: MIME fora da lista de foto.
            evidenciaReal("foto-gif", EtapaEvidencia.CONSTATACAO, foto).copy(mimeType = "image/gif"),
            // ck_evid_mime: MIME fora da lista de vídeo.
            evidenciaReal("video-avi", EtapaEvidencia.CONSTATACAO, foto, TipoEvidencia.VIDEO).copy(mimeType = "video/x-msvideo")
        )
        for (item in invalidasNaConstatacao) {
            val rascunho = base.copy(evidencias = semConstatacao + item)
            assertFalse(item.id, ValidadorRelatorio.evidenciaCompativelComBanco(item))
            assertEquals(
                item.id,
                "Adicione ao menos uma evidência válida de constatação.",
                ValidadorRelatorio.validarEtapa(EtapaRelatorio.CONSTATACOES, rascunho)
            )
        }

        // E as combinações certas são aceitas: foto e vídeo da câmera, PDF anexado em anexo_extra.
        assertTrue(ValidadorRelatorio.evidenciaCompativelComBanco(evidenciaReal("ok-foto", EtapaEvidencia.GERAL, foto)))
        assertTrue(ValidadorRelatorio.evidenciaCompativelComBanco(evidenciaReal("ok-video", EtapaEvidencia.ATIVIDADE, foto, TipoEvidencia.VIDEO)))
        assertTrue(ValidadorRelatorio.evidenciaCompativelComBanco(evidenciaReal("ok-pdf", EtapaEvidencia.ANEXO_EXTRA, pdf, TipoEvidencia.DOCUMENTO)))
    }

    // (f) Quantidade de pessoas treinadas cabe no smallint do banco (linha 491):
    // 32767 passa, 32768 é recusado antes de chegar ao servidor.
    @Test
    fun quantidadeDePessoasTreinadasRespeitaOLimiteDoSmallint() {
        val base = rascunhoCompleto(MotivoAtendimento.TREINAMENTO)
        assertNull(ValidadorRelatorio.validarEtapa(EtapaRelatorio.CONSTATACOES, base.copy(qtdPessoasTreinadas = "32767")))
        assertNotNull(ValidadorRelatorio.validarEtapa(EtapaRelatorio.CONSTATACOES, base.copy(qtdPessoasTreinadas = "32768")))
    }

    // (g) Assinatura sem nome não vale na finalização, nem do especialista nem do cliente:
    // o banco grava nome_assinante (NOT NULL, linha 662) e o app recusa também o nome em branco.
    @Test
    fun finalizacaoRecusaAssinaturaComNomeEmBranco() {
        val base = rascunhoCompleto(MotivoAtendimento.POS_VENDA)

        val especialistaSemNome = base.copy(
            assinaturaEspecialista = base.assinaturaEspecialista.copy(nomeAssinante = "   ")
        )
        assertEquals(
            "A assinatura do especialista com arquivo válido é obrigatória para finalizar o relatório.",
            ValidadorRelatorio.validarFinalizacao(especialistaSemNome)
        )

        val clienteSemNome = base.copy(
            assinaturaCliente = base.assinaturaCliente.copy(nomeAssinante = "")
        )
        assertEquals(
            "A assinatura do cliente com arquivo válido é obrigatória para este motivo.",
            ValidadorRelatorio.validarFinalizacao(clienteSemNome)
        )
    }

    // (h) O ViewModel não deixa entrar no rascunho uma evidência que o banco recusaria
    // (foto vinda de anexo, PDF na etapa geral) e avisa a tela com a mensagem própria.
    @Test
    fun adicionarEvidenciaRecusaCombinacaoIncompativelComOBanco() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val foto = criarArquivoValido("foto_anexada.jpg")
        val pdf = criarArquivoValido("doc_geral.pdf", "%PDF-1.4\nconteudo".toByteArray())

        val incompativeis = listOf(
            // ck_evid_origem_tipo: foto só pode vir da câmera do app.
            evidenciaReal("foto-anexo", EtapaEvidencia.GERAL, foto, origem = OrigemCapturaEvidencia.ANEXO),
            // ck_evid_documento: PDF só na etapa anexo_extra.
            evidenciaReal("pdf-geral", EtapaEvidencia.GERAL, pdf, TipoEvidencia.DOCUMENTO)
        )
        for (item in incompativeis) {
            vm.adicionarEvidencia(item)
            assertTrue(item.id, vm.uiState.value.rascunho.evidencias.none { it.id == item.id })
            assertEquals(item.id, RelatorioViewModel.MENSAGEM_EVIDENCIA_INCOMPATIVEL, vm.uiState.value.mensagemErro)
        }

        // A combinação certa continua entrando normalmente.
        vm.adicionarEvidencia(evidenciaReal("foto-camera", EtapaEvidencia.GERAL, foto))
        assertTrue(vm.uiState.value.rascunho.evidencias.any { it.id == "foto-camera" })
        assertNull(vm.uiState.value.mensagemErro)
    }

    // (i) Confirmar a assinatura sem nome não confirma, mesmo com o arquivo válido, e mostra
    // a mensagem pedindo o nome. Com o nome, confirma e guarda o nome sem espaços nas pontas.
    @Test
    fun confirmarAssinaturaSemNomeNaoConfirma() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val assEsp = criarArquivoValido("esp_sem_nome.png")
        val assCli = criarArquivoValido("cli_sem_nome.png")

        // O nome do especialista vem do usuário logado.
        vm.definirUsuario(usuarioResponsavel.copy(nome = "  "), null)
        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "  ")
        assertFalse(vm.uiState.value.rascunho.assinaturaEspecialista.confirmada)
        assertEquals(RelatorioViewModel.MENSAGEM_NOME_ASSINANTE, vm.uiState.value.mensagemErro)

        vm.confirmarAssinaturaCliente(assCli.absolutePath, "")
        assertFalse(vm.uiState.value.rascunho.assinaturaCliente.confirmada)
        assertEquals(RelatorioViewModel.MENSAGEM_NOME_ASSINANTE, vm.uiState.value.mensagemErro)

        vm.definirUsuario(usuarioResponsavel.copy(nome = "  Ana Souza "), null)
        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "  Ana Souza ")
        assertTrue(vm.uiState.value.rascunho.assinaturaEspecialista.confirmada)
        assertEquals("Ana Souza", vm.uiState.value.rascunho.assinaturaEspecialista.nomeAssinante)
        assertNull(vm.uiState.value.mensagemErro)
    }

    // A confirmação válida grava o instante do relógio, para o especialista e para o cliente.
    @Test
    fun confirmarAssinaturaRegistraDataHoraDoRelogio() {
        val vm = criarVmComRelogioFixo(FakeRelatorioRepositorio())
        val assEsp = criarArquivoValido("esp_hora.png")
        val assCli = criarArquivoValido("cli_hora.png")

        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "Ana Souza")
        vm.confirmarAssinaturaCliente(assCli.absolutePath, "Carlos Lima")

        assertEquals(instanteFixo, vm.uiState.value.rascunho.assinaturaEspecialista.dataHoraCaptura)
        assertEquals(instanteFixo, vm.uiState.value.rascunho.assinaturaCliente.dataHoraCaptura)
    }

    // Confirmação recusada (sem nome) não ganha data e hora.
    @Test
    fun assinaturaNaoConfirmadaNaoTemDataHora() {
        val vm = criarVmComRelogioFixo(FakeRelatorioRepositorio())
        val assEsp = criarArquivoValido("esp_recusada.png")
        val assCli = criarArquivoValido("cli_recusada.png")

        vm.definirUsuario(usuarioResponsavel.copy(nome = "  "), null)
        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "  ")
        vm.confirmarAssinaturaCliente(assCli.absolutePath, "")

        assertFalse(vm.uiState.value.rascunho.assinaturaEspecialista.confirmada)
        assertNull(vm.uiState.value.rascunho.assinaturaEspecialista.dataHoraCaptura)
        assertFalse(vm.uiState.value.rascunho.assinaturaCliente.confirmada)
        assertNull(vm.uiState.value.rascunho.assinaturaCliente.dataHoraCaptura)
    }

    // Limpar a assinatura confirmada apaga também a data e hora da captura.
    @Test
    fun limparAssinaturaApagaDataHora() {
        val vm = criarVmComRelogioFixo(FakeRelatorioRepositorio())
        val assEsp = criarArquivoValido("esp_limpar.png")
        val assCli = criarArquivoValido("cli_limpar.png")
        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "Ana Souza")
        vm.confirmarAssinaturaCliente(assCli.absolutePath, "Carlos Lima")
        assertNotNull(vm.uiState.value.rascunho.assinaturaEspecialista.dataHoraCaptura)
        assertNotNull(vm.uiState.value.rascunho.assinaturaCliente.dataHoraCaptura)

        vm.limparAssinaturaEspecialista()
        vm.limparAssinaturaCliente()

        assertNull(vm.uiState.value.rascunho.assinaturaEspecialista.dataHoraCaptura)
        assertNull(vm.uiState.value.rascunho.assinaturaCliente.dataHoraCaptura)
    }

    // O módulo só captura por desenho, então a forma registrada é sempre DESENHO.
    @Test
    fun assinaturaRegistraFormaDesenho() {
        val vm = criarVmComRelogioFixo(FakeRelatorioRepositorio())
        val assEsp = criarArquivoValido("esp_forma.png")
        val assCli = criarArquivoValido("cli_forma.png")

        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "Ana Souza")
        vm.confirmarAssinaturaCliente(assCli.absolutePath, "Carlos Lima")

        assertEquals(FormaAssinatura.DESENHO, vm.uiState.value.rascunho.assinaturaEspecialista.forma)
        assertEquals(FormaAssinatura.DESENHO, vm.uiState.value.rascunho.assinaturaCliente.forma)
        assertEquals("desenho", vm.uiState.value.rascunho.assinaturaEspecialista.forma.codigoBanco)
    }

    // ---------------------------------------------------------------------------------
    // Especialista responsável: só o técnico atribuído ao atendimento assina (sem técnico,
    // o usuário logado), e sempre com o próprio nome.
    // ---------------------------------------------------------------------------------

    // Antes da tela entregar o usuário, o estado diz que ele ainda não chegou, e a tela mostra
    // carregando em vez do aviso de bloqueio. Depois de entregue, mesmo nulo, já está definido.
    @Test
    fun usuarioSoFicaDefinidoDepoisDeDefinirUsuario() {
        val vm = RelatorioViewModel(
            repositorio = FakeRelatorioRepositorio(),
            escopoAssincrono = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
        )
        assertFalse(vm.uiState.value.usuarioDefinido)
        assertFalse(vm.uiState.value.podeAssinarComoEspecialista)

        vm.definirUsuario(null, 7)

        assertTrue(vm.uiState.value.usuarioDefinido)
        assertFalse(vm.uiState.value.podeAssinarComoEspecialista)
    }

    @Test
    fun nomeDoEspecialistaConfirmadoEODoUsuarioLogado() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val assEsp = criarArquivoValido("esp_logado.png")
        vm.definirUsuario(tecnico(7, "Bruno Reis"), 7)

        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "Outro Nome")

        assertTrue(vm.uiState.value.rascunho.assinaturaEspecialista.confirmada)
        assertEquals("Bruno Reis", vm.uiState.value.rascunho.assinaturaEspecialista.nomeAssinante)
    }

    @Test
    fun quemNaoEOResponsavelNaoConfirmaAssinaturaDoEspecialista() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val assEsp = criarArquivoValido("esp_outro.png")
        vm.definirUsuario(tecnico(7, "Bruno Reis"), 8)

        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "Bruno Reis")

        assertFalse(vm.uiState.value.podeAssinarComoEspecialista)
        assertFalse(vm.uiState.value.rascunho.assinaturaEspecialista.confirmada)
        assertNull(vm.uiState.value.rascunho.assinaturaEspecialista.caminhoImagemLocal)
        assertEquals("Só o especialista responsável pode assinar.", vm.uiState.value.mensagemErro)
    }

    @Test
    fun quemNaoEOResponsavelNaoLimpaAssinaturaDoEspecialista() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val assEsp = criarArquivoValido("esp_nao_limpa.png")
        vm.definirUsuario(tecnico(7, "Bruno Reis"), 7)
        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "")
        val assinada = vm.uiState.value.rascunho.assinaturaEspecialista

        vm.definirUsuario(tecnico(8, "Carla Dias"), 7)
        vm.limparAssinaturaEspecialista()

        assertTrue(assinada.confirmada)
        assertEquals(assinada, vm.uiState.value.rascunho.assinaturaEspecialista)
        assertEquals("Só o especialista responsável pode assinar.", vm.uiState.value.mensagemErro)
    }

    // Netafim e distribuidor chegam ao módulo do mesmo jeito (daNetafimOuDistribuidor); a
    // diferença entre os dois é resolvida no :app.
    @Test
    fun semTecnicoAtribuidoUsuarioDaNetafimOuDistribuidorEOResponsavel() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val assEsp = criarArquivoValido("esp_sem_tecnico.png")
        vm.definirUsuario(tecnico(7, "Bruno Reis"), null)

        assertTrue(vm.uiState.value.podeAssinarComoEspecialista)
        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "")

        assertTrue(vm.uiState.value.rascunho.assinaturaEspecialista.confirmada)
    }

    @Test
    fun semTecnicoAtribuidoClienteNaoEResponsavelNemAssina() {
        val vm = criarVm(FakeRelatorioRepositorio())
        val assEsp = criarArquivoValido("esp_cliente.png")
        vm.definirUsuario(cliente(9, "Carlos Lima"), null)

        vm.confirmarAssinaturaEspecialista(assEsp.absolutePath, "Carlos Lima")

        assertNull(vm.uiState.value.idResponsavel)
        assertFalse(vm.uiState.value.podeAssinarComoEspecialista)
        assertFalse(vm.uiState.value.rascunho.assinaturaEspecialista.confirmada)
        assertNull(vm.uiState.value.rascunho.assinaturaEspecialista.caminhoImagemLocal)
        assertEquals(
            RelatorioViewModel.MENSAGEM_ATENDIMENTO_SEM_RESPONSAVEL,
            vm.uiState.value.mensagemErro
        )
    }

    @Test
    fun comTecnicoAtribuidoClienteVeAMensagemDeSempre() {
        val vm = criarVm(FakeRelatorioRepositorio())
        vm.definirUsuario(cliente(9, "Carlos Lima"), 7)

        vm.limparAssinaturaEspecialista()

        assertFalse(vm.uiState.value.podeAssinarComoEspecialista)
        assertEquals("Só o especialista responsável pode assinar.", vm.uiState.value.mensagemErro)
    }

    // ---------------------------------------------------------------------------------
    // Motivo do atendimento: código ausente ou desconhecido vira erro explícito, nunca um
    // motivo escolhido por padrão.
    // ---------------------------------------------------------------------------------

    @Test
    fun fromCodigoDesconhecidoFalhaComOCodigoRecebido() {
        val resultado = MotivoAtendimento.fromCodigo("xyz")
        assertTrue(resultado.isFailure)
        val erro = resultado.exceptionOrNull()
        assertTrue(erro is IllegalArgumentException)
        assertEquals("Motivo do atendimento não reconhecido: \"xyz\".", erro?.message)
        // Um código válido continua funcionando.
        assertEquals(MotivoAtendimento.TREINAMENTO, MotivoAtendimento.fromCodigo("treinamento").getOrNull())
    }

    @Test
    fun fromCodigoVazioOuNuloFalha() {
        for (codigo in listOf(null, "", "   ")) {
            val resultado = MotivoAtendimento.fromCodigo(codigo)
            assertTrue("código: $codigo", resultado.isFailure)
            assertEquals(
                "código: $codigo",
                "Motivo do atendimento não informado.",
                resultado.exceptionOrNull()?.message
            )
        }
    }

    @Test
    fun fromCodigoNaoAceitaMaiusculas() {
        assertTrue(MotivoAtendimento.fromCodigo("POS_VENDA").isFailure)
        assertTrue(MotivoAtendimento.fromCodigo("Pos_Venda").isFailure)
        assertEquals(MotivoAtendimento.POS_VENDA, MotivoAtendimento.fromCodigo("pos_venda").getOrNull())
    }

    @Test
    fun iniciarComMotivoDesconhecidoMostraErroEBloqueiaSalvamento() {
        val repo = FakeRelatorioRepositorio()
        val vm = criarVm(repo)

        vm.iniciarRelatorio("rel-1", "at-1", "OS-100", "28/11/2026", "xyz")

        val estado = vm.uiState.value
        assertNull(estado.rascunho.motivo)
        assertEquals(
            "Motivo do atendimento não reconhecido: \"xyz\". O relatório não pode ser salvo.",
            estado.erroMotivo
        )
        // Os demais dados do início continuam sendo gravados.
        assertEquals("OS-100", estado.rascunho.numeroOs)

        assertFalse(vm.avancarEtapa())
        vm.selecionarEtapa(EtapaRelatorio.ASSINATURA)
        vm.salvarRelatorio()

        assertEquals(0, repo.chamadasSalvar)
        assertFalse(vm.uiState.value.salvoComSucesso)
        assertFalse(vm.uiState.value.salvando)
        assertNotNull(vm.uiState.value.mensagemErro)
    }

    @Test
    fun erroDeMotivoNaoSomeAoEditarOutroCampo() {
        val vm = criarVm(FakeRelatorioRepositorio())
        vm.iniciarRelatorio("rel-1", "at-1", "OS-100", "28/11/2026", "")
        val erroInicial = vm.uiState.value.erroMotivo
        assertEquals("Motivo do atendimento não informado. O relatório não pode ser salvo.", erroInicial)

        vm.atualizarDescricaoConstatacoes("texto")
        vm.atualizarTipoAtendimento(TipoAtendimento.ONLINE)
        vm.atualizarConclusaoVisita("ok")
        vm.selecionarEtapa(EtapaRelatorio.PLANO_ACAO)
        vm.voltarEtapa()
        assertEquals(erroInicial, vm.uiState.value.erroMotivo)

        // Só um motivo válido limpa o erro.
        vm.atualizarMotivo(MotivoAtendimento.POS_VENDA)
        assertNull(vm.uiState.value.erroMotivo)
        assertEquals(MotivoAtendimento.POS_VENDA, vm.uiState.value.rascunho.motivo)
    }

    @Test
    fun rascunhoSemMotivoNaoFinaliza() {
        val semMotivo = rascunhoCompleto(MotivoAtendimento.POS_VENDA).copy(motivo = null)
        assertEquals(
            "Motivo do atendimento não informado.",
            ValidadorRelatorio.validarFinalizacao(semMotivo)
        )
        for (etapa in EtapaRelatorio.entries) {
            assertEquals(
                etapa.name,
                "Motivo do atendimento não informado.",
                ValidadorRelatorio.validarEtapa(etapa, semMotivo)
            )
        }
    }
}
