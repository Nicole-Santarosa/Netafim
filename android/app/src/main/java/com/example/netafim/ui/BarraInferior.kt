package com.example.netafim.ui

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AddCircle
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
enum class TipoDeAba { INICIO, ATENDIMENTOS, ABRIR, SINCRONIZAR, AVISOS }

/** Uma aba já resolvida para o usuário logado: o tipo e a rota que ela abre. */
data class AbaPrincipal(val tipo: TipoDeAba, val rota: String)

/** Código da permissão de abrir atendimento, como vem do servidor. */
private const val PERMISSAO_ABRIR_ATENDIMENTO = "abrir_atendimento"

/**
 * Abas da barra de baixo para quem está logado:
 * - Início: todos (perfil, atalhos de administração e notificações continuam lá);
 * - Atendimentos: todos, e a rota é a tela de entrada do perfil (fila do técnico, região do distribuidor,
 *   lista do Netafim Admin ou "meus atendimentos" do cliente), decidida pelo módulo de atendimento;
 * - Abrir: só quem tem a permissão abrir_atendimento;
 * - Sincronizar e Avisos: todos.
 */
fun abasPara(usuario: UsuarioDaSessao): List<AbaPrincipal> = buildList {
    add(AbaPrincipal(TipoDeAba.INICIO, RotasApp.INICIO))
    add(AbaPrincipal(TipoDeAba.ATENDIMENTOS, rotaInicialDoAtendimento(usuario)))
    if (usuario.temPermissao(PERMISSAO_ABRIR_ATENDIMENTO)) add(AbaPrincipal(TipoDeAba.ABRIR, RotasAtendimento.ABRIR))
    add(AbaPrincipal(TipoDeAba.SINCRONIZAR, RotasApp.SINCRONIZAR))
    add(AbaPrincipal(TipoDeAba.AVISOS, RotasNotificacoes.NOTIFICACOES))
}

/** Rotas em que a barra de baixo aparece. Nas outras (detalhe, edição, formulários) ela some. */
val rotasComBarraInferior: Set<String> = setOf(
    RotasApp.INICIO,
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
    TipoDeAba.ATENDIMENTOS ->
        if (aba.rota == RotasAtendimento.FILA_DO_TECNICO) R.string.aba_fila else R.string.aba_atendimentos
    TipoDeAba.ABRIR -> R.string.aba_abrir
    TipoDeAba.SINCRONIZAR -> R.string.aba_sincronizar
    TipoDeAba.AVISOS -> R.string.aba_avisos
}

@Suppress("DEPRECATION") // Icons.Outlined.List: a versão AutoMirrored ainda não está no catálogo do projeto.
private fun iconeDa(tipo: TipoDeAba): ImageVector = when (tipo) {
    TipoDeAba.INICIO -> Icons.Outlined.Home
    TipoDeAba.ATENDIMENTOS -> Icons.Outlined.List
    TipoDeAba.ABRIR -> Icons.Outlined.AddCircle
    TipoDeAba.SINCRONIZAR -> Icons.Outlined.Refresh
    TipoDeAba.AVISOS -> Icons.Outlined.Notifications
}
