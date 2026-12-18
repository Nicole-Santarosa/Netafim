package com.example.netafim.atendimento.dominio

import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.OrigemAtendimento
import com.example.netafim.core.modelo.ProblemaDaSolicitacao
import com.example.netafim.core.modelo.SubcategoriaDeProblema
import com.example.netafim.core.modelo.TipoVenda
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FormularioAberturaTest {

    // Formulário completo e válido, base dos demais testes.
    private val completo = FormularioAbertura(
        motivo = MotivoAtendimento.POS_VENDA,
        culturas = setOf(1, 2),
        cidade = "Ribeirão Preto",
        nomeFazenda = "Fazenda Santa Rita",
        contato = "16999990000",
        idDistribuidor = 7,
        // O tipo de venda é obrigatório em todo atendimento: o formulário válido já traz uma escolha.
        tipoVenda = TipoVenda.PROJETO,
        // Pós-venda exige a descrição e ao menos um problema.
        descricao = "Vazamento no cavalete",
        problemas = setOf(ProblemaDaSolicitacao(3, 31)),
    )

    // Os testes deste arquivo são do formulário do cliente final, que era o único antes da abertura por
    // origem. As regras das outras origens ficam em FormularioPorOrigemTest.
    private fun validarCliente(formulario: FormularioAbertura) = validar(formulario, OrigemAtendimento.CLIENTE_FINAL)

    @Test
    fun formularioCompletoEValido() {
        val erros = validarCliente(completo)
        assertTrue(erros.valido)
        assertNull(erros.motivo)
        assertNull(erros.cidade)
        assertNull(erros.nomeFazenda)
        assertNull(erros.culturas)
        assertNull(erros.tipoVenda)
        assertNull(erros.contato)
    }

    @Test
    fun motivoNuloEObrigatorio() {
        val erros = validarCliente(completo.copy(motivo = null))
        assertEquals(ErroCampo.OBRIGATORIO, erros.motivo)
        assertFalse(erros.valido)
    }

    @Test
    fun cidadeVaziaOuSoComEspacosFalha() {
        assertEquals(ErroCampo.OBRIGATORIO, validarCliente(completo.copy(cidade = "")).cidade)
        assertEquals(ErroCampo.OBRIGATORIO, validarCliente(completo.copy(cidade = "   ")).cidade)
        assertFalse(validarCliente(completo.copy(cidade = "")).valido)
    }

    @Test
    fun nomeDaFazendaVazioOuSoComEspacosFalha() {
        assertEquals(ErroCampo.OBRIGATORIO, validarCliente(completo.copy(nomeFazenda = "")).nomeFazenda)
        assertEquals(ErroCampo.OBRIGATORIO, validarCliente(completo.copy(nomeFazenda = "   ")).nomeFazenda)
        assertFalse(validarCliente(completo.copy(nomeFazenda = "")).valido)
    }

    @Test
    fun semCulturaFalha() {
        val erros = validarCliente(completo.copy(culturas = emptySet()))
        assertEquals(ErroCampo.OBRIGATORIO, erros.culturas)
        assertFalse(erros.valido)
    }

    @Test
    fun umaCulturaSoJaBasta() {
        assertNull(validarCliente(completo.copy(culturas = setOf(1))).culturas)
    }

    @Test
    fun clienteFinalSemDistribuidorEValido() {
        // O distribuidor é opcional (decisão da Netafim de 18/11/2026): o cliente final sem distribuidor
        // padrão abre o atendimento e ele vai para a fila do Netafim Admin.
        val erros = validarCliente(completo.copy(idDistribuidor = null))
        assertTrue(erros.valido)
    }

    @Test
    fun formularioVazioApontaTodosOsObrigatorios() {
        // O vazio é o que a tela mostra antes de o cliente preencher; todos os erros vêm de uma vez.
        val erros = validarCliente(FormularioAbertura())
        assertEquals(ErroCampo.OBRIGATORIO, erros.motivo)
        assertEquals(ErroCampo.OBRIGATORIO, erros.cidade)
        assertEquals(ErroCampo.OBRIGATORIO, erros.nomeFazenda)
        assertEquals(ErroCampo.OBRIGATORIO, erros.culturas)
        assertEquals(ErroCampo.OBRIGATORIO, erros.tipoVenda)
        assertEquals(ErroCampo.OBRIGATORIO, erros.contato)
    }

    @Test
    fun contatoVazioOuSoComEspacosFalha() {
        assertEquals(ErroCampo.OBRIGATORIO, validarCliente(completo.copy(contato = "")).contato)
        assertEquals(ErroCampo.OBRIGATORIO, validarCliente(completo.copy(contato = "  ")).contato)
    }

    @Test
    fun limiteDaCidade() {
        assertEquals(100, LIMITE_CIDADE)
        assertNull(validarCliente(completo.copy(cidade = "a".repeat(LIMITE_CIDADE))).cidade)
        assertEquals(
            ErroCampo.MUITO_LONGO,
            validarCliente(completo.copy(cidade = "a".repeat(LIMITE_CIDADE + 1))).cidade,
        )
    }

    @Test
    fun limiteDoNomeDaFazenda() {
        // 150 é o maxLength de nome_fazenda_informado no contrato da API.
        assertEquals(150, LIMITE_NOME_FAZENDA)
        assertNull(validarCliente(completo.copy(nomeFazenda = "a".repeat(LIMITE_NOME_FAZENDA))).nomeFazenda)
        assertEquals(
            ErroCampo.MUITO_LONGO,
            validarCliente(completo.copy(nomeFazenda = "a".repeat(LIMITE_NOME_FAZENDA + 1))).nomeFazenda,
        )
    }

    @Test
    fun limiteDoContato() {
        assertNull(validarCliente(completo.copy(contato = "1".repeat(LIMITE_CONTATO))).contato)
        assertEquals(
            ErroCampo.MUITO_LONGO,
            validarCliente(completo.copy(contato = "1".repeat(LIMITE_CONTATO + 1))).contato,
        )
    }

    @Test
    fun tamanhoContaDepoisDeAparar() {
        // No limite mais espaços nas pontas: ainda passa.
        assertNull(validarCliente(completo.copy(contato = "  " + "1".repeat(LIMITE_CONTATO) + "  ")).contato)
        assertNull(validarCliente(completo.copy(cidade = " " + "a".repeat(LIMITE_CIDADE) + " ")).cidade)
        assertNull(
            validarCliente(completo.copy(nomeFazenda = " " + "a".repeat(LIMITE_NOME_FAZENDA) + " ")).nomeFazenda,
        )
    }

    @Test
    fun tipoVendaEfetivoSemEscolhaENuloEmQualquerMotivo() {
        // Não há valor padrão: sem escolha, nem o Digital Farming (que antes assumia Projeto) devolve um tipo.
        assertNull(tipoVendaEfetivo(completo.copy(motivo = MotivoAtendimento.DIGITAL_FARMING, tipoVenda = null)))
        assertNull(tipoVendaEfetivo(completo.copy(motivo = MotivoAtendimento.DUVIDAS, tipoVenda = null)))
        assertNull(tipoVendaEfetivo(completo.copy(motivo = null, tipoVenda = null)))
    }

    @Test
    fun tipoVendaEfetivoComEscolhaMantemOTipoEmQualquerMotivo() {
        for (motivo in listOf(MotivoAtendimento.DIGITAL_FARMING, MotivoAtendimento.DUVIDAS, null)) {
            val f = completo.copy(motivo = motivo, tipoVenda = TipoVenda.VENDA_REGULAR)
            assertEquals(TipoVenda.VENDA_REGULAR, tipoVendaEfetivo(f))
        }
    }

    @Test
    fun tipoVendaNuloEObrigatorioEmTodasAsOrigens() {
        // O erro aparece nas três origens, e só o tipo de venda é apontado quando é o único que falta.
        for (origem in listOf(OrigemAtendimento.CLIENTE_FINAL, OrigemAtendimento.DISTRIBUIDOR, OrigemAtendimento.NETAFIM)) {
            val erros = validar(completo.copy(tipoVenda = null), origem)
            assertEquals(origem.name, ErroCampo.OBRIGATORIO, erros.tipoVenda)
        }
        val soOTipo = validarCliente(completo.copy(tipoVenda = null))
        assertEquals(ErrosFormulario(tipoVenda = ErroCampo.OBRIGATORIO), soOTipo)
        assertFalse(soOTipo.valido)
    }

    @Test
    fun tipoVendaObrigatorioEmTodosOsMotivos() {
        // Antes só o Digital Farming tinha tipo de venda. Agora todo motivo exige a escolha.
        for (motivo in MotivoAtendimento.motivosDoCliente) {
            assertEquals(
                motivo.name,
                ErroCampo.OBRIGATORIO,
                validarCliente(completo.copy(motivo = motivo, tipoVenda = null)).tipoVenda,
            )
            assertNull(motivo.name, validarCliente(completo.copy(motivo = motivo)).tipoVenda)
        }
    }

    @Test
    fun osDoisTiposDeVendaSaoAceitos() {
        assertTrue(validarCliente(completo.copy(tipoVenda = TipoVenda.PROJETO)).valido)
        assertTrue(validarCliente(completo.copy(tipoVenda = TipoVenda.VENDA_REGULAR)).valido)
    }

    @Test
    fun motivoDesconhecidoContaComoMotivoNaoEscolhido() {
        assertEquals(
            ErroCampo.OBRIGATORIO,
            validarCliente(completo.copy(motivo = MotivoAtendimento.DESCONHECIDO)).motivo,
        )
    }

    @Test
    fun tipoVendaDesconhecidoContaComoNaoEscolhido() {
        // DESCONHECIDO não é uma escolha possível: não vira padrão, é erro e não chega à solicitação.
        val formulario = completo.copy(tipoVenda = TipoVenda.DESCONHECIDO)
        assertNull(tipoVendaEfetivo(formulario))
        assertEquals(ErroCampo.OBRIGATORIO, validarCliente(formulario).tipoVenda)
        assertNull(converter(formulario))
    }

    // ---- descrição, problemas, Nº do projeto e contato da sessão

    @Test
    fun descricaoVaziaOuSoComEspacosFalhaEmTodosOsMotivos() {
        for (motivo in MotivoAtendimento.motivosDoCliente) {
            for (texto in listOf("", "   ", " \n ")) {
                val erros = validarCliente(completo.copy(motivo = motivo, descricao = texto))
                assertEquals(motivo.name, ErrosFormulario(descricao = ErroCampo.OBRIGATORIO), erros)
                assertFalse(erros.valido)
            }
        }
    }

    @Test
    fun descricaoNaoTemLimiteDeTamanho() {
        // As colunas do banco são text e a API não limita o tamanho.
        assertTrue(validarCliente(completo.copy(descricao = "a".repeat(10_000))).valido)
    }

    @Test
    fun semMotivoADescricaoEOsProblemasNaoSaoCobrados() {
        val erros = validarCliente(completo.copy(motivo = null, descricao = "", problemas = emptySet()))
        assertEquals(ErrosFormulario(motivo = ErroCampo.OBRIGATORIO), erros)
    }

    @Test
    fun problemaEObrigatorioSoNosMotivosComCatalogo() {
        val comCatalogo = setOf(MotivoAtendimento.POS_VENDA, MotivoAtendimento.DIGITAL_FARMING)
        for (motivo in MotivoAtendimento.motivosDoCliente) {
            val erros = validarCliente(completo.copy(motivo = motivo, problemas = emptySet()))
            assertEquals(motivo.name, if (motivo in comCatalogo) ErroCampo.OBRIGATORIO else null, erros.problemas)
            assertEquals(motivo.name, motivo !in comCatalogo, erros.valido)
        }
    }

    @Test
    fun limiteDeProblemas() {
        // 30 é o máximo que a API aceita por abertura.
        assertEquals(30, LIMITE_DE_PROBLEMAS)
        fun marcados(quantos: Int) = (1..quantos).map { ProblemaDaSolicitacao(it, null) }.toSet()
        assertNull(validarCliente(completo.copy(problemas = marcados(LIMITE_DE_PROBLEMAS))).problemas)
        val passou = completo.copy(problemas = marcados(LIMITE_DE_PROBLEMAS + 1))
        assertEquals(ErroCampo.MUITO_LONGO, validarCliente(passou).problemas)
        // Num motivo sem catálogo a sobra é ignorada, mesmo acima do limite.
        assertTrue(validarCliente(passou.copy(motivo = MotivoAtendimento.DUVIDAS)).valido)
    }

    @Test
    fun numeroDoProjetoEOpcionalETemLimite() {
        // 30 é o tamanho da coluna numero_projeto_br. O tamanho conta depois de aparar.
        assertEquals(30, LIMITE_NUMERO_PROJETO_BR)
        assertTrue(validarCliente(completo.copy(numeroProjetoBr = "")).valido)
        assertTrue(validarCliente(completo.copy(numeroProjetoBr = " ".repeat(40))).valido)
        assertTrue(validarCliente(completo.copy(numeroProjetoBr = " " + "1".repeat(30) + " ")).valido)
        val longo = completo.copy(numeroProjetoBr = "1".repeat(31))
        assertEquals(ErrosFormulario(numeroProjetoBr = ErroCampo.MUITO_LONGO), validarCliente(longo))
        // Em Venda regular o campo não existe na tela, então a sobra não trava o envio.
        assertTrue(validarCliente(longo.copy(tipoVenda = TipoVenda.VENDA_REGULAR)).valido)
    }

    @Test
    fun contatoDaSessaoDispensaOContatoDoFormulario() {
        for (digitado in listOf("", "1".repeat(LIMITE_CONTATO + 1))) {
            val formulario = completo.copy(contato = digitado)
            assertFalse(validar(formulario, OrigemAtendimento.CLIENTE_FINAL).valido)
            assertTrue(validar(formulario, OrigemAtendimento.CLIENTE_FINAL, contatoDaSessao = "16988880000").valido)
        }
    }

    // ---- comoSolicitacao

    private val id = "7b1f0c9e-3f5a-4a52-9f0e-6f3c2a1d8b40"
    private val agora = Instant.parse("2026-11-16T12:00:00Z")

    private val origemDoCliente = OrigemDaAbertura(
        OrigemAtendimento.CLIENTE_FINAL,
        idCliente = 12,
        idDistribuidorOrigem = null,
    )

    private fun converter(formulario: FormularioAbertura) =
        comoSolicitacao(formulario, id, origemDoCliente, abertoEm = agora)

    @Test
    fun formularioValidoViraSolicitacaoComOsDadosDeFora() {
        val solicitacao = converter(completo)!!
        // Vindos de fora, sem a função gerar nada.
        assertEquals(id, solicitacao.id)
        assertEquals(OrigemAtendimento.CLIENTE_FINAL, solicitacao.origem)
        assertEquals(12, solicitacao.idCliente)
        assertEquals(agora, solicitacao.abertoEm)
        // Vindos do formulário.
        assertEquals(MotivoAtendimento.POS_VENDA, solicitacao.motivo)
        assertEquals(7, solicitacao.idDistribuidorOrigem)
        assertEquals("Fazenda Santa Rita", solicitacao.nomeFazenda)
        assertEquals("Ribeirão Preto", solicitacao.cidade)
        assertEquals("16999990000", solicitacao.contato)
        assertEquals(setOf(1, 2), solicitacao.culturas)
        assertEquals(TipoVenda.PROJETO, solicitacao.tipoVenda)
    }

    @Test
    fun camposQueOFormularioNaoColetaVaoVazios() {
        val solicitacao = converter(completo)!!
        assertEquals("", solicitacao.nomeProdutor)
        assertNull(solicitacao.areaSetor)
    }

    @Test
    fun textosDigitadosSaemAparados() {
        val formulario = completo.copy(cidade = "  Arealva ", nomeFazenda = " Boa Vista  ", contato = " 14999990000 ")
        val solicitacao = converter(formulario)!!
        assertEquals("Arealva", solicitacao.cidade)
        assertEquals("Boa Vista", solicitacao.nomeFazenda)
        assertEquals("14999990000", solicitacao.contato)
    }

    @Test
    fun tipoDeVendaViajaNaSolicitacaoEmQualquerMotivo() {
        // O tipo de venda é sempre o escolhido, em qualquer motivo (antes só o Digital Farming o enviava).
        for (motivo in MotivoAtendimento.motivosDoCliente) {
            for (tipo in listOf(TipoVenda.PROJETO, TipoVenda.VENDA_REGULAR)) {
                assertEquals(tipo, converter(completo.copy(motivo = motivo, tipoVenda = tipo))!!.tipoVenda)
            }
        }
    }

    @Test
    fun semTipoDeVendaOFormularioNaoViraSolicitacao() {
        // Sem escolha não há padrão: a validação barra e nada é convertido.
        assertNull(converter(completo.copy(tipoVenda = null)))
        assertNull(converter(completo.copy(motivo = MotivoAtendimento.DIGITAL_FARMING, tipoVenda = null)))
    }

    @Test
    fun clienteFinalSemDistribuidorViraSolicitacaoComDistribuidorNulo() {
        // O distribuidor é opcional: sem ele o atendimento nasce sem distribuidor de origem.
        val solicitacao = converter(completo.copy(idDistribuidor = null))!!
        assertNull(solicitacao.idDistribuidorOrigem)
        assertEquals(12, solicitacao.idCliente)
    }

    @Test
    fun formularioInvalidoNuncaViraSolicitacao() {
        assertNull(converter(FormularioAbertura()))
        assertNull(converter(completo.copy(culturas = emptySet())))
        assertNull(converter(completo.copy(cidade = "   ")))
        assertNull(converter(completo.copy(contato = "x".repeat(LIMITE_CONTATO + 1))))
    }

    @Test
    fun descricaoProblemasENumeroDoProjetoViajamNaSolicitacao() {
        val problemas = setOf(ProblemaDaSolicitacao(3, 31), ProblemaDaSolicitacao(5, null))
        val solicitacao = converter(
            completo.copy(descricao = "  Vazamento \n", numeroProjetoBr = " BR-123 ", problemas = problemas),
        )!!
        assertEquals("Vazamento", solicitacao.descricao)
        assertEquals("BR-123", solicitacao.numeroProjetoBr)
        assertEquals(problemas.toList(), solicitacao.problemas)
    }

    @Test
    fun numeroDoProjetoSoComEspacosVaiVazio() {
        assertEquals("", converter(completo.copy(numeroProjetoBr = "   "))!!.numeroProjetoBr)
    }

    @Test
    fun sobrasDeOutroMotivoOuTipoDeVendaNaoVaoNaSolicitacao() {
        val solicitacao = converter(
            completo.copy(
                motivo = MotivoAtendimento.TREINAMENTO,
                tipoVenda = TipoVenda.VENDA_REGULAR,
                numeroProjetoBr = "BR-123",
            ),
        )!!
        assertEquals("", solicitacao.numeroProjetoBr)
        assertTrue(solicitacao.problemas.isEmpty())
    }

    @Test
    fun contatoDaSessaoValeNoLugarDoDigitado() {
        val comTelefone = origemDoCliente.copy(contatoDaSessao = "16988880000")
        for (digitado in listOf("", "14999990000")) {
            val solicitacao = comoSolicitacao(completo.copy(contato = digitado), id, comTelefone, agora)!!
            assertEquals("16988880000", solicitacao.contato)
        }
    }

    @Test
    fun culturasViajamComoConjuntoDeIds() {
        val solicitacao = converter(completo.copy(culturas = setOf(5, 3, 3)))!!
        assertEquals(setOf(3, 5), solicitacao.culturas)
    }

    @Test
    fun formularioValidoNuncaProduzSolicitacaoQueOCoreRecuse() {
        // Todas as combinações de motivo e tipo de venda, inclusive DESCONHECIDO e nulo. Para cada uma, ou o
        // formulário é inválido e nada é convertido, ou a conversão sai sem o require do core recusar. Sem
        // tipo de venda escolhido (nulo ou DESCONHECIDO) o formulário é sempre inválido.
        val motivos = listOf<MotivoAtendimento?>(null) + MotivoAtendimento.entries
        val tipos = listOf<TipoVenda?>(null) + TipoVenda.entries
        var convertidos = 0
        for (motivo in motivos) {
            for (tipo in tipos) {
                val formulario = completo.copy(motivo = motivo, tipoVenda = tipo)
                val solicitacao = converter(formulario)
                if (validarCliente(formulario).valido) {
                    assertNotNull("$motivo $tipo", solicitacao)
                    convertidos++
                } else {
                    assertNull("$motivo $tipo", solicitacao)
                }
            }
        }
        // Só contam os motivos reais (nulo e DESCONHECIDO não) combinados com os dois tipos de venda reais.
        val tiposReais = TipoVenda.entries.count { it != TipoVenda.DESCONHECIDO }
        assertEquals((MotivoAtendimento.entries.size - 1) * tiposReais, convertidos)
    }

    // ---- problemas conferidos com o catálogo

    // Catálogo montado só para estes testes: uma categoria que pede subitem e uma que não tem nenhum.
    private val bombeamento = CategoriaDeProblema(
        id = 101,
        nome = "Bombeamento",
        aplicavelA = MotivoAtendimento.POS_VENDA,
        subcategorias = listOf(SubcategoriaDeProblema(1011, "Falta de pressão"), SubcategoriaDeProblema(1012, "Sucção")),
    )
    private val chaveDePartida = CategoriaDeProblema(102, "Chave de partida", MotivoAtendimento.POS_VENDA, emptyList())
    private val catalogo = listOf(bombeamento, chaveDePartida)

    private fun comProblemas(vararg pares: Pair<Int, Int?>) =
        completo.copy(problemas = pares.map { ProblemaDaSolicitacao(it.first, it.second) }.toSet())

    private fun validarComCatalogo(formulario: FormularioAbertura, categorias: List<CategoriaDeProblema>? = catalogo) =
        validar(formulario, OrigemAtendimento.CLIENTE_FINAL, categorias = categorias)

    private fun problemasEnviados(formulario: FormularioAbertura, categorias: List<CategoriaDeProblema>? = catalogo) =
        comoSolicitacao(formulario, id, origemDoCliente, agora, categorias)?.problemas

    @Test
    fun categoriaComSubitensSemEscolhaFicaPendenteENaoViraSolicitacao() {
        val formulario = comProblemas(101 to null)
        val erros = validarComCatalogo(formulario)
        assertEquals(ErroCampo.OBRIGATORIO, erros.subitens)
        assertNull(erros.problemas)
        assertFalse(erros.valido)
        assertNull(problemasEnviados(formulario))
    }

    @Test
    fun categoriaSemSubitensValeESaiComSubitemNulo() {
        val formulario = comProblemas(102 to null)
        assertTrue(validarComCatalogo(formulario).valido)
        assertEquals(listOf(ProblemaDaSolicitacao(102, null)), problemasEnviados(formulario))
        // Um subitem que sobrou de quando a categoria tinha subitens não vai junto.
        assertEquals(listOf(ProblemaDaSolicitacao(102, null)), problemasEnviados(comProblemas(102 to 999)))
    }

    @Test
    fun umaCategoriaPendenteEntreDuasBarraOEnvio() {
        val formulario = comProblemas(101 to null, 102 to null)
        assertEquals(ErroCampo.OBRIGATORIO, validarComCatalogo(formulario).subitens)
        assertNull(problemasEnviados(formulario))
    }

    @Test
    fun subitemQueSaiuDoCatalogoContaComoPendente() {
        assertEquals(ErroCampo.OBRIGATORIO, validarComCatalogo(comProblemas(101 to 999)).subitens)
        // Com outro subitem válido na mesma categoria, só o válido é enviado.
        val formulario = comProblemas(101 to 999, 101 to 1012)
        assertTrue(validarComCatalogo(formulario).valido)
        assertEquals(listOf(ProblemaDaSolicitacao(101, 1012)), problemasEnviados(formulario))
    }

    @Test
    fun categoriaForaDoCatalogoEIgnorada() {
        val comValida = comProblemas(888 to null, 101 to 1011)
        assertTrue(validarComCatalogo(comValida).valido)
        assertEquals(listOf(ProblemaDaSolicitacao(101, 1011)), problemasEnviados(comValida))

        val soEla = validarComCatalogo(comProblemas(888 to null))
        assertEquals(ErroCampo.OBRIGATORIO, soEla.problemas)
        assertNull(soEla.subitens)
    }

    @Test
    fun semCatalogoNadaNovoEConferidoEComCatalogoVazioFaltaProblema() {
        val pendente = comProblemas(101 to null)
        assertTrue(validarComCatalogo(pendente, categorias = null).valido)
        assertEquals(listOf(ProblemaDaSolicitacao(101, null)), problemasEnviados(pendente, categorias = null))

        val vazio = validarComCatalogo(pendente, categorias = emptyList())
        assertEquals(ErroCampo.OBRIGATORIO, vazio.problemas)
        assertNull(vazio.subitens)
    }

    @Test
    fun limiteDeProblemasContaSoOsParesQueVaoSerEnviados() {
        val grande = CategoriaDeProblema(
            id = 103,
            nome = "Filtragem",
            aplicavelA = MotivoAtendimento.POS_VENDA,
            subcategorias = (1..LIMITE_DE_PROBLEMAS + 1).map { SubcategoriaDeProblema(2000 + it, "Item $it") },
        )
        val todos = grande.subcategorias.map { 103 to it.id }.toTypedArray<Pair<Int, Int?>>()
        assertEquals(ErroCampo.MUITO_LONGO, validarComCatalogo(comProblemas(*todos), listOf(grande)).problemas)

        // 30 válidos, mais um par de categoria que não existe e um subitem que saiu: nenhum dos dois conta.
        val noLimite = comProblemas(*todos.take(LIMITE_DE_PROBLEMAS).toTypedArray(), 888 to null, 103 to 9999)
        assertNull(validarComCatalogo(noLimite, listOf(grande)).problemas)
        assertEquals(LIMITE_DE_PROBLEMAS, problemasEnviados(noLimite, listOf(grande))?.size)
    }

    @Test
    fun motivoSemCatalogoIgnoraProblemasPendentes() {
        val formulario = comProblemas(101 to null).copy(motivo = MotivoAtendimento.DUVIDAS)
        val erros = validarComCatalogo(formulario)
        assertNull(erros.problemas)
        assertNull(erros.subitens)
        assertEquals(emptyList<ProblemaDaSolicitacao>(), problemasEnviados(formulario))
    }

    // ---- descrição por motivo

    // A divisão é a do contrato da API: só estes dois motivos mandam o texto em necessidade.
    @Test
    fun soEntregaTecnicaETreinamentoPedemNecessidade() {
        assertEquals(
            listOf(MotivoAtendimento.ENTREGA_TECNICA, MotivoAtendimento.TREINAMENTO),
            MotivoAtendimento.motivosDoCliente.filter { it.pedeNecessidade() },
        )
    }

    // ---- catálogo do motivo

    private val controlador =
        CategoriaDeProblema(201, "Controlador", MotivoAtendimento.DIGITAL_FARMING, emptyList())

    @Test
    fun doMotivoSemMotivoNaoDevolveCategoriaNenhuma() {
        assertEquals(emptyList<CategoriaDeProblema>(), (catalogo + controlador).doMotivo(null))
    }

    @Test
    fun doMotivoDevolveSoAsCategoriasDoMotivo() {
        val misturado = catalogo + controlador
        assertEquals(catalogo, misturado.doMotivo(MotivoAtendimento.POS_VENDA))
        assertEquals(listOf(controlador), misturado.doMotivo(MotivoAtendimento.DIGITAL_FARMING))
        assertEquals(emptyList<CategoriaDeProblema>(), misturado.doMotivo(MotivoAtendimento.DUVIDAS))
    }

    @Test
    fun categoriaDeOutroMotivoEIgnoradaNaValidacaoENaSolicitacao() {
        val misturado = catalogo + controlador
        // Sozinha não conta: para Pós-venda é como se nada estivesse marcado.
        val soEla = comProblemas(201 to null)
        assertEquals(ErroCampo.OBRIGATORIO, validarComCatalogo(soEla, misturado).problemas)
        assertNull(problemasEnviados(soEla, misturado))
        // Junto de uma do motivo certo, só a certa é enviada.
        val comValida = comProblemas(201 to null, 102 to null)
        assertTrue(validarComCatalogo(comValida, misturado).valido)
        assertEquals(listOf(ProblemaDaSolicitacao(102, null)), problemasEnviados(comValida, misturado))
    }
}
