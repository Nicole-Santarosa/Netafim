package com.example.netafim

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.netafim.data.local.AtendimentoEntity
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.local.OrigemRegistro
import com.example.netafim.data.local.SyncStatus
import java.util.UUID
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import android.database.sqlite.SQLiteConstraintException

@RunWith(AndroidJUnit4::class)
class AtendimentoDaoTest {

    // Contexto do aplicativo utilizado para acessar os arquivos do dispositivo.
    private lateinit var context: Context

    // Nome exclusivo do banco de dados utilizado nos testes do DAO.
    private val nomeBanco = "netafim_dao_teste.db"

    // Instância do banco de dados utilizada durante os testes.
    private lateinit var database: NetafimDatabase

    // Identificadores fictícios de usuários para verificar o isolamento dos dados.
    private val usuarioA = 1
    private val usuarioB = 2

    @Before
    fun configurar() {
        // Obtém o contexto de teste do Android.
        context = ApplicationProvider.getApplicationContext()

        // Apaga um eventual banco de teste de uma execução anterior.
        context.deleteDatabase(nomeBanco)

        // Cria uma nova instância do banco de dados de teste.
        database = abrirBanco()
    }

    // Cria uma instância do banco apontando para o arquivo SQLite de teste.
    private fun abrirBanco(): NetafimDatabase {
        return Room.databaseBuilder(
            context,
            NetafimDatabase::class.java,
            nomeBanco
        ).build()
    }

    // Cria um atendimento fictício para reutilizar nos diferentes testes.
    private fun criarAtendimento(
        usuarioDonoId: Int,
        idAtendimento: String = UUID.randomUUID().toString(),
        descricao: String = "Atendimento de teste"
    ): AtendimentoEntity {
        return AtendimentoEntity(
            usuarioDonoId = usuarioDonoId,
            idAtendimento = idAtendimento,
            numeroProtocolo = null,
            dadosJson = """{"descricao":"$descricao"}""",
            origemRegistro = OrigemRegistro.LOCAL,
            statusLocal = SyncStatus.PENDENTE_ENVIO,
            versaoBase = 0,
            syncSeqServidor = null,
            dataCriacaoLocal = System.currentTimeMillis()
        )
    }

    @Test
    fun usuarioConsegueRecuperarSeuProprioAtendimento() = runBlocking {
        // Cria um atendimento pertencente ao usuário A.
        val atendimento = criarAtendimento(usuarioA)

        // Insere o atendimento localmente no banco de dados.
        database.atendimentoDao().salvarLocalmente(atendimento)

        // Busca o atendimento utilizando o proprietário e seu identificador.
        val recuperado = database.atendimentoDao()
            .buscarPorId(usuarioA, atendimento.idAtendimento)

        // Confirma que o atendimento foi encontrado.
        assertEquals(atendimento.idAtendimento, recuperado?.idAtendimento)

        // Confirma que o atendimento pertence ao usuário A.
        assertEquals(usuarioA, recuperado?.usuarioDonoId)
    }

    @Test
    fun usuarioNaoConsegueRecuperarAtendimentoDeOutroUsuario() = runBlocking {
        // Cria um atendimento pertencente ao usuário A.
        val atendimento = criarAtendimento(usuarioA)

        // Salva o atendimento no banco de dados.
        database.atendimentoDao().salvarLocalmente(atendimento)

        // Tenta buscar o atendimento utilizando o ID do usuário B.
        val recuperado = database.atendimentoDao()
            .buscarPorId(usuarioB, atendimento.idAtendimento)

        // Confirma que a consulta não retorna dados de outro usuário.
        assertNull(recuperado)
    }

    @Test
    fun usuariosDiferentesPodemTerAtendimentosComMesmoId() = runBlocking {
        // Gera um identificador que será compartilhado pelos dois registros.
        val idCompartilhado = UUID.randomUUID().toString()

        // Cria um atendimento para o usuário A.
        val atendimentoA = criarAtendimento(
            usuarioDonoId = usuarioA,
            idAtendimento = idCompartilhado,
            descricao = "Atendimento do usuario A"
        )

        // Cria outro atendimento com o mesmo ID, mas pertencente ao usuário B.
        val atendimentoB = criarAtendimento(
            usuarioDonoId = usuarioB,
            idAtendimento = idCompartilhado,
            descricao = "Atendimento do usuario B"
        )

        // Salva os dois registros no banco de dados.
        database.atendimentoDao().salvarLocalmente(atendimentoA)
        database.atendimentoDao().salvarLocalmente(atendimentoB)

        // Recupera separadamente os registros de cada proprietário.
        val recuperadoA = database.atendimentoDao()
            .buscarPorId(usuarioA, idCompartilhado)

        val recuperadoB = database.atendimentoDao()
            .buscarPorId(usuarioB, idCompartilhado)

        // Confirma que os dois registros foram encontrados.
        assertEquals(usuarioA, recuperadoA?.usuarioDonoId)
        assertEquals(usuarioB, recuperadoB?.usuarioDonoId)

        // Confirma que os dados de cada usuário permanecem independentes.
        assertNotEquals(
            recuperadoA?.dadosJson,
            recuperadoB?.dadosJson
        )
    }

    @Test
    fun inserirRegistroExistenteNaoSubstituiDadosOriginais() = runBlocking {
        // Cria e salva o primeiro atendimento.
        val atendimentoOriginal = criarAtendimento(
            usuarioDonoId = usuarioA,
            descricao = "Dados originais"
        )

        database.atendimentoDao().salvarLocalmente(atendimentoOriginal)

        // Cria outro atendimento com a mesma chave primária,
        // mas com dados diferentes.
        val atendimentoDuplicado = atendimentoOriginal.copy(
            dadosJson = """{"descricao":"Dados substitutos"}"""
        )

        // Tenta inserir novamente o mesmo registro.
        // A estratégia ABORT deve impedir a substituição dos dados existentes.
        assertThrows(SQLiteConstraintException::class.java) {
            runBlocking {
                database.atendimentoDao()
                    .salvarLocalmente(atendimentoDuplicado)
            }
        }

        // Recupera o registro original após a tentativa de inserção.
        val recuperado = database.atendimentoDao()
            .buscarPorId(usuarioA, atendimentoOriginal.idAtendimento)

        // Confirma que os dados originais foram preservados.
        assertEquals(
            atendimentoOriginal.dadosJson,
            recuperado?.dadosJson
        )
    }

    @Test
    // Verifica se a atualização do atendimento ocorre apenas quando a versão recebida é maior que a versão existente.
    fun atualizaAtendimentoQuandoVersaoRecebidaEMaior() = runBlocking {
        val original = criarAtendimento(usuarioA).copy(
            origemRegistro = OrigemRegistro.SERVIDOR,
            statusLocal = SyncStatus.SINCRONIZADO,
            versaoBase = 2,
            syncSeqServidor = 100L
        )

        database.atendimentoDao().salvarLocalmente(original)

        val linhasAtualizadas = database.atendimentoDao()
            .atualizarSeSincronizado(
                usuarioDonoId = usuarioA,
                idAtendimento = original.idAtendimento,
                numeroProtocolo = "NET-001",
                dadosJson = """{"descricao":"Atualizado pelo servidor"}""",
                origemRegistro = OrigemRegistro.SERVIDOR,
                versaoBase = 3,
                syncSeqServidor = 101L,
                dataCriacaoLocal = original.dataCriacaoLocal
            )

        val atualizado = database.atendimentoDao()
            .buscarPorId(usuarioA, original.idAtendimento)

        assertEquals(1, linhasAtualizadas)
        assertEquals(3, atualizado?.versaoBase)
        assertEquals(101L, atualizado?.syncSeqServidor)
        assertEquals("NET-001", atualizado?.numeroProtocolo)
    }

    @Test
    // Verifica se a atualização do atendimento ocorre apenas quando a versão recebida é maior que a versão existente.
    fun atualizaAtendimentoQuandoSyncSeqRecebidoEMaior() = runBlocking {
        val original = criarAtendimento(usuarioA).copy(
            origemRegistro = OrigemRegistro.SERVIDOR,
            statusLocal = SyncStatus.SINCRONIZADO,
            versaoBase = 3,
            syncSeqServidor = 100L
        )

        database.atendimentoDao().salvarLocalmente(original)

        val linhasAtualizadas = database.atendimentoDao()
            .atualizarSeSincronizado(
                usuarioDonoId = usuarioA,
                idAtendimento = original.idAtendimento,
                numeroProtocolo = "NET-002",
                dadosJson = """{"descricao":"Novo evento do servidor"}""",
                origemRegistro = OrigemRegistro.SERVIDOR,
                versaoBase = 3,
                syncSeqServidor = 105L,
                dataCriacaoLocal = original.dataCriacaoLocal
            )

        val atualizado = database.atendimentoDao()
            .buscarPorId(usuarioA, original.idAtendimento)

        assertEquals(1, linhasAtualizadas)
        assertEquals(3, atualizado?.versaoBase)
        assertEquals(105L, atualizado?.syncSeqServidor)
        assertEquals(
            """{"descricao":"Novo evento do servidor"}""",
            atualizado?.dadosJson
        )
    }

    @Test
    // Verifica se a atualização do atendimento não ocorre quando a versão recebida é menor que a versão existente.
    fun naoAtualizaAtendimentoQuandoDadosRecebidosNaoSaoMaisRecentes() = runBlocking {
        val original = criarAtendimento(usuarioA).copy(
            origemRegistro = OrigemRegistro.SERVIDOR,
            statusLocal = SyncStatus.SINCRONIZADO,
            versaoBase = 4,
            syncSeqServidor = 110L
        )

        database.atendimentoDao().salvarLocalmente(original)

        val linhasAtualizadas = database.atendimentoDao()
            .atualizarSeSincronizado(
                usuarioDonoId = usuarioA,
                idAtendimento = original.idAtendimento,
                numeroProtocolo = "NET-ANTIGO",
                dadosJson = """{"descricao":"Dados antigos"}""",
                origemRegistro = OrigemRegistro.SERVIDOR,
                versaoBase = 3,
                syncSeqServidor = 109L,
                dataCriacaoLocal = original.dataCriacaoLocal
            )

        val recuperado = database.atendimentoDao()
            .buscarPorId(usuarioA, original.idAtendimento)

        assertEquals(0, linhasAtualizadas)
        assertEquals(original.versaoBase, recuperado?.versaoBase)
        assertEquals(original.syncSeqServidor, recuperado?.syncSeqServidor)
        assertEquals(original.dadosJson, recuperado?.dadosJson)
    }

    @Test
    // Verifica se a atualização do atendimento não ocorre quando o status local é PENDENTE_ENVIO, CONFLITO ou ERRO.
    fun naoSobrescreveAtendimentosPendentesEmConflitoOuComErro() = runBlocking {
        val statusProtegidos = listOf(
            SyncStatus.PENDENTE_ENVIO,
            SyncStatus.CONFLITO,
            SyncStatus.ERRO
        )

        statusProtegidos.forEach { status ->
            val original = criarAtendimento(
                usuarioDonoId = usuarioA,
                descricao = "Dados locais - $status"
            ).copy(
                statusLocal = status,
                versaoBase = 1,
                syncSeqServidor = 50L
            )

            database.atendimentoDao().salvarLocalmente(original)

            val linhasAtualizadas = database.atendimentoDao()
                .atualizarSeSincronizado(
                    usuarioDonoId = usuarioA,
                    idAtendimento = original.idAtendimento,
                    numeroProtocolo = "NET-999",
                    dadosJson = """{"descricao":"Tentativa de sobrescrita"}""",
                    origemRegistro = OrigemRegistro.SERVIDOR,
                    versaoBase = 10,
                    syncSeqServidor = 500L,
                    dataCriacaoLocal = original.dataCriacaoLocal
                )

            val recuperado = database.atendimentoDao()
                .buscarPorId(usuarioA, original.idAtendimento)

            assertEquals(0, linhasAtualizadas)
            assertEquals(status, recuperado?.statusLocal)
            assertEquals(original.dadosJson, recuperado?.dadosJson)
            assertEquals(original.versaoBase, recuperado?.versaoBase)
        }
    }

    @After
    fun finalizar() {
        // Fecha o banco de dados após a execução dos testes.
        database.close()

        // Apaga somente o arquivo utilizado pelos testes do DAO.
        context.deleteDatabase(nomeBanco)
    }
}
