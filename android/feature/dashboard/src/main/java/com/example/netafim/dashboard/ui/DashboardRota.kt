package com.example.netafim.dashboard.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.netafim.dashboard.DashboardGrafo

private val fabrica = viewModelFactory {
    initializer { DashboardViewModel(DashboardGrafo.repositorio) }
}

@Composable
fun DashboardRota(nomeUsuario: String = "", aoAbrirPerfil: () -> Unit = {}) {
    val vm: DashboardViewModel = viewModel(factory = fabrica)
    val estado by vm.estado.collectAsStateWithLifecycle()
    DashboardTela(
        nomeUsuario = nomeUsuario,
        aoAbrirPerfil = aoAbrirPerfil,
        resumo = estado.resumo,
        carregando = estado.carregando,
        erro = estado.erro,
        aoRecarregar = vm::carregar,
    )
}
