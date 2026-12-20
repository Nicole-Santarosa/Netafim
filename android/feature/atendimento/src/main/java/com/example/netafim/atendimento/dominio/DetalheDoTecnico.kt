package com.example.netafim.atendimento.dominio

import com.example.netafim.core.modelo.Atendimento
import com.example.netafim.core.modelo.StatusAtendimento

// Diz se a tela mostra o botão Iniciar atendimento. A regra espelha o back-end: a mudança só é
// aceita de agendado para em atendimento, e só o técnico responsável pode fazê-la. Quem confere o
// responsável é o servidor; a tela só decide se o botão aparece.
fun podeIniciar(status: StatusAtendimento): Boolean = status == StatusAtendimento.AGENDADO

// Decide o que o detalhe do técnico recebe para o botão Preencher relatório. O relatório é de outro módulo, então
// quem sabe abrir a tela e quem sabe a regra é o app: ele passa a ação e a condição, e aqui só se junta as duas
// para o atendimento que está na tela. Devolve null quando o app não passou ação ou quando a condição nega, e
// com null a tela não desenha o botão. O callback devolvido já leva o atendimento, para a tela continuar sem
// precisar saber o que acontece no clique.
fun callbackParaPreencherRelatorio(
    atendimento: Atendimento,
    aoPreencherRelatorio: ((Atendimento) -> Unit)?,
    podePreencherRelatorio: (Atendimento) -> Boolean,
): (() -> Unit)? {
    if (aoPreencherRelatorio == null || !podePreencherRelatorio(atendimento)) return null
    return { aoPreencherRelatorio(atendimento) }
}

// Junta os nomes das culturas em uma linha só, separados por vírgula. Apara cada nome e ignora os
// vazios. Devolve null quando não sobra nenhum, para a tela mostrar "Não informado".
fun culturasEmTexto(culturas: List<String>): String? =
    culturas.map { it.trim() }
        .filter { it.isNotEmpty() }
        .joinToString(", ")
        .ifEmpty { null }
