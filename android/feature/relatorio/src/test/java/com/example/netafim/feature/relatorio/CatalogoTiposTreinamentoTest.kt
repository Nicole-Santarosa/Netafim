package com.example.netafim.feature.relatorio

import com.example.netafim.feature.relatorio.data.ArmazenamentoCatalogoTiposTreinamento
import com.example.netafim.feature.relatorio.data.ArquivoCatalogoTiposTreinamento
import com.example.netafim.feature.relatorio.data.RepositorioTiposTreinamento
import com.example.netafim.feature.relatorio.data.lerTiposTreinamento
import com.example.netafim.feature.relatorio.model.EstadoCatalogoTiposTreinamento
import com.example.netafim.feature.relatorio.model.OpcaoTipoTreinamento
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CatalogoTiposTreinamentoTest {

    @get:Rule
    val pasta = TemporaryFolder()

    // Mesmo formato da resposta de GET /api/v1/tipos-treinamento. Os ids aqui são de teste:
    // no app eles vêm do banco, pela API.
    private val respostaOficial = """
        [
          {"id_tipo_treinamento": 1, "nome": "Agronômico"},
          {"id_tipo_treinamento": 2, "nome": "Digital Farming"},
          {"id_tipo_treinamento": 3, "nome": "Manutenção Preventiva"},
          {"id_tipo_treinamento": 4, "nome": "Operação/Manutenção"},
          {"id_tipo_treinamento": 5, "nome": "Padronização de Instalação"}
        ]
    """.trimIndent()

    private val opcoesOficiais = listOf(
        OpcaoTipoTreinamento(1, "Agronômico"),
        OpcaoTipoTreinamento(2, "Digital Farming"),
        OpcaoTipoTreinamento(3, "Manutenção Preventiva"),
        OpcaoTipoTreinamento(4, "Operação/Manutenção"),
        OpcaoTipoTreinamento(5, "Padronização de Instalação")
    )

    private class MemoriaCatalogo(var conteudo: String? = null) : ArmazenamentoCatalogoTiposTreinamento {
        var gravacoes = 0
        override fun ler(): String? = conteudo
        override fun gravar(json: String) {
            gravacoes++
            conteudo = json
        }
    }

    private fun repositorio(
        armazenamento: ArmazenamentoCatalogoTiposTreinamento,
        servidor: suspend () -> String
    ) = RepositorioTiposTreinamento(servidor, armazenamento, Dispatchers.Unconfined)

    @Test
    fun comecaCarregando() {
        val repo = repositorio(MemoriaCatalogo()) { respostaOficial }
        assertEquals(EstadoCatalogoTiposTreinamento.Carregando, repo.estado.value)
    }

    @Test
    fun trazOsCincoTiposDoServidorComOsIdsRecebidosEGuardaNoAparelho() = runBlocking {
        val memoria = MemoriaCatalogo()
        val repo = repositorio(memoria) { respostaOficial }

        repo.atualizar()

        assertEquals(EstadoCatalogoTiposTreinamento.Disponivel(opcoesOficiais), repo.estado.value)
        assertEquals(respostaOficial, memoria.conteudo)
    }

    @Test
    fun semRedeUsaACopiaGuardada() = runBlocking {
        val memoria = MemoriaCatalogo(respostaOficial)
        val repo = repositorio(memoria) { throw IOException("sem rede") }

        repo.atualizar()

        assertEquals(EstadoCatalogoTiposTreinamento.Disponivel(opcoesOficiais), repo.estado.value)
        assertEquals(0, memoria.gravacoes)
    }

    @Test
    fun semRedeESemCopiaFicaIndisponivelEDepoisRecupera() = runBlocking {
        var online = false
        val repo = repositorio(MemoriaCatalogo()) {
            if (online) respostaOficial else throw IOException("sem rede")
        }

        repo.atualizar()
        assertEquals(EstadoCatalogoTiposTreinamento.Indisponivel, repo.estado.value)

        online = true
        repo.atualizar()
        assertEquals(EstadoCatalogoTiposTreinamento.Disponivel(opcoesOficiais), repo.estado.value)
    }

    @Test
    fun respostaVaziaOuInvalidaNaoApagaACopiaGuardada() = runBlocking {
        val memoria = MemoriaCatalogo(respostaOficial)
        var resposta = "[]"
        val repo = repositorio(memoria) { resposta }

        repo.atualizar()
        assertEquals(EstadoCatalogoTiposTreinamento.Disponivel(opcoesOficiais), repo.estado.value)

        resposta = """{"detail": "erro"}"""
        repo.atualizar()
        assertEquals(EstadoCatalogoTiposTreinamento.Disponivel(opcoesOficiais), repo.estado.value)
        assertEquals(respostaOficial, memoria.conteudo)
        assertEquals(0, memoria.gravacoes)
    }

    @Test
    fun respostaVaziaSemCopiaFicaIndisponivel() = runBlocking {
        val repo = repositorio(MemoriaCatalogo()) { "[]" }
        repo.atualizar()
        assertEquals(EstadoCatalogoTiposTreinamento.Indisponivel, repo.estado.value)
    }

    @Test
    fun copiaGuardadaEmArquivoSobreviveAReaberturaDoApp() = runBlocking {
        val arquivo = ArquivoCatalogoTiposTreinamento.naPastaDoApp(pasta.root)
        repositorio(arquivo) { respostaOficial }.atualizar()

        // Outro processo (app fechado e reaberto), agora sem rede.
        val reaberto = repositorio(ArquivoCatalogoTiposTreinamento.naPastaDoApp(pasta.root)) {
            throw IOException("sem rede")
        }
        reaberto.atualizar()

        assertEquals(EstadoCatalogoTiposTreinamento.Disponivel(opcoesOficiais), reaberto.estado.value)
    }

    @Test
    fun gravacaoNovaSubstituiACopiaAnterior() {
        val arquivo = ArquivoCatalogoTiposTreinamento.naPastaDoApp(pasta.root)
        arquivo.gravar("""[{"id_tipo_treinamento": 1, "nome": "Agronômico"}]""")
        arquivo.gravar(respostaOficial)

        assertEquals(respostaOficial, arquivo.ler())
        assertFalse(File(File(pasta.root, "relatorio"), "tipos_treinamento.json.tmp").exists())
    }

    @Test
    fun falhaNaGravacaoPreservaACopiaAnterior() {
        val arquivo = ArquivoCatalogoTiposTreinamento.naPastaDoApp(pasta.root)
        arquivo.gravar(respostaOficial)

        // Uma pasta com conteúdo no lugar do temporário faz a gravação nova falhar.
        val pastaRelatorio = File(pasta.root, "relatorio")
        File(File(pastaRelatorio, "tipos_treinamento.json.tmp"), "ocupado").apply {
            parentFile?.mkdirs()
            writeText("x")
        }

        val erro = runCatching { arquivo.gravar("""[{"id_tipo_treinamento": 9, "nome": "Novo"}]""") }
            .exceptionOrNull()

        assertTrue(erro is IOException)
        assertEquals(respostaOficial, arquivo.ler())
    }

    @Test
    fun arquivoInexistenteLeNulo() {
        assertNull(ArquivoCatalogoTiposTreinamento.naPastaDoApp(pasta.root).ler())
    }

    @Test
    fun leituraIgnoraItensRuinsEIdsRepetidos() {
        val lidos = lerTiposTreinamento(
            """
            [
              {"id_tipo_treinamento": 7, "nome": " Agronômico "},
              {"id_tipo_treinamento": 7, "nome": "Repetido"},
              {"id_tipo_treinamento": 0, "nome": "Id zero"},
              {"id_tipo_treinamento": "8", "nome": "Id em texto"},
              {"id_tipo_treinamento": 9, "nome": ""},
              {"id_tipo_treinamento": 10},
              {"nome": "Sem id"},
              {"id_tipo_treinamento": {"x": 1}, "nome": "Id objeto"},
              "texto solto",
              {"id_tipo_treinamento": 11, "nome": "Digital Farming"}
            ]
            """.trimIndent()
        )
        assertEquals(
            listOf(OpcaoTipoTreinamento(7, "Agronômico"), OpcaoTipoTreinamento(11, "Digital Farming")),
            lidos
        )
    }

    @Test
    fun corpoQueNaoEhListaLancaExcecao() {
        val erro = runCatching { lerTiposTreinamento("""{"detail": "erro"}""") }.exceptionOrNull()
        assertTrue(erro is IllegalArgumentException)
    }
}
