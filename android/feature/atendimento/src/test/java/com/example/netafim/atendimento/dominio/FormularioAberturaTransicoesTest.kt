package com.example.netafim.atendimento.dominio

import com.example.netafim.core.modelo.AreaDoSetor
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.OrigemAtendimento
import com.example.netafim.core.modelo.ProblemaDaSolicitacao
import com.example.netafim.core.modelo.TipoVenda
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FormularioAberturaTransicoesTest {

    @Test
    fun digitalFarmingSemTipoContinuaSemTipo() {
        // Nenhum valor é pré-selecionado: entrar no Digital Farming não define mais Projeto.
        val f = FormularioAbertura().comMotivo(MotivoAtendimento.DIGITAL_FARMING)
        assertEquals(MotivoAtendimento.DIGITAL_FARMING, f.motivo)
        assertNull(f.tipoVenda)
    }

    @Test
    fun digitalFarmingComVendaRegularJaEscolhidaMantem() {
        val f = FormularioAbertura(tipoVenda = TipoVenda.VENDA_REGULAR).comMotivo(MotivoAtendimento.DIGITAL_FARMING)
        assertEquals(TipoVenda.VENDA_REGULAR, f.tipoVenda)
    }

    @Test
    fun trocarDeMotivoMantemOTipoDeVendaEscolhido() {
        // O tipo de venda vale para todos os motivos: sair do Digital Farming não o zera mais.
        val f = FormularioAbertura()
            .comMotivo(MotivoAtendimento.DIGITAL_FARMING)
            .copy(tipoVenda = TipoVenda.PROJETO)
            .comMotivo(MotivoAtendimento.DUVIDAS)
        assertEquals(MotivoAtendimento.DUVIDAS, f.motivo)
        assertEquals(TipoVenda.PROJETO, f.tipoVenda)
    }

    @Test
    fun outroMotivoSemTipoContinuaSemTipo() {
        assertNull(FormularioAbertura().comMotivo(MotivoAtendimento.POS_VENDA).tipoVenda)
    }

    @Test
    fun trocarDeMotivoDesmarcaOsProblemasEMantemADescricao() {
        val antes = FormularioAbertura(
            motivo = MotivoAtendimento.POS_VENDA,
            descricao = "Vazamento",
            problemas = setOf(ProblemaDaSolicitacao(3, 31)),
        )
        for (motivo in listOf(MotivoAtendimento.DIGITAL_FARMING, MotivoAtendimento.DUVIDAS)) {
            val depois = antes.comMotivo(motivo)
            assertEquals(emptySet<ProblemaDaSolicitacao>(), depois.problemas)
            assertEquals("Vazamento", depois.descricao)
        }
        // Tocar de novo no mesmo motivo não desmarca nada.
        assertEquals(antes, antes.comMotivo(MotivoAtendimento.POS_VENDA))
    }

    @Test
    fun vendaRegularLimpaONumeroDoProjetoEProjetoMantem() {
        val projeto = FormularioAbertura().comTipoVenda(TipoVenda.PROJETO).copy(numeroProjetoBr = "BR-123")
        assertEquals("BR-123", projeto.comTipoVenda(TipoVenda.PROJETO).numeroProjetoBr)
        val regular = projeto.comTipoVenda(TipoVenda.VENDA_REGULAR)
        assertEquals(TipoVenda.VENDA_REGULAR, regular.tipoVenda)
        assertEquals("", regular.numeroProjetoBr)
        // Voltar para Projeto não traz o número de volta.
        assertEquals("", regular.comTipoVenda(TipoVenda.PROJETO).numeroProjetoBr)
    }

    // ---- problemas: categoria (chip) e subitens

    @Test
    fun marcarACategoriaCriaOParSemSubitemEDesmarcarTiraTodosOsDela() {
        val marcada = FormularioAbertura().comCategoriaAlternada(3)
        assertEquals(setOf(ProblemaDaSolicitacao(3, null)), marcada.problemas)

        val comDois = marcada.comSubitemAlternado(3, 31).comSubitemAlternado(3, 32)
        assertEquals(emptySet<ProblemaDaSolicitacao>(), comDois.comCategoriaAlternada(3).problemas)
    }

    @Test
    fun alternarSubitemTiraOParSemSubitemAcumulaEDevolveAoDesmarcarOUltimo() {
        val primeiro = FormularioAbertura().comCategoriaAlternada(3).comSubitemAlternado(3, 31)
        assertEquals(setOf(ProblemaDaSolicitacao(3, 31)), primeiro.problemas)

        val dois = primeiro.comSubitemAlternado(3, 32)
        assertEquals(setOf(ProblemaDaSolicitacao(3, 31), ProblemaDaSolicitacao(3, 32)), dois.problemas)

        val um = dois.comSubitemAlternado(3, 31)
        assertEquals(setOf(ProblemaDaSolicitacao(3, 32)), um.problemas)
        assertEquals(setOf(ProblemaDaSolicitacao(3, null)), um.comSubitemAlternado(3, 32).problemas)
    }

    @Test
    fun alternarSubitemDeCategoriaDesmarcadaMarcaACategoria() {
        val f = FormularioAbertura().comSubitemAlternado(3, 31)
        assertEquals(setOf(ProblemaDaSolicitacao(3, 31)), f.problemas)
    }

    @Test
    fun transicoesDeUmaCategoriaNaoMexemNasOutras() {
        val outras = setOf(ProblemaDaSolicitacao(4, 41), ProblemaDaSolicitacao(5, null))
        var f = FormularioAbertura(problemas = outras)
        val passos = listOf<FormularioAbertura.() -> FormularioAbertura>(
            { comCategoriaAlternada(3) },
            { comSubitemAlternado(3, 31) },
            { comSubitemAlternado(3, 31) },
            { comCategoriaAlternada(3) },
        )
        for (passo in passos) {
            f = f.passo()
            assertEquals(outras, f.problemas.filter { it.idCategoria != 3 }.toSet())
        }
        assertEquals(outras, f.problemas)
    }

    @Test
    fun categoriaPendenteSoSaiQuandoOMotivoMuda() {
        val antes = FormularioAbertura(motivo = MotivoAtendimento.POS_VENDA).comCategoriaAlternada(3)
        assertEquals(antes, antes.comMotivo(MotivoAtendimento.POS_VENDA))
        assertEquals(
            emptySet<ProblemaDaSolicitacao>(),
            antes.comMotivo(MotivoAtendimento.DIGITAL_FARMING).problemas,
        )
    }

    // ---- limparParaOrigem: troca de origem não deixa estado escondido

    // Formulário com os campos de todas as origens preenchidos, como ficaria depois de passar por todas.
    private val cheio = FormularioAbertura(
        motivo = MotivoAtendimento.POS_VENDA,
        culturas = setOf(1),
        cidade = "Arealva",
        nomeFazenda = "Fazenda Boa Vista",
        contato = "14999990000",
        idDistribuidor = 3,
        tipoVenda = TipoVenda.VENDA_REGULAR,
        nomeProdutor = "José da Silva",
        areaSetor = AreaDoSetor.ENGENHARIA,
        numeroProjetoBr = "BR-123",
        descricao = "Vazamento",
        problemas = setOf(ProblemaDaSolicitacao(3, 31)),
    )

    @Test
    fun deClienteFinalParaDistribuidorLimpaDistribuidorFazendaEArea() {
        val f = cheio.limparParaOrigem(OrigemAtendimento.DISTRIBUIDOR)
        assertNull(f.idDistribuidor)
        assertEquals("", f.nomeFazenda)
        assertNull(f.areaSetor)
        assertEquals("José da Silva", f.nomeProdutor)
    }

    @Test
    fun deClienteFinalParaNetafimLimpaDistribuidorEFazendaMasMantemProdutorEArea() {
        val f = cheio.limparParaOrigem(OrigemAtendimento.NETAFIM)
        assertNull(f.idDistribuidor)
        assertEquals("", f.nomeFazenda)
        assertEquals("José da Silva", f.nomeProdutor)
        assertEquals(AreaDoSetor.ENGENHARIA, f.areaSetor)
    }

    @Test
    fun paraClienteFinalMantemDistribuidorEFazendaMasLimpaProdutorEArea() {
        val f = cheio.limparParaOrigem(OrigemAtendimento.CLIENTE_FINAL)
        assertEquals(3, f.idDistribuidor)
        assertEquals("Fazenda Boa Vista", f.nomeFazenda)
        assertEquals("", f.nomeProdutor)
        assertNull(f.areaSetor)
    }

    @Test
    fun semOrigemOuOrigemDesconhecidaLimpaTodosOsCamposDeOrigem() {
        for (origem in listOf(null, OrigemAtendimento.DESCONHECIDO)) {
            val f = cheio.limparParaOrigem(origem)
            assertNull(f.idDistribuidor)
            assertEquals("", f.nomeFazenda)
            assertEquals("", f.nomeProdutor)
            assertNull(f.areaSetor)
        }
    }

    @Test
    fun limparParaOrigemNaoMexeNosCamposComuns() {
        for (origem in OrigemAtendimento.entries) {
            val f = cheio.limparParaOrigem(origem)
            assertEquals(cheio.motivo, f.motivo)
            assertEquals(cheio.culturas, f.culturas)
            assertEquals(cheio.cidade, f.cidade)
            assertEquals(cheio.contato, f.contato)
            assertEquals(cheio.tipoVenda, f.tipoVenda)
            assertEquals(cheio.numeroProjetoBr, f.numeroProjetoBr)
            assertEquals(cheio.descricao, f.descricao)
            assertEquals(cheio.problemas, f.problemas)
        }
    }

    @Test
    fun trocaDeMotivoNaoMexeNosOutrosCampos() {
        val antes = FormularioAbertura(
            culturas = setOf(1),
            cidade = "X",
            nomeFazenda = "Y",
            contato = "1",
            idDistribuidor = 3,
        )
        val depois = antes.comMotivo(MotivoAtendimento.TREINAMENTO)
        assertEquals(setOf(1), depois.culturas)
        assertEquals("X", depois.cidade)
        assertEquals("Y", depois.nomeFazenda)
        assertEquals("1", depois.contato)
        assertEquals(3, depois.idDistribuidor)
    }

    @Test
    fun culturaAlternadaColocaETira() {
        val vazio = FormularioAbertura()
        val com = vazio.comCulturaAlternada(5)
        assertEquals(setOf(5), com.culturas)
        assertEquals(setOf(5, 7), com.comCulturaAlternada(7).culturas)
        assertEquals(emptySet<Int>(), com.comCulturaAlternada(5).culturas)
    }
}
