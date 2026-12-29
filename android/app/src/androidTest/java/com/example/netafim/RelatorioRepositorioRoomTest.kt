package com.example.netafim

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.netafim.data.local.AtendimentoEntity
import com.example.netafim.data.local.AtendimentoTipoTreinamentoLocalEntity
import com.example.netafim.data.local.EvidenciaSyncEntity
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.local.StatusAssinaturaLocal
import com.example.netafim.data.local.StatusServidorRelatorio
import com.example.netafim.data.local.StatusSincronizacaoRelatorio
import com.example.netafim.data.repository.RelatorioRepositorioImpl
import com.example.netafim.data.repository.AtendimentoRepository
import com.example.netafim.data.sync.EvidenciaUploadStatus
import com.example.netafim.data.sync.SyncOperationEntity
import com.example.netafim.data.sync.SyncOperationStatus
import com.example.netafim.feature.relatorio.model.AssinaturaRegistro
import com.example.netafim.feature.relatorio.model.EspecialistaRelatorio
import com.example.netafim.feature.relatorio.model.EtapaEvidencia
import com.example.netafim.feature.relatorio.model.EvidenciaItem
import com.example.netafim.feature.relatorio.model.MotivoAtendimento
import com.example.netafim.feature.relatorio.model.OrigemCapturaEvidencia
import com.example.netafim.feature.relatorio.model.PapelEspecialistaRelatorio
import com.example.netafim.feature.relatorio.model.RelatorioRascunho
import com.example.netafim.feature.relatorio.model.TipoEvidencia
import com.example.netafim.feature.relatorio.model.UsuarioDoRelatorio
import com.example.netafim.feature.relatorio.model.OpcaoTipoTreinamento
import com.example.netafim.feature.relatorio.ui.RelatorioViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.time.Instant
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class RelatorioRepositorioRoomTest {
    private lateinit var banco: NetafimDatabase
    private lateinit var repositorio: RelatorioRepositorioImpl
    private lateinit var diretorio: File
    private var usuarioAtual = 1
    private val idAtendimento = UUID.randomUUID().toString()

    @Before
    fun configurar() {
        val contexto = ApplicationProvider.getApplicationContext<Context>()
        banco = Room.inMemoryDatabaseBuilder(contexto, NetafimDatabase::class.java).build()
        diretorio = File(contexto.cacheDir, "assinaturas-teste-${UUID.randomUUID()}").apply { mkdirs() }
        repositorio = RelatorioRepositorioImpl(banco, { usuarioAtual }, diretorio)
        runBlocking {
            listOf(1, 2).forEach { usuario ->
                banco.atendimentoDao().salvarLocalmente(
                    AtendimentoEntity(
                        usuarioDonoId = usuario,
                        idAtendimento = idAtendimento,
                        numeroProtocolo = "OS-$usuario",
                        dadosJson = """{"data_conclusao":"2026-12-19"}""",
                        origemRegistro = "local",
                        statusLocal = "pendente_envio",
                        dataCriacaoLocal = 1L,
                    )
                )
            }
        }
    }

    @After
    fun finalizar() {
        banco.close()
        diretorio.listFiles()?.forEach { it.delete() }
        diretorio.delete()
    }

    @Test
    fun rascunhoIncompletoMantemUuidEspecialistasEIsolamento() = runBlocking {
        val inicial = RelatorioRascunho(
            idAtendimento = idAtendimento,
            descricaoConstatacoes = "Primeira descrição",
            tiposTreinamentoConfirmados = true,
            especialistas = listOf(
                EspecialistaRelatorio(11, PapelEspecialistaRelatorio.RESPONSAVEL),
                EspecialistaRelatorio(12, PapelEspecialistaRelatorio.APOIO),
            ),
        )
        repositorio.salvarRascunho(inicial).getOrThrow()
        val salvo = repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!
        assertTrue(salvo.idRelatorio.isNotBlank())
        assertNull(salvo.motivo)
        assertTrue(salvo.tiposTreinamentoConfirmados)
        assertEquals("OS-1", salvo.numeroOs)
        assertEquals(inicial.especialistas.toSet(), salvo.especialistas.toSet())

        repositorio.salvarRelatorio(salvo.copy(descricaoConstatacoes = "Descrição revisada")).getOrThrow()
        val atualizado = repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!
        assertEquals(salvo.idRelatorio, atualizado.idRelatorio)
        assertEquals("Descrição revisada", atualizado.descricaoConstatacoes)

        usuarioAtual = 2
        assertNull(repositorio.recuperarRelatorio(idAtendimento).getOrThrow())
        repositorio.salvarRelatorio(inicial.copy(descricaoConstatacoes = "Outro usuário")).getOrThrow()
        val outro = repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!
        assertNotEquals(salvo.idRelatorio, outro.idRelatorio)
        usuarioAtual = 1
        assertEquals("Descrição revisada", repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!.descricaoConstatacoes)
    }

    @Test
    fun assinaturaSoEhSubstituidaAposPngValidoEInvalidaComMudanca() = runBlocking {
        val primeiro = criarPng("primeiro.png", Color.BLACK)
        val assinatura = AssinaturaRegistro(
            tipoAssinante = "especialista",
            caminhoImagemLocal = primeiro.absolutePath,
            nomeAssinante = "Especialista",
            confirmada = true,
            dataHoraCaptura = Instant.parse("2026-12-19T12:00:00Z"),
        )
        val rascunho = RelatorioRascunho(
            idRelatorio = UUID.randomUUID().toString(),
            idAtendimento = idAtendimento,
            motivo = MotivoAtendimento.POS_VENDA,
            descricaoConstatacoes = "Antes",
            especialistas = listOf(EspecialistaRelatorio(1, PapelEspecialistaRelatorio.RESPONSAVEL)),
            assinaturaEspecialista = assinatura,
        )
        repositorio.salvarRelatorio(rascunho).getOrThrow()
        val idOriginal = banco.assinaturaLocalDao().buscarAtual(1, idAtendimento, "especialista")!!.idAssinatura

        val invalido = File(diretorio, "invalido.png").apply { writeText("arquivo inválido") }
        val tentativa = rascunho.copy(assinaturaEspecialista = assinatura.copy(caminhoImagemLocal = invalido.absolutePath))
        assertTrue(repositorio.salvarRelatorio(tentativa).isFailure)
        assertTrue(primeiro.exists())
        assertEquals(idOriginal, banco.assinaturaLocalDao().buscarAtual(1, idAtendimento, "especialista")!!.idAssinatura)

        val editado = rascunho.copy(descricaoConstatacoes = "Depois")
        assertTrue(repositorio.salvarRelatorio(editado).isFailure)
        repositorio.salvarRascunho(editado).getOrThrow()
        val invalidada = repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!
        assertFalse(invalidada.assinaturaEspecialista.confirmada)
        assertEquals(StatusAssinaturaLocal.INVALIDADA, banco.assinaturaLocalDao().buscarAtual(1, idAtendimento, "especialista")!!.status)
        assertTrue(primeiro.exists())

        val segundo = criarPng("segundo.png", Color.BLUE)
        repositorio.salvarRelatorio(
            invalidada.copy(assinaturaEspecialista = assinatura.copy(caminhoImagemLocal = segundo.absolutePath))
        ).getOrThrow()
        val substituida = banco.assinaturaLocalDao().buscarAtual(1, idAtendimento, "especialista")!!
        assertNotEquals(idOriginal, substituida.idAssinatura)
        assertTrue(repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!.assinaturaEspecialista.confirmada)
        assertTrue(segundo.exists())
        assertFalse(primeiro.exists())
    }

    @Test
    fun assinaturaAusenteOuCorrompidaNaoImpedeRecuperarAsRespostas() = runBlocking {
        val arquivo = criarPng("cliente.png", Color.BLUE)
        val assinatura = AssinaturaRegistro(
            "cliente", arquivo.absolutePath, "Cliente", true, Instant.parse("2026-12-19T12:00:00Z")
        )
        val original = RelatorioRascunho(
            idAtendimento = idAtendimento, planoAcao = "Preservar", assinaturaCliente = assinatura,
        )
        repositorio.salvarRascunho(original).getOrThrow()
        usuarioAtual = 2
        assertTrue(repositorio.salvarRascunho(original).isFailure)
        assertNull(repositorio.recuperarRelatorio(idAtendimento).getOrThrow())
        usuarioAtual = 1
        arquivo.writeText("PNG inválido")
        val recuperado = repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!
        assertFalse(recuperado.assinaturaCliente.confirmada)
        assertEquals("Preservar", recuperado.planoAcao)
        assertTrue(arquivo.delete())
        assertFalse(repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!.assinaturaCliente.confirmada)
    }

    @Test
    fun alteracaoRealDosTiposInvalidaAsDuasAssinaturasEReenvioPreservaCapturas() = runBlocking {
        fun assinatura(tipo: String) = AssinaturaRegistro(
            tipo, criarPng("$tipo.png", Color.BLACK).absolutePath, "Assinante", true,
            Instant.parse("2026-12-19T12:00:00Z"),
        )
        val original = RelatorioRascunho(
            idRelatorio = UUID.randomUUID().toString(), idAtendimento = idAtendimento,
            motivo = MotivoAtendimento.TREINAMENTO, tiposTreinamentoIds = setOf(71, 93),
            tiposTreinamentoConfirmados = true,
            especialistas = listOf(EspecialistaRelatorio(1, PapelEspecialistaRelatorio.RESPONSAVEL)),
            assinaturaCliente = assinatura("cliente"), assinaturaEspecialista = assinatura("especialista"),
        )
        repositorio.salvarRelatorio(original).getOrThrow()
        val dao = banco.assinaturaLocalDao()
        val capturas = dao.listarPorAtendimento(1, idAtendimento)
        assertEquals(2, capturas.size)
        repositorio.salvarRelatorio(original.copy(tiposTreinamentoIds = setOf(93, 71))).getOrThrow()
        assertEquals(capturas, dao.listarPorAtendimento(1, idAtendimento))
        repositorio.salvarRascunho(original.copy(tiposTreinamentoIds = setOf(93))).getOrThrow()
        assertTrue(dao.listarPorAtendimento(1, idAtendimento).all { it.status == StatusAssinaturaLocal.INVALIDADA })
        assertTrue(repositorio.salvarRelatorio(original.copy(tiposTreinamentoIds = setOf(93))).isFailure)
        assertTrue(repositorio.salvarRascunho(original.copy(motivo = MotivoAtendimento.DUVIDAS)).isFailure)
    }

    @Test
    fun substituicaoPreservaPngAindaReferenciadoEReverteQuandoFalha() = runBlocking {
        val antigo = criarPng("antigo.png", Color.BLACK)
        val novo = criarPng("novo.png", Color.BLUE)
        val assinatura = AssinaturaRegistro(
            "cliente", antigo.absolutePath, "Cliente", true, Instant.parse("2026-12-19T12:00:00Z")
        )
        val original = RelatorioRascunho(
            idRelatorio = UUID.randomUUID().toString(), idAtendimento = idAtendimento, assinaturaCliente = assinatura,
        )
        repositorio.salvarRascunho(original).getOrThrow()
        val troca = original.copy(assinaturaCliente = assinatura.copy(caminhoImagemLocal = novo.absolutePath))
        val db = banco.openHelper.writableDatabase
        db.execSQL("""
            CREATE TRIGGER falhar_troca BEFORE INSERT ON ASSINATURA_LOCAL
            BEGIN SELECT RAISE(ABORT, 'Falha simulada'); END
        """.trimIndent())
        assertTrue(repositorio.salvarRascunho(troca).isFailure)
        assertTrue(antigo.exists())
        assertEquals(assinatura, repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!.assinaturaCliente)
        db.execSQL("DROP TRIGGER falhar_troca")
        banco.evidenciaSyncDao().inserir(EvidenciaSyncEntity(
            1, idAtendimento, UUID.randomUUID().toString(), UUID.randomUUID().toString(), "{}",
            caminhoLocal = antigo.absolutePath,
        ))
        repositorio.salvarRascunho(troca).getOrThrow()
        assertTrue(antigo.exists())
        assertEquals(novo.absolutePath, banco.assinaturaLocalDao().buscarAtual(1, idAtendimento, "cliente")!!.caminhoImagemLocal)
    }

    @Test
    fun evidenciasArquivosEFilaSaoPreservadosEExclusaoEhProtegida() = runBlocking {
        val arquivo = File(diretorio, "evidencia.pdf").apply { writeText("%PDF-1.4\n") }
        val evidencia = EvidenciaItem(
            id = UUID.randomUUID().toString(),
            etapa = EtapaEvidencia.ANEXO_EXTRA,
            tipo = TipoEvidencia.DOCUMENTO,
            origemCaptura = OrigemCapturaEvidencia.ANEXO,
            caminhoLocal = arquivo.absolutePath,
            nomeArquivo = arquivo.name,
            mimeType = "application/pdf",
            tamanhoBytes = arquivo.length(),
        )
        val operacao = SyncOperationEntity(
            idOperacao = UUID.randomUUID().toString(),
            usuarioDonoId = 1,
            entidade = "atendimento",
            id = idAtendimento,
            tipo = "atualizar",
            versaoBase = 1,
            campos = "{}",
            feitoEm = "2026-12-19T12:00:00Z",
            estado = SyncOperationStatus.PENDENTE,
            idAtendimento = idAtendimento,
        )
        banco.syncOperationDao().inserir(operacao)
        val rascunho = RelatorioRascunho(
            idRelatorio = UUID.randomUUID().toString(), idAtendimento = idAtendimento, evidencias = listOf(evidencia)
        )
        repositorio.salvarRelatorio(rascunho).getOrThrow()
        assertEquals(evidencia, repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!.evidencias.single())
        repositorio.salvarRascunho(rascunho.copy(evidencias = listOf(evidencia.copy(caminhoLocal = "")))).getOrThrow()
        assertEquals(evidencia, repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!.evidencias.single())

        repositorio.salvarRelatorio(rascunho.copy(evidencias = emptyList())).getOrThrow()
        assertTrue(repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!.evidencias.isEmpty())
        assertTrue(banco.evidenciaSyncDao().buscarPorId(1, evidencia.id) != null)
        assertTrue(arquivo.exists())
        assertEquals(operacao, banco.syncOperationDao().buscarPorId(1, operacao.idOperacao))
        assertEquals(1, banco.atendimentoDao().contarComPendenciasDeRelatorio(1, idAtendimento))
        assertEquals(0, banco.atendimentoDao().excluirSeSincronizado(1, idAtendimento))
        assertTrue(banco.atendimentoDao().buscarPorId(1, idAtendimento) != null)
    }

    @Test
    fun falhaNaEvidenciaReverteAlteracaoDoRelatorio() = runBlocking {
        val inicial = RelatorioRascunho(
            idRelatorio = UUID.randomUUID().toString(), idAtendimento = idAtendimento, descricaoConstatacoes = "Original"
        )
        repositorio.salvarRelatorio(inicial).getOrThrow()
        val idEvidencia = UUID.randomUUID().toString()
        banco.evidenciaSyncDao().inserir(
            EvidenciaSyncEntity(1, "outro-atendimento", idEvidencia, UUID.randomUUID().toString(), "{}")
        )
        val evidencia = EvidenciaItem(
            idEvidencia, EtapaEvidencia.CONSTATACAO, TipoEvidencia.FOTO,
            OrigemCapturaEvidencia.CAMERA_APP, "/arquivo", "foto.png", "image/png", 10L,
        )
        val falha = repositorio.salvarRelatorio(
            inicial.copy(descricaoConstatacoes = "Não deve gravar", evidencias = listOf(evidencia))
        )
        assertTrue(falha.isFailure)
        assertEquals("Original", repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!.descricaoConstatacoes)
    }

    @Test
    fun tiposDeTreinamentoSaoDesativadosEReativadosSemDuplicar() = runBlocking {
        val catalogo = mapOf("Manejo" to 71, "Irrigação" to 93)
        val manejo = catalogo.getValue("Manejo")
        val irrigacao = catalogo.getValue("Irrigação")
        val inicial = RelatorioRascunho(
            idRelatorio = UUID.randomUUID().toString(), idAtendimento = idAtendimento,
            motivo = MotivoAtendimento.TREINAMENTO, tiposTreinamentoIds = catalogo.values.toSet(),
            tiposTreinamentoConfirmados = true,
        )
        repositorio.salvarRelatorio(inicial).getOrThrow()
        repositorio.salvarRelatorio(inicial.copy(tiposTreinamentoIds = setOf(manejo))).getOrThrow()

        val desativados = banco.atendimentoTipoTreinamentoLocalDao().listar(1, idAtendimento)
        assertEquals(2, desativados.size)
        assertFalse(desativados.single { it.idTipoTreinamento == irrigacao }.ativo)
        assertTrue(desativados.single { it.idTipoTreinamento == irrigacao }.alteradoLocalmente)
        assertEquals(setOf(manejo), repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!.tiposTreinamentoIds)

        repositorio.salvarRelatorio(inicial).getOrThrow()
        val reativados = banco.atendimentoTipoTreinamentoLocalDao().listar(1, idAtendimento)
        assertEquals(2, reativados.size)
        assertTrue(reativados.all { it.ativo })
        assertEquals(catalogo.values.toSet(), repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!.tiposTreinamentoIds)
    }

    @Test
    fun tombstonePreservaAtendimentoComEvidenciaLegadaSemRelatorio() = runBlocking {
        val idLegado = UUID.randomUUID().toString()
        banco.atendimentoDao().salvarLocalmente(
            AtendimentoEntity(1, idLegado, null, "{}", "servidor", "sincronizado", dataCriacaoLocal = 1L)
        )
        banco.evidenciaSyncDao().inserir(
            EvidenciaSyncEntity(1, idLegado, UUID.randomUUID().toString(), UUID.randomUUID().toString(), "{}")
        )
        assertEquals(1, banco.atendimentoDao().contarComPendenciasDeRelatorio(1, idLegado))
        assertEquals(0, AtendimentoRepository(banco).aplicarRemocaoDoPull(1, idLegado))
        assertEquals(0, banco.atendimentoDao().excluirSeSincronizado(1, idLegado))
        assertTrue(banco.atendimentoDao().buscarPorId(1, idLegado) != null)
    }

    @Test
    fun alteracaoDeRelatorioSincronizadoVoltaAoEstadoLocal() = runBlocking {
        val rascunho = RelatorioRascunho(
            idRelatorio = UUID.randomUUID().toString(), idAtendimento = idAtendimento, planoAcao = "Original"
        )
        repositorio.salvarRelatorio(rascunho).getOrThrow()
        val registro = banco.relatorioLocalDao().buscarPorAtendimento(1, idAtendimento)!!
        banco.relatorioLocalDao().atualizar(registro.copy(
            statusServidor = StatusServidorRelatorio.RASCUNHO,
            statusSincronizacao = StatusSincronizacaoRelatorio.SINCRONIZADO,
            versaoBase = 3,
        ))
        repositorio.salvarRelatorio(rascunho.copy(planoAcao = "Revisado")).getOrThrow()
        val alterado = banco.relatorioLocalDao().buscarPorAtendimento(1, idAtendimento)!!
        assertEquals(StatusServidorRelatorio.RASCUNHO, alterado.statusServidor)
        assertEquals(StatusSincronizacaoRelatorio.LOCAL, alterado.statusSincronizacao)
        assertEquals(3, alterado.versaoBase)
    }

    @Test
    fun finalizadoPreservaDadosERecusaEdicaoInclusiveNoAutosave() = runBlocking {
        val inicial = RelatorioRascunho(idAtendimento = idAtendimento, planoAcao = "Original")
        repositorio.salvarRascunho(inicial).getOrThrow()
        val dao = banco.relatorioLocalDao()
        val finalizado = dao.buscarPorAtendimento(1, idAtendimento)!!.copy(
            statusServidor = StatusServidorRelatorio.FINALIZADO,
            statusSincronizacao = StatusSincronizacaoRelatorio.SINCRONIZADO,
            versaoBase = 3,
        )
        dao.atualizar(finalizado)
        val salvo = repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!
        repositorio.salvarRascunho(salvo).getOrThrow()
        assertTrue(repositorio.salvarRascunho(salvo.copy(planoAcao = "Alterado")).isFailure)
        assertTrue(repositorio.salvarRelatorio(salvo.copy(planoAcao = "Alterado")).isFailure)
        assertEquals(finalizado, dao.buscarPorAtendimento(1, idAtendimento))
    }

    @Test
    fun falhaDeLeituraImpedeSobreposicaoMesmoComUuidIgualOuVazio() = runBlocking {
        val original = RelatorioRascunho(idAtendimento = idAtendimento, descricaoConstatacoes = "Preservar")
        repositorio.salvarRascunho(original).getOrThrow()
        val dao = banco.relatorioLocalDao()
        val registro = dao.buscarPorAtendimento(1, idAtendimento)!!
        val ilegivel = registro.copy(dadosJson = "{")
        dao.atualizar(ilegivel)
        assertTrue(repositorio.recuperarRelatorio(idAtendimento).isFailure)
        for (id in listOf("", registro.idRelatorio, UUID.randomUUID().toString())) {
            val tentativa = original.copy(idRelatorio = id, descricaoConstatacoes = "Sobrescrita")
            assertTrue(repositorio.salvarRelatorio(tentativa).isFailure)
            assertTrue(repositorio.salvarRascunho(tentativa).isFailure)
            assertEquals(ilegivel, dao.buscarPorAtendimento(1, idAtendimento))
        }
        dao.atualizar(registro)
        val recuperado = repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!
        repositorio.salvarRelatorio(recuperado.copy(descricaoConstatacoes = "Revisado")).getOrThrow()
        assertEquals(registro.idRelatorio, dao.buscarPorAtendimento(1, idAtendimento)!!.idRelatorio)
    }

    @Test
    fun telaComRevisaoAntigaNaoSobrescreveOutraMesmoComRelogioIgual() = runBlocking {
        val primeira = RelatorioRepositorioImpl(banco, { 1 }, diretorio) { 50L }
        val segunda = RelatorioRepositorioImpl(banco, { 1 }, diretorio) { 50L }
        primeira.salvarRascunho(RelatorioRascunho(idAtendimento = idAtendimento)).getOrThrow()
        val antigo = segunda.recuperarRelatorio(idAtendimento).getOrThrow()!!
        primeira.salvarRascunho(antigo.copy(planoAcao = "Mais recente")).getOrThrow()
        assertTrue(segunda.salvarRelatorio(antigo.copy(planoAcao = "Antigo")).isFailure)
        assertEquals("Mais recente", primeira.recuperarRelatorio(idAtendimento).getOrThrow()!!.planoAcao)
    }

    @Test
    fun trocaDeUsuarioDuranteTransacaoReverteTodasAsGravacoes() = runBlocking {
        val repo = RelatorioRepositorioImpl(banco, { usuarioAtual }, diretorio) {
            usuarioAtual = 2
            100L
        }
        val rascunho = RelatorioRascunho(
            idAtendimento = idAtendimento, motivo = MotivoAtendimento.TREINAMENTO,
            tiposTreinamentoIds = setOf(71),
        )
        assertTrue(repo.salvarRascunho(rascunho).isFailure)
        for (dono in listOf(1, 2)) {
            assertNull(banco.relatorioLocalDao().buscarPorAtendimento(dono, idAtendimento))
            assertTrue(banco.atendimentoTipoTreinamentoLocalDao().listar(dono, idAtendimento).isEmpty())
        }
    }

    @Test
    fun tiposSemRelatorioChegamAoViewModelSemCriarRascunhoNaLeitura() = runBlocking {
        val dao = banco.atendimentoTipoTreinamentoLocalDao()
        dao.inserir(AtendimentoTipoTreinamentoLocalEntity(1, idAtendimento, 71, true, false, 1L))
        dao.inserir(AtendimentoTipoTreinamentoLocalEntity(1, idAtendimento, 72, false, false, 1L))
        dao.inserir(AtendimentoTipoTreinamentoLocalEntity(2, idAtendimento, 99, true, false, 1L))
        val atendimento = AtendimentoRepository(banco, usuarioDonoIdAtual = { usuarioAtual })
        assertNull(repositorio.recuperarRelatorio(idAtendimento).getOrThrow())
        assertEquals(listOf(71), atendimento.tiposTreinamentoDaAbertura(1, idAtendimento))
        assertNull(banco.relatorioLocalDao().buscarPorAtendimento(1, idAtendimento))

        val escopo = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val vm = RelatorioViewModel(repositorio, escopo)
            vm.iniciarRelatorio("", idAtendimento, "OS-1", "", "treinamento")
            vm.carregarRascunhoExistente(idAtendimento) {
                atendimento.tiposTreinamentoDaAbertura(1, idAtendimento)
            }.join()
            assertEquals(setOf(71), vm.uiState.value.rascunho.tiposTreinamentoIds)
            assertFalse(vm.uiState.value.rascunho.tiposTreinamentoConfirmados)
            vm.confirmarTiposTreinamento()
            vm.salvarRascunho()
            withTimeout(5000) {
                while (banco.relatorioLocalDao().buscarPorAtendimento(1, idAtendimento) == null) delay(10)
            }
            assertTrue(repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!.tiposTreinamentoConfirmados)
            assertFalse(dao.listar(1, idAtendimento).first().alteradoLocalmente)
        } finally {
            escopo.cancel()
        }
    }

    @Test
    fun viewModelNaoConfirmaSalvamentoFinalDepoisDeFalhaNaLeituraReal() = runBlocking {
        val dao = banco.relatorioLocalDao()
        repositorio.salvarRascunho(RelatorioRascunho(idAtendimento = idAtendimento)).getOrThrow()
        val ilegivel = dao.buscarPorAtendimento(1, idAtendimento)!!.copy(dadosJson = "{")
        dao.atualizar(ilegivel)
        val escopo = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val vm = RelatorioViewModel(repositorio, escopo)
            vm.definirUsuario(UsuarioDoRelatorio(1, "Técnico", true), 1)
            vm.iniciarRelatorio("", idAtendimento, "OS-1", "2026-12-19", "treinamento")
            vm.carregarRascunhoExistente(idAtendimento).join()
            assertTrue(vm.uiState.value.salvamentoAutomaticoBloqueado)
            vm.definirOpcoesTipoTreinamento(listOf(OpcaoTipoTreinamento(71, "Manejo")))
            vm.alternarTipoTreinamento(71)
            vm.atualizarLocalTreinamento("Fazenda")
            vm.atualizarQtdPessoasTreinadas("8")
            vm.atualizarConclusaoVisita("Concluído")
            val foto = criarPng("geral.png", Color.BLACK)
            vm.adicionarEvidencia(EvidenciaItem(
                UUID.randomUUID().toString(), EtapaEvidencia.GERAL, TipoEvidencia.FOTO,
                OrigemCapturaEvidencia.CAMERA_APP, foto.absolutePath, foto.name, "image/png", foto.length(),
            ))
            vm.confirmarAssinaturaEspecialista(criarPng("esp.png", Color.BLUE).absolutePath, "Técnico")
            vm.confirmarAssinaturaCliente(criarPng("cli.png", Color.BLACK).absolutePath, "Cliente")
            vm.salvarRelatorio()
            withTimeout(5000) { while (vm.uiState.value.salvando) delay(10) }
            assertFalse(vm.uiState.value.salvoComSucesso)
            val erro = vm.uiState.value.mensagemErro.orEmpty()
            assertTrue(erro, erro.contains("Recupere o rascunho"))
            assertEquals(ilegivel, dao.buscarPorAtendimento(1, idAtendimento))
            assertTrue(banco.assinaturaLocalDao().listarPorAtendimento(1, idAtendimento).isEmpty())
            assertTrue(banco.evidenciaSyncDao().listarPorAtendimento(1, idAtendimento).isEmpty())
        } finally {
            escopo.cancel()
        }
    }

    @Test
    fun pullPreservaPendenciasERemoveSomenteCopiaIntegralmenteSincronizada() = runBlocking {
        val atendimento = AtendimentoRepository(banco)
        val dao = banco.atendimentoDao()
        val remoto = dao.buscarPorId(1, idAtendimento)!!.copy(statusLocal = "sincronizado", versaoBase = 1)
        dao.atualizarLocalmente(remoto)
        val original = RelatorioRascunho(
            idAtendimento = idAtendimento, motivo = MotivoAtendimento.TREINAMENTO,
            tiposTreinamentoIds = setOf(71), planoAcao = "Rascunho local",
            especialistas = listOf(EspecialistaRelatorio(1, PapelEspecialistaRelatorio.RESPONSAVEL)),
        )
        repositorio.salvarRascunho(original).getOrThrow()
        val relatorioDao = banco.relatorioLocalDao()
        val registro = relatorioDao.buscarPorAtendimento(1, idAtendimento)!!
        atendimento.aplicarPaginaCompletaDoPull(1, listOf(remoto.copy(versaoBase = 2)), emptyList(), emptyList())
        assertEquals(2, dao.buscarPorId(1, idAtendimento)!!.versaoBase)
        assertEquals(registro, relatorioDao.buscarPorAtendimento(1, idAtendimento))
        assertEquals(0, atendimento.aplicarRemocaoDoPull(1, idAtendimento))
        val sincronizado = registro.copy(statusSincronizacao = StatusSincronizacaoRelatorio.SINCRONIZADO)
        relatorioDao.atualizar(sincronizado)
        val tipos = banco.atendimentoTipoTreinamentoLocalDao()
        val tipo = tipos.listar(1, idAtendimento).single()
        tipos.atualizar(tipo.copy(ativo = false))
        assertEquals(0, atendimento.reconciliarResincronizacaoCompleta(1, emptySet()))
        tipos.atualizar(tipo.copy(alteradoLocalmente = false))
        relatorioDao.atualizar(sincronizado.copy(statusSincronizacao = StatusSincronizacaoRelatorio.CONFLITO))
        assertEquals(0, atendimento.aplicarRemocaoDoPull(1, idAtendimento))
        relatorioDao.atualizar(sincronizado)
        val evidencia = EvidenciaSyncEntity(
            1, idAtendimento, UUID.randomUUID().toString(), UUID.randomUUID().toString(), "{}",
            registroConfirmadoNoServidor = true, registroServidorJson = "{}",
        )
        banco.evidenciaSyncDao().inserir(evidencia)
        assertEquals(0, atendimento.aplicarRemocaoDoPull(1, idAtendimento))
        banco.evidenciaSyncDao().atualizarStatusUpload(1, evidencia.idEvidencia, EvidenciaUploadStatus.ENVIADO)
        val db = banco.openHelper.writableDatabase
        db.execSQL("""
            CREATE TRIGGER falhar_exclusao BEFORE DELETE ON ATENDIMENTO_LOCAL
            BEGIN SELECT RAISE(ABORT, 'Falha simulada'); END
        """.trimIndent())
        assertTrue(runCatching { atendimento.aplicarRemocaoDoPull(1, idAtendimento) }.isFailure)
        assertEquals(sincronizado, relatorioDao.buscarPorAtendimento(1, idAtendimento))
        assertEquals(1, tipos.listar(1, idAtendimento).size)
        assertEquals(1, banco.relatorioEspecialistaLocalDao().listarDoRelatorio(1, registro.idRelatorio).size)
        assertEquals(1, banco.evidenciaSyncDao().listarPorAtendimento(1, idAtendimento).size)
        db.execSQL("DROP TRIGGER falhar_exclusao")
        assertEquals(1, atendimento.reconciliarResincronizacaoCompleta(1, emptySet()))
        assertNull(dao.buscarPorId(1, idAtendimento))
        assertNull(relatorioDao.buscarPorAtendimento(1, idAtendimento))
        assertTrue(banco.relatorioEspecialistaLocalDao().listarDoRelatorio(1, registro.idRelatorio).isEmpty())
        assertTrue(tipos.listar(1, idAtendimento).isEmpty())
        assertNull(banco.evidenciaSyncDao().buscarPorId(1, evidencia.idEvidencia))
        assertTrue(dao.buscarPorId(2, idAtendimento) != null)
        assertEquals(0, atendimento.aplicarRemocaoDoPull(1, idAtendimento))
    }

    @Test
    fun relatorioContinuaSalvoAposFecharEReabrirBanco() = runBlocking {
        val contexto = ApplicationProvider.getApplicationContext<Context>()
        val nomeBanco = "relatorio-teste-${UUID.randomUUID()}.db"
        fun abrir() = Room.databaseBuilder(contexto, NetafimDatabase::class.java, nomeBanco).build()
        var bancoDisco = abrir()
        try {
            bancoDisco.atendimentoDao().salvarLocalmente(
                AtendimentoEntity(1, idAtendimento, null, "{}", "local", "pendente_envio", dataCriacaoLocal = 1L)
            )
            var repo = RelatorioRepositorioImpl(bancoDisco, { 1 }, diretorio)
            val foto = criarPng("foto.png", Color.BLUE)
            val evidencia = EvidenciaItem(
                UUID.randomUUID().toString(), EtapaEvidencia.GERAL, TipoEvidencia.FOTO,
                OrigemCapturaEvidencia.CAMERA_APP, foto.absolutePath, foto.name, "image/png", foto.length(),
            )
            val assinatura = AssinaturaRegistro(
                "cliente", criarPng("cliente.png", Color.BLACK).absolutePath, "Cliente", true,
                Instant.parse("2026-12-19T12:00:00Z"),
            )
            repo.salvarRascunho(RelatorioRascunho(
                idAtendimento = idAtendimento, numeroOs = "OS-local", dataConclusao = "2026-12-19",
                motivo = MotivoAtendimento.TREINAMENTO, tiposTreinamentoIds = setOf(71, 93),
                tiposTreinamentoConfirmados = true, localTreinamento = "Fazenda", qtdPessoasTreinadas = "8",
                evidencias = listOf(evidencia), assinaturaCliente = assinatura,
                planoAcao = "Revisar instalação",
            )).getOrThrow()
            val id = repo.recuperarRelatorio(idAtendimento).getOrThrow()!!.idRelatorio
            bancoDisco.close()
            bancoDisco = abrir()
            repo = RelatorioRepositorioImpl(bancoDisco, { 1 }, diretorio)
            val recuperado = repo.recuperarRelatorio(idAtendimento).getOrThrow()!!
            assertEquals(id, recuperado.idRelatorio)
            assertEquals("OS-local", recuperado.numeroOs)
            assertEquals("2026-12-19", recuperado.dataConclusao)
            assertEquals("Revisar instalação", recuperado.planoAcao)
            assertEquals(setOf(71, 93), recuperado.tiposTreinamentoIds)
            assertTrue(recuperado.tiposTreinamentoConfirmados)
            assertEquals("Fazenda", recuperado.localTreinamento)
            assertEquals("8", recuperado.qtdPessoasTreinadas)
            assertEquals(evidencia, recuperado.evidencias.single())
            assertEquals(assinatura, recuperado.assinaturaCliente)
        } finally {
            bancoDisco.close()
            contexto.deleteDatabase(nomeBanco)
        }
    }

    private fun criarPng(nome: String, cor: Int): File {
        val arquivo = File(diretorio, nome)
        val bitmap = Bitmap.createBitmap(20, 20, Bitmap.Config.ARGB_8888).apply { eraseColor(cor) }
        arquivo.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        bitmap.recycle()
        return arquivo
    }
}
