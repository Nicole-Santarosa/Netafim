package com.example.netafim

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import com.example.netafim.data.sync.CursorGlobalDataStore
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.netafim.data.local.AtendimentoEntity
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.local.OrigemRegistro
import com.example.netafim.data.local.SyncStatus
import com.example.netafim.data.repository.AtendimentoRepository
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
// Teste de integração para verificar o comportamento do cursor durante a aplicação de páginas do PULL
class PullCursorIntegrationTest {

    private lateinit var context: Context // Contexto do aplicativo para criar o banco de dados em memória
    private lateinit var database: NetafimDatabase // Banco de dados em memória para testes
    private lateinit var atendimentoRepository: AtendimentoRepository // Repositório de atendimento a ser testado
    private lateinit var cursorDataStore: CursorGlobalDataStore // Repositório de cursor a ser testado

    // ID do usuário proprietário para testes.
    private lateinit var cursorScope: CoroutineScope
    private lateinit var cursorFile: File

    private val usuarioId = (
            UUID.randomUUID().mostSignificantBits and 0x7FFFFFFFL // Garante que o ID seja positivo
            ).toInt().coerceAtLeast(1) // Garante que o ID seja maior ou igual a 1

    @Before
    // Configura o ambiente de teste antes de cada teste.
    fun configurar() {
        context = ApplicationProvider.getApplicationContext() // Obtém o contexto do aplicativo para criar o banco de dados em memória

        // Cria um banco de dados em memória para testes, permitindo consultas na thread principal.
        database = Room.inMemoryDatabaseBuilder(
            context,
            NetafimDatabase::class.java
        ).allowMainThreadQueries().build()

        // Inicializa os repositórios de atendimento e cursor com o banco de dados em memória.
        atendimentoRepository = AtendimentoRepository(
            banco = database
        )

        // Usa a implementação do #41 com arquivo isolado para testar o cursor após cada página.
        cursorScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        cursorFile = File(
            context.cacheDir,
            "pull_cursor_" + UUID.randomUUID().toString() + ".preferences_pb"
        )
        val preferencias = PreferenceDataStoreFactory.create(
            scope = cursorScope,
            produceFile = { cursorFile }
        )
        cursorDataStore = CursorGlobalDataStore(preferencias)
    }

    // Cria um atendimento com dados de um servidor.
    private fun criarAtendimento(
        id: String = UUID.randomUUID().toString()
    ): AtendimentoEntity {
        return AtendimentoEntity(
            usuarioDonoId = usuarioId,
            idAtendimento = id,
            numeroProtocolo = "OS-INTEGRACAO",
            dadosJson = """{"descricao":"Atendimento recebido no PULL"}""",
            origemRegistro = OrigemRegistro.SERVIDOR,
            statusLocal = SyncStatus.SINCRONIZADO,
            versaoBase = 1,
            syncSeqServidor = 10L,
            dataCriacaoLocal = System.currentTimeMillis()
        )
    }

    /**
     * Representa a ordem obrigatória da integração:
     * primeiro Room; depois DataStore.
     *
     * É um auxiliar de teste, não o coordenador de produção.
     */
    private suspend fun aplicarPaginaEAtualizarCursor(
        atendimento: AtendimentoEntity,
        novoCursor: Long
    ) {
        atendimentoRepository.aplicarPaginaCompletaDoPull( // Aplica a página do PULL no Room.
            usuarioDonoId = usuarioId,
            atendimentos = listOf(atendimento),
            historicos = emptyList(),
            idsRemovidos = emptyList()
        )

        // Persiste o cursor usando a API que impede avanços retroativos.
        cursorDataStore.atualizarCursorGlobal(
            usuarioDonoId = usuarioId,
            novoCursor = novoCursor
        )
    }

    @Test
    // Sem valor armazenado, a sincronização incremental deve começar pelo cursor zero.
    fun deveUsarZeroQuandoAindaNaoExisteCursor() = runBlocking {
        assertEquals(0L, cursorDataStore.obterCursorGlobal(usuarioId))
    }

    @Test
    // Cada usuário mantém seu próprio cursor no mesmo DataStore.
    fun deveIsolarCursorEntreUsuarios() = runBlocking {
        val outroUsuarioId = if (usuarioId == Int.MAX_VALUE) 1 else usuarioId + 1

        cursorDataStore.atualizarCursorGlobal(usuarioId, 90L)
        cursorDataStore.atualizarCursorGlobal(outroUsuarioId, 25L)

        assertEquals(90L, cursorDataStore.obterCursorGlobal(usuarioId))
        assertEquals(25L, cursorDataStore.obterCursorGlobal(outroUsuarioId))
    }

    @Test
    // Uma página atrasada não pode fazer o cursor persistido retroceder.
    fun naoDeveRetrocederCursorPersistido() = runBlocking {
        cursorDataStore.atualizarCursorGlobal(usuarioId, 90L)
        cursorDataStore.atualizarCursorGlobal(usuarioId, 25L)

        assertEquals(90L, cursorDataStore.obterCursorGlobal(usuarioId))
    }

    @Test
    // Uma resincronização completa zera somente o cursor do usuário solicitado e permite novo avanço.
    fun deveReiniciarCursorDoUsuarioParaZero() = runBlocking {
        val outroUsuarioId = if (usuarioId == Int.MAX_VALUE) 1 else usuarioId + 1
        cursorDataStore.atualizarCursorGlobal(usuarioId, 90L)
        cursorDataStore.atualizarCursorGlobal(outroUsuarioId, 25L)

        cursorDataStore.reiniciarCursorGlobal(usuarioId)

        assertEquals(0L, cursorDataStore.obterCursorGlobal(usuarioId))
        assertEquals(25L, cursorDataStore.obterCursorGlobal(outroUsuarioId))

        cursorDataStore.atualizarCursorGlobal(usuarioId, 5L)
        assertEquals(5L, cursorDataStore.obterCursorGlobal(usuarioId))
    }

    @Test
    // Teste para verificar se o cursor é atualizado corretamente após a aplicação de uma página do PULL.
    fun deveAtualizarCursorSomenteDepoisDaAplicacaoNoRoom() =
        runBlocking {
            val atendimento = criarAtendimento() // Cria um atendimento com dados de um servidor.

            // Aplica a página do PULL e atualiza o cursor.
            aplicarPaginaEAtualizarCursor(
                atendimento = atendimento,
                novoCursor = 100L
            )

            val cursor = cursorDataStore.obterCursorGlobal(usuarioId) // Obtém o cursor atualizado do DataStore.

            // Verifica se o cursor foi atualizado corretamente.
            val atendimentoSalvo = atendimentoRepository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimento.idAtendimento
            )

            assertEquals(100L, cursor) // Verifica se o cursor foi atualizado corretamente.
            assertEquals( // Verifica se o atendimento foi salvo corretamente no Room.
                atendimento.idAtendimento,
                atendimentoSalvo?.idAtendimento
            )
        }

    @Test
    // Teste para verificar se o cursor não é atualizado quando o Room falhar.
    fun naoDeveAtualizarCursorQuandoRoomFalhar() = runBlocking {
        cursorDataStore.atualizarCursorGlobal(
            usuarioDonoId = usuarioId,
            novoCursor = 50L
        )

        val atendimento = criarAtendimento() // Cria um atendimento com dados de um servidor.

        // Cria um trigger para simular um erro no Room.
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER falhar_insert_atendimento_cursor
            BEFORE INSERT ON ATENDIMENTO_LOCAL
            BEGIN
                SELECT RAISE(ABORT, 'Falha simulada no Room');
            END;
            """.trimIndent()
        )

        // Tenta aplicar a página do PULL e verificar se o cursor permanece no valor anterior.
        assertThrows(Exception::class.java) {
            runBlocking {
                aplicarPaginaEAtualizarCursor(
                    atendimento = atendimento,
                    novoCursor = 100L
                )
            }
        }

        val cursor = cursorDataStore.obterCursorGlobal(usuarioId) // Obtém o cursor atualizado do DataStore.

        // Verifica se o cursor não foi atualizado.
        assertEquals(
            "O cursor deve permanecer no valor anterior.",
            50L,
            cursor
        )
    }

    @Test
    // Teste para verificar se o cursor é persistido corretamente após a aplicação de várias páginas do PULL.
    fun devePersistirCursorDeCadaPaginaSucessiva() = runBlocking {
        val primeiraPagina = criarAtendimento() // Cria um atendimento com dados de um servidor.
        val segundaPagina = criarAtendimento()

        // Aplica a primeira página do PULL e atualiza o cursor.
        aplicarPaginaEAtualizarCursor(
            atendimento = primeiraPagina,
            novoCursor = 100L
        )

        // Verifica se o cursor foi atualizado corretamente.
        assertEquals(
            100L,
            cursorDataStore.obterCursorGlobal(usuarioId)
        )

        // Aplica a segunda página do PULL e atualiza o cursor.
        aplicarPaginaEAtualizarCursor(
            atendimento = segundaPagina,
            novoCursor = 200L
        )

        // Verifica se o cursor foi atualizado corretamente.
        assertEquals(
            200L,
            cursorDataStore.obterCursorGlobal(usuarioId)
        )

        // Verifica se os atendimentos foram salvos corretamente.
        assertEquals(
            primeiraPagina.idAtendimento,
            atendimentoRepository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = primeiraPagina.idAtendimento
            )?.idAtendimento
        )

        // Verifica se os atendimentos foram salvos corretamente.
        assertEquals(
            segundaPagina.idAtendimento,
            atendimentoRepository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = segundaPagina.idAtendimento
            )?.idAtendimento
        )
    }

    @Test
    // Teste para verificar se o cursor é mantido se a segunda página do PULL falhar.
    fun deveManterCursorDaPrimeiraPaginaSeSegundaFalhar() =
        runBlocking {
            val primeiraPagina = criarAtendimento() // Cria um atendimento com dados de um servidor.

            // Aplica a primeira página do PULL e atualiza o cursor.
            aplicarPaginaEAtualizarCursor(
                atendimento = primeiraPagina,
                novoCursor = 100L
            )

            val segundaPagina = criarAtendimento() // Cria um atendimento com dados de um servidor.

            // Cria um trigger para simular um erro na segunda página do PULL.
            database.openHelper.writableDatabase.execSQL(
                """
                CREATE TRIGGER falhar_segunda_pagina_cursor
                BEFORE INSERT ON ATENDIMENTO_LOCAL
                BEGIN
                    SELECT RAISE(ABORT, 'Falha simulada na segunda página');
                END;
                """.trimIndent()
            )

            // Tenta aplicar a segunda página do PULL e verifica se o cursor permanece no valor anterior.
            assertThrows(Exception::class.java) {
                runBlocking {
                    aplicarPaginaEAtualizarCursor(
                        atendimento = segundaPagina,
                        novoCursor = 200L
                    )
                }
            }

            val cursor = cursorDataStore.obterCursorGlobal(usuarioId) // Obtém o cursor atualizado do DataStore.

            // Verifica se o cursor foi atualizado corretamente.
            assertEquals(
                "O cursor da primeira página deve continuar persistido.",
                100L,
                cursor
            )

            // Verifica se os atendimentos foram salvos corretamente.
            val primeiraSalva = atendimentoRepository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = primeiraPagina.idAtendimento
            )

            // Verifica se os atendimentos foram salvos corretamente.
            val segundaSalva = atendimentoRepository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = segundaPagina.idAtendimento
            )

            // Verifica se os atendimentos foram salvos corretamente.
            assertEquals(
                primeiraPagina.idAtendimento,
                primeiraSalva?.idAtendimento
            )

            // Verifica se os atendimentos foram salvos corretamente.
            assertEquals(
                null,
                segundaSalva
            )
        }

    @After
    fun finalizar() {
        database.close()
        cursorScope.cancel()
        // Remove o arquivo isolado para não compartilhar cursor entre testes.
        cursorFile.delete()
    }
}
