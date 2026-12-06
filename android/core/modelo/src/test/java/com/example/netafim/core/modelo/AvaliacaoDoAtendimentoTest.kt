package com.example.netafim.core.modelo

import com.example.netafim.core.modelo.sessao.TipoDeOrganizacao
import com.example.netafim.core.modelo.sessao.UsuarioDaSessao
import java.time.Duration
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AvaliacaoDoAtendimentoTest {

    // Data de conclusão usada em todos os casos, e o instante exato em que o prazo acaba.
    private val conclusao = Instant.parse("2026-11-10T14:00:00Z")
    private val fimDoPrazo = conclusao.plus(Duration.ofDays(PRAZO_DE_AVALIACAO_EM_DIAS))

    // Cliente que abriu o atendimento. Só o id importa para a regra.
    private fun usuario(id: Int = 7) = UsuarioDaSessao(
        id = id,
        nome = "Cliente de teste",
        tipoDeOrganizacao = TipoDeOrganizacao.CLIENTE,
        idDaOrganizacao = 3,
        ehAdmin = false,
        permissoes = emptySet(),
    )

    // Atendimento resolvido, aberto pelo usuário 7 e concluído em "conclusao". Cada teste muda só o que testa.
    private fun atendimento(
        status: StatusAtendimento = StatusAtendimento.RESOLVIDO,
        idSolicitante: Int? = 7,
        dataConclusao: Instant? = conclusao,
    ) = Atendimento(
        item = ItemDeAtendimento(
            id = "1",
            protocolo = "OS-0001",
            motivo = MotivoAtendimento.POS_VENDA,
            status = status,
            origem = OrigemAtendimento.CLIENTE_FINAL,
            abertoEm = Instant.parse("2026-11-01T12:00:00Z"),
            nomeCliente = null,
            local = null,
            idTecnicoResponsavel = 20,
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
        idSolicitante = idSolicitante,
        dataConclusao = dataConclusao,
    )

    @Test
    fun solicitantePodeAvaliarAtendimentoResolvidoDentroDoPrazo() {
        assertTrue(podeAvaliar(atendimento(), usuario(), conclusao.plus(Duration.ofDays(5))))
    }

    @Test
    fun podeAvaliarNoMesmoInstanteDaConclusao() {
        assertTrue(podeAvaliar(atendimento(), usuario(), conclusao))
    }

    @Test
    fun podeAvaliarUmInstanteAntesDoFimDoPrazo() {
        assertTrue(podeAvaliar(atendimento(), usuario(), fimDoPrazo.minusNanos(1)))
    }

    @Test
    fun naoPodeAvaliarExatamenteNoFimDoPrazo() {
        // O prazo é aberto no fim: completados os 30 dias, o botão já não aparece.
        assertFalse(podeAvaliar(atendimento(), usuario(), fimDoPrazo))
    }

    @Test
    fun naoPodeAvaliarDepoisDoPrazo() {
        assertFalse(podeAvaliar(atendimento(), usuario(), fimDoPrazo.plus(Duration.ofDays(1))))
    }

    @Test
    fun soOStatusResolvidoPermiteAvaliar() {
        StatusAtendimento.entries.filter { it != StatusAtendimento.RESOLVIDO }.forEach { status ->
            assertFalse(status.name, podeAvaliar(atendimento(status = status), usuario(), conclusao))
        }
    }

    @Test
    fun outroUsuarioNaoPodeAvaliar() {
        assertFalse(podeAvaliar(atendimento(), usuario(id = 8), conclusao))
    }

    @Test
    fun semIdDoSolicitanteNaoPodeAvaliar() {
        assertFalse(podeAvaliar(atendimento(idSolicitante = null), usuario(), conclusao))
    }

    @Test
    fun semDataDeConclusaoNaoPodeAvaliar() {
        assertFalse(podeAvaliar(atendimento(dataConclusao = null), usuario(), conclusao))
    }

    @Test
    fun prazoDeAvaliacaoEhDeTrintaDias() {
        assertEquals(30L, PRAZO_DE_AVALIACAO_EM_DIAS)
    }
}
