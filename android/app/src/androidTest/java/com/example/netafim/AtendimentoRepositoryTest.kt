package com.example.netafim

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.netafim.core.modelo.Atendimento
import com.example.netafim.core.modelo.ItemDeAtendimento
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.OrigemAtendimento
import com.example.netafim.core.modelo.RegistroDoServidor
import com.example.netafim.core.modelo.ResultadoDaOperacao
import com.example.netafim.core.modelo.ResultadoAplicacaoPush
import com.example.netafim.core.modelo.SituacaoDeSincronizacao
import com.example.netafim.core.modelo.StatusAtendimento
import com.example.netafim.data.local.AtendimentoEntity
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.local.OrigemRegistro
import com.example.netafim.data.local.SyncStatus
import com.example.netafim.data.repository.AtendimentoRepository
import com.example.netafim.data.sync.SyncOperationStatus
import com.example.netafim.data.sync.SyncOperationEntity
import com.example.netafim.data.sync.SyncConflictEntity
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.runBlocking
import androidx.sqlite.db.SimpleSQLiteQuery
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue

// Indica que este teste será executado no ambiente Android.
@RunWith(AndroidJUnit4::class)
class AtendimentoRepositoryTest {

    // Contexto utilizado para criar o banco de teste.
    private lateinit var context: Context

    // Banco Room temporário utilizado exclusivamente neste teste.
    private lateinit var database: NetafimDatabase

    // Camada responsável por intermediar o acesso ao banco.
    private lateinit var repository: AtendimentoRepository

    // Prepara o banco e o Repository antes de cada teste.
    @Before
    fun configurar() {
        context = ApplicationProvider.getApplicationContext()

        // Cria um banco em memória, sem persistir dados no dispositivo.
        database = Room.inMemoryDatabaseBuilder(
            context,
            NetafimDatabase::class.java
        ).allowMainThreadQueries().build()

        // Injeta o banco de dados no Repository.
        repository = AtendimentoRepository(
            banco = database
        )
    }

    // Cria um atendimento sincronizado para testes.
    private fun criarAtendimentoSincronizado(
        usuarioDonoId: Int,
        idAtendimento: String = UUID.randomUUID().toString()
    ): AtendimentoEntity {
        return AtendimentoEntity(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = idAtendimento,
            numeroProtocolo = "OS-TESTE",
            dadosJson = """{"descricao":"Atendimento sincronizado"}""",
            origemRegistro = OrigemRegistro.SERVIDOR,
            statusLocal = SyncStatus.SINCRONIZADO,
            versaoBase = 1,
            syncSeqServidor = 1L,
            dataCriacaoLocal = System.currentTimeMillis()
        )
    }

    // Cria um atendimento local pendente e recupera a operação criada na fila.
    private suspend fun criarAtendimentoComOperacaoPendente(
        usuarioDonoId: Int,
        dadosJson: String
    ): Pair<AtendimentoEntity, SyncOperationEntity> {

        val atendimento = AtendimentoEntity(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = UUID.randomUUID().toString(),
            numeroProtocolo = null,
            dadosJson = dadosJson,
            origemRegistro = OrigemRegistro.LOCAL,
            statusLocal = SyncStatus.PENDENTE_ENVIO,
            versaoBase = 0,
            syncSeqServidor = null,
            dataCriacaoLocal = System.currentTimeMillis()
        )

        repository.salvarAtendimento(
            usuarioDonoId = usuarioDonoId,
            atendimento = atendimento
        )

        val operacoes = database.syncOperationDao().listarPorEstado(
            usuarioDonoId = usuarioDonoId,
            estado = SyncOperationStatus.PENDENTE
        )

        assertEquals(1, operacoes.size)

        return Pair(atendimento, operacoes.first())
    }

    // Simula que o coordenador reservou a operação para envio ao servidor.
    private suspend fun marcarOperacaoEmProcessamento(
        usuarioDonoId: Int,
        idOperacao: String,
    ) {
        val atualizadas = database.syncOperationDao().atualizarEstadoSeAtual(
            usuarioDonoId = usuarioDonoId,
            idOperacao = idOperacao,
            estadoAtual = SyncOperationStatus.PENDENTE,
            novoEstado = SyncOperationStatus.EM_PROCESSAMENTO,
        )

        assertEquals(1, atualizadas)
    }

    private fun criarRegistroDoServidor(
        idAtendimento: String = UUID.randomUUID().toString(),
        protocolo: String? = null,
        versao: Int = 1,
        syncSeq: Long = 1L
    ): RegistroDoServidor {
        val atendimento = Atendimento(
            item = ItemDeAtendimento(
                id = idAtendimento,
                protocolo = protocolo,
                motivo = MotivoAtendimento.DUVIDAS,
                status = StatusAtendimento.ABERTO,
                origem = OrigemAtendimento.NETAFIM,
                abertoEm = Instant.parse("2026-11-30T12:00:00Z"),
                nomeCliente = null,
                local = null,
                idTecnicoResponsavel = null,
                sincronizacao = SituacaoDeSincronizacao.SINCRONIZADO
            ),
            produtor = "Produtor",
            nomeFazenda = null,
            cidade = null,
            culturas = emptyList(),
            situacaoProjeto = null,
            tipoVenda = null,
            historico = emptyList(),
            conflito = null,
            erroDeEnvio = null,
            // O fixture não representa usuário solicitante nem atendimento concluído.
            idSolicitante = null,
            dataConclusao = null,
        )

        return RegistroDoServidor(
            atendimento = atendimento,
            versao = versao,
            syncSeq = syncSeq
        )
    }

    private suspend fun assertAtendimentoLocalPreservado(
        usuarioDonoId: Int,
        original: AtendimentoEntity,
        statusEsperado: String = SyncStatus.ERRO
    ) {
        val recuperado = repository.buscarAtendimento(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = original.idAtendimento
        )

        assertNotNull(recuperado)
        assertEquals(original.dadosJson, recuperado?.dadosJson)
        assertEquals(original.numeroProtocolo, recuperado?.numeroProtocolo)
        assertEquals(original.origemRegistro, recuperado?.origemRegistro)
        assertEquals(original.versaoBase, recuperado?.versaoBase)
        assertEquals(original.syncSeqServidor, recuperado?.syncSeqServidor)
        assertEquals(statusEsperado, recuperado?.statusLocal)
    }

    // Conta os marcadores persistidos para conferir que uma repetição não cria outro registro.
    private fun contarResultadosAplicados(
        usuarioDonoId: Int,
        idOperacao: String,
        banco: NetafimDatabase = database,
    ): Int {
        val cursor = banco.openHelper.readableDatabase.query(
            SimpleSQLiteQuery(
                "SELECT COUNT(*) FROM RESULTADO_PUSH_APLICADO WHERE usuarioDonoId = ? AND idOperacao = ?",
                arrayOf<Any>(usuarioDonoId, idOperacao),
            ),
        )
        return cursor.use {
            it.moveToFirst()
            it.getInt(0)
        }
    }

    // Verifica se o Repository consegue salvar e recuperar um atendimento.
    @Test
    fun deveSalvarEBuscarAtendimento() = runBlocking {

        // Gera um identificador único para o atendimento.
        val id = UUID.randomUUID().toString()

        val usuarioDonoId = 1 // ID do usuário proprietário do atendimento.

        // Cria um atendimento fictício para o teste.
        val atendimento = AtendimentoEntity(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = id,
            numeroProtocolo = null,
            dadosJson = """{"descricao":"Teste do Repository"}""",
            origemRegistro = OrigemRegistro.LOCAL, // Atendimento criado no próprio dispositivo.
            statusLocal = SyncStatus.PENDENTE_ENVIO, // Atendimento aguardando sincronização com o servidor.
            versaoBase = 0,
            syncSeqServidor = null,
            dataCriacaoLocal = System
                .currentTimeMillis()
        )

        // Solicita ao Repository que salve o atendimento.
        repository.salvarAtendimento(
            usuarioDonoId = usuarioDonoId,
            atendimento = atendimento
        )

        // Busca as operações pendentes criadas na fila de sincronização.
        val operacoes = database.syncOperationDao().listarPorEstado(
            usuarioDonoId = usuarioDonoId,
            estado = SyncOperationStatus.PENDENTE
        )

        // Verifica se foi criada exatamente uma operação pendente.
        assertEquals(1, operacoes.size)

        // Recupera a operação criada para o atendimento.
        val operacao = operacoes.first()

        // Verifica se o identificador da operação foi gerado.
        assertNotNull(operacao.idOperacao)
        assertEquals(false, operacao.idOperacao.isBlank())

        // Verifica se a operação pertence ao usuário correto.
        assertEquals(usuarioDonoId, operacao.usuarioDonoId)

        // Verifica se a operação está vinculada ao atendimento correto.
        assertEquals("atendimento", operacao.entidade)
        assertEquals(id, operacao.id)

        // Verifica se o tipo da operação é criação.
        assertEquals("criar", operacao.tipo)

        // Verifica se os dados enviados correspondem aos dados do atendimento.
        assertEquals(atendimento.dadosJson, operacao.campos)

        // Busca o atendimento pelo identificador utilizado na gravação.
        val recuperado = repository.buscarAtendimento(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = id
        )

        // Verifica se o atendimento foi encontrado.
        assertNotNull(
            "O atendimento deveria ter sido encontrado.",
            recuperado
        )

        // Confirma se o identificador foi preservado.
        assertEquals(id, recuperado?.idAtendimento)

        // Confirma se os dados JSON foram preservados.
        assertEquals(atendimento.dadosJson, recuperado?.dadosJson)

        // Confirma se o status foi preservado.
        assertEquals(atendimento.statusLocal, recuperado?.statusLocal)

        // Confirma se a origem foi preservada.
        assertEquals(atendimento.origemRegistro, recuperado?.origemRegistro)
    }

    // Verifica se a transação desfaz o atendimento quando a inclusão da operação na fila de sincronização falha.
    @Test
    fun deveDesfazerAtendimentoQuandoFalharInsercaoNaFila() = runBlocking {

        // Gera um identificador único para o atendimento.
        val usuarioDonoId = 1
        val id = UUID.randomUUID().toString()

        // Cria um atendimento fictício para o teste.
        val atendimento = AtendimentoEntity(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = id,
            numeroProtocolo = null,
            dadosJson = """{"descricao":"Teste de rollback"}""",
            origemRegistro = OrigemRegistro.LOCAL,
            statusLocal = SyncStatus.PENDENTE_ENVIO,
            versaoBase = 0,
            syncSeqServidor = null,
            dataCriacaoLocal = System.currentTimeMillis()
        )

        // Cria um gatilho que simula uma falha ao inserir na fila.
        database.openHelper.writableDatabase.execSQL(
            """
        CREATE TRIGGER falhar_insert_operacao_sync
        BEFORE INSERT ON OPERACAO_SYNC
        BEGIN
            SELECT RAISE(ABORT, 'Falha simulada na fila');
        END;
        """.trimIndent()
        )

        // A gravação deve falhar quando tentar inserir a operação.
        assertThrows(Exception::class.java) {
            runBlocking {
                repository.salvarAtendimento(
                    usuarioDonoId = usuarioDonoId,
                    atendimento = atendimento
                )
            }
        }

        // Confirma que o atendimento também foi desfeito.
        val recuperado = repository.buscarAtendimento(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = id
        )

        // Verifica se o atendimento não foi encontrado, indicando que a transação foi revertida.
        assertNull(
            "O atendimento não deveria permanecer no banco após o rollback.",
            recuperado
        )

        // Confirma que nenhuma operação foi mantida na fila.
        val quantidadeOperacoes = database.syncOperationDao()
            .contarOperacoes(usuarioDonoId)

        assertEquals(0, quantidadeOperacoes) // Verifica se não há operações pendentes para o usuário.
    }

    @Test
        fun naoDeveSalvarAtendimentoDeOutroUsuario() = runBlocking {
        val atendimento = AtendimentoEntity(
            idAtendimento = UUID.randomUUID().toString(),
            usuarioDonoId = 1,
            numeroProtocolo = null,
            dadosJson = """{"descricao":"Atendimento de teste"}""",
            origemRegistro = OrigemRegistro.LOCAL,
            statusLocal = SyncStatus.PENDENTE_ENVIO,
            versaoBase = 0,
            syncSeqServidor = null,
            dataCriacaoLocal = System.currentTimeMillis()
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.salvarAtendimento(
                    usuarioDonoId = 2,
                    atendimento = atendimento
                )
            }
        }

        val recuperado = repository.buscarAtendimento(
            usuarioDonoId = 1,
            idAtendimento = atendimento.idAtendimento
        )

        assertNull(recuperado)
    }

    // Verifica se a exclusão de atendimentos de um usuário não afeta os atendimentos de outro usuário.
    @Test
    fun excluirAtendimentosDeUmUsuarioNaoAfetaOutro() = runBlocking {
        val atendimentoA = criarAtendimentoSincronizado( // Cria um atendimento sincronizado para testes.
            usuarioDonoId = 1 // ID do usuário proprietário do atendimento.
        )

        // Cria outro atendimento sincronizado para testes.
        val atendimentoB = criarAtendimentoSincronizado(
            usuarioDonoId = 2
        )

        database.atendimentoDao().salvarLocalmente(atendimentoA) // Salva os atendimentos no banco.
        database.atendimentoDao().salvarLocalmente(atendimentoB)

        val removidos = repository.excluirAtendimentosDoUsuario(1) // Tenta excluir os atendimentos do usuário 1.

        assertEquals(1, removidos) // Verifica se apenas um atendimento foi removido.

        // Verifica se o atendimento foi realmente excluído.
        assertNull(
            repository.buscarAtendimento(1, atendimentoA.idAtendimento)
        )

        // Verifica se o outro atendimento não foi excluído.
        assertNotNull(
            repository.buscarAtendimento(2, atendimentoB.idAtendimento)
        )
    }

    @Test
    // Verifica se a exclusão de um atendimento sincronizado não pode ser realizada.
    fun deveExcluirAtendimentoSincronizadoSemPendencias() = runBlocking {
        val usuarioId = 1 // ID do usuário proprietário do atendimento.
        val id = UUID.randomUUID().toString() // Gera um identificador único para o atendimento.

        // Cria um atendimento sincronizado para testes.
        database.atendimentoDao().salvarLocalmente(
            criarAtendimentoSincronizado(usuarioId, id)
        )

        // Tenta excluir o atendimento.
        val removidos = repository.excluirAtendimento(usuarioId, id)

        assertEquals(1, removidos) // Verifica se apenas um atendimento foi removido.

        // Verifica se o atendimento foi realmente excluído.
        assertNull(
            repository.buscarAtendimento(usuarioId, id)
        )
    }

    @Test
    // Verifica se a exclusão de um atendimento pendente não pode ser realizada.
    fun naoDeveExcluirAtendimentoPendente() = runBlocking {
        val usuarioId = 1 // ID do usuário proprietário do atendimento.
        val id = UUID.randomUUID().toString() // Gera um identificador único para o atendimento.

        // Cria um atendimento pendente para testes.
        val atendimento = AtendimentoEntity(
            usuarioDonoId = usuarioId,
            idAtendimento = id,
            numeroProtocolo = null,
            dadosJson = """{"descricao":"Pendente"}""",
            origemRegistro = OrigemRegistro.LOCAL,
            statusLocal = SyncStatus.PENDENTE_ENVIO,
            versaoBase = 0,
            syncSeqServidor = null,
            dataCriacaoLocal = System.currentTimeMillis()
        )

        database.atendimentoDao().salvarLocalmente(atendimento) // Salva o atendimento no banco.

        // Tenta excluir o atendimento.
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.excluirAtendimento(usuarioId, id)
            }
        }

        assertNotNull(repository.buscarAtendimento(usuarioId, id)) // Verifica se o atendimento ainda está no banco.
    }

    @Test
    // Verifica se a exclusão de um atendimento com operação na fila não pode ser realizada.
    fun naoDeveExcluirAtendimentoComOperacaoNaFila() = runBlocking {
        val usuarioId = 1 // ID do usuário proprietário do atendimento.
        val id = UUID.randomUUID().toString() // Gera um identificador único para o atendimento.

        // Cria um atendimento sincronizado para testes.
        database.atendimentoDao().salvarLocalmente(
            criarAtendimentoSincronizado(usuarioId, id)
        )

        // Cria uma operação de sincronização associada ao atendimento.
        database.syncOperationDao().inserir(
            SyncOperationEntity(
                idOperacao = UUID.randomUUID().toString(),
                usuarioDonoId = usuarioId,
                entidade = "atendimento",
                id = id,
                tipo = "atualizar",
                versaoBase = 1,
                campos = """{"descricao":"Atualização"}""",
                feitoEm = "2026-11-23T12:00:00.000Z",
                estado = SyncOperationStatus.PENDENTE
            )
        )

        // Tenta excluir o atendimento.
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.excluirAtendimento(usuarioId, id)
            }
        }

        assertNotNull(repository.buscarAtendimento(usuarioId, id)) // Verifica se o atendimento ainda está no banco.
    }

    @Test
    // Verifica se a exclusão de um atendimento com conflito não pode ser realizada.
    fun naoDeveExcluirAtendimentoComConflito() = runBlocking {
        val usuarioId = 1 // ID do usuário proprietário do atendimento.
        val id = UUID.randomUUID().toString() // Gera um identificador único para o atendimento.

        // Cria um atendimento sincronizado para testes.
        database.atendimentoDao().salvarLocalmente(
            criarAtendimentoSincronizado(usuarioId, id)
        )

        // Cria um conflito associado ao atendimento.
        database.syncConflictDao().inserir(
            SyncConflictEntity(
                idConflito = UUID.randomUUID().toString(),
                usuarioDonoId = usuarioId,
                idAtendimento = id,
                registroLocalJson = """{"origem":"local"}""",
                registroServidorJson = """{"origem":"servidor"}""",
                versaoLocal = 2,
                versaoServidor = 3,
                dataIdentificacao = System.currentTimeMillis()
            )
        )

        // Tenta excluir o atendimento.
        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.excluirAtendimento(usuarioId, id)
            }
        }

        assertNotNull(repository.buscarAtendimento(usuarioId, id)) // Verifica se o atendimento ainda está no banco.
    }

    @Test
    // Verifica se a confirmação de PUSH bem-sucedida atualiza o atendimento.
    fun deveConfirmarPushBemSucedido() = runBlocking {

        val usuarioDonoId = 1
        val idAtendimento = UUID.randomUUID().toString()

        val atendimento = AtendimentoEntity(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = idAtendimento,
            numeroProtocolo = null,
            dadosJson = """{"descricao":"Atendimento antes do PUSH"}""",
            origemRegistro = OrigemRegistro.LOCAL,
            statusLocal = SyncStatus.PENDENTE_ENVIO,
            versaoBase = 0,
            syncSeqServidor = null,
            dataCriacaoLocal = System.currentTimeMillis()
        )

        // Salva o atendimento e cria sua operação pendente.
        repository.salvarAtendimento(
            usuarioDonoId = usuarioDonoId,
            atendimento = atendimento
        )

        // Recupera a operação criada na fila.
        val operacoes = database.syncOperationDao().listarPorEstado(
            usuarioDonoId = usuarioDonoId,
            estado = SyncOperationStatus.PENDENTE
        )

        assertEquals(1, operacoes.size)

        val operacao = operacoes.first()

        // Simula os dados completos retornados pelo servidor.
        val dadosJsonServidor =
            """{"descricao":"Atendimento confirmado pelo servidor","status":"aberto"}"""

        // Confirma o sucesso do PUSH.
        repository.confirmarPushBemSucedido(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao,
            idAtendimento = idAtendimento,
            numeroProtocolo = "NET-2026-001",
            dadosJsonServidor = dadosJsonServidor,
            versaoBase = 1,
            syncSeqServidor = 10L
        )

        // Verifica se o atendimento foi atualizado.
        val atendimentoAtualizado = repository.buscarAtendimento(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = idAtendimento
        )

        assertNotNull(atendimentoAtualizado)

        assertEquals(
            dadosJsonServidor,
            atendimentoAtualizado?.dadosJson
        )

        assertEquals(
            "NET-2026-001",
            atendimentoAtualizado?.numeroProtocolo
        )

        assertEquals(
            OrigemRegistro.SERVIDOR,
            atendimentoAtualizado?.origemRegistro
        )

        assertEquals(
            SyncStatus.SINCRONIZADO,
            atendimentoAtualizado?.statusLocal
        )

        assertEquals(1, atendimentoAtualizado?.versaoBase)
        assertEquals(10L, atendimentoAtualizado?.syncSeqServidor)

        // Verifica se a operação foi removida da fila.
        val operacaoRemovida = database.syncOperationDao().buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao
        )

        assertNull(operacaoRemovida)
    }

    @Test
    // Verifica se a transação desfaz o atendimento quando a remoção da operação na fila de sincronização falha.
    fun deveDesfazerConfirmacaoPushQuandoFalharRemocaoDaFila() = runBlocking {

        val usuarioDonoId = 1
        val idAtendimento = UUID.randomUUID().toString()

        val atendimento = AtendimentoEntity(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = idAtendimento,
            numeroProtocolo = null,
            dadosJson = """{"descricao":"Atendimento original"}""",
            origemRegistro = OrigemRegistro.LOCAL,
            statusLocal = SyncStatus.PENDENTE_ENVIO,
            versaoBase = 0,
            syncSeqServidor = null,
            dataCriacaoLocal = System.currentTimeMillis()
        )

        // Cria o atendimento e sua operação pendente.
        repository.salvarAtendimento(
            usuarioDonoId = usuarioDonoId,
            atendimento = atendimento
        )

        val operacoes = database.syncOperationDao().listarPorEstado(
            usuarioDonoId = usuarioDonoId,
            estado = SyncOperationStatus.PENDENTE
        )

        assertEquals(1, operacoes.size)

        val operacao = operacoes.first()

        // Simula uma falha ao tentar remover a operação da fila.
        database.openHelper.writableDatabase.execSQL(
            """
        CREATE TRIGGER falhar_delete_operacao_sync
        BEFORE DELETE ON OPERACAO_SYNC
        BEGIN
            SELECT RAISE(ABORT, 'Falha simulada ao remover operação');
        END;
        """.trimIndent()
        )

        // A confirmação deve falhar.
        assertThrows(Exception::class.java) {
            runBlocking {
                repository.confirmarPushBemSucedido(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    idAtendimento = idAtendimento,
                    numeroProtocolo = "NET-2026-002",
                    dadosJsonServidor =
                        """{"descricao":"Atendimento atualizado pelo servidor"}""",
                    versaoBase = 1,
                    syncSeqServidor = 20L
                )
            }
        }

        // O atendimento deve continuar com seus dados originais.
        val atendimentoRecuperado = repository.buscarAtendimento(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = idAtendimento
        )

        assertNotNull(atendimentoRecuperado)

        assertEquals(
            atendimento.dadosJson,
            atendimentoRecuperado?.dadosJson
        )

        assertEquals(
            SyncStatus.PENDENTE_ENVIO,
            atendimentoRecuperado?.statusLocal
        )

        assertEquals(
            OrigemRegistro.LOCAL,
            atendimentoRecuperado?.origemRegistro
        )

        assertNull(atendimentoRecuperado?.numeroProtocolo)
        assertEquals(0, atendimentoRecuperado?.versaoBase)
        assertNull(atendimentoRecuperado?.syncSeqServidor)

        // A operação também deve continuar na fila.
        val operacaoRecuperada = database.syncOperationDao().buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao
        )

        assertNotNull(operacaoRecuperada)
    }

    @Test
    // Verifica se o registro de conflito durante o PUSH é realizado corretamente.
    fun deveRegistrarConflitoPushComSucesso() = runBlocking {

        val usuarioDonoId = 1

        val dadosJsonLocal =
            """{"descricao":"Atendimento preenchido localmente"}"""

        val dadosJsonServidor =
            """{"descricao":"Atendimento registrado no servidor"}"""

        val (atendimento, operacao) =
            criarAtendimentoComOperacaoPendente(
                usuarioDonoId = usuarioDonoId,
                dadosJson = dadosJsonLocal
            )

        // Registra o conflito recebido durante o PUSH.
        repository.registrarConflitoPush(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao,
            idAtendimento = atendimento.idAtendimento,
            registroServidorJson = dadosJsonServidor,
            versaoServidor = 5
        )

        // Recupera o conflito registrado.
        val conflitos = database.syncConflictDao().listarPorAtendimento(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = atendimento.idAtendimento
        )

        assertEquals(1, conflitos.size)

        val conflito = conflitos.first()

        // Verifica se os dois registros foram preservados.
        assertEquals(dadosJsonLocal, conflito.registroLocalJson)
        assertEquals(dadosJsonServidor, conflito.registroServidorJson)

        assertEquals(0, conflito.versaoLocal)
        assertEquals(5, conflito.versaoServidor)

        assertEquals(usuarioDonoId, conflito.usuarioDonoId)
        assertEquals(atendimento.idAtendimento, conflito.idAtendimento)

        // Verifica se o atendimento continua com os dados locais.
        val atendimentoAtualizado = repository.buscarAtendimento(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = atendimento.idAtendimento
        )

        assertNotNull(atendimentoAtualizado)

        assertEquals(
            dadosJsonLocal,
            atendimentoAtualizado?.dadosJson
        )

        assertEquals(
            SyncStatus.CONFLITO,
            atendimentoAtualizado?.statusLocal
        )

        assertEquals(
            OrigemRegistro.LOCAL,
            atendimentoAtualizado?.origemRegistro
        )

        // Verifica se a operação foi atualizada na fila.
        val operacaoAtualizada = database.syncOperationDao().buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao
        )

        assertNotNull(operacaoAtualizada)

        assertEquals(
            SyncOperationStatus.CONFLITO,
            operacaoAtualizada?.estado
        )
    }

    @Test
    // Verifica se a transação desfaz o atendimento quando a inserção do conflito na tabela de conflitos falha.
    fun deveDesfazerRegistroDeConflitoQuandoFalharInsercao() = runBlocking {

        val usuarioDonoId = 1

        val dadosJsonLocal =
            """{"descricao":"Atendimento local original"}"""

        val dadosJsonServidor =
            """{"descricao":"Atendimento do servidor"}"""

        val (atendimento, operacao) =
            criarAtendimentoComOperacaoPendente(
                usuarioDonoId = usuarioDonoId,
                dadosJson = dadosJsonLocal
            )

        // Simula uma falha na inserção do conflito.
        database.openHelper.writableDatabase.execSQL(
            """
        CREATE TRIGGER falhar_insert_conflito_sync
        BEFORE INSERT ON CONFLITO_SYNC
        BEGIN
            SELECT RAISE(ABORT, 'Falha simulada ao inserir conflito');
        END;
        """.trimIndent()
        )

        // A operação deve falhar.
        assertThrows(Exception::class.java) {
            runBlocking {
                repository.registrarConflitoPush(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    idAtendimento = atendimento.idAtendimento,
                    registroServidorJson = dadosJsonServidor,
                    versaoServidor = 5
                )
            }
        }

        // Nenhum conflito deve permanecer no banco.
        val quantidadeConflitos =
            database.syncConflictDao().contarConflitosDoAtendimento(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = atendimento.idAtendimento
            )

        assertEquals(0, quantidadeConflitos)

        // O atendimento deve permanecer inalterado.
        val atendimentoRecuperado = repository.buscarAtendimento(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = atendimento.idAtendimento
        )

        assertNotNull(atendimentoRecuperado)

        assertEquals(
            dadosJsonLocal,
            atendimentoRecuperado?.dadosJson
        )

        assertEquals(
            SyncStatus.PENDENTE_ENVIO,
            atendimentoRecuperado?.statusLocal
        )

        // A operação deve continuar pendente.
        val operacaoRecuperada = database.syncOperationDao().buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao
        )

        assertNotNull(operacaoRecuperada)

        assertEquals(
            SyncOperationStatus.PENDENTE,
            operacaoRecuperada?.estado
        )
    }

    @Test
    // Verifica se a transação desfaz o atendimento quando a atualização do atendimento local falha.
    fun deveDesfazerRegistroDeConflitoQuandoFalharAtualizacaoAtendimento() = runBlocking {

        val usuarioDonoId = 1

        val dadosJsonLocal =
            """{"descricao":"Atendimento local original"}"""

        val dadosJsonServidor =
            """{"descricao":"Atendimento do servidor"}"""

        val (atendimento, operacao) =
            criarAtendimentoComOperacaoPendente(
                usuarioDonoId = usuarioDonoId,
                dadosJson = dadosJsonLocal
            )

        // Simula uma falha ao atualizar o atendimento.
        database.openHelper.writableDatabase.execSQL(
            """
        CREATE TRIGGER falhar_update_atendimento_local
        BEFORE UPDATE ON ATENDIMENTO_LOCAL
        BEGIN
            SELECT RAISE(ABORT, 'Falha simulada ao atualizar atendimento');
        END;
        """.trimIndent()
        )

        assertThrows(Exception::class.java) {
            runBlocking {
                repository.registrarConflitoPush(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    idAtendimento = atendimento.idAtendimento,
                    registroServidorJson = dadosJsonServidor,
                    versaoServidor = 5
                )
            }
        }

        // A inserção do conflito também deve ter sido desfeita.
        val quantidadeConflitos =
            database.syncConflictDao().contarConflitosDoAtendimento(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = atendimento.idAtendimento
            )

        assertEquals(0, quantidadeConflitos)

        // O atendimento deve continuar com seus dados e status originais.
        val atendimentoRecuperado = repository.buscarAtendimento(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = atendimento.idAtendimento
        )

        assertNotNull(atendimentoRecuperado)

        assertEquals(
            dadosJsonLocal,
            atendimentoRecuperado?.dadosJson
        )

        assertEquals(
            SyncStatus.PENDENTE_ENVIO,
            atendimentoRecuperado?.statusLocal
        )

        // A operação deve continuar pendente.
        val operacaoRecuperada = database.syncOperationDao().buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao
        )

        assertNotNull(operacaoRecuperada)

        assertEquals(
            SyncOperationStatus.PENDENTE,
            operacaoRecuperada?.estado
        )
    }

    @Test
    // Verifica se a transação desfaz o atendimento quando a atualização da operação local falha.
    fun deveDesfazerRegistroDeConflitoQuandoFalharAtualizacaoOperacao() = runBlocking {

        val usuarioDonoId = 1

        val dadosJsonLocal =
            """{"descricao":"Atendimento local original"}"""

        val dadosJsonServidor =
            """{"descricao":"Atendimento do servidor"}"""

        val (atendimento, operacao) =
            criarAtendimentoComOperacaoPendente(
                usuarioDonoId = usuarioDonoId,
                dadosJson = dadosJsonLocal
            )

        // Simula uma falha ao atualizar a operação de sincronização.
        database.openHelper.writableDatabase.execSQL(
            """
        CREATE TRIGGER falhar_update_operacao_sync
        BEFORE UPDATE ON OPERACAO_SYNC
        BEGIN
            SELECT RAISE(ABORT, 'Falha simulada ao atualizar operação');
        END;
        """.trimIndent()
        )

        assertThrows(Exception::class.java) {
            runBlocking {
                repository.registrarConflitoPush(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    idAtendimento = atendimento.idAtendimento,
                    registroServidorJson = dadosJsonServidor,
                    versaoServidor = 5
                )
            }
        }

        // O conflito inserido anteriormente deve ter sido removido pelo rollback.
        val quantidadeConflitos =
            database.syncConflictDao().contarConflitosDoAtendimento(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = atendimento.idAtendimento
            )

        assertEquals(0, quantidadeConflitos)

        // A atualização do atendimento também deve ter sido desfeita.
        val atendimentoRecuperado = repository.buscarAtendimento(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = atendimento.idAtendimento
        )

        assertNotNull(atendimentoRecuperado)

        assertEquals(
            dadosJsonLocal,
            atendimentoRecuperado?.dadosJson
        )

        assertEquals(
            SyncStatus.PENDENTE_ENVIO,
            atendimentoRecuperado?.statusLocal
        )

        assertEquals(
            OrigemRegistro.LOCAL,
            atendimentoRecuperado?.origemRegistro
        )

        // A operação deve continuar pendente.
        val operacaoRecuperada = database.syncOperationDao().buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao
        )

        assertNotNull(operacaoRecuperada)

        assertEquals(
            SyncOperationStatus.PENDENTE,
            operacaoRecuperada?.estado
        )
    }

    @Test
    fun deveMapearCriadoAtualizadoEDuplicadoIgualComoSucesso() = runBlocking {
        val criarResultado: List<(RegistroDoServidor) -> ResultadoDaOperacao> = listOf(
            { ResultadoDaOperacao.Criado(it) },
            { ResultadoDaOperacao.Atualizado(it) },
            { ResultadoDaOperacao.DuplicadoIgual(it) }
        )

        criarResultado.forEachIndexed { indice, criar ->
            val usuarioDonoId = 20 + indice
            val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
                usuarioDonoId = usuarioDonoId,
                dadosJson = """{"descricao":"Conteúdo local $indice"}"""
            )
            val registro = criarRegistroDoServidor(
                idAtendimento = atendimento.idAtendimento,
                protocolo = "NET-2026-$indice",
                versao = indice + 1,
                syncSeq = 100L + indice
            )
            val jsonServidor = """{"id":"${atendimento.idAtendimento}","origem":"servidor-$indice"}"""

            // Simula a reserva da operação pelo coordenador para envio ao servidor.
            marcarOperacaoEmProcessamento(usuarioDonoId, operacao.idOperacao)

            val resultadoAplicacao = repository.aplicarResultadoPush(
                usuarioDonoId = usuarioDonoId,
                idOperacao = operacao.idOperacao,
                idAtendimento = atendimento.idAtendimento,
                resultado = criar(registro),
                registroServidorJson = jsonServidor
            )

            assertEquals(ResultadoAplicacaoPush.Aplicado, resultadoAplicacao)

            val atendimentoAtualizado = repository.buscarAtendimento(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = atendimento.idAtendimento
            )
            assertEquals(jsonServidor, atendimentoAtualizado?.dadosJson)
            assertEquals("NET-2026-$indice", atendimentoAtualizado?.numeroProtocolo)
            assertEquals(SyncStatus.SINCRONIZADO, atendimentoAtualizado?.statusLocal)
            assertEquals(indice + 1, atendimentoAtualizado?.versaoBase)
            assertEquals(100L + indice, atendimentoAtualizado?.syncSeqServidor)
            assertNull(database.syncOperationDao().buscarPorId(usuarioDonoId, operacao.idOperacao))
        }
    }

    @Test
    // A resposta já aplicada deve sobreviver à reabertura do banco após a operação sair da fila.
    fun deveReconhecerMesmoResultadoPushAposRemocaoDaFilaEReinicio() = runBlocking {
        val usuarioDonoId = 41
        val nomeBanco = "resultado-push-${UUID.randomUUID()}.db"
        var bancoPersistente = Room.databaseBuilder(
            context,
            NetafimDatabase::class.java,
            nomeBanco,
        ).allowMainThreadQueries().build()

        try {
            val atendimento = AtendimentoEntity(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = UUID.randomUUID().toString(),
                numeroProtocolo = null,
                dadosJson = """{"descricao":"Conteúdo local"}""",
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.PENDENTE_ENVIO,
                versaoBase = 0,
                syncSeqServidor = null,
                dataCriacaoLocal = System.currentTimeMillis(),
            )
            val repositoryAntesDoReinicio = AtendimentoRepository(bancoPersistente)
            repositoryAntesDoReinicio.salvarAtendimento(usuarioDonoId, atendimento)
            val operacao = bancoPersistente.syncOperationDao()
                .listarPorEstado(usuarioDonoId, SyncOperationStatus.PENDENTE)
                .single()


            val resposta = ResultadoDaOperacao.Criado(
                criarRegistroDoServidor(
                    idAtendimento = atendimento.idAtendimento,
                    protocolo = "NET-41",
                ),
            )
            val jsonOriginal = """{"id":"${atendimento.idAtendimento}","nome":null,"versao":1}"""
            val jsonComOrdemDiferente = """{ "versao": 1, "id": "${atendimento.idAtendimento}", "nome": null }"""

            // Simula a reserva da operação pelo coordenador para envio ao servidor.
            val operacoesAtualizadas = bancoPersistente.syncOperationDao()
                .atualizarEstadoSeAtual(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    estadoAtual = SyncOperationStatus.PENDENTE,
                    novoEstado = SyncOperationStatus.EM_PROCESSAMENTO,
                )

            assertEquals(1, operacoesAtualizadas)

            val primeiro = repositoryAntesDoReinicio.aplicarResultadoPush(
                usuarioDonoId = usuarioDonoId,
                idOperacao = operacao.idOperacao,
                idAtendimento = atendimento.idAtendimento,
                resultado = resposta,
                registroServidorJson = jsonOriginal,
            )

            // Fecha o primeiro banco e o reabre pelo mesmo arquivo para simular uma nova instância do app.
            bancoPersistente.close()
            bancoPersistente = Room.databaseBuilder(
                context,
                NetafimDatabase::class.java,
                nomeBanco,
            ).allowMainThreadQueries().build()
            val repositoryAposReinicio = AtendimentoRepository(bancoPersistente)
            val segundo = repositoryAposReinicio.aplicarResultadoPush(
                usuarioDonoId = usuarioDonoId,
                idOperacao = operacao.idOperacao,
                idAtendimento = atendimento.idAtendimento,
                resultado = resposta,
                registroServidorJson = jsonComOrdemDiferente,
            )

            assertEquals(ResultadoAplicacaoPush.Aplicado, primeiro)
            assertEquals(ResultadoAplicacaoPush.JaAplicado, segundo)
            assertEquals(1, contarResultadosAplicados(usuarioDonoId, operacao.idOperacao, bancoPersistente))
            assertEquals(
                jsonOriginal,
                repositoryAposReinicio.buscarAtendimento(usuarioDonoId, atendimento.idAtendimento)?.dadosJson,
            )
            assertNull(bancoPersistente.syncOperationDao().buscarPorId(usuarioDonoId, operacao.idOperacao))
        } finally {
            bancoPersistente.close()
            context.deleteDatabase(nomeBanco)
        }
    }

    @Test
    // Uma resposta diferente para o mesmo UUID é diagnosticada sem sobrescrever a primeira aplicação.
    fun devePreservarResultadoAnteriorQuandoMesmaOperacaoRecebeRespostaDivergente() = runBlocking {
        val usuarioDonoId = 42
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Conteúdo local"}""",
        )
        val registro = criarRegistroDoServidor(idAtendimento = atendimento.idAtendimento, protocolo = "NET-42")
        val jsonOriginal = """{"id":"${atendimento.idAtendimento}","descricao":"primeiro"}"""

        // Simula a reserva da operação pelo coordenador para envio ao servidor.
        marcarOperacaoEmProcessamento(usuarioDonoId, operacao.idOperacao)

        assertEquals(
            ResultadoAplicacaoPush.Aplicado,
            repository.aplicarResultadoPush(
                usuarioDonoId = usuarioDonoId,
                idOperacao = operacao.idOperacao,
                idAtendimento = atendimento.idAtendimento,
                resultado = ResultadoDaOperacao.Criado(registro),
                registroServidorJson = jsonOriginal,
            ),
        )
        val divergente = repository.aplicarResultadoPush(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao,
            idAtendimento = atendimento.idAtendimento,
            resultado = ResultadoDaOperacao.Criado(registro),
            registroServidorJson = """{"id":"${atendimento.idAtendimento}","descricao":"alterado"}""",
        )

        assertEquals(ResultadoAplicacaoPush.ResultadoDivergenteParaOperacao(operacao.idOperacao), divergente)
        assertEquals(jsonOriginal, repository.buscarAtendimento(usuarioDonoId, atendimento.idAtendimento)?.dadosJson)
        assertEquals(1, contarResultadosAplicados(usuarioDonoId, operacao.idOperacao))
    }

    // Uma resposta obsoleta não cria confirmação; o mesmo UUID pode ser reprocessado quando a fila estiver disponível.
    @Test
    fun respostaObsoletaNaoMarcaResultadoEPermiteReprocessarMesmoUuid() = runBlocking {
        val usuarioDonoId = 43
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Recuperável"}""",
        )
        val registro = criarRegistroDoServidor(idAtendimento = atendimento.idAtendimento)
        val jsonServidor = """{"id":"${atendimento.idAtendimento}"}"""

        database.syncOperationDao().removerPorId(usuarioDonoId, operacao.idOperacao)

        val respostaObsoleta = repository.aplicarResultadoPush(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao,
            idAtendimento = atendimento.idAtendimento,
            resultado = ResultadoDaOperacao.Criado(registro),
            registroServidorJson = jsonServidor,
        )

        assertEquals(ResultadoAplicacaoPush.RespostaObsoleta, respostaObsoleta)
        assertEquals(0, contarResultadosAplicados(usuarioDonoId, operacao.idOperacao))
        assertEquals(
            SyncStatus.PENDENTE_ENVIO,
            repository.buscarAtendimento(usuarioDonoId, atendimento.idAtendimento)?.statusLocal,
        )

        database.syncOperationDao().inserir(operacao)
        marcarOperacaoEmProcessamento(usuarioDonoId, operacao.idOperacao)

        val reprocessado = repository.aplicarResultadoPush(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao,
            idAtendimento = atendimento.idAtendimento,
            resultado = ResultadoDaOperacao.Criado(registro),
            registroServidorJson = jsonServidor,
        )

        assertEquals(ResultadoAplicacaoPush.Aplicado, reprocessado)
        assertEquals(1, contarResultadosAplicados(usuarioDonoId, operacao.idOperacao))
    }

    // Verifica se a aplicação de uma resposta obsoleta não altera o estado da operação quando ela já saiu do processamento.
    @Test
    fun naoDeveAplicarRespostaQuandoOperacaoJaSaiuDeEmProcessamento() = runBlocking {
        val estadosObsoletos = listOf(
            SyncOperationStatus.PENDENTE,
            SyncOperationStatus.ERRO,
            SyncOperationStatus.REJEITADA,
            SyncOperationStatus.CONFLITO,
        )

        estadosObsoletos.forEachIndexed { indice, estadoObsoleto ->
            val usuarioDonoId = 50 + indice
            val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
                usuarioDonoId = usuarioDonoId,
                dadosJson = """{"descricao":"Resposta antiga $indice"}""",
            )

            if (estadoObsoleto != SyncOperationStatus.PENDENTE) {
                val atualizadas = database.syncOperationDao().atualizarEstadoSeAtual(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    estadoAtual = SyncOperationStatus.PENDENTE,
                    novoEstado = estadoObsoleto,
                )
                assertEquals(1, atualizadas)
            }

            val resposta = repository.aplicarResultadoPush(
                usuarioDonoId = usuarioDonoId,
                idOperacao = operacao.idOperacao,
                idAtendimento = atendimento.idAtendimento,
                resultado = ResultadoDaOperacao.Criado(
                    criarRegistroDoServidor(atendimento.idAtendimento)
                ),
                registroServidorJson = """{"id":"${atendimento.idAtendimento}"}""",
            )

            assertEquals(ResultadoAplicacaoPush.RespostaObsoleta, resposta)

            val operacaoSalva = database.syncOperationDao().buscarPorId(
                usuarioDonoId,
                operacao.idOperacao,
            )

            assertEquals(estadoObsoleto, operacaoSalva?.estado)
            assertEquals(
                atendimento.dadosJson,
                repository.buscarAtendimento(
                    usuarioDonoId,
                    atendimento.idAtendimento,
                )?.dadosJson,
            )
            assertEquals(
                SyncStatus.PENDENTE_ENVIO,
                repository.buscarAtendimento(
                    usuarioDonoId,
                    atendimento.idAtendimento,
                )?.statusLocal,
            )
            assertEquals(
                0,
                contarResultadosAplicados(usuarioDonoId, operacao.idOperacao),
            )
        }
    }

    @Test
    // O registro de aplicação pertence ao proprietário, mesmo quando o UUID aparece em outra conta.
    fun resultadoAplicadoEhIsoladoPorProprietario() = runBlocking {
        val usuarioDonoId = 44
        val outroUsuarioId = 45
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Proprietário certo"}""",
        )
        database.resultadoPushAplicadoDao().inserir(
            com.example.netafim.data.sync.ResultadoPushAplicadoEntity(
                usuarioDonoId = outroUsuarioId,
                idOperacao = operacao.idOperacao,
                idAtendimento = atendimento.idAtendimento,
                tipoResultado = "Criado",
                fingerprint = "outro-proprietario",
                aplicadoEm = 1L,
            ),
        )

        // Simula a reserva da operação pelo coordenador para envio ao servidor.
        marcarOperacaoEmProcessamento(usuarioDonoId, operacao.idOperacao)

        val aplicado = repository.aplicarResultadoPush(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao,
            idAtendimento = atendimento.idAtendimento,
            resultado = ResultadoDaOperacao.Criado(criarRegistroDoServidor(atendimento.idAtendimento)),
            registroServidorJson = """{"id":"${atendimento.idAtendimento}"}""",
        )

        assertEquals(ResultadoAplicacaoPush.Aplicado, aplicado)
        assertEquals(1, contarResultadosAplicados(usuarioDonoId, operacao.idOperacao))
        assertEquals(1, contarResultadosAplicados(outroUsuarioId, operacao.idOperacao))
    }

    @Test
    fun deveMapearDuplicidadeComConteudoDiferenteComoConflitoSemReenvio() = runBlocking {
        val usuarioDonoId = 30
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Edição local preservada"}"""
        )
        val registro = criarRegistroDoServidor(
            idAtendimento = atendimento.idAtendimento,
            versao = 5,
            syncSeq = 200L
        )
        val jsonServidor = """{"id":"${atendimento.idAtendimento}","descricao":"Versão do servidor"}"""

        // Simula a reserva da operação pelo coordenador para envio ao servidor.
        marcarOperacaoEmProcessamento(usuarioDonoId, operacao.idOperacao)

        repository.aplicarResultadoPush(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao,
            idAtendimento = atendimento.idAtendimento,
            resultado = ResultadoDaOperacao.DuplicidadeComConteudoDiferente(
                registroDoServidor = registro,
                mensagem = "O identificador já existe com outro conteúdo."
            ),
            registroServidorJson = jsonServidor
        )

        val atendimentoSalvo = repository.buscarAtendimento(usuarioDonoId, atendimento.idAtendimento)
        val operacaoSalva = database.syncOperationDao().buscarPorId(usuarioDonoId, operacao.idOperacao)
        val conflito = database.syncConflictDao().listarPorAtendimento(
            usuarioDonoId,
            atendimento.idAtendimento
        ).single()

        assertEquals(atendimento.dadosJson, atendimentoSalvo?.dadosJson)
        assertEquals(SyncStatus.CONFLITO, atendimentoSalvo?.statusLocal)
        assertEquals(SyncOperationStatus.CONFLITO, operacaoSalva?.estado)
        assertEquals(operacao.idOperacao, operacaoSalva?.idOperacao)
        assertEquals(atendimento.dadosJson, conflito.registroLocalJson)
        assertEquals(jsonServidor, conflito.registroServidorJson)
        assertEquals(5, conflito.versaoServidor)
        assertTrue(database.syncOperationDao().listarPorEstado(usuarioDonoId, SyncOperationStatus.PENDENTE).isEmpty())
    }

    @Test
    fun deveMapearConflitoDeVersaoUsandoVersaoAtualDoServidor() = runBlocking {
        val usuarioDonoId = 31
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Alteração local ainda preservada"}"""
        )
        val registro = criarRegistroDoServidor(
            idAtendimento = atendimento.idAtendimento,
            versao = 4,
            syncSeq = 201L
        )
        val jsonServidor = """{"id":"${atendimento.idAtendimento}","descricao":"Estado atual"}"""

        // Simula a reserva da operação pelo coordenador para envio ao servidor.
        marcarOperacaoEmProcessamento(usuarioDonoId, operacao.idOperacao)

        repository.aplicarResultadoPush(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao,
            idAtendimento = atendimento.idAtendimento,
            resultado = ResultadoDaOperacao.ConflitoDeVersao(
                versaoAtualDoServidor = 9,
                registroDoServidor = registro
            ),
            registroServidorJson = jsonServidor
        )

        val atendimentoSalvo = repository.buscarAtendimento(usuarioDonoId, atendimento.idAtendimento)
        val operacaoSalva = database.syncOperationDao().buscarPorId(usuarioDonoId, operacao.idOperacao)
        val conflito = database.syncConflictDao().listarPorAtendimento(
            usuarioDonoId,
            atendimento.idAtendimento
        ).single()

        assertEquals(atendimento.dadosJson, atendimentoSalvo?.dadosJson)
        assertEquals(SyncStatus.CONFLITO, atendimentoSalvo?.statusLocal)
        assertEquals(SyncOperationStatus.CONFLITO, operacaoSalva?.estado)
        assertEquals(jsonServidor, conflito.registroServidorJson)
        assertEquals(9, conflito.versaoServidor)
        assertTrue(database.syncOperationDao().listarPorEstado(usuarioDonoId, SyncOperationStatus.PENDENTE).isEmpty())
    }

    @Test
    fun deveRegistrarRejeicaoPushPreservandoDadosEDetalhes() = runBlocking {
        val usuarioDonoId = 1
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Conteúdo local que deve permanecer"}"""
        )
        val antesDoRegistro = System.currentTimeMillis()

        // Simula a reserva da operação pelo coordenador para envio ao servidor.
        marcarOperacaoEmProcessamento(usuarioDonoId, operacao.idOperacao)

        repository.aplicarResultadoPush(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao,
            idAtendimento = atendimento.idAtendimento,
            resultado = ResultadoDaOperacao.Rejeitada(
                status = 400,
                codigo = "valor_invalido",
                mensagem = "Há campos inválidos.",
                erros = mapOf(
                    "descricao" to "Campo obrigatório.",
                    "data" to "Formato inválido."
                )
            )
        )

        assertAtendimentoLocalPreservado(usuarioDonoId, atendimento)

        val operacaoRegistrada = database.syncOperationDao().buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao
        )
        assertNotNull(operacaoRegistrada)
        assertEquals(SyncOperationStatus.REJEITADA, operacaoRegistrada?.estado)
        assertEquals("valor_invalido", operacaoRegistrada?.codigoErro)
        assertEquals("Há campos inválidos.", operacaoRegistrada?.mensagemErro)
        assertEquals(400, operacaoRegistrada?.httpStatus)
        assertTrue((operacaoRegistrada?.dataUltimoErro ?: 0L) >= antesDoRegistro)
        assertEquals(
            1,
            database.syncOperationDao().contarOperacoesDoAtendimento(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = atendimento.idAtendimento
            )
        )
        assertTrue(
            database.syncOperationDao().listarPorEstado(
                usuarioDonoId = usuarioDonoId,
                estado = SyncOperationStatus.PENDENTE
            ).isEmpty()
        )

        val detalhes = JSONObject(requireNotNull(operacaoRegistrada?.detalhesErroJson))
        assertEquals("Campo obrigatório.", detalhes.getString("descricao"))
        assertEquals("Formato inválido.", detalhes.getString("data"))
    }

    @Test
    fun deveRegistrarOperacaoReutilizadaComoErroSemInventarStatusHttp() = runBlocking {
        val usuarioDonoId = 1
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Preservar reutilizada"}"""
        )

        // Simula a reserva da operação pelo coordenador para envio ao servidor.
        marcarOperacaoEmProcessamento(usuarioDonoId, operacao.idOperacao)

        repository.aplicarResultadoPush(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao,
            idAtendimento = atendimento.idAtendimento,
            resultado = ResultadoDaOperacao.OperacaoReutilizada
        )

        assertAtendimentoLocalPreservado(usuarioDonoId, atendimento)
        val operacaoRegistrada = database.syncOperationDao().buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao
        )
        assertNotNull(operacaoRegistrada)
        assertEquals(SyncOperationStatus.ERRO, operacaoRegistrada?.estado)
        assertEquals("operacao_reutilizada", operacaoRegistrada?.codigoErro)
        assertTrue(operacaoRegistrada?.mensagemErro.orEmpty().isNotBlank())
        assertEquals(null, operacaoRegistrada?.detalhesErroJson)
        assertEquals(null, operacaoRegistrada?.httpStatus)
        assertNotNull(operacaoRegistrada?.dataUltimoErro)
        assertEquals(
            1,
            database.syncOperationDao().contarOperacoesDoAtendimento(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = atendimento.idAtendimento
            )
        )
        assertTrue(
            database.syncOperationDao().listarPorEstado(
                usuarioDonoId = usuarioDonoId,
                estado = SyncOperationStatus.PENDENTE
            ).isEmpty()
        )
    }

    @Test
    fun devePreservarCodigoDesconhecidoSemRetryAutomatico() = runBlocking {
        val usuarioDonoId = 1
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Preservar desconhecida"}"""
        )
        val codigoDesconhecido = "resultado_novo_v2"

        // Simula a reserva da operação pelo coordenador para envio ao servidor.
        marcarOperacaoEmProcessamento(usuarioDonoId, operacao.idOperacao)

        repository.aplicarResultadoPush(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao,
            idAtendimento = atendimento.idAtendimento,
            resultado = ResultadoDaOperacao.Desconhecido(codigoDesconhecido)
        )

        assertAtendimentoLocalPreservado(usuarioDonoId, atendimento)
        val operacaoRegistrada = database.syncOperationDao().buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao
        )
        assertNotNull(operacaoRegistrada)
        assertEquals(SyncOperationStatus.ERRO, operacaoRegistrada?.estado)
        assertEquals(codigoDesconhecido, operacaoRegistrada?.codigoErro)
        assertTrue(
            operacaoRegistrada?.mensagemErro.orEmpty().contains("Atualize o aplicativo")
        )
        assertEquals(null, operacaoRegistrada?.httpStatus)
        assertEquals(
            1,
            database.syncOperationDao().contarOperacoesDoAtendimento(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = atendimento.idAtendimento
            )
        )
        assertTrue(
            database.syncOperationDao().listarPorEstado(
                usuarioDonoId = usuarioDonoId,
                estado = SyncOperationStatus.PENDENTE
            ).isEmpty()
        )
    }

    @Test
    fun deveTratarDuplicado409SemRegistroComoErroSemReenvio() = runBlocking {
        val usuarioDonoId = 32
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Preservar duplicado invisível"}"""
        )

        // Simula a reserva da operação pelo coordenador para envio ao servidor.
        marcarOperacaoEmProcessamento(usuarioDonoId, operacao.idOperacao)

        repository.aplicarResultadoPush(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao,
            idAtendimento = atendimento.idAtendimento,
            resultado = ResultadoDaOperacao.Rejeitada(
                status = 409,
                codigo = "duplicado",
                mensagem = "O identificador já está em uso.",
                erros = emptyMap()
            )
        )

        val atendimentoSalvo = repository.buscarAtendimento(usuarioDonoId, atendimento.idAtendimento)
        val operacaoSalva = database.syncOperationDao().buscarPorId(usuarioDonoId, operacao.idOperacao)

        assertEquals(atendimento.dadosJson, atendimentoSalvo?.dadosJson)
        assertEquals(SyncStatus.ERRO, atendimentoSalvo?.statusLocal)
        assertEquals(SyncOperationStatus.ERRO, operacaoSalva?.estado)
        assertEquals("duplicado", operacaoSalva?.codigoErro)
        assertEquals(409, operacaoSalva?.httpStatus)
        assertEquals(1, database.syncOperationDao().contarOperacoesDoAtendimento(usuarioDonoId, atendimento.idAtendimento))
        assertTrue(database.syncOperationDao().listarPorEstado(usuarioDonoId, SyncOperationStatus.PENDENTE).isEmpty())
    }

    @Test
    fun deveRejeitar409DuplicadoQueIncluiRegistroDoServidor() = runBlocking {
        val usuarioDonoId = 34
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Edição local"}"""
        )
        val registro = criarRegistroDoServidor(idAtendimento = atendimento.idAtendimento)

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.aplicarResultadoPush(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    idAtendimento = atendimento.idAtendimento,
                    resultado = ResultadoDaOperacao.Rejeitada(
                        status = 409,
                        codigo = "duplicado",
                        mensagem = "O identificador já existe.",
                        erros = emptyMap()
                    ),
                    registroServidorJson = """{"id":"${atendimento.idAtendimento}"}"""
                )
            }
        }

        assertAtendimentoLocalPreservado(
            usuarioDonoId = usuarioDonoId,
            original = atendimento,
            statusEsperado = SyncStatus.PENDENTE_ENVIO
        )
        assertEquals(
            SyncOperationStatus.PENDENTE,
            database.syncOperationDao().buscarPorId(usuarioDonoId, operacao.idOperacao)?.estado
        )
        assertEquals(atendimento.idAtendimento, registro.atendimento.item.id)
    }

    @Test
    fun naoDeveTratarHttp500ComoRejeicaoNemTrocarIdDaOperacao() = runBlocking {
        val usuarioDonoId = 35
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Falha de transporte mantém fila"}"""
        )

        assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                repository.aplicarResultadoPush(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    idAtendimento = atendimento.idAtendimento,
                    resultado = ResultadoDaOperacao.Rejeitada(
                        status = 500,
                        codigo = "erro_banco",
                        mensagem = "Falha temporária do servidor.",
                        erros = emptyMap()
                    )
                )
            }
        }

        assertAtendimentoLocalPreservado(
            usuarioDonoId = usuarioDonoId,
            original = atendimento,
            statusEsperado = SyncStatus.PENDENTE_ENVIO
        )
        val operacaoMantida = database.syncOperationDao().buscarPorId(
            usuarioDonoId,
            operacao.idOperacao
        )
        assertEquals(operacao.idOperacao, operacaoMantida?.idOperacao)
        assertEquals(SyncOperationStatus.PENDENTE, operacaoMantida?.estado)
        assertTrue(
            database.syncOperationDao()
                .listarPorEstado(usuarioDonoId, SyncOperationStatus.PENDENTE)
                .any { it.idOperacao == operacao.idOperacao }
        )
    }

    @Test
    fun naoDeveReduzirReutilizacaoDeOperacaoARejeicaoGenerica() = runBlocking {
        val usuarioDonoId = 33
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Reutilização tem tipo próprio"}"""
        )

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.aplicarResultadoPush(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    idAtendimento = atendimento.idAtendimento,
                    resultado = ResultadoDaOperacao.Rejeitada(
                        status = 409,
                        codigo = "operacao_reutilizada",
                        mensagem = "A operação foi reutilizada.",
                        erros = emptyMap()
                    )
                )
            }
        }

        assertAtendimentoLocalPreservado(
            usuarioDonoId = usuarioDonoId,
            original = atendimento,
            statusEsperado = SyncStatus.PENDENTE_ENVIO
        )
        assertEquals(
            SyncOperationStatus.PENDENTE,
            database.syncOperationDao().buscarPorId(usuarioDonoId, operacao.idOperacao)?.estado
        )
    }

    @Test
    fun naoDeveAplicarResultadoPushIncompativelComErro() = runBlocking {
        val usuarioDonoId = 1
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Resultado incompatível"}"""
        )

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.registrarErroPush(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    idAtendimento = atendimento.idAtendimento,
                    resultado = ResultadoDaOperacao.Criado(criarRegistroDoServidor())
                )
            }
        }

        assertAtendimentoLocalPreservado(
            usuarioDonoId = usuarioDonoId,
            original = atendimento,
            statusEsperado = SyncStatus.PENDENTE_ENVIO
        )
        val operacaoRecuperada = database.syncOperationDao().buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao
        )
        assertEquals(SyncOperationStatus.PENDENTE, operacaoRecuperada?.estado)
        assertEquals(null, operacaoRecuperada?.codigoErro)
    }

    @Test
    fun naoDeveAlterarRegistrosDeOutroProprietarioAoRegistrarErroPush() = runBlocking {
        val usuarioDonoId = 1
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Proprietário original"}"""
        )

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.registrarErroPush(
                    usuarioDonoId = 2,
                    idOperacao = operacao.idOperacao,
                    idAtendimento = atendimento.idAtendimento,
                    resultado = ResultadoDaOperacao.Desconhecido("novo_codigo")
                )
            }
        }

        assertAtendimentoLocalPreservado(
            usuarioDonoId = usuarioDonoId,
            original = atendimento,
            statusEsperado = SyncStatus.PENDENTE_ENVIO
        )
        val operacaoRecuperada = database.syncOperationDao().buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao
        )
        assertEquals(SyncOperationStatus.PENDENTE, operacaoRecuperada?.estado)
        assertEquals(null, operacaoRecuperada?.codigoErro)
    }

    @Test
    fun deveReverterAtendimentoQuandoAtualizacaoDeErroNaoAfetarLinha() = runBlocking {
        val usuarioDonoId = 1
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Rollback no atendimento"}"""
        )
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER ignorar_update_atendimento_erro
            BEFORE UPDATE ON ATENDIMENTO_LOCAL
            WHEN OLD.usuarioDonoId = $usuarioDonoId
                AND OLD.idAtendimento = '${atendimento.idAtendimento}'
            BEGIN
                SELECT RAISE(IGNORE);
            END;
            """.trimIndent()
        )

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.registrarErroPush(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    idAtendimento = atendimento.idAtendimento,
                    resultado = ResultadoDaOperacao.Desconhecido("novo_codigo")
                )
            }
        }

        assertAtendimentoLocalPreservado(
            usuarioDonoId = usuarioDonoId,
            original = atendimento,
            statusEsperado = SyncStatus.PENDENTE_ENVIO
        )
        val operacaoRecuperada = database.syncOperationDao().buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao
        )
        assertEquals(SyncOperationStatus.PENDENTE, operacaoRecuperada?.estado)
    }

    @Test
    fun deveReverterErroDoAtendimentoQuandoAtualizacaoDaOperacaoNaoAfetarLinha() = runBlocking {
        val usuarioDonoId = 1
        val (atendimento, operacao) = criarAtendimentoComOperacaoPendente(
            usuarioDonoId = usuarioDonoId,
            dadosJson = """{"descricao":"Rollback na operação"}"""
        )
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER ignorar_update_operacao_erro
            BEFORE UPDATE ON OPERACAO_SYNC
            WHEN OLD.usuarioDonoId = $usuarioDonoId
                AND OLD.idOperacao = '${operacao.idOperacao}'
            BEGIN
                SELECT RAISE(IGNORE);
            END;
            """.trimIndent()
        )

        assertThrows(IllegalStateException::class.java) {
            runBlocking {
                repository.registrarErroPush(
                    usuarioDonoId = usuarioDonoId,
                    idOperacao = operacao.idOperacao,
                    idAtendimento = atendimento.idAtendimento,
                    resultado = ResultadoDaOperacao.Rejeitada(
                        status = 422,
                        codigo = "regra_de_negocio",
                        mensagem = "Rejeitada",
                        erros = emptyMap()
                    )
                )
            }
        }

        assertAtendimentoLocalPreservado(
            usuarioDonoId = usuarioDonoId,
            original = atendimento,
            statusEsperado = SyncStatus.PENDENTE_ENVIO
        )
        val operacaoRecuperada = database.syncOperationDao().buscarPorId(
            usuarioDonoId = usuarioDonoId,
            idOperacao = operacao.idOperacao
        )
        assertEquals(SyncOperationStatus.PENDENTE, operacaoRecuperada?.estado)
        assertEquals(null, operacaoRecuperada?.codigoErro)
    }

    // Fecha o banco após a execução do teste.
    @After
    fun finalizar() {
        database.close()
    }
}
