package com.example.netafim.core.sincronizacao

import com.example.netafim.core.modelo.RegistroDoServidor
import com.example.netafim.core.modelo.ResultadoDaOperacao
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

// Testes da passagem de RespostaDaOperacao (deste módulo) para ResultadoDaOperacao (do core). Um teste por
// caso, conferindo que os campos são mantidos e que o JSON bruto só vem junto nos casos com registro.
class ConversorDeResultadoTest {

    private val idAtendimento = "7c1e0000-0000-4000-8000-000000000001"

    // Registro mínimo que o conversor de registro aceita.
    private val json = """
        {"id_atendimento": "$idAtendimento", "numero_protocolo": "OS-0042", "origem": "netafim",
         "motivo": "duvidas", "status": "aberto", "data_abertura": "2026-11-02T11:03:11-03:00",
         "versao": 3, "sync_seq": 77, "historico": []}
    """.trimIndent()

    private val bruto = RegistroBruto(json, idAtendimento, versao = 3, syncSeq = 77)

    // Mesmo registro sem o status, que é obrigatório: o conversor de registro recusa.
    private val ilegivel = RegistroBruto("""{"id_atendimento": "$idAtendimento"}""", idAtendimento, 3, 77)

    private fun conferirRegistro(registro: RegistroDoServidor) {
        assertEquals(idAtendimento, registro.atendimento.item.id)
        assertEquals(3, registro.versao)
        assertEquals(77L, registro.syncSeq)
    }

    @Test
    fun criadoLevaORegistroConvertidoEOJson() {
        val convertido = RespostaDaOperacao.Criado(bruto).paraResultadoDaOperacao()
        conferirRegistro((convertido.resultado as ResultadoDaOperacao.Criado).registro)
        assertEquals(json, convertido.registroJson)
    }

    @Test
    fun atualizadoLevaORegistroConvertidoEOJson() {
        val convertido = RespostaDaOperacao.Atualizado(bruto).paraResultadoDaOperacao()
        conferirRegistro((convertido.resultado as ResultadoDaOperacao.Atualizado).registro)
        assertEquals(json, convertido.registroJson)
    }

    @Test
    fun duplicadoIgualLevaORegistroConvertidoEOJson() {
        val convertido = RespostaDaOperacao.DuplicadoIgual(bruto).paraResultadoDaOperacao()
        conferirRegistro((convertido.resultado as ResultadoDaOperacao.DuplicadoIgual).registro)
        assertEquals(json, convertido.registroJson)
    }

    @Test
    fun duplicidadeComConteudoDiferenteMantemAMensagem() {
        val convertido = RespostaDaOperacao.DuplicidadeComConteudoDiferente(bruto, "Já existe.")
            .paraResultadoDaOperacao()
        val resultado = convertido.resultado as ResultadoDaOperacao.DuplicidadeComConteudoDiferente
        conferirRegistro(resultado.registroDoServidor)
        assertEquals("Já existe.", resultado.mensagem)
        assertEquals(json, convertido.registroJson)
    }

    @Test
    fun conflitoDeVersaoMantemAVersaoAtual() {
        val convertido = RespostaDaOperacao.ConflitoDeVersao(5, bruto).paraResultadoDaOperacao()
        val resultado = convertido.resultado as ResultadoDaOperacao.ConflitoDeVersao
        assertEquals(5, resultado.versaoAtualDoServidor)
        conferirRegistro(resultado.registroDoServidor)
        assertEquals(json, convertido.registroJson)
    }

    @Test
    fun rejeitadaPassaSemJson() {
        val erros = mapOf("cidade" to "Este campo é obrigatório.")
        val convertido = RespostaDaOperacao.Rejeitada(400, null, "Dados inválidos.", erros).paraResultadoDaOperacao()
        assertEquals(ResultadoDaOperacao.Rejeitada(400, null, "Dados inválidos.", erros), convertido.resultado)
        assertNull(convertido.registroJson)
    }

    @Test
    fun operacaoReutilizadaPassaSemJson() {
        val convertido = RespostaDaOperacao.OperacaoReutilizada.paraResultadoDaOperacao()
        assertEquals(ResultadoDaOperacao.OperacaoReutilizada, convertido.resultado)
        assertNull(convertido.registroJson)
    }

    @Test
    fun desconhecidoPassaSemJsonComOCodigo() {
        val convertido = RespostaDaOperacao.Desconhecido("novo_resultado").paraResultadoDaOperacao()
        assertEquals(ResultadoDaOperacao.Desconhecido("novo_resultado"), convertido.resultado)
        assertNull(convertido.registroJson)
    }

    @Test
    fun registroIlegivelViraDesconhecidoSemJsonEmTodosOsCasosComRegistro() {
        val respostas = listOf(
            RespostaDaOperacao.Criado(ilegivel),
            RespostaDaOperacao.Atualizado(ilegivel),
            RespostaDaOperacao.DuplicadoIgual(ilegivel),
            RespostaDaOperacao.DuplicidadeComConteudoDiferente(ilegivel, "x"),
            RespostaDaOperacao.ConflitoDeVersao(5, ilegivel),
        )
        for (resposta in respostas) {
            val convertido = resposta.paraResultadoDaOperacao()
            assertEquals(ResultadoDaOperacao.Desconhecido("registro_ilegivel"), convertido.resultado)
            assertNull(convertido.registroJson)
        }
    }
}
