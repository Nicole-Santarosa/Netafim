package com.example.netafim.atendimento.dominio

import com.example.netafim.core.modelo.FiltroDeAtendimentos
import com.example.netafim.core.modelo.OrdemDaLista
import com.example.netafim.core.modelo.StatusAtendimento

// Filtros da linha de chips da fila do técnico.
enum class FiltroDaFila {
    TODOS,
    NOVO,
    EM_ATENDIMENTO,
}

// Traduz o chip e o texto da busca no pedido que o repositório entende. A fila do técnico traz o que ainda não
// foi resolvido: destinado, agendado e em atendimento. Aberto (ainda sem destino) e os status de conclusão ou
// cancelamento ficam de fora em todos os chips. Novo reúne o que ainda não foi iniciado (destinado e agendado).
// A fila não liga somenteMeusComoTecnico. Para o Netafim Usuário e o Distribuidor Usuário, o servidor só manda
// no pull os atendimentos em que o usuário é o solicitante ou o técnico responsável, e o aparelho guarda cada
// conta separada. Então tudo o que está no aparelho já é dele, e a fila mostra tudo, inclusive o que ele mesmo
// abriu e ainda está sem técnico. Repetir o critério aqui esconderia justamente esses atendimentos.
// A ordem é a da fila (em atendimento primeiro e depois os mais antigos): decisão do Rafael para a fila, ainda
// não confirmada com o grupo. A busca e a ordem em si são aplicadas pelo repositório.
fun FiltroDaFila.comoFiltroDeAtendimentos(busca: String): FiltroDeAtendimentos = FiltroDeAtendimentos(
    status = when (this) {
        FiltroDaFila.TODOS -> setOf(
            StatusAtendimento.DESTINADO,
            StatusAtendimento.AGENDADO,
            StatusAtendimento.EM_ATENDIMENTO,
        )
        FiltroDaFila.NOVO -> setOf(StatusAtendimento.DESTINADO, StatusAtendimento.AGENDADO)
        FiltroDaFila.EM_ATENDIMENTO -> setOf(StatusAtendimento.EM_ATENDIMENTO)
    },
    busca = busca,
    ordem = OrdemDaLista.FILA_DO_TECNICO,
)
