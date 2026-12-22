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
        // Um subitem que sobrou de quando a categoria tinha subitens não passa mais em silêncio: é catálogo
        // alterado, e o envio só sai depois que a seleção é ajustada (ver os testes do catálogo que mudou).
        assertTrue(validarComCatalogo(comProblemas(102 to 999)).catalogoAlterado)
        assertNull(problemasEnviados(comProblemas(102 to 999)))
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
        // Com outro subitem válido na mesma categoria, o subitem que saiu deixou de ser descartado em silêncio:
        // o envio fica barrado como catálogo alterado, e a pendência de subitem não existe porque há um válido.
        val formulario = comProblemas(101 to 999, 101 to 1012)
        val erros = validarComCatalogo(formulario)
        assertTrue(erros.catalogoAlterado)
        assertNull(erros.subitens)
        assertFalse(erros.valido)
        assertNull(problemasEnviados(formulario))
    }

    @Test
    fun categoriaForaDoCatalogoBarraOEnvioEContaComoAlteracao() {
        // Junto de uma categoria válida, a que saiu não é mais descartada em silêncio.
        val comValida = comProblemas(888 to null, 101 to 1011)
        assertTrue(validarComCatalogo(comValida).catalogoAlterado)
        assertFalse(validarComCatalogo(comValida).valido)
        assertNull(problemasEnviados(comValida))

        // Sozinha, continua faltando problema, e o aviso do catálogo alterado vem junto.
        val soEla = validarComCatalogo(comProblemas(888 to null))
        assertEquals(ErroCampo.OBRIGATORIO, soEla.problemas)
        assertNull(soEla.subitens)
        assertTrue(soEla.catalogoAlterado)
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

        // 30 válidos, mais um par de categoria que não existe e um subitem que saiu: nenhum dos dois conta para o
        // limite. Eles barram o envio como catálogo alterado, e depois do ajuste só os 30 válidos seguem.
        val noLimite = comProblemas(*todos.take(LIMITE_DE_PROBLEMAS).toTypedArray(), 888 to null, 103 to 9999)
        assertNull(validarComCatalogo(noLimite, listOf(grande)).problemas)
        assertTrue(validarComCatalogo(noLimite, listOf(grande)).catalogoAlterado)
        val ajustado = noLimite.comSelecaoAjustadaAoCatalogo(listOf(grande))
        assertEquals(LIMITE_DE_PROBLEMAS, problemasEnviados(ajustado, listOf(grande))?.size)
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
    fun categoriaDeOutroMotivoContaComoForaDoCatalogoDoMotivo() {
        val misturado = catalogo + controlador
        // Sozinha não conta: para Pós-venda é como se nada estivesse marcado.
        val soEla = comProblemas(201 to null)
        assertEquals(ErroCampo.OBRIGATORIO, validarComCatalogo(soEla, misturado).problemas)
        assertNull(problemasEnviados(soEla, misturado))
        // Junto de uma do motivo certo, a de outro motivo barra o envio como catálogo alterado. Na tela isso não
        // acontece, porque trocar o motivo já desmarca os problemas; depois do ajuste só a certa é enviada.
        val comValida = comProblemas(201 to null, 102 to null)
        assertTrue(validarComCatalogo(comValida, misturado).catalogoAlterado)
        assertNull(problemasEnviados(comValida, misturado))
        val ajustado = comValida.comSelecaoAjustadaAoCatalogo(misturado)
        assertTrue(validarComCatalogo(ajustado, misturado).valido)
        assertEquals(listOf(ProblemaDaSolicitacao(102, null)), problemasEnviados(ajustado, misturado))
    }

    // ---- catálogo que mudou durante o preenchimento

    @Test
    fun categoriaMarcadaQueSaiuDoCatalogoContaUmaCategoriaRemovida() {
        val formulario = comProblemas(888 to null, 101 to 1011)

        assertEquals(AlteracoesDaSelecao(categoriasRemovidas = 1), alteracoesDaSelecao(formulario, catalogo))
        val erros = validarComCatalogo(formulario)
        assertTrue(erros.catalogoAlterado)
        assertFalse(erros.valido)
        assertNull(problemasEnviados(formulario))
    }

    @Test
    fun subitemMarcadoQueSaiuContaUmSubitemRemovidoMesmoComOutroValidoNaCategoria() {
        val formulario = comProblemas(101 to 999, 101 to 1012)

        assertEquals(AlteracoesDaSelecao(subitensRemovidos = 1), alteracoesDaSelecao(formulario, catalogo))
        val erros = validarComCatalogo(formulario)
        assertTrue(erros.catalogoAlterado)
        assertFalse(erros.valido)
        assertNull(problemasEnviados(formulario))
    }

    @Test
    fun categoriaQuePerdeuTodosOsSubitensContaEBarraOEnvio() {
        // A seleção tinha o subitem 999 da categoria 102, que no catálogo atual não tem subitem nenhum.
        val formulario = comProblemas(102 to 999)

        assertEquals(AlteracoesDaSelecao(categoriasSemSubitens = 1), alteracoesDaSelecao(formulario, catalogo))
        val erros = validarComCatalogo(formulario)
        assertTrue(erros.catalogoAlterado)
        assertFalse(erros.valido)
        // O par (102, null) não é mais enviado sem a pessoa saber que a seleção mudou.
        assertNull(problemasEnviados(formulario))
        assertNull(problemasEnviados(comProblemas(102 to 999, 101 to 1011)))
    }

    @Test
    fun asTresAlteracoesSaoContadasSeparadamenteNoMesmoFormulario() {
        val formulario = comProblemas(888 to null, 999 to null, 101 to 1011, 101 to 777, 102 to 5)

        assertEquals(
            AlteracoesDaSelecao(categoriasRemovidas = 2, subitensRemovidos = 1, categoriasSemSubitens = 1),
            alteracoesDaSelecao(formulario, catalogo),
        )
        assertTrue(alteracoesDaSelecao(formulario, catalogo).houveAlteracao)
    }

    @Test
    fun semMudancaNoCatalogoNaoHaAlteracaoENadaMudaDeComportamento() {
        // Seleção toda de acordo com o catálogo: um subitem, uma categoria sem subitens.
        val deAcordo = comProblemas(101 to 1011, 102 to null)
        assertEquals(AlteracoesDaSelecao(), alteracoesDaSelecao(deAcordo, catalogo))
        assertFalse(alteracoesDaSelecao(deAcordo, catalogo).houveAlteracao)
        assertTrue(validarComCatalogo(deAcordo).valido)
        assertEquals(
            listOf(ProblemaDaSolicitacao(101, 1011), ProblemaDaSolicitacao(102, null)),
            problemasEnviados(deAcordo),
        )

        // Categoria marcada que ainda espera o subitem é a pendência de sempre, e não catálogo alterado.
        val pendente = comProblemas(101 to null)
        assertEquals(AlteracoesDaSelecao(), alteracoesDaSelecao(pendente, catalogo))
        assertFalse(validarComCatalogo(pendente).catalogoAlterado)
        assertEquals(ErroCampo.OBRIGATORIO, validarComCatalogo(pendente).subitens)
    }

    @Test
    fun catalogoDesconhecidoOuMotivoSemCatalogoNaoHaAlteracao() {
        val comSobras = comProblemas(888 to null, 101 to 999)

        // Nulo é catálogo desconhecido (ainda carregando ou indisponível): não há com o que comparar, e a seleção
        // segue como estava. Lista vazia é outra coisa, catálogo conhecido sem categorias, e tem teste próprio.
        assertEquals(AlteracoesDaSelecao(), alteracoesDaSelecao(comSobras, null))
        assertFalse(validarComCatalogo(comSobras, categorias = null).catalogoAlterado)

        // Motivo sem catálogo ignora os problemas, como sempre.
        val duvidas = comSobras.copy(motivo = MotivoAtendimento.DUVIDAS)
        assertEquals(AlteracoesDaSelecao(), alteracoesDaSelecao(duvidas, catalogo))
        assertFalse(validarComCatalogo(duvidas).catalogoAlterado)
        assertEquals(AlteracoesDaSelecao(), alteracoesDaSelecao(comSobras.copy(motivo = null), catalogo))
    }

    // ---- catálogo conhecido e vazio para o motivo

    @Test
    fun catalogoConhecidoEVazioParaOMotivoContaTodaCategoriaMarcadaComoRemovida() {
        val formulario = comProblemas(101 to 1011, 102 to null)

        // Lista vazia, ou só com categorias de outro motivo, é catálogo conhecido sem nada para Pós-venda: o que estava
        // marcado saiu todo dele. É o caso de uma sincronização que tira a última categoria do motivo.
        val todasRemovidas = AlteracoesDaSelecao(categoriasRemovidas = 2)
        assertEquals(todasRemovidas, alteracoesDaSelecao(formulario, emptyList()))
        assertEquals(todasRemovidas, alteracoesDaSelecao(formulario, listOf(controlador)))
        val erros = validarComCatalogo(formulario, categorias = emptyList())
        assertTrue(erros.catalogoAlterado)
        assertEquals(ErroCampo.OBRIGATORIO, erros.problemas)
        assertNull(problemasEnviados(formulario, categorias = emptyList()))

        // Nulo continua sendo catálogo desconhecido, sem comparação. Sem nada marcado, não há o que ter saído.
        assertEquals(AlteracoesDaSelecao(), alteracoesDaSelecao(formulario, null))
        assertEquals(AlteracoesDaSelecao(), alteracoesDaSelecao(completo.copy(problemas = emptySet()), emptyList()))
        // Motivo sem catálogo segue sem comparação, mesmo com a lista vazia.
        assertEquals(
            AlteracoesDaSelecao(),
            alteracoesDaSelecao(formulario.copy(motivo = MotivoAtendimento.DUVIDAS), emptyList()),
        )
    }

    @Test
    fun asFuncoesPurasRecebemMotivoConjuntoECategorias() {
        val marcados = setOf(ProblemaDaSolicitacao(101, 999), ProblemaDaSolicitacao(888, null))

        assertEquals(
            AlteracoesDaSelecao(categoriasRemovidas = 1, subitensRemovidos = 1),
            alteracoesDosProblemas(MotivoAtendimento.POS_VENDA, marcados, catalogo),
        )
        assertEquals(
            setOf(ProblemaDaSolicitacao(101, null)),
            problemasAjustadosAoCatalogo(MotivoAtendimento.POS_VENDA, marcados, catalogo),
        )
        assertEquals(
            emptySet<ProblemaDaSolicitacao>(),
            problemasAjustadosAoCatalogo(MotivoAtendimento.POS_VENDA, marcados, emptyList()),
        )
        assertEquals(marcados, problemasAjustadosAoCatalogo(MotivoAtendimento.POS_VENDA, marcados, null))
        assertEquals(marcados, problemasAjustadosAoCatalogo(MotivoAtendimento.DUVIDAS, marcados, emptyList()))
    }

    @Test
    fun ajusteComCatalogoConhecidoEVazioDeixaASelecaoVazia() {
        val formulario = comProblemas(101 to 1011, 102 to null).copy(descricao = "Texto digitado")

        val ajustado = formulario.comSelecaoAjustadaAoCatalogo(emptyList())

        assertEquals(emptySet<ProblemaDaSolicitacao>(), ajustado.problemas)
        assertEquals("Texto digitado", ajustado.descricao)
        assertEquals(MotivoAtendimento.POS_VENDA, ajustado.motivo)
        assertEquals(AlteracoesDaSelecao(), alteracoesDaSelecao(ajustado, emptyList()))
        // Depois de ajustar a seleção vazia sobra só o erro de falta de problema, que a tela explica com o catálogo vazio.
        val erros = validarComCatalogo(ajustado, categorias = emptyList())
        assertFalse(erros.catalogoAlterado)
        assertEquals(ErroCampo.OBRIGATORIO, erros.problemas)
        // Com o catálogo desconhecido o ajuste não mexe em nada.
        assertEquals(formulario, formulario.comSelecaoAjustadaAoCatalogo(null))
    }

    // ---- categoria marcada só com o par sem subitem, que passou a ter subitens

    private val irrigacao = CategoriaDeProblema(
        id = 103,
        nome = "Irrigação",
        aplicavelA = MotivoAtendimento.POS_VENDA,
        subcategorias = listOf(SubcategoriaDeProblema(1031, "Gotejador entupido")),
    )

    @Test
    fun categoriaMarcadaSoComOParSemSubitemQuePassouATerSubitensFicaPendente() {
        val formulario = comProblemas(101 to null, 103 to 1031)

        // A 101 tem subitens no catálogo e só o par sem subitem: pede revisão. A 103 já tem subitem escolhido e não.
        assertEquals(
            setOf(101),
            categoriasComSubitemPendente(MotivoAtendimento.POS_VENDA, formulario.problemas, catalogo + irrigacao),
        )
    }

    @Test
    fun semCatalogoConhecidoOuSemCatalogoDoMotivoNaoHaCategoriaPendente() {
        val marcados = comProblemas(101 to null).problemas

        assertEquals(emptySet<Int>(), categoriasComSubitemPendente(MotivoAtendimento.POS_VENDA, marcados, null))
        assertEquals(emptySet<Int>(), categoriasComSubitemPendente(MotivoAtendimento.DUVIDAS, marcados, catalogo))
        assertEquals(emptySet<Int>(), categoriasComSubitemPendente(null, marcados, catalogo))
        // Catálogo conhecido e vazio: a categoria saiu, o que é alteração e não pendência de subitem.
        assertEquals(emptySet<Int>(), categoriasComSubitemPendente(MotivoAtendimento.POS_VENDA, marcados, emptyList()))
    }

    @Test
    fun categoriaSemSubitensMarcadaComOParSemSubitemNaoFicaPendente() {
        val marcados = comProblemas(102 to null).problemas

        assertEquals(emptySet<Int>(), categoriasComSubitemPendente(MotivoAtendimento.POS_VENDA, marcados, catalogo))
    }

    @Test
    fun naAberturaOParSemSubitemDeCategoriaComSubitensContinuaSendoSoOErroDeSubitem() {
        val formulario = comProblemas(101 to null)

        // Nenhum falso aviso de catálogo alterado: é a pendência normal de escolher o subitem.
        assertEquals(AlteracoesDaSelecao(), alteracoesDaSelecao(formulario, catalogo))
        val erros = validarComCatalogo(formulario)
        assertFalse(erros.catalogoAlterado)
        assertEquals(ErroCampo.OBRIGATORIO, erros.subitens)
        assertNull(erros.problemas)
    }

    @Test
    fun ajusteTiraACategoriaQueSaiuDoCatalogo() {
        val formulario = comProblemas(888 to null, 101 to 1011).copy(descricao = "Vazamento no cavalete")

        val ajustado = formulario.comSelecaoAjustadaAoCatalogo(catalogo)

        assertEquals(setOf(ProblemaDaSolicitacao(101, 1011)), ajustado.problemas)
        assertEquals(AlteracoesDaSelecao(), alteracoesDaSelecao(ajustado, catalogo))
        assertTrue(validarComCatalogo(ajustado).valido)
        assertEquals(formulario.copy(problemas = ajustado.problemas), ajustado)
    }

    @Test
    fun ajusteTrocaOSubitemInexistenteDeUmaCategoriaQueAindaTemSubitensPorNulo() {
        val ajustado = comProblemas(101 to 999).comSelecaoAjustadaAoCatalogo(catalogo)

        // A categoria continua marcada, e quem pede a escolha do subitem é o erro de sempre, não o do catálogo.
        assertEquals(setOf(ProblemaDaSolicitacao(101, null)), ajustado.problemas)
        val erros = validarComCatalogo(ajustado)
        assertEquals(ErroCampo.OBRIGATORIO, erros.subitens)
        assertFalse(erros.catalogoAlterado)
        assertFalse(erros.valido)
    }

    @Test
    fun ajusteSoTiraOSubitemQueSaiuQuandoHaOutroValidoNaCategoria() {
        val ajustado = comProblemas(101 to 999, 101 to 1012).comSelecaoAjustadaAoCatalogo(catalogo)

        // Não sobra par sem subitem ao lado do subitem válido: a categoria já está marcada pelo próprio subitem.
        assertEquals(setOf(ProblemaDaSolicitacao(101, 1012)), ajustado.problemas)
        assertTrue(validarComCatalogo(ajustado).valido)
    }

    @Test
    fun ajusteTrocaPorNuloQuandoACategoriaFicouSemSubitens() {
        val ajustado = comProblemas(102 to 999).comSelecaoAjustadaAoCatalogo(catalogo)

        assertEquals(setOf(ProblemaDaSolicitacao(102, null)), ajustado.problemas)
        assertTrue(validarComCatalogo(ajustado).valido)
        assertEquals(listOf(ProblemaDaSolicitacao(102, null)), problemasEnviados(ajustado))
    }

    @Test
    fun ajusteMantemOsParesJaValidosEOResto() {
        val formulario = comProblemas(101 to 1011, 101 to 1012, 102 to null)
            .copy(descricao = "Texto digitado", cidade = "Arealva")

        // Nada a ajustar: devolve o mesmo formulário, e com catálogo desconhecido também.
        assertEquals(formulario, formulario.comSelecaoAjustadaAoCatalogo(catalogo))
        assertEquals(formulario, formulario.comSelecaoAjustadaAoCatalogo(null))

        // Com o que mudar, os válidos, a descrição e o motivo ficam como estavam.
        val comSobra = formulario.copy(problemas = formulario.problemas + ProblemaDaSolicitacao(888, null))
        val ajustado = comSobra.comSelecaoAjustadaAoCatalogo(catalogo)
        assertEquals(formulario.problemas, ajustado.problemas)
        assertEquals("Texto digitado", ajustado.descricao)
        assertEquals(MotivoAtendimento.POS_VENDA, ajustado.motivo)
        assertEquals("Arealva", ajustado.cidade)
    }
}
