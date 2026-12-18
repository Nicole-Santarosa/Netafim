package com.example.netafim.ui

import com.example.netafim.core.modelo.Atendimento
import com.example.netafim.core.modelo.ItemDeAtendimento
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.OrigemAtendimento
import com.example.netafim.core.modelo.SituacaoDeSincronizacao
import com.example.netafim.core.modelo.StatusAtendimento
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RelatorioNoAppTest {

    // 18/12/2026 às 01h no horário de Brasília.
    private val relogio = Clock.fixed(Instant.parse("2026-12-18T04:00:00Z"), ZoneId.of("America/Sao_Paulo"))

    private fun atendimento(
        status: StatusAtendimento = StatusAtendimento.EM_ATENDIMENTO,
        motivo: MotivoAtendimento = MotivoAtendimento.TREINAMENTO,
        protocolo: String? = "OS-0042",
        dataConclusao: Instant? = null,
        idTecnico: Int? = 20,
    ) = Atendimento(
        item = ItemDeAtendimento(
            id = "3f1c2d4e-0000-4000-8000-000000000042",
            protocolo = protocolo,
            motivo = motivo,
            status = status,
            origem = OrigemAtendimento.NETAFIM,
            abertoEm = Instant.parse("2026-12-10T12:00:00Z"),
            nomeCliente = null,
            local = null,
            idTecnicoResponsavel = idTecnico,
            sincronizacao = SituacaoDeSincronizacao.SINCRONIZADO,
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
        idSolicitante = 7,
        dataConclusao = dataConclusao,
    )

    @Test
    fun montaARotaComOsDadosReaisDoAtendimento() {
        val dados = dadosDaRotaDoRelatorio(atendimento(), relogio)!!
        assertEquals("3f1c2d4e-0000-4000-8000-000000000042", dados.idAtendimento)
        assertEquals("OS-0042", dados.numeroOs)
        assertEquals("treinamento", dados.motivoCodigo)
        assertEquals(20, dados.idTecnicoResponsavel)
        // Sem data de conclusão, vale o dia de hoje no fuso do aparelho.
        assertEquals("2026-12-18", dados.dataConclusao)
    }

    @Test
    fun usaADataDeConclusaoDoAtendimentoNoFusoDoAparelho() {
        // 02h UTC de 15/12 ainda é 14/12 em Brasília.
        val dados = dadosDaRotaDoRelatorio(atendimento(dataConclusao = Instant.parse("2026-12-15T02:00:00Z")), relogio)!!
        assertEquals("2026-12-14", dados.dataConclusao)
    }

    @Test
    fun semTecnicoOResponsavelVaiNulo() {
        assertNull(dadosDaRotaDoRelatorio(atendimento(idTecnico = null), relogio)!!.idTecnicoResponsavel)
    }

    @Test
    fun semProtocoloAOsFicaVazia() {
        assertEquals("", dadosDaRotaDoRelatorio(atendimento(protocolo = null), relogio)!!.numeroOs)
    }

    @Test
    fun todosOsMotivosConhecidosAbremOMesmoCodigoDoBanco() {
        MotivoAtendimento.entries.filter { it != MotivoAtendimento.DESCONHECIDO }.forEach { motivo ->
            assertEquals(motivo.codigo, dadosDaRotaDoRelatorio(atendimento(motivo = motivo), relogio)!!.motivoCodigo)
        }
    }

    @Test
    fun soAbreComOAtendimentoEmAndamentoEMotivoConhecido() {
        assertTrue(podePreencherRelatorio(atendimento()))
        StatusAtendimento.entries.filter { it != StatusAtendimento.EM_ATENDIMENTO }.forEach { status ->
            assertFalse(status.name, podePreencherRelatorio(atendimento(status = status)))
            assertNull(dadosDaRotaDoRelatorio(atendimento(status = status), relogio))
        }
        assertFalse(podePreencherRelatorio(atendimento(motivo = MotivoAtendimento.DESCONHECIDO)))
    }
}
