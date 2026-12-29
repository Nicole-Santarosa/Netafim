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
// Testes de migração do banco de dados Room, que são executados em um dispositivo Android real ou emulador.
class CatalogoMigrationTest {
    private val nomeBanco = "catalogos_migration_test"
    private val caminhoSchemaVersaoSeis =
        "com.example.netafim.data.local.NetafimDatabase/6.json"
    private val caminhoSchemaVersaoSete =
        "com.example.netafim.data.local.NetafimDatabase/7.json"

    @Test
    // Testa a migração a partir da versão 6 até a versão atual (8), garantindo a criação dos catálogos sem perder atendimentos.
    fun migracao6Para8CriaTabelasDosCatalogos() {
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
            // Aplica a cadeia de migrations a partir do schema 6 exportado até a versão atual.
            .addMigrations(
                NetafimDatabase.MIGRATION_6_7,
                NetafimDatabase.MIGRATION_7_8,
                NetafimDatabase.MIGRATION_8_9,
            )
            .build()

        try {
            val banco = bancoRoom.openHelper.writableDatabase
            assertEquals(9, banco.version)

            banco.query("PRAGMA table_info(CULTURA_LOCAL)").use {
                assertEquals(2, it.count)
            }
            banco.query("PRAGMA table_info(DISTRIBUIDOR_LOCAL)").use {
                assertEquals(3, it.count)
            }
            banco.query("PRAGMA table_info(CATEGORIA_PROBLEMA_LOCAL)").use {
                assertEquals(4, it.count)
            }
            banco.query("PRAGMA table_info(SUBCATEGORIA_PROBLEMA_LOCAL)").use {
                assertEquals(4, it.count)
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

    // Cria um banco de dados SQLite na versão 6, usando o schema exportado pelo Room, para simular a situação antes da migração.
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

    @Test
    // Testa a migração da versão 7 para a 8, que cria as tabelas de catálogos de problema.
    fun migracao7Para8CriaCatalogosDeProblemas() {
        val instrumentacao = InstrumentationRegistry.getInstrumentation()
        val contextoApp = instrumentacao.targetContext
        val contextoTeste = instrumentacao.context

        contextoApp.deleteDatabase(nomeBanco)
        criarBancoVersaoSete(contextoApp, contextoTeste.assets)

        val bancoRoom = Room.databaseBuilder(
            contextoApp,
            NetafimDatabase::class.java,
            nomeBanco,
        )
            .addMigrations(NetafimDatabase.MIGRATION_7_8, NetafimDatabase.MIGRATION_8_9)
            .build()

        try {
            val banco = bancoRoom.openHelper.writableDatabase

            assertEquals(9, banco.version)

            // Confirma a criação das duas tabelas.
            banco.query("PRAGMA table_info(CATEGORIA_PROBLEMA_LOCAL)").use {
                assertEquals(4, it.count)
            }

            banco.query("PRAGMA table_info(SUBCATEGORIA_PROBLEMA_LOCAL)").use {
                assertEquals(4, it.count)
            }

            // Confirma que os dados anteriores continuam disponíveis.
            banco.query(
                "SELECT nome FROM CULTURA_LOCAL WHERE id = 10"
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals("Milho", it.getString(0))
            }

            banco.query(
                "SELECT nome FROM DISTRIBUIDOR_LOCAL WHERE id = 20"
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals("Distribuidor Teste", it.getString(0))
            }

            banco.query(
                """
            SELECT idAtendimento
            FROM ATENDIMENTO_LOCAL
            WHERE usuarioDonoId = 77
            AND idAtendimento = 'atendimento-preservado'
            """.trimIndent()
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals("atendimento-preservado", it.getString(0))
            }

            // Insere uma categoria e uma subcategoria para testar a relação.
            banco.execSQL(
                """
            INSERT INTO CATEGORIA_PROBLEMA_LOCAL
                (id, nome, aplicavelA, ordem)
            VALUES (100, 'Irrigação', 'pos_venda', 0)
            """.trimIndent()
            )

            banco.execSQL(
                """
            INSERT INTO SUBCATEGORIA_PROBLEMA_LOCAL
                (id, categoriaId, descricao, ordem)
            VALUES (200, 100, 'Falha no equipamento', 0)
            """.trimIndent()
            )

            // Confirma que a subcategoria foi persistida.
            banco.query(
                """
            SELECT descricao
            FROM SUBCATEGORIA_PROBLEMA_LOCAL
            WHERE categoriaId = 100 AND id = 200
            """.trimIndent()
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals("Falha no equipamento", it.getString(0))
            }

            // Confirma a exclusão em cascata.
            banco.execSQL(
                "DELETE FROM CATEGORIA_PROBLEMA_LOCAL WHERE id = 100"
            )

            banco.query(
                """
            SELECT COUNT(*)
            FROM SUBCATEGORIA_PROBLEMA_LOCAL
            WHERE categoriaId = 100
            """.trimIndent()
            ).use {
                assertTrue(it.moveToFirst())
                assertEquals(0, it.getInt(0))
            }

        } finally {
            bancoRoom.close()
            contextoApp.deleteDatabase(nomeBanco)
        }
    }

    // Cria um banco de dados SQLite na versão 7, usando o schema exportado pelo Room, para simular a situação antes da migração.
    private fun criarBancoVersaoSete(
        contexto: Context,
        assets: AssetManager,
    ) {
        val arquivo = contexto.getDatabasePath(nomeBanco)
        arquivo.parentFile?.mkdirs()

        val schemaTexto = assets.open(caminhoSchemaVersaoSete)
            .bufferedReader()
            .use { it.readText() }

        val bancoSchema = JSONObject(schemaTexto).getJSONObject("database")
        val sqlite = SQLiteDatabase.openOrCreateDatabase(
            arquivo.absolutePath,
            null,
        )

        try {
            val entidades = bancoSchema.getJSONArray("entities")

            for (indiceEntidade in 0 until entidades.length()) {
                val entidade = entidades.getJSONObject(indiceEntidade)
                val nomeTabela = entidade.getString("tableName")

                sqlite.execSQL(
                    entidade.getString("createSql")
                        .replace("\${TABLE_NAME}", nomeTabela),
                )

                val indices = entidade.optJSONArray("indices") ?: continue

                for (indice in 0 until indices.length()) {
                    val sqlIndice = indices.getJSONObject(indice)
                        .getString("createSql")

                    sqlite.execSQL(
                        sqlIndice.replace("\${TABLE_NAME}", nomeTabela),
                    )
                }
            }

            val consultasDeConfiguracao = bancoSchema.getJSONArray("setupQueries")

            for (indice in 0 until consultasDeConfiguracao.length()) {
                sqlite.execSQL(consultasDeConfiguracao.getString(indice))
            }

            // Atendimento anterior à migração.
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

            // Cultura e distribuidor anteriores à migração.
            sqlite.execSQL(
                """
            INSERT INTO CULTURA_LOCAL (id, nome)
            VALUES (10, 'Milho')
            """.trimIndent(),
            )

            sqlite.execSQL(
                """
            INSERT INTO DISTRIBUIDOR_LOCAL (id, nome, ativo)
            VALUES (20, 'Distribuidor Teste', 1)
            """.trimIndent(),
            )

            sqlite.version = 7

        } finally {
            sqlite.close()
        }
    }
}
