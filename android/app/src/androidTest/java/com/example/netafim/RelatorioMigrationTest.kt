package com.example.netafim

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.netafim.data.local.NetafimDatabase
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class RelatorioMigrationTest {
    private val nomeBanco = "relatorio_migration_test.db"

    @Test
    fun migracao8Para9PreservaAtendimentosFilaEEvidencias() {
        val instrumentacao = InstrumentationRegistry.getInstrumentation()
        val contexto = instrumentacao.targetContext
        contexto.deleteDatabase(nomeBanco)
        criarVersaoOito(contexto)
        val room = Room.databaseBuilder(contexto, NetafimDatabase::class.java, nomeBanco)
            .addMigrations(NetafimDatabase.MIGRATION_8_9)
            .build()
        try {
            val db = room.openHelper.writableDatabase
            assertEquals(9, db.version)
            db.query("SELECT dadosJson FROM ATENDIMENTO_LOCAL WHERE usuarioDonoId = 7 AND idAtendimento = 'at-1'").use {
                assertTrue(it.moveToFirst())
                assertEquals("""{"origem":"preservada"}""", it.getString(0))
            }
            db.query("SELECT campos, tentativas, estado FROM OPERACAO_SYNC WHERE idOperacao = 'op-1'").use {
                assertTrue(it.moveToFirst())
                assertEquals("""{"alteracao":true}""", it.getString(0))
                assertEquals(3, it.getInt(1))
                assertEquals("pendente", it.getString(2))
            }
            db.query("SELECT idEvidencia, metadadosJson, caminhoLocal FROM EVIDENCIA_SYNC ORDER BY idEvidencia").use {
                assertEquals(2, it.count)
                while (it.moveToNext()) {
                    assertEquals("""{"etapa":"geral"}""", it.getString(1))
                    assertTrue(it.isNull(2))
                }
            }
            db.query("SELECT nome FROM CULTURA_LOCAL WHERE id = 1").use {
                assertTrue(it.moveToFirst())
                assertEquals("Café", it.getString(0))
            }
            validarTabelasDoRelatorio(db)
            db.query("PRAGMA foreign_key_check").use { assertEquals(0, it.count) }
        } finally {
            room.close()
            contexto.deleteDatabase(nomeBanco)
        }
    }

    private fun validarTabelasDoRelatorio(db: SupportSQLiteDatabase) {
        db.execSQL("""
            INSERT INTO RELATORIO_LOCAL VALUES (7, 'rel-1', 'at-1', '{}', 'RASCUNHO', 'LOCAL', NULL, NULL, 1, 1)
        """.trimIndent())
        db.execSQL("INSERT INTO RELATORIO_ESPECIALISTA_LOCAL VALUES (7, 'rel-1', 23, 'responsavel')")
        db.execSQL("""
            INSERT INTO ASSINATURA_LOCAL VALUES
            (7, 'ass-1', 'at-1', 'especialista', 'assinatura.png', 'Técnico', 'LOCAL', NULL, 'desenho', 1)
        """.trimIndent())
        db.execSQL("INSERT INTO ATENDIMENTO_TIPO_TREINAMENTO_LOCAL VALUES (7, 'at-1', 71, 1, 0, 1)")
        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
            db.execSQL("""
                INSERT INTO RELATORIO_LOCAL VALUES (7, 'rel-2', 'at-1', '{}', 'RASCUNHO', 'LOCAL', NULL, NULL, 1, 1)
            """.trimIndent())
        }
        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
            db.execSQL("INSERT INTO RELATORIO_ESPECIALISTA_LOCAL VALUES (8, 'rel-1', 23, 'apoio')")
        }
        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
            db.execSQL("INSERT INTO ATENDIMENTO_TIPO_TREINAMENTO_LOCAL VALUES (7, 'at-1', 71, 0, 1, 2)")
        }
        assertThrows(android.database.sqlite.SQLiteConstraintException::class.java) {
            db.execSQL("""
                INSERT INTO ASSINATURA_LOCAL VALUES
                (7, 'ass-2', 'at-1', 'especialista', 'outra.png', 'Técnico', 'LOCAL', NULL, 'desenho', 1)
            """.trimIndent())
        }
    }

    private fun criarVersaoOito(contexto: Context) {
        val assets = InstrumentationRegistry.getInstrumentation().context.assets
        val schema = assets.open("com.example.netafim.data.local.NetafimDatabase/8.json")
            .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
        val arquivo = contexto.getDatabasePath(nomeBanco)
        arquivo.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(arquivo, null)
        try {
            val entidades = schema.getJSONArray("entities")
            for (i in 0 until entidades.length()) {
                val entidade = entidades.getJSONObject(i)
                val tabela = entidade.getString("tableName")
                db.execSQL(entidade.getString("createSql").replace("\${TABLE_NAME}", tabela))
                val indices = entidade.optJSONArray("indices") ?: continue
                for (j in 0 until indices.length()) {
                    db.execSQL(indices.getJSONObject(j).getString("createSql").replace("\${TABLE_NAME}", tabela))
                }
            }
            val configuracao = schema.getJSONArray("setupQueries")
            for (i in 0 until configuracao.length()) db.execSQL(configuracao.getString(i))
            db.execSQL("""
                INSERT INTO ATENDIMENTO_LOCAL VALUES
                (7, 'at-1', NULL, '{"origem":"preservada"}', 'local', 'pendente_envio', 0, NULL, 1)
            """.trimIndent())
            db.execSQL("""
                INSERT INTO OPERACAO_SYNC (
                    idOperacao, usuarioDonoId, entidade, id, tipo, versaoBase, campos, feitoEm,
                    tentativas, estado, idAtendimento
                ) VALUES ('op-1', 7, 'atendimento', 'at-1', 'atualizar', 1, '{"alteracao":true}', '2026-12-19', 3, 'pendente', 'at-1')
            """.trimIndent())
            // A versão 8 permitia evidência sem atendimento local. A migração preserva essa linha.
            db.execSQL("""
                INSERT INTO EVIDENCIA_SYNC VALUES
                (7, 'at-1', 'ev-1', 'op-ev-1', '{"etapa":"geral"}', 0, NULL, 'pendente', 0),
                (7, 'at-ausente', 'ev-2', 'op-ev-2', '{"etapa":"geral"}', 0, NULL, 'pendente', 2)
            """.trimIndent())
            db.execSQL("INSERT INTO CULTURA_LOCAL (id, nome) VALUES (1, 'Café')")
            db.version = 8
        } finally {
            db.close()
        }
    }
}
