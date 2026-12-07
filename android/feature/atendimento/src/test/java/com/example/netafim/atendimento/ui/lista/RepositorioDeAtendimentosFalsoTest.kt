package com.example.netafim.atendimento.ui.lista

import com.example.netafim.core.modelo.FiltroDeAtendimentos
import com.example.netafim.core.modelo.SituacaoDeSincronizacao
import com.example.netafim.core.modelo.StatusAtendimento
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

// O falso é a base dos testes dos ViewModels, então o critério de sincronização dele precisa estar certo para
// esses testes valerem. Aqui se confere só esse critério, sozinho e junto com os outros.
class RepositorioDeAtendimentosFalsoTest {

    // O usuário logado tem id 10; é ele que o somenteMeusComoTecnico usa como técnico.
    private val repositorio = RepositorioDeAtendimentosFalso(SessaoFalsa(SessaoFalsa.umUsuario(id = 10)))

    // Um item de cada situação de sincronização. O itemDeTeste sempre nasce sincronizado, então o copy troca só
    // a situação, sem mudar o helper que os outros testes usam.
    private val itens = listOf(
        itemDeTeste("sincronizado", idTecnico = 10),
        itemDeTeste("pendente", idTecnico = 10).copy(sincronizacao = SituacaoDeSincronizacao.PENDENTE_DE_ENVIO),
        itemDeTeste("conflito", idTecnico = 10).copy(sincronizacao = SituacaoDeSincronizacao.CONFLITO),
        itemDeTeste("erro", idTecnico = 10).copy(sincronizacao = SituacaoDeSincronizacao.ERRO),
    )

    // Pede a lista ao falso e devolve os ids, sem depender da ordem (aqui só importa quem passou no filtro).
    private suspend fun idsPara(filtro: FiltroDeAtendimentos): Set<String> =
        ids(repositorio.observarAtendimentos(filtro).first()).toSet()

    @Test
    fun filtroVazioDevolveTodos() = runTest {
        repositorio.definirItens(itens)
        assertEquals(setOf("sincronizado", "pendente", "conflito", "erro"), idsPara(FiltroDeAtendimentos()))
    }

    @Test
    fun soPendenteDeEnvioDevolveSoOsPendentes() = runTest {
        repositorio.definirItens(itens)
        val filtro = FiltroDeAtendimentos(sincronizacao = setOf(SituacaoDeSincronizacao.PENDENTE_DE_ENVIO))
        assertEquals(setOf("pendente"), idsPara(filtro))
    }

    @Test
    fun doisValoresDevolvemOsDois() = runTest {
        repositorio.definirItens(itens)
        val filtro = FiltroDeAtendimentos(
            sincronizacao = setOf(SituacaoDeSincronizacao.CONFLITO, SituacaoDeSincronizacao.ERRO),
        )
        assertEquals(setOf("conflito", "erro"), idsPara(filtro))
    }

    @Test
    fun sincronizacaoComStatusRestringePelosDois() = runTest {
        // Dois pendentes com status diferentes e um agendado sincronizado: só o pendente agendado passa nos dois.
        repositorio.definirItens(
            listOf(
                itemDeTeste("pendente-agendado", status = StatusAtendimento.AGENDADO)
                    .copy(sincronizacao = SituacaoDeSincronizacao.PENDENTE_DE_ENVIO),
                itemDeTeste("pendente-aberto", status = StatusAtendimento.ABERTO)
                    .copy(sincronizacao = SituacaoDeSincronizacao.PENDENTE_DE_ENVIO),
                itemDeTeste("sincronizado-agendado", status = StatusAtendimento.AGENDADO),
            ),
        )
        val filtro = FiltroDeAtendimentos(
            status = setOf(StatusAtendimento.AGENDADO),
            sincronizacao = setOf(SituacaoDeSincronizacao.PENDENTE_DE_ENVIO),
        )
        assertEquals(setOf("pendente-agendado"), idsPara(filtro))
    }

    @Test
    fun sincronizacaoComSomenteMeusComoTecnicoRestringePelosDois() = runTest {
        // Pendentes do técnico logado e de outro técnico, e um sincronizado do logado: só o pendente dele passa.
        repositorio.definirItens(
            listOf(
                itemDeTeste("pendente-meu", idTecnico = 10)
                    .copy(sincronizacao = SituacaoDeSincronizacao.PENDENTE_DE_ENVIO),
                itemDeTeste("pendente-de-outro", idTecnico = 11)
                    .copy(sincronizacao = SituacaoDeSincronizacao.PENDENTE_DE_ENVIO),
                itemDeTeste("sincronizado-meu", idTecnico = 10),
            ),
        )
        val filtro = FiltroDeAtendimentos(
            somenteMeusComoTecnico = true,
            sincronizacao = setOf(SituacaoDeSincronizacao.PENDENTE_DE_ENVIO),
        )
        assertEquals(setOf("pendente-meu"), idsPara(filtro))
    }
}
