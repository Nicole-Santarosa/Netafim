package com.example.netafim.acesso

import com.example.netafim.acesso.dados.AcessoApi
import com.example.netafim.acesso.dados.ProvedorTokens
import com.example.netafim.acesso.dados.Rede
import com.example.netafim.acesso.dados.RepositorioFazendasRemoto
import com.example.netafim.acesso.dominio.DadosFazenda
import com.example.netafim.acesso.dominio.ErroAcesso
import com.example.netafim.acesso.dominio.Fazenda
import com.example.netafim.acesso.dominio.Opcao
import com.example.netafim.acesso.dominio.Organizacao
import com.example.netafim.acesso.dominio.Perfil
import com.example.netafim.acesso.dominio.Permissoes
import com.example.netafim.acesso.dominio.RepositorioFazendas
import com.example.netafim.acesso.dominio.Resultado
import com.example.netafim.acesso.dominio.Usuario
import com.example.netafim.acesso.dominio.ValidacaoFazenda
import com.example.netafim.acesso.dominio.podeEditarFazendas
import com.example.netafim.acesso.dominio.podeVerFazendas
import com.example.netafim.acesso.ui.fazendas.AvisoFazenda
import com.example.netafim.acesso.ui.fazendas.ClientesEstado
import com.example.netafim.acesso.ui.fazendas.ClientesViewModel
import com.example.netafim.acesso.ui.fazendas.FazendasViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

private fun pessoa(perfil: Perfil?, permissoes: Set<String> = emptySet()) = Usuario(
    id = 1, nome = "A", email = "a@x.com", telefone = null, situacao = "ativo",
    perfil = perfil, organizacao = Organizacao("distribuidor", 3, "Org"),
    permissoes = permissoes, exigeTrocaSenha = false,
)

class ValidacaoFazendaTest {
    @Test
    fun `nome e localizacao sao obrigatorios e tem limite`() {
        assertNull(ValidacaoFazenda.validarNome("Fazenda Boa Vista"))
        assertEquals("Informe o nome da fazenda.", ValidacaoFazenda.validarNome("   "))
        assertNotNull(ValidacaoFazenda.validarNome("a".repeat(151)))
        assertNull(ValidacaoFazenda.validarLocalizacao("Franca/SP"))
        assertNotNull(ValidacaoFazenda.validarLocalizacao(""))
        assertNotNull(ValidacaoFazenda.validarLocalizacao("a".repeat(201)))
    }

    @Test
    fun `coordenadas aceitam virgula, arredondam em 6 casas e saem sem notacao cientifica`() {
        assertEquals("-21.1775", ValidacaoFazenda.normalizarCoordenada(" -21,1775 "))
        assertEquals("-47.123457", ValidacaoFazenda.normalizarCoordenada("-47.1234567"))
        assertEquals("0.000001", ValidacaoFazenda.normalizarCoordenada("0.000001"))
        assertEquals("10", ValidacaoFazenda.normalizarCoordenada("10.000"))
        assertNull(ValidacaoFazenda.normalizarCoordenada(""))
        assertNull(ValidacaoFazenda.normalizarCoordenada("abc"))
    }

    @Test
    fun `coordenadas vao juntas e dentro dos limites`() {
        assertEquals(null to null, ValidacaoFazenda.validarCoordenadas("", " "))
        assertEquals(null to null, ValidacaoFazenda.validarCoordenadas("-21.1", "-47.8"))
        val (soLat, faltaLon) = ValidacaoFazenda.validarCoordenadas("-21.1", "")
        assertNull(soLat)
        assertNotNull(faltaLon)
        assertNotNull(ValidacaoFazenda.validarCoordenadas("-91", "0").first)
        assertNotNull(ValidacaoFazenda.validarCoordenadas("0", "180.5").second)
        assertNotNull(ValidacaoFazenda.validarCoordenadas("x", "0").first)
    }

    @Test
    fun `quem ve e quem edita fazendas`() {
        val perfil = Perfil(4, "Distribuidor Usuário", "distribuidor", "usuario")
        assertTrue(pessoa(perfil).podeVerFazendas())
        assertFalse(pessoa(null).podeVerFazendas())
        assertTrue(pessoa(perfil, setOf(Permissoes.ABRIR_ATENDIMENTO)).podeEditarFazendas())
        assertFalse(pessoa(perfil).podeEditarFazendas())
    }

    @Test
    fun `busca de clientes ignora acentos e maiusculas`() {
        val estado = ClientesEstado(
            clientes = listOf(Opcao(1, "Sítio São José"), Opcao(2, "Fazenda Boa Vista")),
            busca = "SAO jose",
        )
        assertEquals(listOf(1), estado.visiveis.map { it.id })
        assertEquals(2, estado.copy(busca = " ").visiveis.size)
    }
}

private class FazendasFalso : RepositorioFazendas {
    var clientes: Resultado<List<Opcao>> = Resultado.Sucesso(listOf(Opcao(2, "Sítio Z"), Opcao(1, "Agro A")))
    var lista: Resultado<List<Fazenda>> = Resultado.Sucesso(
        listOf(Fazenda(2, 7, "Sítio Santa Luzia", "Franca/SP"), Fazenda(1, 7, "Fazenda Boa Vista", "Ribeirão Preto/SP")),
    )
    var resultadoSalvar: Resultado<Fazenda>? = null
    var resultadoExcluir: Resultado<Unit> = Resultado.Sucesso(Unit)
    val criadas = mutableListOf<Pair<Int, DadosFazenda>>()
    val alteradas = mutableListOf<Pair<Int, DadosFazenda>>()
    val excluidas = mutableListOf<Int>()

    override suspend fun clientes() = clientes
    override suspend fun fazendas(idCliente: Int) = lista
    override suspend fun criar(idCliente: Int, dados: DadosFazenda): Resultado<Fazenda> {
        criadas += idCliente to dados
        return resultadoSalvar ?: Resultado.Sucesso(Fazenda(9, idCliente, dados.nome, dados.localizacao, dados.latitude, dados.longitude))
    }
    override suspend fun alterar(idFazenda: Int, dados: DadosFazenda): Resultado<Fazenda> {
        alteradas += idFazenda to dados
        return resultadoSalvar ?: Resultado.Sucesso(Fazenda(idFazenda, 7, dados.nome, dados.localizacao, dados.latitude, dados.longitude))
    }
    override suspend fun excluir(idFazenda: Int): Resultado<Unit> {
        excluidas += idFazenda
        return resultadoExcluir
    }
}

@OptIn(ExperimentalCoroutinesApi::class)
class FazendasViewModelTest {

    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `lista clientes e fazendas em ordem alfabetica`() {
        val repo = FazendasFalso()
        assertEquals(listOf(1, 2), ClientesViewModel(repo).estado.value.clientes.map { it.id })
        val vm = FazendasViewModel(repo, 7, "Agro A", podeEditar = true)
        assertEquals(listOf(1, 2), vm.estado.value.fazendas.map { it.id })
        assertFalse(vm.estado.value.carregando)
    }

    @Test
    fun `erro ao carregar aparece na tela`() {
        val repo = FazendasFalso().apply { lista = Resultado.Falha(ErroAcesso.SemConexao) }
        val vm = FazendasViewModel(repo, 7, "Agro A", podeEditar = true)
        assertEquals(ErroAcesso.SemConexao.mensagem, vm.estado.value.erro)
    }

    @Test
    fun `cadastra fazenda nova com os dados limpos`() {
        val repo = FazendasFalso()
        val vm = FazendasViewModel(repo, 7, "Agro A", podeEditar = true)
        vm.novaFazenda()
        vm.mudarNome("  Fazenda Primavera ")
        vm.mudarLocalizacao(" Uberaba/MG ")
        vm.mudarLatitude("-19,747")
        vm.mudarLongitude("-47.939")
        vm.salvar()
        assertEquals(7 to DadosFazenda("Fazenda Primavera", "Uberaba/MG", "-19.747", "-47.939"), repo.criadas.single())
        val estado = vm.estado.value
        assertNull(estado.formulario)
        assertEquals(AvisoFazenda.CRIADA, estado.aviso)
        assertEquals(listOf("Fazenda Boa Vista", "Fazenda Primavera", "Sítio Santa Luzia"), estado.fazendas.map { it.nome })
    }

    @Test
    fun `nao envia com campos invalidos`() {
        val repo = FazendasFalso()
        val vm = FazendasViewModel(repo, 7, "Agro A", podeEditar = true)
        vm.novaFazenda()
        vm.mudarLatitude("-21")
        vm.salvar()
        val form = vm.estado.value.formulario!!
        assertNotNull(form.erroNome)
        assertNotNull(form.erroLocalizacao)
        assertNotNull(form.erroLongitude)
        assertTrue(repo.criadas.isEmpty())
    }

    @Test
    fun `altera fazenda existente e pode apagar as coordenadas`() {
        val repo = FazendasFalso().apply {
            lista = Resultado.Sucesso(listOf(Fazenda(1, 7, "Fazenda Boa Vista", "Ribeirão Preto/SP", "-21.1", "-47.8")))
        }
        val vm = FazendasViewModel(repo, 7, "Agro A", podeEditar = true)
        vm.editar(vm.estado.value.fazendas.single())
        assertEquals("-21.1", vm.estado.value.formulario!!.latitude)
        vm.mudarLatitude("")
        vm.mudarLongitude("")
        vm.salvar()
        assertEquals(1 to DadosFazenda("Fazenda Boa Vista", "Ribeirão Preto/SP", null, null), repo.alteradas.single())
        assertEquals(AvisoFazenda.ALTERADA, vm.estado.value.aviso)
        assertNull(vm.estado.value.fazendas.single().latitude)
    }

    @Test
    fun `erro de campo da API volta para o campo`() {
        val repo = FazendasFalso().apply {
            resultadoSalvar = Resultado.Falha(ErroAcesso.Campos(mapOf("latitude" to "Valor inválido."), "Dados inválidos."))
        }
        val vm = FazendasViewModel(repo, 7, "Agro A", podeEditar = true)
        vm.novaFazenda()
        vm.mudarNome("X")
        vm.mudarLocalizacao("Y")
        vm.salvar()
        val estado = vm.estado.value
        assertFalse(estado.salvando)
        assertEquals("Valor inválido.", estado.formulario!!.erroLatitude)
    }

    @Test
    fun `exclui so depois de confirmar`() {
        val repo = FazendasFalso()
        val vm = FazendasViewModel(repo, 7, "Agro A", podeEditar = true)
        val alvo = vm.estado.value.fazendas.first()
        vm.pedirExclusao(alvo)
        assertEquals(alvo, vm.estado.value.paraExcluir)
        vm.cancelarExclusao()
        assertTrue(repo.excluidas.isEmpty())
        vm.pedirExclusao(alvo)
        vm.confirmarExclusao()
        assertEquals(listOf(alvo.id), repo.excluidas)
        assertEquals(AvisoFazenda.EXCLUIDA, vm.estado.value.aviso)
        assertFalse(vm.estado.value.fazendas.any { it.id == alvo.id })
    }

    @Test
    fun `sem permissao nao abre formulario nem exclusao`() {
        val vm = FazendasViewModel(FazendasFalso(), 7, "Agro A", podeEditar = false)
        vm.novaFazenda()
        vm.editar(vm.estado.value.fazendas.first())
        vm.pedirExclusao(vm.estado.value.fazendas.first())
        assertNull(vm.estado.value.formulario)
        assertNull(vm.estado.value.paraExcluir)
    }
}

/** Contrato com a API: rotas, métodos e corpos (MockWebServer). */
class FazendasRemotoTest {

    private lateinit var servidor: MockWebServer
    private lateinit var repositorio: RepositorioFazendasRemoto

    @Before
    fun setUp() {
        servidor = MockWebServer().apply { start() }
        val tokens = object : ProvedorTokens {
            override fun accessTokenAtual() = "acc-1"
            override suspend fun renovar(accessUsado: String?): String? = null
        }
        val rede = Rede(servidor.url("/api/v1/").toString(), tokens, depuracao = false)
        repositorio = RepositorioFazendasRemoto(
            api = rede.retrofit(rede.autenticado).create(AcessoApi::class.java),
            json = rede.json,
        )
    }

    @After
    fun tearDown() = servidor.shutdown()

    private fun json(corpo: String, status: Int = 200) =
        MockResponse().setResponseCode(status).setHeader("Content-Type", "application/json").setBody(corpo)

    private val fazendaJson =
        """{"id_propriedade":4,"id_cliente":7,"nome_fazenda":"Fazenda Boa Vista","localizacao":"Franca/SP","latitude":-21.1775,"longitude":-47.8103,"data_criacao":"2026-12-10T10:00:00Z"}"""

    @Test
    fun `lista as fazendas do cliente em todas as paginas`() = runTest {
        servidor.enqueue(json("""{"next":"http://x/api/v1/propriedades?page=2","results":[$fazendaJson]}"""))
        servidor.enqueue(
            json("""{"next":null,"results":[{"id_propriedade":5,"id_cliente":7,"nome_fazenda":"Sede","localizacao":"X","latitude":null,"longitude":null}]}"""),
        )
        val lista = (repositorio.fazendas(7) as Resultado.Sucesso).valor
        assertEquals(listOf(4, 5), lista.map { it.id })
        assertEquals("-21.1775", lista[0].latitude)
        assertNull(lista[1].latitude)
        assertEquals("/api/v1/propriedades?id_cliente=7&page=1", servidor.takeRequest().path)
        assertEquals("/api/v1/propriedades?id_cliente=7&page=2", servidor.takeRequest().path)
    }

    @Test
    fun `cadastrar manda o cliente e as coordenadas como texto`() = runTest {
        servidor.enqueue(json(fazendaJson, 201))
        val r = repositorio.criar(7, DadosFazenda("Fazenda Boa Vista", "Franca/SP", "-21.1775", "-47.8103"))
        assertEquals(4, (r as Resultado.Sucesso).valor.id)
        val pedido = servidor.takeRequest()
        assertEquals("POST", pedido.method)
        assertEquals("/api/v1/propriedades", pedido.path)
        val corpo = pedido.body.readUtf8()
        assertTrue(corpo, corpo.contains("\"id_cliente\":7"))
        assertTrue(corpo, corpo.contains("\"latitude\":\"-21.1775\""))
    }

    @Test
    fun `alterar nao manda o cliente e manda null para apagar coordenadas`() = runTest {
        servidor.enqueue(json(fazendaJson))
        repositorio.alterar(4, DadosFazenda("Fazenda Boa Vista", "Franca/SP", null, null))
        val pedido = servidor.takeRequest()
        assertEquals("PATCH", pedido.method)
        assertEquals("/api/v1/propriedades/4", pedido.path)
        val corpo = pedido.body.readUtf8()
        assertFalse(corpo, corpo.contains("id_cliente"))
        assertTrue(corpo, corpo.contains("\"latitude\":null"))
        assertTrue(corpo, corpo.contains("\"longitude\":null"))
    }

    @Test
    fun `excluir usa DELETE e aceita 204`() = runTest {
        servidor.enqueue(MockResponse().setResponseCode(204))
        assertTrue(repositorio.excluir(4) is Resultado.Sucesso)
        val pedido = servidor.takeRequest()
        assertEquals("DELETE", pedido.method)
        assertEquals("/api/v1/propriedades/4", pedido.path)
    }

    @Test
    fun `erro de campo da API vira ErroAcesso Campos`() = runTest {
        servidor.enqueue(json("""{"latitude":["Informe latitude e longitude juntas, ou nenhuma das duas."]}""", 400))
        val r = repositorio.criar(7, DadosFazenda("X", "Y", "-21", null))
        val erro = (r as Resultado.Falha).erro
        assertTrue(erro is ErroAcesso.Campos)
        assertNotNull((erro as ErroAcesso.Campos).campos["latitude"])
    }
}
