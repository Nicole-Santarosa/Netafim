package com.example.netafim.core.modelo

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Test

class SolicitacaoDeAberturaTest {

    private fun solicitacao(
        origem: OrigemAtendimento = OrigemAtendimento.CLIENTE_FINAL,
        motivo: MotivoAtendimento = MotivoAtendimento.POS_VENDA,
        tipoVenda: TipoVenda = TipoVenda.PROJETO,
        areaSetor: AreaDoSetor? = null,
        idDistribuidorOrigem: Int? = 3,
    ) = SolicitacaoDeAbertura(
        id = "7b1f0c9e-3f5a-4a52-9f0e-6f3c2a1d8b40",
        origem = origem,
        motivo = motivo,
        idCliente = 12,
        idDistribuidorOrigem = idDistribuidorOrigem,
        nomeProdutor = "",
        nomeFazenda = "Fazenda Boa Vista",
        cidade = "Ribeirão Preto",
        areaSetor = areaSetor,
        contato = "16999990000",
        tipoVenda = tipoVenda,
        culturas = setOf(1, 2),
        abertoEm = Instant.parse("2026-11-16T12:00:00Z"),
    )

    @Test
    fun solicitacaoValidaGuardaOsDados() {
        val pedido = solicitacao(motivo = MotivoAtendimento.DIGITAL_FARMING, tipoVenda = TipoVenda.PROJETO)
        assertEquals(setOf(1, 2), pedido.culturas)
        assertEquals(TipoVenda.PROJETO, pedido.tipoVenda)
    }

    @Test
    fun tipoDeVendaVemSempreEscolhidoEEmQualquerMotivo() {
        // O tipo de venda é obrigatório em todo atendimento (decisão da Netafim de 18/11/2026): não é mais
        // nulo, e vale para qualquer motivo, não só para o Digital Farming.
        for (tipo in listOf(TipoVenda.PROJETO, TipoVenda.VENDA_REGULAR)) {
            assertEquals(tipo, solicitacao(motivo = MotivoAtendimento.POS_VENDA, tipoVenda = tipo).tipoVenda)
        }
    }

    @Test
    fun distribuidorDeOrigemNuloEAceito() {
        // Cliente final sem distribuidor padrão: o atendimento nasce sem distribuidor de origem.
        assertNull(solicitacao(origem = OrigemAtendimento.CLIENTE_FINAL, idDistribuidorOrigem = null).idDistribuidorOrigem)
    }

    @Test
    fun recusaOrigemDesconhecida() {
        val erro = assertThrows(IllegalArgumentException::class.java) {
            solicitacao(origem = OrigemAtendimento.DESCONHECIDO)
        }
        assertEquals("A origem do atendimento não pode ser DESCONHECIDO.", erro.message)
    }

    @Test
    fun recusaMotivoDesconhecido() {
        val erro = assertThrows(IllegalArgumentException::class.java) {
            solicitacao(motivo = MotivoAtendimento.DESCONHECIDO)
        }
        assertEquals("O motivo do atendimento não pode ser DESCONHECIDO.", erro.message)
    }

    @Test
    fun recusaTipoDeVendaDesconhecido() {
        val erro = assertThrows(IllegalArgumentException::class.java) {
            solicitacao(tipoVenda = TipoVenda.DESCONHECIDO)
        }
        assertEquals("O tipo de venda não pode ser DESCONHECIDO.", erro.message)
    }

    @Test
    fun netafimComAreaEAceita() {
        val pedido = solicitacao(origem = OrigemAtendimento.NETAFIM, areaSetor = AreaDoSetor.ENGENHARIA)
        assertEquals(AreaDoSetor.ENGENHARIA, pedido.areaSetor)
    }

    @Test
    fun netafimSemAreaERecusada() {
        val erro = assertThrows(IllegalArgumentException::class.java) {
            solicitacao(origem = OrigemAtendimento.NETAFIM, areaSetor = null)
        }
        assertEquals("A origem Netafim exige a área ou setor.", erro.message)
    }

    @Test
    fun outrasOrigensNaoPodemTerArea() {
        listOf(OrigemAtendimento.CLIENTE_FINAL, OrigemAtendimento.DISTRIBUIDOR).forEach { origem ->
            val erro = assertThrows(origem.name, IllegalArgumentException::class.java) {
                solicitacao(origem = origem, areaSetor = AreaDoSetor.COMERCIAL)
            }
            assertEquals("Só a origem Netafim informa a área ou setor.", erro.message)
            // Sem área, as duas são aceitas.
            assertNull(solicitacao(origem = origem, areaSetor = null).areaSetor)
        }
    }

    @Test
    fun distribuidorSemDistribuidorDeOrigemERecusado() {
        // A API devolve 400 no campo id_distribuidor_origem para o perfil Distribuidor sem o campo; o modelo
        // espelha a regra para o app nem montar o pedido.
        val erro = assertThrows(IllegalArgumentException::class.java) {
            solicitacao(origem = OrigemAtendimento.DISTRIBUIDOR, idDistribuidorOrigem = null)
        }
        assertEquals("A origem Distribuidor exige o idDistribuidorOrigem.", erro.message)
    }

    @Test
    fun distribuidorComDistribuidorDeOrigemEAceito() {
        val pedido = solicitacao(origem = OrigemAtendimento.DISTRIBUIDOR, idDistribuidorOrigem = 7)
        assertEquals(7, pedido.idDistribuidorOrigem)
    }

    @Test
    fun codigosDaAreaSaoOsDaApi() {
        // Os cinco códigos que o contrato e o CHECK do banco aceitam, na mesma ordem.
        assertEquals(
            listOf("comercial", "engenharia", "instalacao", "marketing", "pos_venda"),
            AreaDoSetor.entries.map { it.codigo },
        )
    }


    // Campos novos (Nº do projeto, descrição e problemas). Os testes usam copy sobre a solicitação padrão: o copy
    // passa pelo construtor, então o init roda de novo com os valores trocados.

    @Test
    fun camposNovosTemValorPadraoESolicitacaoAntigaContinuaValida() {
        // Prova que o contrato é aditivo: quem monta a solicitação sem os campos novos continua compilando e
        // recebe os três vazios.
        val pedido = solicitacao()
        assertEquals("", pedido.numeroProjetoBr)
        assertEquals("", pedido.descricao)
        assertEquals(emptyList<ProblemaDaSolicitacao>(), pedido.problemas)
    }

    @Test
    fun numeroDoProjetoComTipoProjetoEAceito() {
        // Prova o caso válido do BR: venda de projeto com o número preenchido.
        val pedido = solicitacao(tipoVenda = TipoVenda.PROJETO).copy(numeroProjetoBr = "BR-12345")
        assertEquals("BR-12345", pedido.numeroProjetoBr)
    }

    @Test
    fun numeroDoProjetoComVendaRegularERecusado() {
        // Prova que o modelo espelha a regra da API: o BR só se aplica ao tipo de venda Projeto.
        val erro = assertThrows(IllegalArgumentException::class.java) {
            solicitacao(tipoVenda = TipoVenda.VENDA_REGULAR).copy(numeroProjetoBr = "BR-12345")
        }
        assertEquals("O Nº do projeto só se aplica ao tipo de venda Projeto.", erro.message)
    }

    @Test
    fun numeroDoProjetoSoComEspacosEAceitoComVendaRegular() {
        // Prova que texto só com espaços conta como não informado, e por isso não esbarra na regra do BR.
        val pedido = solicitacao(tipoVenda = TipoVenda.VENDA_REGULAR).copy(numeroProjetoBr = "   ")
        assertEquals(TipoVenda.VENDA_REGULAR, pedido.tipoVenda)
    }

    @Test
    fun problemasEmMotivoSemCatalogoSaoRecusados() {
        // Prova que só pós-venda e Digital Farming aceitam problemas, em todos os outros motivos de abertura.
        val motivosSemCatalogo = listOf(
            MotivoAtendimento.DUVIDAS,
            MotivoAtendimento.ENTREGA_TECNICA,
            MotivoAtendimento.TREINAMENTO,
            MotivoAtendimento.PROGRAMACAO_FEIRAS,
        )
        for (motivo in motivosSemCatalogo) {
            val erro = assertThrows(IllegalArgumentException::class.java) {
                solicitacao(motivo = motivo).copy(problemas = listOf(ProblemaDaSolicitacao(1, 2)))
            }
            assertEquals("Problemas só se aplicam aos motivos Pós-venda e Digital Farming.", erro.message)
        }
    }

    @Test
    fun problemasEmPosVendaSaoAceitosInclusiveComSubitemNulo() {
        // Prova o caso válido: um problema com subitem e outro de categoria sem subitem (subitem nulo).
        val problemas = listOf(ProblemaDaSolicitacao(1, 2), ProblemaDaSolicitacao(4, null))
        val pedido = solicitacao(motivo = MotivoAtendimento.POS_VENDA).copy(problemas = problemas)
        assertEquals(problemas, pedido.problemas)
    }

    @Test
    fun problemasEmDigitalFarmingSaoAceitos() {
        // Prova que o segundo motivo com catálogo também aceita a lista.
        val pedido = solicitacao(motivo = MotivoAtendimento.DIGITAL_FARMING)
            .copy(problemas = listOf(ProblemaDaSolicitacao(7, null)))
        assertEquals(1, pedido.problemas.size)
    }

    @Test
    fun parDeProblemaRepetidoERecusado() {
        // Prova que o mesmo par (categoria, subitem) não pode aparecer duas vezes, como no índice único do banco.
        val erro = assertThrows(IllegalArgumentException::class.java) {
            solicitacao().copy(
                problemas = listOf(ProblemaDaSolicitacao(1, 2), ProblemaDaSolicitacao(4, null), ProblemaDaSolicitacao(1, 2)),
            )
        }
        assertEquals("Os problemas da solicitação não podem se repetir.", erro.message)
    }

    @Test
    fun mesmaCategoriaComSubitensDiferentesNaoERepeticao() {
        // Prova que a unicidade é do par, não da categoria: dois subitens da mesma categoria são válidos.
        val pedido = solicitacao().copy(problemas = listOf(ProblemaDaSolicitacao(1, 2), ProblemaDaSolicitacao(1, 3)))
        assertEquals(2, pedido.problemas.size)
    }
}
