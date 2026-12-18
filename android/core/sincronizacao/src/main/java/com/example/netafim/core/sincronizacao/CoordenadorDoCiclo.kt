package com.example.netafim.core.sincronizacao

import com.example.netafim.core.modelo.CoordenadorDeSincronizacao
import com.example.netafim.core.modelo.FalhaDePersistenciaLocal
import com.example.netafim.core.modelo.FalhaDeTransporte
import com.example.netafim.core.modelo.MotivoDaResincronizacaoCompleta
import com.example.netafim.core.modelo.ResultadoDoCiclo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.JsonObject

/** Quantas posições o primeiro pedido do pull volta antes do cursor (sync.md, regra da sobreposição). */
const val SOBREPOSICAO_DO_PULL = 1000L

/**
 * Implementação do CoordenadorDeSincronizacao do core: faz o PUSH e depois o PULL, com as regras do KDoc do
 * contrato (Sincronizacao.kt) e do docs/api/sync.md. Não conhece Room nem DataStore: fala com a rede pelo
 * [transporte] e com o aparelho pela [fila], pela [aplicacao] e pelo [cursor], que o :app implementa.
 *
 * [usuarioAtual] devolve o id do usuário logado, ou nulo sem sessão. É lido no início de cada ciclo e o mesmo
 * id vale para o ciclo inteiro. [limiteDoPull] é o tamanho de página pedido ao servidor (padrão do servidor:
 * 200; faixa aceita: 1 a 500).
 *
 * Dois ciclos nunca rodam ao mesmo tempo: um Mutex faz o segundo pedido esperar o primeiro terminar. Isso
 * evita mandar a mesma operação em dois lotes e gravar o cursor fora de ordem.
 */
class CoordenadorDoCiclo(
    private val transporte: TransporteDeSincronizacao,
    private val fila: FilaDeOperacoes,
    private val aplicacao: AplicacaoLocal,
    private val cursor: CursorDoPull,
    private val usuarioAtual: () -> Int?,
    private val limiteDoPull: Int = 200,
) : CoordenadorDeSincronizacao {

    private val trava = Mutex()

    /** Ciclo normal: PUSH e depois PULL incremental, a partir do cursor com sobreposição. */
    override suspend fun sincronizar(): ResultadoDoCiclo = trava.withLock { rodarCiclo(completo = false) }

    /**
     * Resincronização completa, igual para os três motivos (KDoc de MotivoDaResincronizacaoCompleta): PUSH,
     * cursor de volta a 0, PULL de todas as páginas e, só no fim, a reconciliação. O [motivo] não muda o
     * procedimento; serve a quem chama para registro.
     */
    override suspend fun resincronizarTudo(motivo: MotivoDaResincronizacaoCompleta): ResultadoDoCiclo =
        trava.withLock { rodarCiclo(completo = true) }

    // Como cada etapa terminou: seguiu com a contagem, ou parou com o resultado final do ciclo.
    private sealed interface Etapa {
        data class Seguiu(val quantidade: Int) : Etapa
        data class Parou(val resultado: ResultadoDoCiclo) : Etapa
    }

    private suspend fun rodarCiclo(completo: Boolean): ResultadoDoCiclo {
        // Sem usuário logado não há dono para a fila nem para o cursor. Vale como sessão inválida, que o
        // contrato trata mantendo fila e cursor como estão.
        val usuario = usuarioAtual() ?: return ResultadoDoCiclo.Interrompido(FalhaDeTransporte.SessaoInvalida)

        // PUSH antes do PULL: o que o usuário fez offline sobe primeiro, e o PULL já traz o resultado.
        val processadas = when (val push = enviarPendentes(usuario)) {
            is Etapa.Parou -> return push.resultado
            is Etapa.Seguiu -> push.quantidade
        }
        val aplicados = when (val pull = baixarPaginas(usuario, completo)) {
            is Etapa.Parou -> return pull.resultado
            is Etapa.Seguiu -> pull.quantidade
        }
        return ResultadoDoCiclo.Concluido(processadas, aplicados)
    }

    // ------------------------------------------------------------------ PUSH

    // Envia as pendentes em ordem de feitoEm (a ordem em que o usuário fez as ações), em lotes de até 50
    // (sync.md, limite do lote). Um lote só começa depois de o anterior ter sido aplicado inteiro. A
    // quantidade devolvida conta as operações que receberam resultado do servidor, inclusive as rejeitadas.
    private suspend fun enviarPendentes(usuario: Int): Etapa {
        val pendentes = fila.pendentes(usuario).sortedBy { it.feitoEm }
        var processadas = 0
        for (lote in pendentes.chunked(MAXIMO_DE_OPERACOES_POR_LOTE)) {
            when (val etapa = enviarLote(usuario, lote)) {
                is Etapa.Parou -> return etapa
                is Etapa.Seguiu -> processadas += etapa.quantidade
            }
        }
        return Etapa.Seguiu(processadas)
    }

    private suspend fun enviarLote(usuario: Int, lote: List<OperacaoNaFila>): Etapa {
        // Operações que o coordenador já marcou como em processamento e que ainda não têm destino definido pela
        // camada local. Só esta lista volta para pendente quando o lote para no meio. A operação só entra aqui
        // depois de marcarEmProcessamento terminar sem erro: se a marcação falhar, ela nunca saiu de pendente,
        // não entra na lista e por isso não é devolvida nem ganha tentativa.
        val semResultado = mutableListOf<OperacaoNaFila>()
        // A operação que está sendo tratada no momento, para dizer qual ficou sem concluir se algo lançar.
        // Começa na primeira do lote, que é a resposta certa se a falha vier antes de qualquer uma.
        var atual = lote.first()

        try {
            for (operacao in lote) {
                atual = operacao
                fila.marcarEmProcessamento(usuario, operacao.idOperacao)
                semResultado += operacao
            }

            // Payload que não é um objeto JSON não pode ir para o servidor e reenviar não muda nada: vai para
            // erro e sai do lote, sem derrubar as outras operações.
            val enviaveis = mutableListOf<Pair<OperacaoNaFila, OperacaoDoPush>>()
            for (operacao in lote) {
                atual = operacao
                val payload = lerPayload(operacao.payloadJson)
                if (payload == null) {
                    fila.marcarErro(usuario, operacao.idOperacao)
                    semResultado -= operacao
                } else {
                    enviaveis += operacao to operacao.paraOperacaoDoPush(payload)
                }
            }
            if (enviaveis.isEmpty()) return Etapa.Seguiu(0)

            atual = enviaveis.first().first
            val respostas = when (val chamada = transporte.enviarLote(enviaveis.map { it.second })) {
                // Falha de transporte no PUSH: nenhuma operação vale como concluída, todas voltam para a fila
                // e o ciclo para aqui, sem PULL (KDoc de sincronizar no core).
                is ResultadoDaChamada.Falha -> {
                    devolver(usuario, semResultado)
                    return Etapa.Parou(ResultadoDoCiclo.Interrompido(chamada.falha))
                }
                is ResultadoDaChamada.Sucesso -> chamada.valor
            }
            // O ClienteDeSincronizacao já garante uma resposta por operação, na mesma ordem. Um transporte que
            // não garanta isso não dá para correlacionar: vale como falha de comunicação, como no interpretador.
            if (respostas.size != enviaveis.size) {
                devolver(usuario, semResultado)
                return Etapa.Parou(ResultadoDoCiclo.Interrompido(FalhaDeTransporte.SemComunicacao))
            }

            for ((posicao, par) in enviaveis.withIndex()) {
                val operacao = par.first
                atual = operacao
                val convertido = respostas[posicao].paraResultadoDaOperacao()
                val aplicacaoLocal = aplicacao.aplicarResultadoDoPush(
                    usuarioDonoId = usuario,
                    operacao = operacao,
                    resultado = convertido.resultado,
                    registroJson = convertido.registroJson,
                )
                when (aplicacaoLocal) {
                    // Gravado agora ou já gravado antes: segue. Tirar a operação da fila é da camada local.
                    ResultadoDaAplicacaoLocal.Aplicado, ResultadoDaAplicacaoLocal.JaAplicado ->
                        semResultado -= operacao

                    // Resposta obsoleta: a operação não existe mais ou já deixou de estar em processamento, e a
                    // camada local descartou o resultado sem mexer em nada. Ela sai da lista porque não há o que
                    // devolver (a fila recusaria), e o lote segue com as outras operações.
                    ResultadoDaAplicacaoLocal.RespostaObsoleta -> semResultado -= operacao

                    // Resultado diferente do já gravado para o mesmo id: defeito, a operação vai para erro e
                    // o ciclo continua com as outras.
                    ResultadoDaAplicacaoLocal.ResultadoDivergente -> {
                        fila.marcarErro(usuario, operacao.idOperacao)
                        semResultado -= operacao
                    }

                    // O aparelho não gravou: esta e as seguintes do lote voltam para pendente e o ciclo para,
                    // sem PULL (FalhaDePersistenciaLocal no core: não se marca a operação como concluída).
                    is ResultadoDaAplicacaoLocal.FalhaLocal -> {
                        devolver(usuario, semResultado)
                        return Etapa.Parou(
                            ResultadoDoCiclo.FalhouNoAparelho(
                                FalhaDePersistenciaLocal.AoAplicarResultado(operacao.idOperacao, aplicacaoLocal.causa),
                            ),
                        )
                    }
                }
            }
            // Rejeição individual não interrompe nada: ela já foi gravada como ERRO pela camada local.
            return Etapa.Seguiu(enviaveis.size)
        } catch (e: CancellationException) {
            // Ciclo cancelado no meio: as operações sem resultado voltam para pendente, com NonCancellable para
            // a devolução acontecer mesmo com a corrotina já cancelada. O cancelamento continua subindo.
            withContext(NonCancellable) { devolver(usuario, semResultado) }
            throw e
        } catch (e: Exception) {
            // Exceção que ninguém esperava (a fila, a camada local ou a conversão lançando). Sem este tratamento
            // as operações do lote ficariam presas em processamento, e pendentes() não as devolve mais: nunca
            // seriam reenviadas. Elas voltam para pendente, como na falha de transporte, e o ciclo para sem
            // PULL. Como o problema foi no aparelho e não na rede, o resultado é FalhouNoAparelho, com a
            // operação que estava sendo tratada.
            withContext(NonCancellable) { devolver(usuario, semResultado) }
            return Etapa.Parou(
                ResultadoDoCiclo.FalhouNoAparelho(
                    FalhaDePersistenciaLocal.AoAplicarResultado(atual.idOperacao, causaDe(e)),
                ),
            )
        }
    }

    private suspend fun devolver(usuario: Int, operacoes: List<OperacaoNaFila>) {
        operacoes.forEach { fila.devolverParaPendente(usuario, it.idOperacao) }
    }

    private fun lerPayload(texto: String): JsonObject? = try {
        jsonDaSincronizacao.parseToJsonElement(texto) as? JsonObject
    } catch (e: SerializationException) {
        null
    }

    private fun OperacaoNaFila.paraOperacaoDoPush(payload: JsonObject) = OperacaoDoPush(
        idOperacao = idOperacao,
        tipo = tipo,
        idAtendimento = idAtendimento,
        versaoEsperada = versaoEsperada,
        payload = payload,
    )

    // ------------------------------------------------------------------ PULL

    // Baixa e aplica as páginas enquanto o servidor disser que tem mais. A quantidade devolvida conta os
    // itens de atendimento aplicados (atualizados e removidos).
    //
    // Ciclo normal: a primeira página começa em max(0, cursor - 1000), a sobreposição do sync.md (KDoc de
    // PosicaoDeSincronizacao), e as seguintes no cursor da página anterior.
    //
    // Resincronização completa (KDoc de MotivoDaResincronizacaoCompleta): o cursor volta a 0, a primeira
    // página começa em 0 e as seguintes no cursor da anterior; os ids recebidos são guardados e a
    // reconciliação só roda depois da última página (temMais falso). Qualquer falha no caminho retorna antes
    // dela, então nada é removido.
    private suspend fun baixarPaginas(usuario: Int, completo: Boolean): Etapa {
        val idsRecebidos = mutableSetOf<String>()
        var desde = if (completo) {
            guardarNoAparelho { cursor.reiniciar(usuario) }?.let { return it }
            0L
        } else {
            maxOf(0L, cursor.obter(usuario) - SOBREPOSICAO_DO_PULL)
        }
        var aplicados = 0

        while (true) {
            val pagina = when (val chamada = transporte.buscarPagina(desde, limiteDoPull)) {
                // Falha de transporte no PULL: o ciclo para e o cursor fica como estava.
                is ResultadoDaChamada.Falha -> return Etapa.Parou(ResultadoDoCiclo.Interrompido(chamada.falha))
                is ResultadoDaChamada.Sucesso -> chamada.valor
            }

            // Confere a página antes de mexer em qualquer coisa: com temMais verdadeiro o cursor da página tem de
            // ser maior que o desde pedido, senão o próximo pedido seria igual a este e o ciclo repetiria a
            // mesma página para sempre. Uma página assim não faz sentido, então ela não é aplicada, o cursor
            // não é gravado (gravar um cursor que não andou, ou que voltou, estragaria a posição) e o ciclo para
            // como falha de comunicação, com o cursor anterior valendo.
            if (pagina.temMais && pagina.cursor <= desde) {
                return Etapa.Parou(ResultadoDoCiclo.Interrompido(FalhaDeTransporte.SemComunicacao))
            }

            // Itens de outra entidade ainda não existem no servidor (sync.md, campo entidade reservado) e não
            // têm onde ser gravados: ficam de fora, sem derrubar a página.
            val itens = pagina.itens.filterNot { it is ItemBruto.OutraEntidade }

            // A página é gravada inteira e só depois o cursor anda (KDoc de PosicaoDeSincronizacao). Se a
            // gravação do cursor falhar depois da página, a mesma página volta no próximo ciclo e é
            // reaplicada sem efeito, porque a aplicação é idempotente.
            guardarNoAparelho {
                aplicacao.aplicarPaginaDoPull(usuario, itens)
                cursor.atualizar(usuario, pagina.cursor)
            }?.let { return it }
            aplicados += itens.size
            if (completo) {
                itens.filterIsInstance<ItemBruto.Atualizado>().mapTo(idsRecebidos) { it.registro.idAtendimento }
            }

            if (!pagina.temMais) break
            desde = pagina.cursor
        }

        if (completo) {
            guardarNoAparelho { aplicacao.reconciliar(usuario, idsRecebidos) }?.let { return it }
        }
        return Etapa.Seguiu(aplicados)
    }

    // Roda uma gravação do pull no aparelho. Exceção vira FalhouNoAparelho(AoAplicarPagina), menos o
    // cancelamento da corrotina, que continua subindo. Devolve nulo quando deu certo.
    private suspend fun guardarNoAparelho(gravar: suspend () -> Unit): Etapa.Parou? = try {
        gravar()
        null
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Etapa.Parou(ResultadoDoCiclo.FalhouNoAparelho(FalhaDePersistenciaLocal.AoAplicarPagina(causaDe(e))))
    }

    // Texto da causa para o diagnóstico: a mensagem da exceção, ou o nome da classe quando ela não tem mensagem.
    private fun causaDe(e: Exception): String = e.message ?: e::class.simpleName ?: "erro ao gravar no aparelho"
}
