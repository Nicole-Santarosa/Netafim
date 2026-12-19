package com.example.netafim.feature.relatorio

import com.example.netafim.feature.relatorio.data.RelatorioRepositorio
import com.example.netafim.feature.relatorio.model.CatalogoMotivoCampoRelatorio
import com.example.netafim.feature.relatorio.model.EtapaRelatorio
import com.example.netafim.feature.relatorio.model.EtapaRelatorio.ASSINATURA
import com.example.netafim.feature.relatorio.model.EtapaRelatorio.ATIVIDADES
import com.example.netafim.feature.relatorio.model.EtapaRelatorio.CONSTATACOES
import com.example.netafim.feature.relatorio.model.EtapaRelatorio.PLANO_ACAO
import com.example.netafim.feature.relatorio.model.MotivoAtendimento
import com.example.netafim.feature.relatorio.model.RelatorioRascunho
import com.example.netafim.feature.relatorio.model.etapasDoRelatorio
import com.example.netafim.feature.relatorio.model.tituloDaEtapa
import com.example.netafim.feature.relatorio.ui.RelatorioViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Campos e etapas por motivo, conforme a "Estruturação do Formulário do Relatório do
 * Atendimento" da Netafim: só aparece o que o formulário tem para o motivo (RNF02 e RF18).
 */
class EtapasPorMotivoTest {

    private class RepositorioVazio : RelatorioRepositorio {
        override suspend fun salvarRelatorio(rascunho: RelatorioRascunho) = Result.success(Unit)
        override suspend fun salvarRascunho(rascunho: RelatorioRascunho) = Result.success(Unit)
        override suspend fun recuperarRelatorio(idAtendimento: String) = Result.success<RelatorioRascunho?>(null)
    }

    private fun vm() = RelatorioViewModel(
        repositorio = RepositorioVazio(),
        escopoAssincrono = CoroutineScope(Dispatchers.Unconfined + SupervisorJob())
    )

    private fun config(motivo: MotivoAtendimento) = CatalogoMotivoCampoRelatorio.configuracaoPara(motivo)

    @Test
    fun camposExibidosSeguemOFormularioOficial() {
        // motivo -> (constatações, atividades, plano de ação)
        val esperado = mapOf(
            MotivoAtendimento.DIGITAL_FARMING to Triple(true, true, true),
            MotivoAtendimento.DUVIDAS to Triple(true, false, false),
            MotivoAtendimento.ENTREGA_TECNICA to Triple(false, true, true),
            MotivoAtendimento.POS_VENDA to Triple(true, true, true),
            MotivoAtendimento.PROGRAMACAO_FEIRAS to Triple(false, false, false),
            MotivoAtendimento.TREINAMENTO to Triple(false, false, false)
        )
        MotivoAtendimento.entries.forEach { motivo ->
            val c = config(motivo)
            assertEquals(motivo.name, esperado.getValue(motivo), Triple(c.exibeConstatacoes, c.exibeAtividades, c.exibePlanoAcao))
        }
    }

    @Test
    fun etapasPorMotivo() {
        assertEquals(EtapaRelatorio.entries, etapasDoRelatorio(null))
        assertEquals(listOf(CONSTATACOES, ATIVIDADES, PLANO_ACAO, ASSINATURA), etapasDoRelatorio(MotivoAtendimento.DIGITAL_FARMING))
        assertEquals(listOf(CONSTATACOES, ATIVIDADES, PLANO_ACAO, ASSINATURA), etapasDoRelatorio(MotivoAtendimento.POS_VENDA))
        assertEquals(listOf(CONSTATACOES, PLANO_ACAO, ASSINATURA), etapasDoRelatorio(MotivoAtendimento.DUVIDAS))
        assertEquals(listOf(ATIVIDADES, PLANO_ACAO, ASSINATURA), etapasDoRelatorio(MotivoAtendimento.ENTREGA_TECNICA))
        assertEquals(listOf(PLANO_ACAO, ASSINATURA), etapasDoRelatorio(MotivoAtendimento.PROGRAMACAO_FEIRAS))
        assertEquals(listOf(CONSTATACOES, PLANO_ACAO, ASSINATURA), etapasDoRelatorio(MotivoAtendimento.TREINAMENTO))
    }

    @Test
    fun titulosAcompanhamOsCamposDoMotivo() {
        assertEquals("Dados do atendimento", tituloDaEtapa(CONSTATACOES, MotivoAtendimento.TREINAMENTO))
        assertEquals("Conclusão", tituloDaEtapa(PLANO_ACAO, MotivoAtendimento.TREINAMENTO))
        assertEquals("Conclusão", tituloDaEtapa(PLANO_ACAO, MotivoAtendimento.DUVIDAS))
        assertEquals("Constatações", tituloDaEtapa(CONSTATACOES, MotivoAtendimento.DUVIDAS))
        assertEquals("Plano de Ação", tituloDaEtapa(PLANO_ACAO, MotivoAtendimento.POS_VENDA))
        assertEquals("Plano de Ação", tituloDaEtapa(PLANO_ACAO, null))
    }

    @Test
    fun voltarESelecionarRespeitamAsEtapasDoMotivo() {
        val vm = vm()
        vm.iniciarRelatorio("", "at-1", "OS-1", "2026-12-18", "treinamento")
        assertEquals(CONSTATACOES, vm.uiState.value.etapaAtual)

        // Atividades não existe em Treinamento: selecionar não muda nada.
        vm.selecionarEtapa(ATIVIDADES)
        assertEquals(CONSTATACOES, vm.uiState.value.etapaAtual)

        vm.selecionarEtapa(PLANO_ACAO)
        vm.voltarEtapa()
        assertEquals(CONSTATACOES, vm.uiState.value.etapaAtual)

        // Na primeira etapa, voltar não faz nada.
        vm.voltarEtapa()
        assertEquals(CONSTATACOES, vm.uiState.value.etapaAtual)
    }

    @Test
    fun iniciarComecaNaPrimeiraEtapaDoMotivo() {
        val feiras = vm()
        feiras.iniciarRelatorio("", "at-2", "OS-2", "2026-12-18", "programacao_feiras")
        assertEquals(PLANO_ACAO, feiras.uiState.value.etapaAtual)
        feiras.voltarEtapa()
        assertEquals(PLANO_ACAO, feiras.uiState.value.etapaAtual)

        val entrega = vm()
        entrega.iniciarRelatorio("", "at-3", "OS-3", "2026-12-18", "entrega_tecnica")
        assertEquals(ATIVIDADES, entrega.uiState.value.etapaAtual)
    }

    @Test
    fun relatorioDeTreinamentoNaoTemCamposDeConstatacaoAtividadeNemPlano() {
        val c = config(MotivoAtendimento.TREINAMENTO)
        assertFalse(c.exibeConstatacoes)
        assertFalse(c.exibeAtividades)
        assertFalse(c.exibePlanoAcao)
        assertTrue(c.temEtapaConstatacoes)
        assertTrue(c.tipoTreinamentoObrigatorio && c.localTreinamentoObrigatorio && c.qtdPessoasTreinadasObrigatoria)
        assertTrue(c.evidenciaGeralObrigatoria && c.conclusaoVisitaObrigatoria)
    }
}
