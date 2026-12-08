package com.example.netafim

import android.content.Context
import android.content.res.AssetManager
import android.database.sqlite.SQLiteDatabase
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.example.netafim.data.local.NetafimDatabase
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class CatalogoMigrationTest {
    private val nomeBanco = "catalogos_migration_test"
    private val caminhoSchemaVersaoSeis =
        "com.example.netafim.data.local.NetafimDatabase/6.json"

    @Test
    fun migracao6Para7CriaTabelasDosCatalogos() {
        val instrumentacao = InstrumentationRegistry.getInstrumentation()
        val contextoApp = instrumentacao.targetContext
        val contextoTeste = instrumentacao.context

        contextoApp.deleteDatabase(nomeBanco)
        criarBancoVersaoSeis(contextoApp, contextoTeste.assets)

        val bancoRoom = Room.databaseBuilder(
            contextoApp,
            NetafimDatabase::class.java,
            nomeBanco,
        )
            // Aplica somente a migration em teste, partindo do schema 6 exportado.
            .addMigrations(NetafimDatabase.MIGRATION_6_7)
            .build()

        try {
            val banco = bancoRoom.openHelper.writableDatabase
            assertEquals(7, banco.version)

            banco.query("PRAGMA table_info(CULTURA_LOCAL)").use {
                assertEquals(2, it.count)
            }
            banco.query("PRAGMA table_info(DISTRIBUIDOR_LOCAL)").use {
                assertEquals(3, it.count)
            }

            // Confirma que a criação dos catálogos preservou um atendimento já armazenado.
            val atendimentoPreservado = banco.query(
                """
                SELECT idAtendimento
                FROM ATENDIMENTO_LOCAL
                WHERE usuarioDonoId = 77
                AND idAtendimento = 'atendimento-preservado'
                """.trimIndent(),
            ).use {
                it.moveToFirst() && it.getString(0) == "atendimento-preservado"
            }
            assertTrue(atendimentoPreservado)
        } finally {
            bancoRoom.close()
            contextoApp.deleteDatabase(nomeBanco)
        }
    }

    private fun criarBancoVersaoSeis(contexto: Context, assets: AssetManager) {
        val arquivo = contexto.getDatabasePath(nomeBanco)
        arquivo.parentFile?.mkdirs()

        // Usa o schema exportado pelo Room para montar a estrutura inicial exata da versão 6.
        val schemaTexto = assets.open(caminhoSchemaVersaoSeis).bufferedReader().use {
            it.readText()
        }
        val bancoSchema = JSONObject(schemaTexto).getJSONObject("database")
        val sqlite = SQLiteDatabase.openOrCreateDatabase(arquivo.absolutePath, null)

        try {
            val entidades = bancoSchema.getJSONArray("entities")
            for (indiceEntidade in 0 until entidades.length()) {
                val entidade = entidades.getJSONObject(indiceEntidade)
                val nomeTabela = entidade.getString("tableName")
                sqlite.execSQL(
                    entidade.getString("createSql").replace("\${TABLE_NAME}", nomeTabela),
                )

                val indices = entidade.optJSONArray("indices") ?: continue
                for (indice in 0 until indices.length()) {
                    val sqlIndice = indices.getJSONObject(indice).getString("createSql")
                    sqlite.execSQL(sqlIndice.replace("\${TABLE_NAME}", nomeTabela))
                }
            }

            // Registra o hash Room exportado antes de marcar o banco como versão 6.
            val consultasDeConfiguracao = bancoSchema.getJSONArray("setupQueries")
            for (indice in 0 until consultasDeConfiguracao.length()) {
                sqlite.execSQL(consultasDeConfiguracao.getString(indice))
            }

            sqlite.execSQL(
                """
                INSERT INTO ATENDIMENTO_LOCAL (
                    usuarioDonoId, idAtendimento, numeroProtocolo, dadosJson,
                    origemRegistro, statusLocal, versaoBase, syncSeqServidor, dataCriacaoLocal
                ) VALUES (
                    77, 'atendimento-preservado', NULL, '{}',
                    'SERVIDOR', 'SINCRONIZADO', 1, 100, 1795000000000
                )
                """.trimIndent(),
            )
            sqlite.version = 6
        } finally {
            sqlite.close()
        }
    }
}
