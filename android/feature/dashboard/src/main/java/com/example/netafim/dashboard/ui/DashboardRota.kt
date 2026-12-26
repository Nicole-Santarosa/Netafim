package com.example.netafim.dashboard.ui

import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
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
    val lifecycleOwner = LocalLifecycleOwner.current
    val estado by vm.estado.collectAsStateWithLifecycle()
    DisposableEffect(lifecycleOwner, vm) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) vm.carregar()
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    DashboardTela(
        nomeUsuario = nomeUsuario,
        aoAbrirPerfil = aoAbrirPerfil,
        resumo = estado.resumo,
        carregando = estado.carregando,
        erro = estado.erro,
        aoRecarregar = vm::carregar,
    )
}
