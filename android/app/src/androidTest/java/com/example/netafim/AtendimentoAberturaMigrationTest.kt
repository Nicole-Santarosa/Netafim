package com.example.netafim

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.sync.SyncOperationStatus
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import kotlinx.coroutines.runBlocking

@RunWith(AndroidJUnit4::class)
class AtendimentoAberturaMigrationTest {
    private val nomeBanco = "abertura_migration_test"
    private lateinit var contexto: Context
    private lateinit var database: NetafimDatabase

    @Before
    fun configurar() {
        contexto = ApplicationProvider.getApplicationContext()
        contexto.deleteDatabase(nomeBanco)
    }

    @After
    fun finalizar() {
        if (::database.isInitialized) database.close()
        contexto.deleteDatabase(nomeBanco)
    }

    @Test
    fun migraClassificaPendenciasPreservandoOperacaoAtendimentoEPayload() = runBlocking {
        criarBancoVersaoSete()
        val sqlite = abrirBancoAntigo()

        val payloadCompativel = """{"id_atendimento":"a-compativel","motivo":"treinamento","necessidade":"Treinamento agronômico para manejo da cultura"}"""
        val payloadSemDescricao = """{"id_atendimento":"a-sem-descricao","motivo":"entrega_tecnica"}"""
        val payloadPosVendaSemProblema = """{"id_atendimento":"a-pos-venda","motivo":"pos_venda","descricao_problema":"Vazamento"}"""
        val payloadDigitalSemDescricaoNemProblema = """{"id_atendimento":"a-digital","motivo":"digital_farming"}"""
        val payloadProblemaNaoObrigatorio = """{"id_atendimento":"a-treinamento","motivo":"treinamento","necessidade":"Treinamento de operação do sistema de irrigação"}"""
        val payloadDuvidasSemDescricao = """{"id_atendimento":"a-duvidas","motivo":"duvidas"}"""
        val payloadInterrompido = """{"id_atendimento":"a-interrompido","motivo":"digital_farming","descricao_problema":"Falha"}"""
        val payloadMotivoNaoPermitido = """{"id_atendimento":"a-motivo-invalido","motivo":"programacao_feiras"}"""
        val payloadOperacaoAlheia = """{"id_atendimento":"a-alheio","motivo":"pos_venda"}"""

        listOf(
            "a-compativel", "a-sem-descricao", "a-pos-venda", "a-digital",
            "a-treinamento", "a-duvidas", "a-interrompido", "a-motivo-invalido",
            "a-json-invalido", "a-alheio",
        ).forEach { inserirAtendimento(sqlite, it) }
        inserirOperacao(sqlite, "op-compativel", "a-compativel", payloadCompativel)
        inserirOperacao(sqlite, "op-sem-descricao", "a-sem-descricao", payloadSemDescricao)
        inserirOperacao(sqlite, "op-pos-venda", "a-pos-venda", payloadPosVendaSemProblema)
        inserirOperacao(sqlite, "op-digital", "a-digital", payloadDigitalSemDescricaoNemProblema)
        inserirOperacao(sqlite, "op-treinamento", "a-treinamento", payloadProblemaNaoObrigatorio)
        inserirOperacao(sqlite, "op-duvidas", "a-duvidas", payloadDuvidasSemDescricao)
        inserirOperacao(sqlite, "op-motivo-invalido", "a-motivo-invalido", payloadMotivoNaoPermitido)
        inserirOperacao(sqlite, "op-json-invalido", "a-json-invalido", "{invalido")
        inserirOperacao(
            sqlite,
            "op-interrompido",
            "a-interrompido",
            payloadInterrompido,
            estado = SyncOperationStatus.EM_PROCESSAMENTO,
        )
        inserirOperacao(
            sqlite,
            "op-alheio",
            "a-alheio",
            payloadOperacaoAlheia,
            entidade = "relatorio",
        )
        sqlite.close()

        database = Room.databaseBuilder(contexto, NetafimDatabase::class.java, nomeBanco)
            .allowMainThreadQueries()
            .addMigrations(NetafimDatabase.MIGRATION_7_8, NetafimDatabase.MIGRATION_8_9)
            .addCallback(NetafimDatabase.RECUPERAR_OPERACOES_EM_PROCESSAMENTO)
            .build()
        val db = database.openHelper.writableDatabase

        assertEquals(9, db.version)
        assertOperacaoPreservada("op-compativel", payloadCompativel, SyncOperationStatus.PENDENTE)
        assertOperacaoPreservada("op-treinamento", payloadProblemaNaoObrigatorio, SyncOperationStatus.PENDENTE)
        assertOperacaoPreservada("op-alheio", payloadOperacaoAlheia, SyncOperationStatus.PENDENTE)
        assertOperacaoComErro("op-sem-descricao", payloadSemDescricao, "necessidade")
        assertOperacaoComErro("op-pos-venda", payloadPosVendaSemProblema, "problemas")
        assertOperacaoComErro("op-duvidas", payloadDuvidasSemDescricao, "descricao_problema")
        assertOperacaoComErro("op-motivo-invalido", payloadMotivoNaoPermitido, "motivo")
        assertOperacaoComErro("op-json-invalido", "{invalido", "payload")
        assertOperacaoComErro(
            "op-digital",
            payloadDigitalSemDescricaoNemProblema,
            "descricao_problema",
            "problemas",
        )
        // A migração classifica antes do callback de recuperação, impedindo que o retry reative esta operação.
        assertOperacaoComErro("op-interrompido", payloadInterrompido, "problemas")

        db.query("SELECT COUNT(*) FROM ATENDIMENTO_LOCAL").use {
            assertTrue(it.moveToFirst())
            assertEquals(10, it.getInt(0))
        }
        db.query(
            "SELECT dadosJson FROM ATENDIMENTO_LOCAL WHERE idAtendimento = 'a-digital'"
        ).use {
            assertTrue(it.moveToFirst())
            assertEquals("{}", it.getString(0))
        }
        assertEquals(10, database.syncOperationDao().contarOperacoes(77))

        val diagnosticoAntes = buscarDiagnostico("op-digital")
        val dataErroAntes = buscarDataErro("op-digital")
        NetafimDatabase.MIGRATION_7_8.migrate(db)
        assertEquals(diagnosticoAntes, buscarDiagnostico("op-digital"))
        assertEquals(dataErroAntes, buscarDataErro("op-digital"))
        assertEquals(10, database.syncOperationDao().contarOperacoes(77))
    }

    @Test
    fun callbackRecuperaOperacaoCompativelMasNaoClassificaOutrasOperacoes() = runBlocking {
        criarBancoVersaoSete()
        val sqlite = abrirBancoAntigo()
        val payloadCompativel = """{"id_atendimento":"a-recuperavel","motivo":"duvidas","descricao_problema":"Dúvida"}"""
        inserirAtendimento(sqlite, "a-recuperavel")
        inserirOperacao(
            sqlite,
            "op-recuperavel",
            "a-recuperavel",
            payloadCompativel,
            estado = SyncOperationStatus.EM_PROCESSAMENTO,
        )
        sqlite.close()

        database = Room.databaseBuilder(contexto, NetafimDatabase::class.java, nomeBanco)
            .allowMainThreadQueries()
            .addMigrations(NetafimDatabase.MIGRATION_7_8, NetafimDatabase.MIGRATION_8_9)
            .addCallback(NetafimDatabase.RECUPERAR_OPERACOES_EM_PROCESSAMENTO)
            .build()

        val operacao = database.syncOperationDao().buscarPorId(77, "op-recuperavel")!!
        assertEquals(payloadCompativel, operacao.campos)
        assertEquals(SyncOperationStatus.PENDENTE, operacao.estado)
        assertTrue(database.syncOperationDao().listarPorEstado(77, SyncOperationStatus.PENDENTE).isNotEmpty())
    }

    private suspend fun assertOperacaoPreservada(idOperacao: String, payload: String, estado: String) {
        val operacao = database.syncOperationDao().buscarPorId(77, idOperacao)!!
        assertEquals(idOperacao, operacao.idOperacao)
        assertEquals(77, operacao.usuarioDonoId)
        assertEquals(payload, operacao.campos)
        assertEquals(2, operacao.tentativas)
        assertEquals(estado, operacao.estado)
        assertEquals(idAtendimentoDaOperacao(idOperacao), operacao.idAtendimento)
        assertEquals(null, operacao.codigoErro)
    }

    private suspend fun assertOperacaoComErro(idOperacao: String, payload: String, vararg campos: String) {
        val operacao = database.syncOperationDao().buscarPorId(77, idOperacao)!!
        assertEquals(idOperacao, operacao.idOperacao)
        assertEquals(77, operacao.usuarioDonoId)
        assertEquals(payload, operacao.campos)
        assertEquals(2, operacao.tentativas)
        assertEquals(SyncOperationStatus.ERRO, operacao.estado)
        assertEquals(idAtendimentoDaOperacao(idOperacao), operacao.idAtendimento)
        assertEquals("abertura_incompativel", operacao.codigoErro)
        assertNotNull(operacao.mensagemErro)
        val detalhes = JSONObject(operacao.detalhesErroJson!!)
        campos.forEach { assertTrue("Campo ausente no diagnóstico: $it", detalhes.has(it)) }
        assertEquals(null, operacao.httpStatus)
        assertNotNull(operacao.dataUltimoErro)
        assertFalse(database.syncOperationDao().listarPorEstado(77, SyncOperationStatus.PENDENTE)
            .any { it.idOperacao == idOperacao })
    }

    private fun idAtendimentoDaOperacao(idOperacao: String): String = when (idOperacao) {
        "op-compativel" -> "a-compativel"
        "op-sem-descricao" -> "a-sem-descricao"
        "op-pos-venda" -> "a-pos-venda"
        "op-digital" -> "a-digital"
        "op-treinamento" -> "a-treinamento"
        "op-duvidas" -> "a-duvidas"
        "op-interrompido" -> "a-interrompido"
        "op-motivo-invalido" -> "a-motivo-invalido"
        "op-json-invalido" -> "a-json-invalido"
        "op-alheio" -> "a-alheio"
        else -> error("Operação não mapeada: $idOperacao")
    }

    private fun buscarDiagnostico(idOperacao: String): String = database.openHelper.writableDatabase
        .query("SELECT detalhesErroJson FROM OPERACAO_SYNC WHERE idOperacao = '$idOperacao'")
        .use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getString(0)
        }

    private fun buscarDataErro(idOperacao: String): Long = database.openHelper.writableDatabase
        .query("SELECT dataUltimoErro FROM OPERACAO_SYNC WHERE idOperacao = '$idOperacao'")
        .use { cursor ->
            assertTrue(cursor.moveToFirst())
            cursor.getLong(0)
        }

    private fun criarBancoVersaoSete() {
        val arquivo = contexto.getDatabasePath(nomeBanco)
        arquivo.parentFile?.mkdirs()
        val schemaTexto = InstrumentationRegistry.getInstrumentation().context.assets
            .open("com.example.netafim.data.local.NetafimDatabase/7.json")
            .bufferedReader()
            .use { it.readText() }
        val schema = JSONObject(schemaTexto).getJSONObject("database")
        val sqlite = SQLiteDatabase.openOrCreateDatabase(arquivo.absolutePath, null)
        try {
            val entidades = schema.getJSONArray("entities")
            for (i in 0 until entidades.length()) {
                val entidade = entidades.getJSONObject(i)
                val nomeTabela = entidade.getString("tableName")
                sqlite.execSQL(entidade.getString("createSql").replace("\${TABLE_NAME}", nomeTabela))
                val indices = entidade.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    sqlite.execSQL(
                        indices.getJSONObject(j).getString("createSql")
                            .replace("\${TABLE_NAME}", nomeTabela)
                    )
                }
            }
            val setup = schema.getJSONArray("setupQueries")
            for (i in 0 until setup.length()) sqlite.execSQL(setup.getString(i))
            sqlite.version = 7
        } finally {
            sqlite.close()
        }
    }

    private fun abrirBancoAntigo(): SQLiteDatabase = SQLiteDatabase.openDatabase(
        contexto.getDatabasePath(nomeBanco).absolutePath,
        null,
        SQLiteDatabase.OPEN_READWRITE,
    )

    private fun inserirAtendimento(sqlite: SQLiteDatabase, id: String) {
        sqlite.execSQL(
            """
            INSERT INTO ATENDIMENTO_LOCAL (
                usuarioDonoId, idAtendimento, numeroProtocolo, dadosJson, origemRegistro,
                statusLocal, versaoBase, syncSeqServidor, dataCriacaoLocal
            ) VALUES (77, ?, NULL, '{}', 'LOCAL', 'PENDENTE_ENVIO', 0, NULL, 1795000000000)
            """.trimIndent(),
            arrayOf(id),
        )
    }

    private fun inserirOperacao(
        sqlite: SQLiteDatabase,
        idOperacao: String,
        idAtendimento: String,
        campos: String,
        estado: String = SyncOperationStatus.PENDENTE,
        entidade: String = "atendimento",
    ) {
        sqlite.execSQL(
            """
            INSERT INTO OPERACAO_SYNC (
                idOperacao, usuarioDonoId, entidade, id, tipo, versaoBase, campos,
                feitoEm, tentativas, estado, idAtendimento
            ) VALUES (?, 77, ?, ?, 'criar', NULL, ?, '2026-12-01T10:00:00Z', 2, ?, ?)
            """.trimIndent(),
            arrayOf(idOperacao, entidade, idAtendimento, campos, estado, idAtendimento),
        )
    }
}
