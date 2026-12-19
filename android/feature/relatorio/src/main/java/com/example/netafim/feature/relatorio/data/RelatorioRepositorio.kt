package com.example.netafim.feature.relatorio.data

import com.example.netafim.feature.relatorio.model.RelatorioRascunho

/**
 * Persistência local do relatório (Room, camada da Pessoa 4). A chave é o idAtendimento: um
 * relatório por atendimento. O idRelatorio é um UUID gerado no aparelho na primeira vez e nunca
 * muda; é ele que vai no PUT da API.
 */
interface RelatorioRepositorio {
    /**
     * Relatório completo, já validado para finalização, pronto para ser enviado à API. A tela
     * chama no botão "Salvar relatório".
     */
    suspend fun salvarRelatorio(rascunho: RelatorioRascunho): Result<Unit>

    /**
     * Rascunho em andamento, sem validação: pode ter campos vazios. A tela chama a cada troca de
     * etapa e quando o app vai para segundo plano, para nada se perder ao fechar o app.
     * Grava por cima do que existir para o mesmo idAtendimento.
     */
    suspend fun salvarRascunho(rascunho: RelatorioRascunho): Result<Unit>

    /** O que estiver gravado para o atendimento (rascunho ou completo), ou null se não houver nada. */
    suspend fun recuperarRelatorio(idAtendimento: String): Result<RelatorioRascunho?>
}
