package com.example.netafim.core.modelo

import com.example.netafim.core.modelo.sessao.UsuarioDaSessao
import java.time.Duration
import java.time.Instant

// Quantos dias o solicitante tem, a partir da conclusão, para avaliar o atendimento. É um valor fixo
// provisório, igual ao combinado com o grupo. O servidor tem a função fn_prazo_avaliacao_dias(), mas ela só
// passa a devolver o valor novo depois que a migração 012 for aplicada. Quando isso acontecer, esta constante
// sai e o prazo passa a vir da API, num campo do registro do atendimento.
const val PRAZO_DE_AVALIACAO_EM_DIAS = 30L

// Diz se o botão "Avaliar atendimento" deve aparecer para este usuário. É só uma decisão de tela: quem decide
// de verdade é o servidor, que recusa a avaliação fora das condições (403, 422 ou 409). Por isso esta regra
// não precisa ser perfeita, só não pode mostrar o botão quando ele com certeza seria recusado.
//
// "agora" entra como parâmetro, igual nas outras regras que dependem de data no app: assim a função não lê
// relógio nenhum e o teste escolhe o instante que quiser.
fun podeAvaliar(atendimento: Atendimento, usuario: UsuarioDaSessao, agora: Instant): Boolean {
    // Só se avalia o que foi resolvido. Antes disso não há o que avaliar, e depois (encerrado, encerrado sem
    // avaliação ou cancelado) a avaliação já fechou. Status desconhecido também fica de fora, porque o app
    // não sabe o que ele significa.
    if (atendimento.item.status != StatusAtendimento.RESOLVIDO) return false

    // Quem avalia é quem pediu o atendimento. Sem o id do solicitante não dá para confirmar que é o usuário
    // logado, então o botão não aparece até o registro trazer esse dado.
    val idSolicitante = atendimento.idSolicitante ?: return false
    if (idSolicitante != usuario.id) return false

    // O prazo conta a partir da conclusão. Sem a data de conclusão não há como saber se o prazo ainda vale.
    val dataConclusao = atendimento.dataConclusao ?: return false

    // O prazo é aberto no fim: no instante exato em que completa PRAZO_DE_AVALIACAO_EM_DIAS dias, o botão já
    // some. A conta é em instantes (blocos de 24 horas), sem fuso, porque o servidor compara do mesmo jeito.
    val fimDoPrazo = dataConclusao.plus(Duration.ofDays(PRAZO_DE_AVALIACAO_EM_DIAS))
    return agora.isBefore(fimDoPrazo)
}
