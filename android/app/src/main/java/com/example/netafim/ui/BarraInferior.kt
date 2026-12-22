package com.example.netafim.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.List
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import com.example.netafim.R
import com.example.netafim.atendimento.ui.RotasAtendimento
import com.example.netafim.atendimento.ui.rotaInicialDoAtendimento
import com.example.netafim.core.modelo.sessao.UsuarioDaSessao
import com.example.netafim.notificacoes.ui.RotasNotificacoes

/** As abas possíveis da barra de baixo. Cada perfil vê um subconjunto (ver [abasPara]). */
enum class TipoDeAba { INICIO, DASHBOARD, ATENDIMENTOS, SINCRONIZAR, AVISOS }

/** Uma aba já resolvida para o usuário logado: o tipo e a rota que ela abre. */
data class AbaPrincipal(val tipo: TipoDeAba, val rota: String)

/**
 * Abas da barra de baixo para quem está logado:
 * - Dashboard: perfis com `dashboard_gerencial`; os demais mantêm Início;
 * - Atendimentos: todos, e a rota é a tela de entrada do perfil (fila do técnico, região do distribuidor,
 *   lista do Netafim Admin ou "meus atendimentos" do cliente), decidida pelo módulo de atendimento;
 * - Sincronizar e Avisos: todos.
 *
 * Abrir atendimento não é aba: é o botão "+" (ver [mostraBotaoDeAbrir]), como combinado no grupo.
 */
fun abasPara(usuario: UsuarioDaSessao): List<AbaPrincipal> = buildList {
    add(AbaPrincipal(TipoDeAba.INICIO, RotasApp.INICIO))
    if (usuario.temPermissao(PERMISSAO_DASHBOARD_GERENCIAL)) {
        add(AbaPrincipal(TipoDeAba.DASHBOARD, RotasApp.DASHBOARD))
    }
    add(AbaPrincipal(TipoDeAba.ATENDIMENTOS, rotaInicialDoAtendimento(usuario)))
    add(AbaPrincipal(TipoDeAba.SINCRONIZAR, RotasApp.SINCRONIZAR))
    add(AbaPrincipal(TipoDeAba.AVISOS, RotasNotificacoes.NOTIFICACOES))
}

/** Código da permissão de abrir atendimento, como vem do servidor. */
private const val PERMISSAO_ABRIR_ATENDIMENTO = "abrir_atendimento"
private const val PERMISSAO_DASHBOARD_GERENCIAL = "dashboard_gerencial"

/**
 * Listas em que o app põe o botão "+" de abrir atendimento. Meus atendimentos (cliente) não entra porque a própria
 * tela já tem o botão; nas listas do técnico, do distribuidor e do Netafim Admin o botão vem do app.
 */
private val listasComBotaoDoApp: Set<String> = setOf(
    RotasAtendimento.FILA_DO_TECNICO,
    RotasAtendimento.REGIAO,
    RotasAtendimento.LISTA_DO_ADMIN,
)

/** Mostra o botão "+" de abrir atendimento: só nessas listas e só para quem tem a permissão abrir_atendimento. */
fun mostraBotaoDeAbrir(usuario: UsuarioDaSessao, rotaAtual: String?): Boolean =
    rotaAtual in listasComBotaoDoApp && usuario.temPermissao(PERMISSAO_ABRIR_ATENDIMENTO)

/** Rotas em que a barra de baixo aparece. Nas outras (detalhe, edição, formulários) ela some. */
val rotasComBarraInferior: Set<String> = setOf(
    RotasApp.INICIO,
    RotasApp.DASHBOARD,
    RotasApp.SINCRONIZAR,
    RotasNotificacoes.NOTIFICACOES,
    RotasAtendimento.FILA_DO_TECNICO,
    RotasAtendimento.MEUS_ATENDIMENTOS,
    RotasAtendimento.REGIAO,
    RotasAtendimento.LISTA_DO_ADMIN,
)

@Composable
fun BarraInferiorNetafim(abas: List<AbaPrincipal>, rotaAtual: String?, aoEscolher: (AbaPrincipal) -> Unit) {
    NavigationBar {
        abas.forEach { aba ->
            val rotulo = stringResource(rotuloDa(aba))
            NavigationBarItem(
                selected = aba.rota == rotaAtual,
                onClick = { aoEscolher(aba) },
                icon = { Icon(iconeDa(aba.tipo), contentDescription = null) },
                label = { Text(rotulo) },
            )
        }
    }
}

// O técnico chama a lista dele de "Fila", como no Figma; os outros perfis veem "Atendimentos".
private fun rotuloDa(aba: AbaPrincipal): Int = when (aba.tipo) {
    TipoDeAba.INICIO -> R.string.aba_inicio
    TipoDeAba.DASHBOARD -> R.string.aba_dashboard
    TipoDeAba.ATENDIMENTOS ->
        if (aba.rota == RotasAtendimento.FILA_DO_TECNICO) R.string.aba_fila else R.string.aba_atendimentos
    TipoDeAba.SINCRONIZAR -> R.string.aba_sincronizar
    TipoDeAba.AVISOS -> R.string.aba_avisos
}

@Suppress("DEPRECATION") // Icons.Outlined.List: a versão AutoMirrored ainda não está no catálogo do projeto.
private fun iconeDa(tipo: TipoDeAba): ImageVector = when (tipo) {
    TipoDeAba.INICIO -> Icons.Outlined.Home
    TipoDeAba.DASHBOARD -> Icons.Outlined.Dashboard
    TipoDeAba.ATENDIMENTOS -> Icons.Outlined.List
    TipoDeAba.SINCRONIZAR -> Icons.Outlined.Refresh
    TipoDeAba.AVISOS -> Icons.Outlined.Notifications
}
