package com.example.netafim

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.netafim.data.local.EvidenciaSyncEntity
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.repository.EvidenciaSyncRepository
import com.example.netafim.data.sync.EvidenciaUploadStatus
import com.example.netafim.data.sync.SyncEntityType
import com.example.netafim.data.sync.SyncOperationEntity
import com.example.netafim.data.sync.SyncOperationStatus
import com.example.netafim.data.sync.SyncOperationType
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class EvidenciaSyncRepositoryTest {

    private lateinit var banco: NetafimDatabase
    private lateinit var repositorio: EvidenciaSyncRepository
    private lateinit var contexto: Context

    private val usuarioA = 11
    private val usuarioB = 22
    private val atendimento = "atendimento-relatorio-1"

    @Before
    fun abrirBanco() {
        contexto = ApplicationProvider.getApplicationContext()
        banco = Room.inMemoryDatabaseBuilder(
            contexto,
            NetafimDatabase::class.java
        ).allowMainThreadQueries().build()
        repositorio = EvidenciaSyncRepository(banco)
    }

    private suspend fun registrarEvidencia(
        idEvidencia: String,
        usuarioDonoId: Int = usuarioA,
        idAtendimento: String = atendimento
    ): SyncOperationEntity {
        val operacao = SyncOperationEntity(
            idOperacao = "op-registro-$usuarioDonoId-$idEvidencia",
            usuarioDonoId = usuarioDonoId,
            entidade = SyncEntityType.EVIDENCIA,
            id = idEvidencia,
            tipo = SyncOperationType.CRIAR,
            versaoBase = null,
            campos = """{"id_evidencia":"$idEvidencia"}""",
            feitoEm = "2026-12-02T12:00:00Z",
            estado = SyncOperationStatus.PENDENTE,
            idAtendimento = idAtendimento
        )
        repositorio.registrarLocalmente(
            evidencia = EvidenciaSyncEntity(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = idAtendimento,
                idEvidencia = idEvidencia,
                idOperacaoRegistro = operacao.idOperacao,
                metadadosJson = operacao.campos
            ),
            operacaoRegistro = operacao
        )
        return operacao
    }

    private suspend fun agendarFinalizacao(
        usuarioDonoId: Int = usuarioA,
        idAtendimento: String = atendimento
    ): SyncOperationEntity {
        val operacao = SyncOperationEntity(
            idOperacao = "op-finalizar-$usuarioDonoId-$idAtendimento",
            usuarioDonoId = usuarioDonoId,
            entidade = SyncEntityType.RELATORIO,
            id = "relatorio-$idAtendimento",
            tipo = SyncOperationType.FINALIZAR_RELATORIO,
            versaoBase = null,
            campos = "{}",
            feitoEm = "2026-12-02T12:01:00Z",
            estado = SyncOperationStatus.PENDENTE,
            idAtendimento = idAtendimento
        )
        repositorio.agendarFinalizacaoRelatorio(operacao)
        return operacao
    }

    private suspend fun confirmar(operacao: SyncOperationEntity) {
        assertTrue(
            repositorio.confirmarRegistroNoServidor(
                usuarioDonoId = operacao.usuarioDonoId,
                idOperacaoRegistro = operacao.idOperacao,
                idEvidenciaConfirmado = operacao.id,
                registroServidorJson = """{"id_evidencia":"${operacao.id}"}"""
            )
        )
    }

    @Test
    fun finalizacaoAguardaConfirmacaoDeTodosOsMetadados() = runBlocking {
        val primeira = registrarEvidencia("evidencia-1")
        val segunda = registrarEvidencia("evidencia-2")
        val finalizacao = agendarFinalizacao()

        // A fila envia uma evidência por vez e oculta a finalização até confirmar todas.
        assertEquals(
            listOf(primeira.idOperacao),
            banco.syncOperationDao().listarPorEstado(
                usuarioA,
                SyncOperationStatus.PENDENTE
            ).map { it.idOperacao }
        )
        assertFalse(repositorio.podeFinalizarRelatorio(usuarioA, atendimento))

        confirmar(primeira)
        assertEquals(
            listOf(segunda.idOperacao),
            banco.syncOperationDao().listarPorEstado(
                usuarioA,
                SyncOperationStatus.PENDENTE
            ).map { it.idOperacao }
        )
        assertFalse(repositorio.podeFinalizarRelatorio(usuarioA, atendimento))

        confirmar(segunda)
        assertTrue(repositorio.podeFinalizarRelatorio(usuarioA, atendimento))
        assertEquals(
            listOf(finalizacao.idOperacao),
            banco.syncOperationDao().listarPorEstado(
                usuarioA,
                SyncOperationStatus.PENDENTE
            ).map { it.idOperacao }
        )
    }

    @Test
    fun rejeicaoMantemEvidenciaELiberaNenhumaOperacaoSeguinte() = runBlocking {
        val primeira = registrarEvidencia("evidencia-rejeitada")
        val seguinte = registrarEvidencia("evidencia-seguinte")
        agendarFinalizacao()

        assertTrue(
            repositorio.registrarFalhaRegistroMetadados(
                usuarioDonoId = usuarioA,
                idOperacaoRegistro = primeira.idOperacao,
                novoEstado = SyncOperationStatus.REJEITADA
            )
        )

        assertTrue(
            repositorio.obterEvidenciasDoAtendimento(usuarioA, atendimento)
                .any { it.idEvidencia == primeira.id && !it.registroConfirmadoNoServidor }
        )
        assertEquals(
            SyncOperationStatus.REJEITADA,
            banco.syncOperationDao().buscarPorId(usuarioA, primeira.idOperacao)?.estado
        )
        assertEquals(
            emptyList<String>(),
            banco.syncOperationDao().listarPorEstado(
                usuarioA,
                SyncOperationStatus.PENDENTE
            ).map { it.idOperacao }
        )
        assertFalse(repositorio.podeFinalizarRelatorio(usuarioA, atendimento))
        assertEquals(SyncOperationStatus.PENDENTE, banco.syncOperationDao().buscarPorId(usuarioA, seguinte.idOperacao)?.estado)
    }

    @Test
    fun statusEContagemDoUploadNaoBloqueiamNemMudamComFinalizacao() = runBlocking {
        val pendente = registrarEvidencia("evidencia-upload-pendente")
        val processando = registrarEvidencia("evidencia-upload-processando")
        val comFalha = registrarEvidencia("evidencia-upload-erro")
        listOf(pendente, processando, comFalha).forEach { confirmar(it) }

        assertTrue(repositorio.iniciarUpload(usuarioA, processando.id))
        assertTrue(repositorio.iniciarUpload(usuarioA, comFalha.id))
        assertTrue(
            repositorio.atualizarStatusUpload(
                usuarioA,
                comFalha.id,
                EvidenciaUploadStatus.ERRO
            )
        )

        val finalizacao = agendarFinalizacao()
        assertEquals(
            listOf(finalizacao.idOperacao),
            banco.syncOperationDao().listarPorEstado(
                usuarioA,
                SyncOperationStatus.PENDENTE
            ).map { it.idOperacao }
        )
        assertTrue(repositorio.confirmarFinalizacaoRelatorio(usuarioA, finalizacao.idOperacao))

        val evidencias = repositorio.obterEvidenciasDoAtendimento(usuarioA, atendimento)
            .associateBy { it.idEvidencia }
        assertEquals(EvidenciaUploadStatus.PENDENTE, evidencias[pendente.id]?.statusUpload)
        assertEquals(0, evidencias[pendente.id]?.tentativasUpload)
        assertEquals(EvidenciaUploadStatus.EM_PROCESSAMENTO, evidencias[processando.id]?.statusUpload)
        assertEquals(1, evidencias[processando.id]?.tentativasUpload)
        assertEquals(EvidenciaUploadStatus.ERRO, evidencias[comFalha.id]?.statusUpload)
        assertEquals(1, evidencias[comFalha.id]?.tentativasUpload)
    }

    @Test
    fun respostaComIdDiferenteNaoConfirmaNemRemoveOperacao() = runBlocking {
        val evidencia = registrarEvidencia("evidencia-original")

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repositorio.confirmarRegistroNoServidor(
                    usuarioDonoId = usuarioA,
                    idOperacaoRegistro = evidencia.idOperacao,
                    idEvidenciaConfirmado = "evidencia-diferente",
                    registroServidorJson = """{"id_evidencia":"evidencia-diferente"}"""
                )
            }
        }

        assertFalse(
            repositorio.obterEvidenciasDoAtendimento(usuarioA, atendimento)
                .single().registroConfirmadoNoServidor
        )
        assertEquals(
            SyncOperationStatus.PENDENTE,
            banco.syncOperationDao().buscarPorId(usuarioA, evidencia.idOperacao)?.estado
        )
    }

    @Test
    fun isolamentoPorUsuarioImpedeConfirmacaoCruzarAtendimentos() = runBlocking {
        val evidenceA = registrarEvidencia("evidencia-compartilhada", usuarioA)
        val evidenceB = registrarEvidencia("evidencia-compartilhada", usuarioB)
        val finalizacaoA = agendarFinalizacao(usuarioA)
        agendarFinalizacao(usuarioB)

        confirmar(evidenceA)

        assertEquals(
            listOf(finalizacaoA.idOperacao),
            banco.syncOperationDao().listarPorEstado(
                usuarioA,
                SyncOperationStatus.PENDENTE
            ).map { it.idOperacao }
        )
        assertEquals(
            listOf(evidenceB.idOperacao),
            banco.syncOperationDao().listarPorEstado(
                usuarioB,
                SyncOperationStatus.PENDENTE
            ).map { it.idOperacao }
        )
        assertFalse(repositorio.podeFinalizarRelatorio(usuarioB, atendimento))
    }

    @After
    fun fecharBanco() {
        banco.close()
    }
}
