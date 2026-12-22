package com.example.netafim

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.netafim.data.local.AtendimentoEntity
import com.example.netafim.data.local.EvidenciaSyncEntity
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.local.StatusAssinaturaLocal
import com.example.netafim.data.local.StatusServidorRelatorio
import com.example.netafim.data.local.StatusSincronizacaoRelatorio
import com.example.netafim.data.repository.RelatorioRepositorioImpl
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
            idAtendimento = idAtendimento,
            motivo = MotivoAtendimento.POS_VENDA,
            descricaoConstatacoes = "Antes",
            assinaturaEspecialista = assinatura,
        )
        repositorio.salvarRelatorio(rascunho).getOrThrow()
        val idOriginal = banco.assinaturaLocalDao().buscarAtual(1, idAtendimento, "especialista")!!.idAssinatura

        val invalido = File(diretorio, "invalido.png").apply { writeText("arquivo inválido") }
        val tentativa = rascunho.copy(assinaturaEspecialista = assinatura.copy(caminhoImagemLocal = invalido.absolutePath))
        assertTrue(repositorio.salvarRelatorio(tentativa).isFailure)
        assertTrue(primeiro.exists())
        assertEquals(idOriginal, banco.assinaturaLocalDao().buscarAtual(1, idAtendimento, "especialista")!!.idAssinatura)

        repositorio.salvarRelatorio(rascunho.copy(descricaoConstatacoes = "Depois")).getOrThrow()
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
        val rascunho = RelatorioRascunho(idAtendimento = idAtendimento, evidencias = listOf(evidencia))
        repositorio.salvarRelatorio(rascunho).getOrThrow()
        assertEquals(evidencia, repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!.evidencias.single())

        repositorio.salvarRelatorio(rascunho.copy(evidencias = emptyList())).getOrThrow()
        assertTrue(repositorio.recuperarRelatorio(idAtendimento).getOrThrow()!!.evidencias.isEmpty())
        assertTrue(banco.evidenciaSyncDao().buscarPorId(1, evidencia.id) != null)
        assertTrue(arquivo.exists())
        assertEquals(operacao, banco.syncOperationDao().buscarPorId(1, operacao.idOperacao))
        assertEquals(0, banco.atendimentoDao().excluirPorId(1, idAtendimento))
        assertEquals(0, banco.atendimentoDao().excluirSeSincronizado(1, idAtendimento))
        assertTrue(banco.atendimentoDao().buscarPorId(1, idAtendimento) != null)
    }

    @Test
    fun falhaNaEvidenciaReverteAlteracaoDoRelatorio() = runBlocking {
        val inicial = RelatorioRascunho(idAtendimento = idAtendimento, descricaoConstatacoes = "Original")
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
        val inicial = RelatorioRascunho(idAtendimento = idAtendimento, tiposTreinamentoIds = catalogo.values.toSet())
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
        assertEquals(1, banco.atendimentoDao().contarComDadosDeRelatorio(1, idLegado))
        assertEquals(0, banco.atendimentoDao().excluirSeSincronizado(1, idLegado))
        assertEquals(0, banco.atendimentoDao().excluirPorId(1, idLegado))
        assertTrue(banco.atendimentoDao().buscarPorId(1, idLegado) != null)
    }

    @Test
    fun alteracaoDeRelatorioSincronizadoVoltaAoEstadoLocal() = runBlocking {
        val rascunho = RelatorioRascunho(idAtendimento = idAtendimento, planoAcao = "Original")
        repositorio.salvarRelatorio(rascunho).getOrThrow()
        val registro = banco.relatorioLocalDao().buscarPorAtendimento(1, idAtendimento)!!
        banco.relatorioLocalDao().atualizar(registro.copy(
            statusServidor = StatusServidorRelatorio.FINALIZADO,
            statusSincronizacao = StatusSincronizacaoRelatorio.SINCRONIZADO,
            versaoBase = 3,
        ))
        repositorio.salvarRelatorio(rascunho.copy(planoAcao = "Revisado")).getOrThrow()
        val alterado = banco.relatorioLocalDao().buscarPorAtendimento(1, idAtendimento)!!
        assertEquals(StatusServidorRelatorio.FINALIZADO, alterado.statusServidor)
        assertEquals(StatusSincronizacaoRelatorio.LOCAL, alterado.statusSincronizacao)
        assertEquals(3, alterado.versaoBase)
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
            repo.salvarRelatorio(RelatorioRascunho(
                idAtendimento = idAtendimento, numeroOs = "OS-local", dataConclusao = "2026-12-19",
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
