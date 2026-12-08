package com.example.netafim.notificacoes

import com.example.netafim.acesso.dominio.ErroAcesso
import com.example.netafim.acesso.dominio.Resultado
import com.example.netafim.notificacoes.dados.NotificacoesApi
import com.example.netafim.notificacoes.dados.RepositorioNotificacoesRemoto
import com.example.netafim.notificacoes.dados.lerData
import com.example.netafim.notificacoes.dominio.Notificacao
import com.example.netafim.notificacoes.dominio.RepositorioNotificacoes
import com.example.netafim.notificacoes.dominio.TiposNotificacao
import com.example.netafim.notificacoes.ui.NotificacoesViewModel
import com.example.netafim.notificacoes.ui.formatarData
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.json.Json
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.kotlinx.serialization.asConverterFactory

private val JSON = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
}

private fun json(id: Int, lida: Boolean, tipo: String = TiposNotificacao.AGENDADO) =
    """{"id_notificacao": $id, "id_atendimento": "7cf45e2e-904e-4e98-aa9d-44ce71fa33cc", "tipo": "$tipo",
       "mensagem": "Aviso $id.", "lida": $lida, "data_criacao": "2026-12-02T16:30:00-03:00"}"""

class RepositorioNotificacoesRemotoTest {
    private val servidor = MockWebServer()
    private lateinit var repo: RepositorioNotificacoesRemoto

    @Before
    fun setUp() {
        servidor.start()
        val api = Retrofit.Builder()
            .baseUrl(servidor.url("/api/v1/"))
            .client(OkHttpClient())
            .addConverterFactory(JSON.asConverterFactory("application/json".toMediaType()))
            .build()
            .create(NotificacoesApi::class.java)
        repo = RepositorioNotificacoesRemoto(api, JSON)
    }

    @After
    fun tearDown() = servidor.shutdown()

    @Test
    fun `le todas as paginas e conta as nao lidas`() = runTest {
        servidor.enqueue(MockResponse().setBody("""{"next": "http://x/api/v1/notificacoes?page=2", "results": [${json(3, false)}, ${json(2, true)}]}"""))
        servidor.enqueue(MockResponse().setBody("""{"next": null, "results": [${json(1, false, "tipo_novo")}]}"""))

        val r = repo.listar() as Resultado.Sucesso

        assertEquals(listOf(3, 2, 1), r.valor.map { it.id })
        assertEquals("tipo_novo", r.valor[2].tipo) // tipo desconhecido não quebra a leitura
        assertEquals(Instant.parse("2026-12-02T19:30:00Z"), r.valor[0].dataCriacao)
        assertEquals(2, repo.naoLidas.value)
        assertEquals("/api/v1/notificacoes?page=1", servidor.takeRequest().path)
        assertEquals("/api/v1/notificacoes?page=2", servidor.takeRequest().path)
    }

    @Test
    fun `marcar como lida usa PATCH sem corpo e desconta so uma vez`() = runTest {
        servidor.enqueue(MockResponse().setBody("""{"next": null, "results": [${json(3, false)}, ${json(2, true)}]}"""))
        servidor.enqueue(MockResponse().setBody(json(3, true)))
        servidor.enqueue(MockResponse().setBody(json(3, true)))
        servidor.enqueue(MockResponse().setBody(json(2, true)))
        repo.listar()
        servidor.takeRequest()

        val r = repo.marcarComoLida(3) as Resultado.Sucesso
        val pedido = servidor.takeRequest()

        assertTrue(r.valor.lida)
        assertEquals("PATCH", pedido.method)
        assertEquals("/api/v1/notificacoes/3/lida", pedido.path)
        assertEquals(0L, pedido.bodySize)
        assertEquals(0, repo.naoLidas.value)
        repo.marcarComoLida(3) // repetir não desconta de novo
        repo.marcarComoLida(2) // já estava lida
        assertEquals(0, repo.naoLidas.value)
    }

    @Test
    fun `404 vira erro da API com a mensagem do servidor e nao muda a contagem`() = runTest {
        servidor.enqueue(MockResponse().setBody("""{"next": null, "results": [${json(3, false)}]}"""))
        servidor.enqueue(MockResponse().setResponseCode(404).setBody("""{"detail": "Notificação não encontrada.", "codigo": "nao_encontrado"}"""))
        repo.listar()

        val falha = repo.marcarComoLida(99) as Resultado.Falha

        val erro = falha.erro as ErroAcesso.Api
        assertEquals(404, erro.status)
        assertEquals("nao_encontrado", erro.codigo)
        assertEquals(1, repo.naoLidas.value)
    }

    @Test
    fun `sem servidor vira SemConexao`() = runTest {
        servidor.shutdown()
        val falha = repo.listar() as Resultado.Falha
        assertEquals(ErroAcesso.SemConexao, falha.erro)
        assertNull(repo.naoLidas.value)
    }

    @Test
    fun `datas com e sem fracao de segundo e invalidas`() {
        assertEquals(Instant.parse("2026-12-02T19:01:39.558883Z"), lerData("2026-12-02T19:01:39.558883Z"))
        assertEquals(Instant.parse("2026-12-02T19:01:39Z"), lerData("2026-12-02T16:01:39-03:00"))
        assertNull(lerData("ontem"))
        assertEquals("02/12/2026 às 16:30", formatarData(Instant.parse("2026-12-02T19:30:00Z"), ZoneId.of("America/Sao_Paulo")))
    }
}

private fun notificacao(id: Int, lida: Boolean) =
    Notificacao(id, null, TiposNotificacao.AGENDADO, "Aviso $id.", lida, Instant.parse("2026-12-02T19:30:00Z"))

private class NotificacoesFalso : RepositorioNotificacoes {
    override val naoLidas: StateFlow<Int?> = MutableStateFlow(null)
    var lista: Resultado<List<Notificacao>> = Resultado.Sucesso(listOf(notificacao(3, false), notificacao(2, false), notificacao(1, true)))
    val falharEm = mutableSetOf<Int>()
    val marcadas = mutableListOf<Int>()

    override suspend fun listar() = lista

    override suspend fun marcarComoLida(id: Int): Resultado<Notificacao> {
        marcadas += id
        return if (id in falharEm) {
            Resultado.Falha(ErroAcesso.Api("nao_encontrado", "Notificação não encontrada.", 404))
        } else {
            Resultado.Sucesso(notificacao(id, true))
        }
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class NotificacoesViewModelTest {
    private val repo = NotificacoesFalso()

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `carrega a lista e conta as nao lidas`() {
        val e = NotificacoesViewModel(repo).estado.value
        assertFalse(e.carregando)
        assertEquals(listOf(3, 2, 1), e.notificacoes.map { it.id })
        assertEquals(2, e.naoLidas)
    }

    @Test
    fun `falha ao carregar mostra o erro e tentar de novo recarrega`() {
        repo.lista = Resultado.Falha(ErroAcesso.SemConexao)
        val vm = NotificacoesViewModel(repo)
        assertEquals(ErroAcesso.SemConexao.mensagem, vm.estado.value.erro)

        repo.lista = Resultado.Sucesso(listOf(notificacao(1, false)))
        vm.carregar()
        assertNull(vm.estado.value.erro)
        assertEquals(1, vm.estado.value.naoLidas)
    }

    @Test
    fun `tocar numa nao lida marca e tocar numa lida nao chama a API`() {
        val vm = NotificacoesViewModel(repo)
        vm.marcarComoLida(vm.estado.value.notificacoes.first { it.id == 3 })
        vm.marcarComoLida(vm.estado.value.notificacoes.first { it.id == 1 })

        assertEquals(listOf(3), repo.marcadas)
        assertEquals(1, vm.estado.value.naoLidas)
        assertNull(vm.estado.value.processandoId)
    }

    @Test
    fun `falha ao marcar mostra a mensagem e mantem a lista`() {
        repo.falharEm += 3
        val vm = NotificacoesViewModel(repo)
        vm.marcarComoLida(vm.estado.value.notificacoes.first())

        assertEquals("Notificação não encontrada.", vm.estado.value.erroAcao)
        assertEquals(2, vm.estado.value.naoLidas)
        assertEquals(3, vm.estado.value.notificacoes.size)
    }

    @Test
    fun `marcar todas marca so as nao lidas e para na primeira falha`() {
        val vm = NotificacoesViewModel(repo)
        vm.marcarTodasComoLidas()
        assertEquals(listOf(3, 2), repo.marcadas)
        assertEquals(0, vm.estado.value.naoLidas)
        assertFalse(vm.estado.value.marcandoTodas)

        val repo2 = NotificacoesFalso().apply { falharEm += 3 }
        val vm2 = NotificacoesViewModel(repo2)
        vm2.marcarTodasComoLidas()
        assertEquals(listOf(3), repo2.marcadas)
        assertEquals("Notificação não encontrada.", vm2.estado.value.erroAcao)
    }
}
