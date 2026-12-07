package com.example.netafim.core.sincronizacao

import com.example.netafim.core.modelo.AlteracaoDeAtendimento
import com.example.netafim.core.modelo.Atendimento
import com.example.netafim.core.modelo.ConflitoDoAtendimento
import com.example.netafim.core.modelo.Cultura
import com.example.netafim.core.modelo.EventoDoHistorico
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.OrigemAtendimento
import com.example.netafim.core.modelo.SituacaoDeSincronizacao
import com.example.netafim.core.modelo.SituacaoDoProjeto
import com.example.netafim.core.modelo.StatusAtendimento
import com.example.netafim.core.modelo.TipoVenda
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

// Testes do conversor de registro. O registro de exemplo tem as chaves do detalhe do servidor
// (AtendimentoDetalheSerializer) mais o historico, como o pull e o push mandam.
class ConversorDeRegistroTest {

    // ------------------------------------------------------------------ registro de exemplo

    private val evento = buildJsonObject {
        put("id_historico", 501)
        put("tipo_evento", "criado")
        put("origem_evento", "usuario")
        put("valor_anterior", JsonNull)
        put("valor_novo", "aberto")
        put("data_evento", "2026-11-02T11:03:11-03:00")
    }

    private val completo: Map<String, JsonElement> = buildJsonObject {
        put("id_atendimento", "7c1e0000-0000-4000-8000-000000000001")
        put("numero_protocolo", "OS-0042")
        put("origem", "cliente_final")
        put("motivo", "pos_venda")
        put("status", "em_atendimento")
        put("prioridade", "media")
        put("id_solicitante", 12)
        put("id_cliente", 3)
        put("id_propriedade", JsonNull)
        put("id_distribuidor_origem", 4)
        put("nome_produtor", "  Vanderlei Rodas ")
        put("nome_fazenda_informado", "Fazenda Boa Vista")
        put("cidade", "Ribeirão Preto")
        put("area_setor", JsonNull)
        put("destinado_a", "distribuidor")
        put("id_distribuidor", 4)
        put("id_tecnico_responsavel", 10)
        put("contato_solicitante", "16999990000")
        put("numero_projeto_br", JsonNull)
        put("situacao_projeto", "garantia")
        put("estado_projeto", "operando")
        put("tipo_venda", "projeto")
        put("tipo_atendimento", JsonNull)
        put("descricao_problema", "Gotejador entupido")
        put("data_inicio_problema", "2026-10-30")
        put("data_sugerida", JsonNull)
        put("necessidade", JsonNull)
        put("qtd_participantes_prevista", JsonNull)
        put("snapshot_cliente", JsonNull)
        put("snapshot_propriedade", JsonNull)
        put("data_abertura", "2026-11-02T11:03:11-03:00")
        put("data_conclusao", JsonNull)
        put("data_encerramento", JsonNull)
        put("versao", 8)
        put("sync_seq", 90431)
        put("data_criacao", "2026-11-02T11:03:12.481233-03:00")
        put("data_atualizacao", "2026-11-03T08:00:00-03:00")
        put("culturas", buildJsonArray {
            add(buildJsonObject { put("id_cultura", 3); put("nome", "Cafe") })
            add(buildJsonObject { put("id_cultura", 1); put("nome", "Citros") })
        })
        put("historico", buildJsonArray { add(evento) })
    }

    // O registro completo com alguns campos trocados. JsonNull deixa o campo nulo; null tira a chave.
    private fun registro(vararg trocas: Pair<String, JsonElement?>): String {
        val campos = completo.toMutableMap()
        trocas.forEach { (chave, valor) -> if (valor == null) campos.remove(chave) else campos[chave] = valor }
        return JsonObject(campos).toString()
    }

    private fun texto(valor: String) = JsonPrimitive(valor)

    private fun convertido(json: String): Atendimento {
        val resultado = converterRegistro(json)
        assertTrue("esperava Convertido, veio $resultado", resultado is ConversaoDoRegistro.Convertido)
        return (resultado as ConversaoDoRegistro.Convertido).atendimento
    }

    private fun motivoDaFalha(json: String): String {
        val resultado = converterRegistro(json)
        assertTrue("esperava Falhou, veio $resultado", resultado is ConversaoDoRegistro.Falhou)
        return (resultado as ConversaoDoRegistro.Falhou).motivo
    }

    // ------------------------------------------------------------------ registro completo

    @Test
    fun registroCompletoViraOAtendimentoCampoACampo() {
        val atendimento = convertido(registro())
        val item = atendimento.item

        assertEquals("7c1e0000-0000-4000-8000-000000000001", item.id)
        assertEquals("OS-0042", item.protocolo)
        assertEquals(MotivoAtendimento.POS_VENDA, item.motivo)
        assertEquals(StatusAtendimento.EM_ATENDIMENTO, item.status)
        assertEquals(OrigemAtendimento.CLIENTE_FINAL, item.origem)
        assertEquals(Instant.parse("2026-11-02T14:03:11Z"), item.abertoEm)
        // Sem snapshot, o nome do cliente cai no nome do produtor, já sem os espaços das pontas.
        assertEquals("Vanderlei Rodas", item.nomeCliente)
        assertEquals("Fazenda Boa Vista · Ribeirão Preto", item.local)
        assertEquals(10, item.idTecnicoResponsavel)
        assertEquals(SituacaoDeSincronizacao.SINCRONIZADO, item.sincronizacao)

        assertEquals("Vanderlei Rodas", atendimento.produtor)
        assertEquals("Fazenda Boa Vista", atendimento.nomeFazenda)
        assertEquals("Ribeirão Preto", atendimento.cidade)
        // Na ordem em que o servidor mandou, sem reordenar.
        assertEquals(listOf(Cultura(3, "Cafe"), Cultura(1, "Citros")), atendimento.culturas)
        assertEquals(SituacaoDoProjeto.GARANTIA, atendimento.situacaoProjeto)
        assertEquals(TipoVenda.PROJETO, atendimento.tipoVenda)
        assertEquals(1, atendimento.historico.size)
        assertNull(atendimento.conflito)
        assertNull(atendimento.erroDeEnvio)
        assertEquals(12, atendimento.idSolicitante)
        assertNull(atendimento.dataConclusao)
    }

    @Test
    fun camposExtrasDoJsonSaoIgnorados() {
        val atendimento = convertido(registro("campo_novo_do_servidor" to texto("qualquer coisa")))
        assertEquals("OS-0042", atendimento.item.protocolo)
    }

    @Test
    fun culturasEHistoricoAusentesViramListasVazias() {
        val atendimento = convertido(registro("culturas" to null, "historico" to null))
        assertTrue(atendimento.culturas.isEmpty())
        assertTrue(atendimento.historico.isEmpty())
    }

    // ------------------------------------------------------------------ protocolo, produtor e nome do cliente

    @Test
    fun protocoloVazioOuSoEspacosViraNulo() {
        assertNull(convertido(registro("numero_protocolo" to texto(""))).item.protocolo)
        assertNull(convertido(registro("numero_protocolo" to texto("   "))).item.protocolo)
        assertNull(convertido(registro("numero_protocolo" to JsonNull)).item.protocolo)
    }

    @Test
    fun nomeDoProdutorNuloViraTextoVazio() {
        assertEquals("", convertido(registro("nome_produtor" to JsonNull)).produtor)
        assertEquals("", convertido(registro("nome_produtor" to null)).produtor)
    }

    @Test
    fun nomeDoClienteVemDoSnapshotQuandoEleTemNome() {
        val snapshot = buildJsonObject { put("id", 3); put("nome", " Citrosuco ") }
        assertEquals("Citrosuco", convertido(registro("snapshot_cliente" to snapshot)).item.nomeCliente)
    }

    @Test
    fun nomeDoClienteCaiNoProdutorQuandoOSnapshotNaoServe() {
        val semNome = buildJsonObject { put("id", 3) }
        val nomeVazio = buildJsonObject { put("nome", "  ") }
        assertEquals("Vanderlei Rodas", convertido(registro("snapshot_cliente" to semNome)).item.nomeCliente)
        assertEquals("Vanderlei Rodas", convertido(registro("snapshot_cliente" to nomeVazio)).item.nomeCliente)
        // Snapshot em outro formato é ignorado, sem derrubar o registro.
        assertEquals("Vanderlei Rodas", convertido(registro("snapshot_cliente" to texto("x"))).item.nomeCliente)
    }

    @Test
    fun nomeDoClienteFicaNuloSemSnapshotNemProdutor() {
        assertNull(convertido(registro("nome_produtor" to JsonNull)).item.nomeCliente)
        assertNull(convertido(registro("nome_produtor" to texto("   "))).item.nomeCliente)
    }

    // ------------------------------------------------------------------ local, fazenda e cidade

    @Test
    fun localComFazendaECidade() {
        assertEquals("Fazenda Boa Vista · Ribeirão Preto", convertido(registro()).item.local)
    }

    @Test
    fun localSoComUmDosDois() {
        assertEquals("Ribeirão Preto", convertido(registro("nome_fazenda_informado" to JsonNull)).item.local)
        assertEquals("Fazenda Boa Vista", convertido(registro("cidade" to null)).item.local)
    }

    @Test
    fun localNuloSemNenhumDosDois() {
        val atendimento = convertido(registro("nome_fazenda_informado" to JsonNull, "cidade" to JsonNull))
        assertNull(atendimento.item.local)
        assertNull(atendimento.nomeFazenda)
        assertNull(atendimento.cidade)
    }

    @Test
    fun localTiraEspacosEDescartaOQueFicaVazio() {
        val atendimento = convertido(
            registro("nome_fazenda_informado" to texto("  Sítio Ipê  "), "cidade" to texto("   ")),
        )
        assertEquals("Sítio Ipê", atendimento.item.local)
        // Fazenda e cidade vão direto, só vazio vira nulo.
        assertEquals("  Sítio Ipê  ", atendimento.nomeFazenda)
        assertNull(atendimento.cidade)
    }

    // ------------------------------------------------------------------ enums

    @Test
    fun enumsDesconhecidosViramDesconhecido() {
        val atendimento = convertido(
            registro(
                "status" to texto("pausado"),
                "motivo" to texto("visita"),
                "origem" to texto("parceiro"),
                "situacao_projeto" to texto("outra"),
                "tipo_venda" to texto("leasing"),
            ),
        )
        assertEquals(StatusAtendimento.DESCONHECIDO, atendimento.item.status)
        assertEquals(MotivoAtendimento.DESCONHECIDO, atendimento.item.motivo)
        assertEquals(OrigemAtendimento.DESCONHECIDO, atendimento.item.origem)
        assertEquals(SituacaoDoProjeto.DESCONHECIDO, atendimento.situacaoProjeto)
        assertEquals(TipoVenda.DESCONHECIDO, atendimento.tipoVenda)
    }

    @Test
    fun situacaoDoProjetoETipoDeVendaNulosFicamNulos() {
        val atendimento = convertido(registro("situacao_projeto" to JsonNull, "tipo_venda" to null))
        assertNull(atendimento.situacaoProjeto)
        assertNull(atendimento.tipoVenda)
    }

    // ------------------------------------------------------------------ datas

    @Test
    fun datasComESemFracaoDeSegundo() {
        val semFracao = convertido(registro("data_abertura" to texto("2026-11-02T11:03:11-03:00")))
        val comFracao = convertido(registro("data_abertura" to texto("2026-11-02T11:03:11.250000-03:00")))
        val emUtc = convertido(registro("data_abertura" to texto("2026-11-02T14:03:11Z")))
        assertEquals(Instant.parse("2026-11-02T14:03:11Z"), semFracao.item.abertoEm)
        assertEquals(Instant.parse("2026-11-02T14:03:11.25Z"), comFracao.item.abertoEm)
        assertEquals(semFracao.item.abertoEm, emUtc.item.abertoEm)
    }

    @Test
    fun dataDeConclusaoEConvertidaQuandoExiste() {
        val atendimento = convertido(registro("data_conclusao" to texto("2026-11-05T09:30:00.5-03:00")))
        assertEquals(Instant.parse("2026-11-05T12:30:00.5Z"), atendimento.dataConclusao)
    }

    @Test
    fun idDoSolicitanteAusenteViraNulo() {
        assertNull(convertido(registro("id_solicitante" to null)).idSolicitante)
    }

    // ------------------------------------------------------------------ histórico

    @Test
    fun historicoViraEventosNaOrdemRecebida() {
        val segundo = buildJsonObject {
            put("id_historico", 502)
            put("tipo_evento", "status_alterado")
            put("origem_evento", "sistema")
            put("valor_anterior", "aberto")
            put("valor_novo", "destinado")
            put("data_evento", "2026-11-02T12:00:00.123-03:00")
        }
        val atendimento = convertido(registro("historico" to buildJsonArray { add(evento); add(segundo) }))
        assertEquals(
            listOf(
                EventoDoHistorico(501, "criado", null, "aberto", Instant.parse("2026-11-02T14:03:11Z")),
                EventoDoHistorico(502, "status_alterado", "aberto", "destinado", Instant.parse("2026-11-02T15:00:00.123Z")),
            ),
            atendimento.historico,
        )
    }

    @Test
    fun eventoComCampoObrigatorioIlegivelFazOConversorFalhar() {
        val semData = buildJsonObject {
            put("id_historico", 502)
            put("tipo_evento", "status_alterado")
            put("valor_novo", "destinado")
        }
        val motivo = motivoDaFalha(registro("historico" to buildJsonArray { add(evento); add(semData) }))
        assertTrue(motivo, motivo.contains("historico[1].data_evento"))
    }

    // ------------------------------------------------------------------ falhas

    @Test
    fun campoObrigatorioAusenteDevolveFalhouComONomeDoCampo() {
        for (campo in listOf("id_atendimento", "origem", "motivo", "status", "data_abertura")) {
            val motivo = motivoDaFalha(registro(campo to null))
            assertTrue(motivo, motivo.contains(campo))
        }
    }

    @Test
    fun campoComTipoErradoDevolveFalhou() {
        assertTrue(motivoDaFalha(registro("status" to JsonPrimitive(3))).contains("status"))
        assertTrue(motivoDaFalha(registro("id_tecnico_responsavel" to texto("10"))).contains("id_tecnico_responsavel"))
        assertTrue(motivoDaFalha(registro("culturas" to texto("Cafe"))).contains("culturas"))
    }

    @Test
    fun dataIlegivelDevolveFalhou() {
        assertTrue(motivoDaFalha(registro("data_abertura" to texto("02/11/2026"))).contains("data_abertura"))
        // Sem deslocamento também não vale: o servidor sempre manda o fuso.
        assertTrue(motivoDaFalha(registro("data_abertura" to texto("2026-11-02T11:03:11"))).contains("data_abertura"))
    }

    @Test
    fun textoQueNaoEObjetoJsonDevolveFalhou() {
        assertTrue(converterRegistro("isto não é json") is ConversaoDoRegistro.Falhou)
        assertTrue(converterRegistro("[1, 2]") is ConversaoDoRegistro.Falhou)
    }

    // ------------------------------------------------------------------ estado local e RegistroDoServidor

    @Test
    fun parametrosDeSincronizacaoChegamAoAtendimento() {
        val conflito = ConflitoDoAtendimento(
            versaoAtualDoServidor = 9,
            atendimentoDoServidor = null,
            alteracaoLocal = AlteracaoDeAtendimento(status = StatusAtendimento.CANCELADO),
        )
        val resultado = converterRegistro(
            registro(),
            sincronizacao = SituacaoDeSincronizacao.CONFLITO,
            conflito = conflito,
            erroDeEnvio = "mensagem",
        ) as ConversaoDoRegistro.Convertido
        assertEquals(SituacaoDeSincronizacao.CONFLITO, resultado.atendimento.item.sincronizacao)
        assertEquals(conflito, resultado.atendimento.conflito)
        assertEquals("mensagem", resultado.atendimento.erroDeEnvio)
    }

    @Test
    fun registroBrutoViraRegistroDoServidorComVersaoSyncSeqEHistorico() {
        val bruto = RegistroBruto(registro(), "7c1e0000-0000-4000-8000-000000000001", versao = 8, syncSeq = 90431)
        val registro = bruto.paraRegistroDoServidor()!!
        assertEquals(8, registro.versao)
        assertEquals(90431L, registro.syncSeq)
        assertEquals(registro.atendimento.historico, registro.historico)
        assertEquals(1, registro.historico.size)
        assertEquals(SituacaoDeSincronizacao.SINCRONIZADO, registro.atendimento.item.sincronizacao)
    }

    @Test
    fun registroBrutoIlegivelViraNulo() {
        val bruto = RegistroBruto(registro("status" to null), "x", versao = 1, syncSeq = 1)
        assertNull(bruto.paraRegistroDoServidor())
    }
}
