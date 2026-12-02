package com.example.netafim.notificacoes.ui

import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraphBuilder
import androidx.navigation.compose.composable
import com.example.netafim.notificacoes.NotificacoesGrafo

object RotasNotificacoes {
    /** Fora do grafo do acesso: a navegação raiz já exige sessão para ela. */
    const val NOTIFICACOES = "notificacoes"
}

private val fabrica = viewModelFactory {
    initializer { NotificacoesViewModel(NotificacoesGrafo.repositorio) }
}

/** Tela "Notificações", para qualquer usuário logado (cada um vê só as próprias). */
fun NavGraphBuilder.telaNotificacoes() {
    composable(RotasNotificacoes.NOTIFICACOES) {
        NotificacoesRota(viewModel = viewModel(factory = fabrica))
    }
}
