package com.example.netafim

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.netafim.data.local.AtendimentoEntity
import com.example.netafim.data.local.HistoricoEntity
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.local.OrigemRegistro
import com.example.netafim.data.local.SyncStatus
import com.example.netafim.data.repository.AtendimentoRepository
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
// Testes de integração para o repositório de atendimento, simulando a aplicação de uma página de pull do servidor.
class AtendimentoPullRepositoryTest {

    private lateinit var context: Context // Contexto do aplicativo para criar o banco de dados em memória
    private lateinit var database: NetafimDatabase // Banco de dados em memória para testes
    private lateinit var repository: AtendimentoRepository // Repositório de atendimento a ser testado

    private val usuarioId = 1 // ID do usuário dono dos atendimentos e históricos para os testes

    @Before
    // Configura o ambiente de teste antes de cada teste.
    fun configurar() {
        context = ApplicationProvider.getApplicationContext() // Obtém o contexto do aplicativo para criar o banco de dados em memória

        // Cria um banco de dados em memória para testes, permitindo consultas na thread principal.
        database = Room.inMemoryDatabaseBuilder(
            context,
            NetafimDatabase::class.java
        ).allowMainThreadQueries().build()

        // Inicializa o repositório de atendimento com o banco de dados em memória.
        repository = AtendimentoRepository(
            banco = database
        )
    }

    // Cria um atendimento com dados de um servidor.
    private fun criarAtendimentoServidor(
        id: String = UUID.randomUUID().toString(),
        versao: Int = 1,
        syncSeq: Long = 10L,
        dadosJson: String = """{"descricao":"Atendimento do servidor"}"""
    ): AtendimentoEntity {
        return AtendimentoEntity(
            usuarioDonoId = usuarioId,
            idAtendimento = id,
            numeroProtocolo = "OS-TESTE",
            dadosJson = dadosJson,
            origemRegistro = OrigemRegistro.SERVIDOR,
            statusLocal = SyncStatus.SINCRONIZADO,
            versaoBase = versao,
            syncSeqServidor = syncSeq,
            dataCriacaoLocal = System.currentTimeMillis()
        )
    }

    // Cria um evento de histórico com dados de um servidor.
    private fun criarHistorico(
        idAtendimento: String,
        idHistorico: Long = 1L
    ): HistoricoEntity {
        return HistoricoEntity(
            usuarioDonoId = usuarioId,
            idHistorico = idHistorico,
            idAtendimento = idAtendimento,
            tipoEvento = "ATUALIZACAO",
            origemEvento = "servidor",
            valorAnterior = "Pendente",
            valorNovo = "Concluído",
            dataEvento = "2026-11-28T10:00:00.000Z"
        )
    }

    @Test
    // Teste para verificar se o repositório de atendimento salva um atendimento recebido do servidor. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun deveInserirAtendimentoNovoRecebidoDoServidor() = runBlocking {
        val atendimento = criarAtendimentoServidor() // Cria um atendimento com dados de um servidor.

        // Aplica a página de pull do servidor, salvando o atendimento no banco de dados.
        repository.aplicarPaginaDoPull(
            usuarioDonoId = usuarioId,
            atendimentos = listOf(atendimento),
            historicos = emptyList()
        )

        // Verifica se o atendimento foi salvo corretamente no banco de dados.
        val recuperado = repository.buscarAtendimento(
            usuarioDonoId = usuarioId,
            idAtendimento = atendimento.idAtendimento
        )

        // Verifica se o atendimento foi recuperado corretamente do banco de dados.
        assertNotNull(recuperado)
        assertEquals(
            atendimento.dadosJson,
            recuperado?.dadosJson
        )
        assertEquals(
            SyncStatus.SINCRONIZADO,
            recuperado?.statusLocal
        )
        assertEquals(
            OrigemRegistro.SERVIDOR,
            recuperado?.origemRegistro
        )
    }

    @Test
    // Teste para verificar se o repositório de atendimento atualiza um atendimento existente com uma versão mais recente. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun deveAtualizarAtendimentoSincronizadoComVersaoMaisRecente() =
        runBlocking {
            val atendimentoAntigo = criarAtendimentoServidor(
                versao = 1,
                syncSeq = 10L,
                dadosJson = """{"descricao":"Versão antiga"}"""
            )

            // Salva o atendimento antigo no banco de dados.
            database.atendimentoDao().salvarLocalmente(
                atendimentoAntigo
            )

            // Cria um novo atendimento com a mesma ID mas uma versão mais recente.
            val atendimentoNovo = criarAtendimentoServidor(
                id = atendimentoAntigo.idAtendimento,
                versao = 2,
                syncSeq = 20L,
                dadosJson = """{"descricao":"Versão nova"}"""
            )

            // Aplica a página de pull do servidor, atualizando o atendimento existente no banco de dados.
            repository.aplicarPaginaDoPull(
                usuarioDonoId = usuarioId,
                atendimentos = listOf(atendimentoNovo),
                historicos = emptyList()
            )

            // Verifica se o atendimento foi atualizado corretamente no banco de dados.
            val recuperado = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimentoAntigo.idAtendimento
            )

            // Verifica se o atendimento foi recuperado corretamente do banco de dados.
            assertEquals(
                atendimentoNovo.dadosJson,
                recuperado?.dadosJson
            )
            assertEquals(2, recuperado?.versaoBase)
            assertEquals(20L, recuperado?.syncSeqServidor)
        }

    @Test
    // Teste para verificar se o repositório de atendimento não sobrescreve um atendimento pendente de envio. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun naoDeveSobrescreverAtendimentoPendente() = runBlocking {
        val atendimentoLocal = criarAtendimentoServidor().copy(
            origemRegistro = OrigemRegistro.LOCAL,
            statusLocal = SyncStatus.PENDENTE_ENVIO,
            versaoBase = 1,
            dadosJson = """{"descricao":"Alteração local pendente"}"""
        )

        // Salva o atendimento local no banco de dados.
        database.atendimentoDao().salvarLocalmente(
            atendimentoLocal
        )

        // Cria um novo atendimento com a mesma ID mas uma versão mais recente.
        val atendimentoServidor = criarAtendimentoServidor(
            id = atendimentoLocal.idAtendimento,
            versao = 5,
            syncSeq = 50L,
            dadosJson = """{"descricao":"Dados do servidor"}"""
        )

        // Aplica a página de pull do servidor, tentando atualizar o atendimento existente no banco de dados.
        repository.aplicarPaginaDoPull(
            usuarioDonoId = usuarioId,
            atendimentos = listOf(atendimentoServidor),
            historicos = emptyList()
        )

        // Verifica se o atendimento local não foi sobrescrito pelo atendimento do servidor.
        val recuperado = repository.buscarAtendimento(
            usuarioDonoId = usuarioId,
            idAtendimento = atendimentoLocal.idAtendimento
        )

        // Verifica se o atendimento foi recuperado corretamente do banco de dados.
        assertEquals(
            atendimentoLocal.dadosJson,
            recuperado?.dadosJson
        )
        assertEquals(
            SyncStatus.PENDENTE_ENVIO,
            recuperado?.statusLocal
        )
        assertEquals(
            OrigemRegistro.LOCAL,
            recuperado?.origemRegistro
        )
    }

    @Test
    // Teste para verificar se o repositório de atendimento não sobrescreve um atendimento em conflito. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun naoDeveSobrescreverAtendimentoEmConflito() = runBlocking {
        val atendimentoLocal = criarAtendimentoServidor().copy(
            origemRegistro = OrigemRegistro.LOCAL,
            statusLocal = SyncStatus.CONFLITO,
            dadosJson = """{"descricao":"Dados locais em conflito"}"""
        )

        // Salva o atendimento local no banco de dados.
        database.atendimentoDao().salvarLocalmente(
            atendimentoLocal
        )

        // Cria um novo atendimento com a mesma ID mas uma versão mais recente.
        val atendimentoServidor = criarAtendimentoServidor(
            id = atendimentoLocal.idAtendimento,
            versao = 5,
            syncSeq = 50L
        )

        // Aplica a página de pull do servidor, tentando atualizar o atendimento existente no banco de dados.
        repository.aplicarPaginaDoPull(
            usuarioDonoId = usuarioId,
            atendimentos = listOf(atendimentoServidor),
            historicos = emptyList()
        )

        // Verifica se o atendimento local não foi sobrescrito pelo atendimento do servidor.
        val recuperado = repository.buscarAtendimento(
            usuarioDonoId = usuarioId,
            idAtendimento = atendimentoLocal.idAtendimento
        )

        // Verifica se o atendimento foi recuperado corretamente do banco de dados.
        assertEquals(
            atendimentoLocal.dadosJson,
            recuperado?.dadosJson
        )
        assertEquals(
            SyncStatus.CONFLITO,
            recuperado?.statusLocal
        )
    }

    @Test
    // Teste para verificar se o repositório de atendimento insere um evento de histórico mesmo quando o atendimento não precisa ser atualizado. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun deveInserirHistoricoMesmoQuandoAtendimentoNaoPrecisaAtualizar() =
        runBlocking {
            val atendimento = criarAtendimentoServidor(
                versao = 2,
                syncSeq = 20L
            )

            // Salva o atendimento no banco de dados, simulando que ele já existe localmente.
            database.atendimentoDao().salvarLocalmente(
                atendimento
            )

            // Cria um evento de histórico para o atendimento, simulando que ele já existe localmente.
            val historico = criarHistorico(
                idAtendimento = atendimento.idAtendimento
            )

            // Aplica a página de pull do servidor, salvando o evento de histórico no banco de dados.
            repository.aplicarPaginaDoPull(
                usuarioDonoId = usuarioId,
                atendimentos = listOf(atendimento),
                historicos = listOf(historico)
            )

            // Verifica se o evento de histórico foi salvo corretamente no banco de dados.
            val historicosSalvos = database.historicoDao()
                .listarPorAtendimento(
                    usuarioDonoId = usuarioId,
                    idAtendimento = atendimento.idAtendimento
                )

            // Verifica se o evento de histórico foi recuperado corretamente do banco de dados.
            assertEquals(1, historicosSalvos.size)
            assertEquals(
                historico.idHistorico,
                historicosSalvos.first().idHistorico
            )
        }

    @Test
    // Teste para verificar se o repositório de atendimento não duplica eventos de histórico. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun naoDeveDuplicarEventoDeHistorico() = runBlocking {
        val atendimento = criarAtendimentoServidor()
        val historico = criarHistorico(
            idAtendimento = atendimento.idAtendimento
        )

        // Aplica a página de pull do servidor duas vezes, salvando o mesmo evento de histórico no banco de dados.
        repeat(2) {
            repository.aplicarPaginaDoPull(
                usuarioDonoId = usuarioId,
                atendimentos = listOf(atendimento),
                historicos = listOf(historico)
            )
        }

        // Verifica se o evento de histórico foi salvo apenas uma vez no banco de dados.
        val historicosSalvos = database.historicoDao()
            .listarPorAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimento.idAtendimento
            )

        assertEquals(1, historicosSalvos.size) // Verifica se o evento de histórico foi recuperado corretamente do banco de dados. Size deve ser 1, indicando que não houve duplicação.
    }

    @Test
    // Teste para verificar se o repositório de atendimento reverte a transação em caso de falha na inserção do histórico. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun deveReverterTodaPaginaQuandoFalharInsercaoDoHistorico() =
        runBlocking {
            val atendimento = criarAtendimentoServidor()
            val historico = criarHistorico(
                idAtendimento = atendimento.idAtendimento
            )

            // Cria um gatilho no banco de dados que simula uma falha na inserção do histórico, lançando uma exceção antes da inserção.
            database.openHelper.writableDatabase.execSQL(
                """
                CREATE TRIGGER falhar_insert_historico
                BEFORE INSERT ON HISTORICO_LOCAL
                BEGIN
                    SELECT RAISE(ABORT, 'Falha simulada no histórico');
                END;
                """.trimIndent()
            )

            // Aplica a página de pull do servidor, esperando que uma exceção seja lançada devido à falha na inserção do histórico.
            assertThrows(Exception::class.java) {
                runBlocking {
                    repository.aplicarPaginaDoPull(
                        usuarioDonoId = usuarioId,
                        atendimentos = listOf(atendimento),
                        historicos = listOf(historico)
                    )
                }
            }

            // Verifica se o atendimento foi revertido corretamente no banco de dados.
            val recuperado = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimento.idAtendimento
            )

            // Verifica se o atendimento foi recuperado corretamente do banco de dados.
            assertNull(
                "O atendimento deveria ser revertido junto com a transação.",
                recuperado
            )

            // Verifica se o evento de histórico foi revertido corretamente no banco de dados.
            val historicosSalvos = database.historicoDao()
                .listarPorAtendimento(
                    usuarioDonoId = usuarioId,
                    idAtendimento = atendimento.idAtendimento
                )

            assertEquals(0, historicosSalvos.size) // Verifica se o evento de histórico foi recuperado corretamente do banco de dados. Size deve ser 0, indicando que não houve duplicação.
        }

    @Test
    // Teste para verificar se o repositório de atendimento não permite inserir um histórico de outro usuário.
    fun naoDeveAceitarHistoricoDeOutroUsuario() {
        // Cria um atendimento com dados de um servidor.
        val atendimento = criarAtendimentoServidor()

        // Salva o atendimento no banco de dados.
        val historicoOutroUsuario = criarHistorico(
            idAtendimento = atendimento.idAtendimento
        ).copy(usuarioDonoId = 2)

        // Verifica se uma exceção é lançada ao tentar inserir um histórico de outro usuário.
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.aplicarPaginaDoPull(
                    usuarioDonoId = usuarioId,
                    atendimentos = listOf(atendimento),
                    historicos = listOf(historicoOutroUsuario)
                )
            }
        }
    }


    @Test
    fun deveRemoverAtendimentoSincronizadoRecebidoComoTombstone() =
        runBlocking {
            val atendimento = criarAtendimentoServidor()

            database.atendimentoDao().salvarLocalmente(atendimento)

            val removidos = repository.aplicarRemocaoDoPull(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimento.idAtendimento
            )

            assertEquals(1, removidos)

            val recuperado = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimento.idAtendimento
            )

            assertNull(recuperado)
        }

    @Test
    fun naoDeveRemoverAtendimentoPendenteComTombstone() =
        runBlocking {
            val atendimento = criarAtendimentoServidor().copy(
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.PENDENTE_ENVIO,
                dadosJson = """{"descricao":"Alteração local pendente"}"""
            )

            database.atendimentoDao().salvarLocalmente(atendimento)

            val removidos = repository.aplicarRemocaoDoPull(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimento.idAtendimento
            )

            assertEquals(0, removidos)

            val recuperado = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimento.idAtendimento
            )

            assertNotNull(recuperado)
            assertEquals(
                SyncStatus.PENDENTE_ENVIO,
                recuperado?.statusLocal
            )
            assertEquals(
                atendimento.dadosJson,
                recuperado?.dadosJson
            )
        }

    @Test
    fun naoDeveRemoverAtendimentoEmConflitoComTombstone() =
        runBlocking {
            val atendimento = criarAtendimentoServidor().copy(
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.CONFLITO,
                dadosJson = """{"descricao":"Dados locais em conflito"}"""
            )

            database.atendimentoDao().salvarLocalmente(atendimento)

            val removidos = repository.aplicarRemocaoDoPull(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimento.idAtendimento
            )

            assertEquals(0, removidos)

            val recuperado = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimento.idAtendimento
            )

            assertNotNull(recuperado)
            assertEquals(
                SyncStatus.CONFLITO,
                recuperado?.statusLocal
            )
        }

    @Test
    // Teste para verificar se o repositório de atendimento não remove um atendimento de outro usuário ao receber um tombstone. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun tombstoneNaoDeveRemoverAtendimentoDeOutroUsuario() =
        runBlocking {
            // Cria um atendimento com dados de um servidor, mas com um usuário diferente do usuário dono do teste.
            val atendimento = criarAtendimentoServidor().copy(
                usuarioDonoId = 2
            )

            database.atendimentoDao().salvarLocalmente(atendimento) // Salva o atendimento no banco de dados.

            // Aplica a remoção do pull, tentando remover o atendimento de outro usuário.
            val removidos = repository.aplicarRemocaoDoPull(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimento.idAtendimento
            )

            assertEquals(0, removidos) // Verifica se nenhum atendimento foi removido, já que o atendimento pertence a outro usuário.

            // Verifica se o atendimento ainda existe no banco de dados, garantindo que não foi removido.
            val recuperado = repository.buscarAtendimento(
                usuarioDonoId = 2,
                idAtendimento = atendimento.idAtendimento
            )

            assertNotNull(recuperado) // Verifica se o atendimento foi recuperado corretamente do banco de dados.
        }

    @Test
    // Teste para verificar se o repositório de atendimento aplica corretamente um atendimento, um histórico e um tombstone na mesma página de pull. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun deveAplicarAtendimentoHistoricoETombstoneNaMesmaPagina() =
        runBlocking {
            // Atendimento que será removido pelo tombstone.
            val atendimentoRemovido = criarAtendimentoServidor()

            database.atendimentoDao().salvarLocalmente(
                atendimentoRemovido
            )

            // Atendimento novo que será recebido do servidor.
            val atendimentoNovo = criarAtendimentoServidor()

            // Cria um evento de histórico para o atendimento novo.
            val historico = criarHistorico(
                idAtendimento = atendimentoNovo.idAtendimento,
                idHistorico = 101L
            )

            // Aplica a página completa do pull, incluindo o atendimento novo, o histórico e o tombstone para remover o atendimento existente.
            repository.aplicarPaginaCompletaDoPull(
                usuarioDonoId = usuarioId,
                atendimentos = listOf(atendimentoNovo),
                historicos = listOf(historico),
                idsRemovidos = listOf(
                    atendimentoRemovido.idAtendimento
                )
            )

            // Verifica se o atendimento novo e o histórico foram salvos corretamente no banco de dados.
            val atendimentoSalvo = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimentoNovo.idAtendimento
            )

            // Verifica se o atendimento removido foi realmente excluído do banco de dados.
            val atendimentoExcluido = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimentoRemovido.idAtendimento
            )

            // Verifica se os eventos de histórico foram salvos corretamente no banco de dados.
            val historicosSalvos = database.historicoDao()
                .listarPorAtendimento(
                    usuarioDonoId = usuarioId,
                    idAtendimento = atendimentoNovo.idAtendimento
                )

            assertNotNull(atendimentoSalvo) // Verifica se o atendimento novo foi recuperado corretamente do banco de dados.
            assertNull(atendimentoExcluido) // Verifica se o atendimento removido foi realmente excluído do banco de dados.
            assertEquals(1, historicosSalvos.size) // Verifica se o evento de histórico foi recuperado corretamente do banco de dados.
            assertEquals( // Verifica se o ID do evento de histórico foi recuperado corretamente do banco de dados.
                historico.idHistorico,
                historicosSalvos.first().idHistorico
            )
        }

    @Test
    // Teste para verificar se o repositório de atendimento preserva um atendimento pendente durante a aplicação de uma página de pull. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun devePreservarAtendimentoPendenteDuranteAplicacaoDaPagina() =
        runBlocking {
            // Cria um atendimento pendente com dados de um servidor.
            val atendimentoPendente = criarAtendimentoServidor().copy(
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.PENDENTE_ENVIO,
                dadosJson = """{"descricao":"Alteração local pendente"}"""
            )

            // Salva o atendimento pendente no banco de dados.
            database.atendimentoDao().salvarLocalmente(
                atendimentoPendente
            )

            val atendimentoNovo = criarAtendimentoServidor() // Cria um novo atendimento com a mesma ID mas uma versão mais recente.

            // Aplica a página de pull do servidor, tentando atualizar o atendimento existente no banco de dados.
            repository.aplicarPaginaCompletaDoPull(
                usuarioDonoId = usuarioId,
                atendimentos = listOf(atendimentoNovo),
                historicos = emptyList(),
                idsRemovidos = listOf(
                    atendimentoPendente.idAtendimento
                )
            )

            // Verifica se o atendimento pendente foi atualizado corretamente no banco de dados.
            val pendenteRecuperado = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimentoPendente.idAtendimento
            )

            // Verifica se o atendimento novo foi atualizado corretamente no banco de dados.
            val novoRecuperado = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimentoNovo.idAtendimento
            )

            assertNotNull(pendenteRecuperado) // Verifica se o atendimento pendente foi recuperado corretamente do banco de dados.
            assertEquals( // Verifica se o status do atendimento pendente foi atualizado corretamente no banco de dados.
                SyncStatus.PENDENTE_ENVIO,
                pendenteRecuperado?.statusLocal
            )
            assertEquals( // Verifica se os dados do atendimento pendente foram preservados corretamente no banco de dados.
                atendimentoPendente.dadosJson,
                pendenteRecuperado?.dadosJson
            )
            assertNotNull(novoRecuperado)
        }

    @Test
    // Teste para verificar se o repositório de atendimento preserva um atendimento em conflito durante a aplicação de uma página de pull. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun devePreservarAtendimentoEmConflitoDuranteAplicacaoDaPagina() =
        runBlocking {
            // Cria um atendimento em conflito com dados de um servidor.
            val atendimentoConflito = criarAtendimentoServidor().copy(
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.CONFLITO,
                dadosJson = """{"descricao":"Dados locais em conflito"}"""
            )

            // Salva o atendimento em conflito no banco de dados.
            database.atendimentoDao().salvarLocalmente(
                atendimentoConflito
            )

            val atendimentoNovo = criarAtendimentoServidor() // Cria um novo atendimento com a mesma ID mas uma versão mais recente.

            // Aplica a página de pull do servidor, tentando atualizar o atendimento existente no banco de dados.
            repository.aplicarPaginaCompletaDoPull(
                usuarioDonoId = usuarioId,
                atendimentos = listOf(atendimentoNovo),
                historicos = emptyList(),
                idsRemovidos = listOf(
                    atendimentoConflito.idAtendimento
                )
            )

            // Verifica se o atendimento em conflito foi atualizado corretamente no banco de dados.
            val conflitoRecuperado = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimentoConflito.idAtendimento
            )

            assertNotNull(conflitoRecuperado) // Verifica se o atendimento em conflito foi recuperado corretamente do banco de dados.
            assertEquals( // Verifica se o status do atendimento em conflito foi atualizado corretamente no banco de dados.
                SyncStatus.CONFLITO,
                conflitoRecuperado?.statusLocal
            )
            assertEquals(
                atendimentoConflito.dadosJson,
                conflitoRecuperado?.dadosJson
            )
        }

    @Test
    // Teste para verificar se o repositório de atendimento reverte a transação em caso de falha na remoção do histórico.
    fun deveReverterAtendimentosEHistoricosQuandoHistoricoFalharNaPagina() =
        runBlocking {
            // Cria um atendimento com dados de um servidor.
            val atendimentoExistente = criarAtendimentoServidor()

            // Salva o atendimento no banco de dados.
            database.atendimentoDao().salvarLocalmente(
                atendimentoExistente
            )

            val atendimentoNovo = criarAtendimentoServidor() // Cria um novo atendimento com a mesma ID mas uma versão mais recente.

            // Cria um evento de histórico para o atendimento novo.
            val historico = criarHistorico(
                idAtendimento = atendimentoNovo.idAtendimento,
                idHistorico = 102L
            )

            // Cria um gatilho no banco de dados que simula uma falha na remoção do histórico, lançando uma exceção antes da remoção.
            database.openHelper.writableDatabase.execSQL(
                """
                CREATE TRIGGER falhar_historico_pagina_completa
                BEFORE INSERT ON HISTORICO_LOCAL
                BEGIN
                    SELECT RAISE(ABORT, 'Falha simulada no histórico');
                END;
                """.trimIndent()
            )

            // Verifica se uma exceção é lançada ao tentar remover o histórico.
            assertThrows(Exception::class.java) {
                runBlocking {
                    repository.aplicarPaginaCompletaDoPull(
                        usuarioDonoId = usuarioId,
                        atendimentos = listOf(atendimentoNovo),
                        historicos = listOf(historico),
                        idsRemovidos = listOf(
                            atendimentoExistente.idAtendimento
                        )
                    )
                }
            }

            // Verifica se os atendimentos foram revertidos corretamente no banco de dados.
            val novoRecuperado = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimentoNovo.idAtendimento
            )

            // Verifica se o histórico foi revertido corretamente no banco de dados.
            val existenteRecuperado = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimentoExistente.idAtendimento
            )

            // Verifica se os atendimentos foram revertidos corretamente no banco de dados.
            assertNull(
                "O atendimento novo deveria ter sido revertido.",
                novoRecuperado
            )

            // Verifica se o histórico foi revertido corretamente no banco de dados.
            assertNotNull(
                "O atendimento existente não deveria ter sido removido.",
                existenteRecuperado
            )

            // Verifica se os eventos de histórico foram revertidos corretamente no banco de dados.
            val historicosSalvos = database.historicoDao()
                .listarPorAtendimento(
                    usuarioDonoId = usuarioId,
                    idAtendimento = atendimentoNovo.idAtendimento
                )

            assertEquals(0, historicosSalvos.size) // Verifica se os eventos de histórico foram revertidos corretamente no banco de dados.
        }

    @Test
    // Teste para verificar se o repositório de atendimento reverte a transação em caso de falha na remoção do tombstone.
    fun deveReverterTodaPaginaQuandoTombstoneFalhar() =
        runBlocking {
            val atendimentoNovo = criarAtendimentoServidor() // Cria um novo atendimento com a mesma ID mas uma versão mais recente.

            val atendimentoRemovido = criarAtendimentoServidor() // Cria um atendimento com dados de um servidor.

            // Salva o atendimento removido no banco de dados.
            database.atendimentoDao().salvarLocalmente(
                atendimentoRemovido
            )

            // Cria um evento de histórico para o atendimento novo.
            val historico = criarHistorico(
                idAtendimento = atendimentoNovo.idAtendimento,
                idHistorico = 103L
            )

            // Cria um gatilho no banco de dados que simula uma falha na remoção do tombstone, lançando uma exceção antes da remoção.
            database.openHelper.writableDatabase.execSQL(
                """
                CREATE TRIGGER falhar_tombstone_pagina_completa
                BEFORE DELETE ON ATENDIMENTO_LOCAL
                BEGIN
                    SELECT RAISE(ABORT, 'Falha simulada no tombstone');
                END;
                """.trimIndent()
            )

            // Verifica se uma exceção é lançada ao tentar remover o tombstone.
            assertThrows(Exception::class.java) {
                runBlocking {
                    repository.aplicarPaginaCompletaDoPull(
                        usuarioDonoId = usuarioId,
                        atendimentos = listOf(atendimentoNovo),
                        historicos = listOf(historico),
                        idsRemovidos = listOf(
                            atendimentoRemovido.idAtendimento
                        )
                    )
                }
            }

            // Verifica se os atendimentos foram revertidos corretamente no banco de dados.
            val novoRecuperado = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimentoNovo.idAtendimento
            )

            // Verifica se o atendimento removido não foi removido do banco de dados.
            val removidoRecuperado = repository.buscarAtendimento(
                usuarioDonoId = usuarioId,
                idAtendimento = atendimentoRemovido.idAtendimento
            )

            // Verifica se os atendimentos foram revertidos corretamente no banco de dados.
            assertNull(
                "O atendimento novo deveria ter sido revertido.",
                novoRecuperado
            )

            // Verifica se o atendimento removido não foi removido do banco de dados.
            assertNotNull(
                "O atendimento removido deveria continuar existindo.",
                removidoRecuperado
            )

            // Verifica se os eventos de histórico foram revertidos corretamente no banco de dados.
            val historicosSalvos = database.historicoDao()
                .listarPorAtendimento(
                    usuarioDonoId = usuarioId,
                    idAtendimento = atendimentoNovo.idAtendimento
                )

            // Verifica se os eventos de histórico foram revertidos corretamente no banco de dados.
            assertEquals(
                "O histórico também deveria ter sido revertido.",
                0,
                historicosSalvos.size
            )
        }

    @Test
    // Teste para verificar se o repositório de atendimento remove um atendimento pendente.  Teste para verificar se o repositório de atendimento remove corretamente atendimentos sincronizados que não foram encontrados durante a resincronização. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun deveRemoverAtendimentoSincronizadoNaoEncontradoNaResincronizacao() =
        runBlocking {
            val atendimentoEncontrado = criarAtendimentoServidor()
            val atendimentoNaoEncontrado = criarAtendimentoServidor()

            database.atendimentoDao().salvarLocalmente(
                atendimentoEncontrado
            )
            database.atendimentoDao().salvarLocalmente(
                atendimentoNaoEncontrado
            )

            val quantidadeRemovida =
                repository.reconciliarResincronizacaoCompleta(
                    usuarioDonoId = usuarioId,
                    idsEncontradosNoServidor = setOf(
                        atendimentoEncontrado.idAtendimento
                    )
                )

            assertEquals(1, quantidadeRemovida)

            assertNotNull(
                repository.buscarAtendimento(
                    usuarioDonoId = usuarioId,
                    idAtendimento = atendimentoEncontrado.idAtendimento
                )
            )

            assertNull(
                repository.buscarAtendimento(
                    usuarioDonoId = usuarioId,
                    idAtendimento = atendimentoNaoEncontrado.idAtendimento
                )
            )
        }

    @Test
    // Teste para verificar se o repositório de atendimento remove corretamente atendimentos sincronizados que não foram encontrados durante a resincronização. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun devePreservarAtendimentoSincronizadoEncontradoNoServidor() =
        runBlocking {
            val atendimento = criarAtendimentoServidor()

            database.atendimentoDao().salvarLocalmente(atendimento)

            val quantidadeRemovida =
                repository.reconciliarResincronizacaoCompleta(
                    usuarioDonoId = usuarioId,
                    idsEncontradosNoServidor = setOf(
                        atendimento.idAtendimento
                    )
                )

            assertEquals(0, quantidadeRemovida)

            assertNotNull(
                repository.buscarAtendimento(
                    usuarioDonoId = usuarioId,
                    idAtendimento = atendimento.idAtendimento
                )
            )
        }

    @Test
    // Teste para verificar se o repositório de atendimento remove corretamente atendimentos sincronizados que não foram encontrados durante a resincronização. RunBlocking é usado para executar corrotinas de forma síncrona no contexto de teste.
    fun devePreservarRegistrosNaoSincronizadosNaReconciliacao() =
        runBlocking {
            val pendente = criarAtendimentoServidor().copy(
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.PENDENTE_ENVIO
            )

            val conflito = criarAtendimentoServidor().copy(
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.CONFLITO
            )

            val erro = criarAtendimentoServidor().copy(
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.ERRO
            )

            database.atendimentoDao().salvarLocalmente(pendente)
            database.atendimentoDao().salvarLocalmente(conflito)
            database.atendimentoDao().salvarLocalmente(erro)

            val quantidadeRemovida =
                repository.reconciliarResincronizacaoCompleta(
                    usuarioDonoId = usuarioId,
                    idsEncontradosNoServidor = emptySet()
                )

            assertEquals(0, quantidadeRemovida)

            assertNotNull(
                repository.buscarAtendimento(
                    usuarioDonoId = usuarioId,
                    idAtendimento = pendente.idAtendimento
                )
            )

            assertNotNull(
                repository.buscarAtendimento(
                    usuarioDonoId = usuarioId,
                    idAtendimento = conflito.idAtendimento
                )
            )

            assertNotNull(
                repository.buscarAtendimento(
                    usuarioDonoId = usuarioId,
                    idAtendimento = erro.idAtendimento
                )
            )
        }

    @Test
    // Teste para verificar se o repositório de atendimento remove corretamente atendimentos sincronizados que não foram encontrados durante a resincronização.
    fun naoDeveRemoverAtendimentosDeOutroUsuarioNaReconciliacao() =
        runBlocking {
            val atendimentoOutroUsuario = criarAtendimentoServidor().copy(
                usuarioDonoId = 2
            )

            database.atendimentoDao().salvarLocalmente(
                atendimentoOutroUsuario
            )

            val quantidadeRemovida =
                repository.reconciliarResincronizacaoCompleta(
                    usuarioDonoId = usuarioId,
                    idsEncontradosNoServidor = emptySet()
                )

            assertEquals(0, quantidadeRemovida)

            assertNotNull(
                repository.buscarAtendimento(
                    usuarioDonoId = 2,
                    idAtendimento = atendimentoOutroUsuario.idAtendimento
                )
            )
        }

    @Test
    // Teste para verificar se o repositório de atendimento remove corretamente atendimentos sincronizados que não foram encontrados durante a resincronização.
    fun listaVaziaDeveRemoverTodosSincronizadosEPreservarNaoSincronizados() =
        runBlocking {
            val sincronizado1 = criarAtendimentoServidor()
            val sincronizado2 = criarAtendimentoServidor()

            val pendente = criarAtendimentoServidor().copy(
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.PENDENTE_ENVIO
            )

            val conflito = criarAtendimentoServidor().copy(
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.CONFLITO
            )

            val erro = criarAtendimentoServidor().copy(
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.ERRO
            )

            listOf(
                sincronizado1,
                sincronizado2,
                pendente,
                conflito,
                erro
            ).forEach {
                database.atendimentoDao().salvarLocalmente(it)
            }

            val quantidadeRemovida =
                repository.reconciliarResincronizacaoCompleta(
                    usuarioDonoId = usuarioId,
                    idsEncontradosNoServidor = emptySet()
                )

            assertEquals(2, quantidadeRemovida)

            assertNull(
                repository.buscarAtendimento(
                    usuarioId,
                    sincronizado1.idAtendimento
                )
            )

            assertNull(
                repository.buscarAtendimento(
                    usuarioId,
                    sincronizado2.idAtendimento
                )
            )

            assertNotNull(
                repository.buscarAtendimento(
                    usuarioId,
                    pendente.idAtendimento
                )
            )

            assertNotNull(
                repository.buscarAtendimento(
                    usuarioId,
                    conflito.idAtendimento
                )
            )

            assertNotNull(
                repository.buscarAtendimento(
                    usuarioId,
                    erro.idAtendimento
                )
            )
        }

    @Test
    fun deveReverterTodaReconciliacaoQuandoUmaExclusaoFalhar() = runBlocking {
        val primeiro = criarAtendimentoServidor()
        val segundo = criarAtendimentoServidor()
        database.atendimentoDao().salvarLocalmente(primeiro)
        database.atendimentoDao().salvarLocalmente(segundo)

        // A segunda exclusão falha depois que a primeira já ocorreu na transação.
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER falhar_segunda_exclusao_reconciliacao
            BEFORE DELETE ON ATENDIMENTO_LOCAL
            WHEN OLD.usuarioDonoId = $usuarioId
                AND OLD.statusLocal = 'sincronizado'
                AND (SELECT COUNT(*) FROM ATENDIMENTO_LOCAL
                     WHERE usuarioDonoId = $usuarioId
                     AND statusLocal = 'sincronizado') = 1
            BEGIN
                SELECT RAISE(ABORT, 'Falha simulada durante a reconciliação');
            END;
            """.trimIndent()
        )

        assertThrows(Exception::class.java) {
            runBlocking {
                repository.reconciliarResincronizacaoCompleta(
                    usuarioDonoId = usuarioId,
                    idsEncontradosNoServidor = emptySet()
                )
            }
        }

        assertNotNull(
            repository.buscarAtendimento(usuarioId, primeiro.idAtendimento)
        )
        assertNotNull(
            repository.buscarAtendimento(usuarioId, segundo.idAtendimento)
        )
        assertEquals(
            2,
            database.atendimentoDao().listarIdsSincronizados(usuarioId).size
        )
    }

    @After
    // Finaliza o banco de dados após os testes.
    fun finalizar() {
        database.close()
    }
}
