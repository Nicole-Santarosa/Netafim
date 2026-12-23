package com.example.netafim.atendimento.dominio

import com.example.netafim.core.modelo.AtendimentoRepository
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas
import com.example.netafim.core.modelo.MotivoAtendimento
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf

// O que a seção de problemas mostra: o indicador, os chips ou uma das duas mensagens. Vazio e Indisponivel são coisas
// diferentes para quem lê: no primeiro não há mesmo problema cadastrado, no segundo o aparelho ainda não conseguiu
// trazer o catálogo e sincronizar resolve.
enum class EstadoDoCatalogoNaTela {
    Carregando,
    Disponivel,
    Vazio,
    Indisponivel,
}

// Decide o estado da seção a partir do que está guardado no aparelho e da última busca no servidor.
// listaDoMotivo são as categorias guardadas para o motivo, e temCatalogoGravado diz se há alguma categoria guardada,
// de qualquer motivo. Nulo nos dois quer dizer que o banco local ainda não respondeu, o que não é o mesmo que vazio.
// busca nula quer dizer que o app não informou a situação da busca. Sem essa informação e sem catálogo, vale a
// mensagem de indisponível.
// O que está guardado tem prioridade: com catálogo no aparelho, o resultado da busca não muda nada. Ela só serve para
// explicar a falta dele.
fun estadoDoCatalogo(
    listaDoMotivo: List<CategoriaDeProblema>?,
    temCatalogoGravado: Boolean?,
    busca: EstadoDaBuscaDoCatalogoDeProblemas?,
): EstadoDoCatalogoNaTela = when {
    listaDoMotivo == null || temCatalogoGravado == null -> EstadoDoCatalogoNaTela.Carregando
    listaDoMotivo.isNotEmpty() -> EstadoDoCatalogoNaTela.Disponivel
    // Há catálogo, só não há nada para este motivo: é um vazio de verdade.
    temCatalogoGravado -> EstadoDoCatalogoNaTela.Vazio
    else -> when (busca) {
        // ConcluidaComItens sem nada guardado dura um instante: a gravação terminou e o banco ainda vai avisar.
        EstadoDaBuscaDoCatalogoDeProblemas.Buscando,
        EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaComItens,
        -> EstadoDoCatalogoNaTela.Carregando
        EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaSemItens -> EstadoDoCatalogoNaTela.Vazio
        EstadoDaBuscaDoCatalogoDeProblemas.Falhou, null -> EstadoDoCatalogoNaTela.Indisponivel
    }
}

// Retrato do catálogo para as telas de abertura e de correção. Guarda as categorias de todos os motivos juntas, e quem
// usa pergunta pelo motivo que está na tela. É isso que impede o vazio passageiro na troca de motivo: a resposta do
// motivo novo já está aqui, então não há consulta nova para esperar.
// todas fica nulo enquanto o banco local não responde pela primeira vez.
data class CatalogoDeProblemasNaTela(
    private val todas: List<CategoriaDeProblema>? = null,
    private val busca: EstadoDaBuscaDoCatalogoDeProblemas? = null,
) {
    // As categorias do motivo, ou nenhuma se o banco ainda não respondeu ou se o motivo não tem catálogo.
    fun categorias(motivo: MotivoAtendimento?): List<CategoriaDeProblema> = todas.orEmpty().doMotivo(motivo)

    fun estado(motivo: MotivoAtendimento?): EstadoDoCatalogoNaTela =
        estadoDoCatalogo(todas?.doMotivo(motivo), todas?.isNotEmpty(), busca)

    // O catálogo do motivo para comparar com a seleção de problemas, ou nulo quando ele ainda não é conhecido. Só
    // Disponivel e Vazio são catálogo conhecido: no Vazio a lista é vazia de verdade (o motivo ficou sem categorias) e
    // a seleção antiga precisa ser percebida. Carregando e Indisponivel são desconhecidos, e comparar aí trataria
    // toda marcação como categoria removida, quando só faltou o catálogo chegar.
    fun categoriasConhecidas(motivo: MotivoAtendimento?): List<CategoriaDeProblema>? = when (estado(motivo)) {
        EstadoDoCatalogoNaTela.Disponivel, EstadoDoCatalogoNaTela.Vazio -> categorias(motivo)
        EstadoDoCatalogoNaTela.Carregando, EstadoDoCatalogoNaTela.Indisponivel -> null
    }
}

// Acompanha o catálogo guardado dos dois motivos que têm problemas e a situação da busca, tudo junto.
// O combine só entrega o primeiro retrato depois que os dois motivos responderam. Até lá quem observa fica no valor
// inicial, que é o Carregando, e nunca conclui nada com meia resposta.
fun AtendimentoRepository.observarCatalogoDeProblemas(
    estadoDaBusca: Flow<EstadoDaBuscaDoCatalogoDeProblemas>?,
): Flow<CatalogoDeProblemasNaTela> = combine(
    observarCategoriasDeProblema(MotivoAtendimento.POS_VENDA),
    observarCategoriasDeProblema(MotivoAtendimento.DIGITAL_FARMING),
    estadoDaBusca ?: flowOf(null),
) { posVenda, digitalFarming, busca -> CatalogoDeProblemasNaTela(posVenda + digitalFarming, busca) }
