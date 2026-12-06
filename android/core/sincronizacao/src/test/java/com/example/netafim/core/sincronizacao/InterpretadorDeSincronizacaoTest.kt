package com.example.netafim.core.sincronizacao

import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Test

// Casos de borda do interpretador que não precisam de servidor: itens do push malformados e erros por campo
// em formatos menos comuns.
class InterpretadorDeSincronizacaoTest {

    private fun interpretar(item: String) =
        InterpretadorDeSincronizacao.interpretarResultado(Json.parseToJsonElement(item))

    private val registro = """{"id_atendimento": "a1", "versao": 4, "sync_seq": 10}"""

    @Test
    fun itemQueNaoEhObjetoViraDesconhecidoSemCodigo() {
        assertEquals(RespostaDaOperacao.Desconhecido(""), interpretar("\"criado\""))
    }

    @Test
    fun itemSemResultadoViraDesconhecidoSemCodigo() {
        assertEquals(RespostaDaOperacao.Desconhecido(""), interpretar("""{"status": 201}"""))
    }

    @Test
    fun itemComTipoErradoNumCampoViraDesconhecidoComOResultadoRecebido() {
        // status como objeto não é lido pelo DTO, mas o valor de resultado ainda vai para o diagnóstico.
        assertEquals(
            RespostaDaOperacao.Desconhecido("criado"),
            interpretar("""{"resultado": "criado", "status": {"x": 1}, "registro": $registro}"""),
        )
    }

    @Test
    fun registroComVersaoEmTextoNaoEhAceito() {
        assertEquals(
            RespostaDaOperacao.Desconhecido("criado"),
            interpretar("""{"resultado": "criado", "registro": {"id_atendimento": "a1", "versao": "4", "sync_seq": 10}}"""),
        )
    }

    @Test
    fun duplicadoSemComparacaoViraDesconhecido() {
        assertEquals(
            RespostaDaOperacao.Desconhecido("duplicado"),
            interpretar("""{"resultado": "duplicado", "status": 200, "registro": $registro}"""),
        )
    }

    @Test
    fun conflitoSemVersaoAtualUsaAVersaoDoRegistroDoServidor() {
        val conflito = interpretar(
            """{"resultado": "conflito_de_versao", "status": 409, "erro": {"codigo": "conflito_de_versao"},
                "registro_servidor": $registro}""",
        ) as RespostaDaOperacao.ConflitoDeVersao

        assertEquals(4, conflito.versaoAtualDoServidor)
    }

    @Test
    fun rejeitadoSemStatusViraDesconhecido() {
        assertEquals(
            RespostaDaOperacao.Desconhecido("rejeitado"),
            interpretar("""{"resultado": "rejeitado", "erro": {"detail": "x"}}"""),
        )
    }

    @Test
    fun rejeitadoSemErroTemMensagemVaziaESemCampos() {
        assertEquals(
            RespostaDaOperacao.Rejeitada(403, null, "", emptyMap()),
            interpretar("""{"resultado": "rejeitado", "status": 403}"""),
        )
    }

    @Test
    fun operacaoReutilizadaSoValeCom409() {
        // Com outro status o código não é o caso do contrato, então segue como rejeição comum.
        assertEquals(
            RespostaDaOperacao.Rejeitada(400, "operacao_reutilizada", "x", emptyMap()),
            interpretar("""{"resultado": "rejeitado", "status": 400, "erro": {"codigo": "operacao_reutilizada", "detail": "x"}}"""),
        )
    }

    @Test
    fun camposAninhadosSaoJuntadosECamposSemTextoFicamDeFora() {
        val rejeitada = interpretar(
            """{"resultado": "rejeitado", "status": 400, "erro": {"detail": "Dados inválidos.", "campos": {
                 "culturas": {"0": ["Cultura inexistente."], "1": ["Cultura excluída."]},
                 "cidade": "Informe a cidade.",
                 "vazio": [],
                 "nulo": null}}}""",
        ) as RespostaDaOperacao.Rejeitada

        assertEquals(
            mapOf(
                "culturas" to "Cultura inexistente. Cultura excluída.",
                "cidade" to "Informe a cidade.",
            ),
            rejeitada.erros,
        )
    }
}
