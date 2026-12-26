package com.example.netafim.dashboard.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.netafim.acesso.dominio.Resultado
import com.example.netafim.dashboard.dominio.ResumoGerencial
import com.example.netafim.dashboard.dominio.RepositorioDashboard
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class DashboardEstado(
    val resumo: ResumoGerencial? = null,
    val carregando: Boolean = true,
    val erro: String? = null,
)

class DashboardViewModel(private val repositorio: RepositorioDashboard) : ViewModel() {
    private val _estado = MutableStateFlow(DashboardEstado())
    val estado = _estado.asStateFlow()
    private var carregamentoAtual: Job? = null

    fun carregar() {
        if (carregamentoAtual?.isActive == true) return
        _estado.update { it.copy(carregando = true, erro = null) }
        carregamentoAtual = viewModelScope.launch {
            when (val resultado = repositorio.obterResumo()) {
                is Resultado.Sucesso -> _estado.update { it.copy(resumo = resultado.valor, carregando = false) }
                is Resultado.Falha -> _estado.update { it.copy(carregando = false, erro = resultado.erro.mensagem) }
            }
        }
    }
}
