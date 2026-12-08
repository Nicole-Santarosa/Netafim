package com.example.netafim.notificacoes.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AssignmentInd
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Event
import androidx.compose.material.icons.outlined.NoteAdd
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.netafim.acesso.ui.comum.BotaoContorno
import com.example.netafim.acesso.ui.comum.CartaoDoPrototipo
import com.example.netafim.acesso.ui.comum.DetalheDeEstado
import com.example.netafim.acesso.ui.comum.MensagemErro
import com.example.netafim.acesso.ui.comum.PaginaComCabecalho
import com.example.netafim.acesso.ui.comum.TextoApoio
import com.example.netafim.acesso.ui.comum.esc
import com.example.netafim.acesso.ui.comum.estilo
import com.example.netafim.notificacoes.R
import com.example.netafim.notificacoes.dominio.Notificacao
import com.example.netafim.notificacoes.dominio.TiposNotificacao
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun NotificacoesRota(viewModel: NotificacoesViewModel) {
    val estado by viewModel.estado.collectAsStateWithLifecycle()
    NotificacoesTela(
        estado = estado,
        aoRecarregar = viewModel::carregar,
        aoTocar = viewModel::marcarComoLida,
        aoMarcarTodas = viewModel::marcarTodasComoLidas,
    )
}

/**
 * Notificações do usuário logado (seção 44 da documentação técnica). Não existe no Figma; usa a base do protótipo
 * (barra azul com o título e cartões). A não lida tem ponto azul e texto em destaque; tocar marca como lida.
 * Ainda não abre o atendimento: a tela de atendimento do app é de outro módulo.
 */
@Composable
fun NotificacoesTela(
    estado: NotificacoesEstado,
    aoRecarregar: () -> Unit,
    aoTocar: (Notificacao) -> Unit,
    aoMarcarTodas: () -> Unit,
) {
    PaginaComCabecalho(stringResource(R.string.notificacoes_titulo)) {
        when {
            estado.carregando && estado.notificacoes.isEmpty() ->
                Box(Modifier.fillMaxWidth().padding(top = esc(40)), Alignment.Center) { CircularProgressIndicator() }
            estado.erro != null && estado.notificacoes.isEmpty() -> {
                MensagemErro(estado.erro)
                Spacer(Modifier.height(esc(20)))
                BotaoContorno(stringResource(R.string.notificacoes_tentar_novamente), aoRecarregar)
            }
            else -> Lista(estado, aoRecarregar, aoTocar, aoMarcarTodas)
        }
    }
}

@Composable
private fun Lista(
    estado: NotificacoesEstado,
    aoRecarregar: () -> Unit,
    aoTocar: (Notificacao) -> Unit,
    aoMarcarTodas: () -> Unit,
) {
    val ocupado = estado.carregando || estado.processandoId != null || estado.marcandoTodas
    if (estado.notificacoes.isEmpty()) {
        DetalheDeEstado(stringResource(R.string.notificacoes_vazio))
        Spacer(Modifier.height(esc(16)))
        BotaoContorno(stringResource(R.string.notificacoes_atualizar), aoRecarregar, habilitado = !ocupado)
        return
    }
    TextoApoio(
        stringResource(R.string.notificacoes_explicacao) + " " +
            pluralStringResource(R.plurals.notificacoes_resumo_nao_lidas, estado.naoLidas, estado.naoLidas),
    )
    Spacer(Modifier.height(esc(16)))
    Row(horizontalArrangement = Arrangement.spacedBy(esc(10))) {
        BotaoContorno(stringResource(R.string.notificacoes_atualizar), aoRecarregar, Modifier.weight(1f), habilitado = !ocupado)
        if (estado.naoLidas > 0) {
            BotaoContorno(stringResource(R.string.notificacoes_marcar_todas), aoMarcarTodas, Modifier.weight(1f), habilitado = !ocupado)
        }
    }
    Spacer(Modifier.height(esc(16)))
    estado.erroAcao?.let {
        MensagemErro(it)
        Spacer(Modifier.height(esc(12)))
    }
    Column(verticalArrangement = Arrangement.spacedBy(esc(10))) {
        estado.notificacoes.forEach { n ->
            CartaoDaNotificacao(n, processando = estado.processandoId == n.id, habilitado = !ocupado, aoTocar = aoTocar)
        }
    }
}

@Composable
private fun CartaoDaNotificacao(n: Notificacao, processando: Boolean, habilitado: Boolean, aoTocar: (Notificacao) -> Unit) {
    val cores = MaterialTheme.colorScheme
    val descricaoEstado = stringResource(if (n.lida) R.string.notificacoes_lida else R.string.notificacoes_nao_lida)
    CartaoDoPrototipo(
        Modifier
            .clip(MaterialTheme.shapes.medium)
            .clickable(enabled = habilitado && !n.lida, role = Role.Button) { aoTocar(n) }
            .semantics { stateDescription = descricaoEstado },
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(
                iconeDoTipo(n.tipo),
                contentDescription = null,
                tint = if (n.lida) cores.onSurfaceVariant else cores.primary,
                modifier = Modifier.size(esc(22)),
            )
            Spacer(Modifier.width(esc(12)))
            Column(Modifier.weight(1f)) {
                Text(
                    n.mensagem,
                    color = if (n.lida) cores.onSurfaceVariant else cores.onSurface,
                    style = estilo(14, if (n.lida) FontWeight.Normal else FontWeight.SemiBold),
                )
                n.dataCriacao?.let {
                    Spacer(Modifier.height(esc(4)))
                    Text(formatarData(it), color = cores.onSurfaceVariant, style = estilo(12))
                }
            }
            Spacer(Modifier.width(esc(8)))
            when {
                processando -> CircularProgressIndicator(Modifier.size(esc(16)), strokeWidth = esc(2))
                !n.lida -> Box(Modifier.padding(top = esc(4)).size(esc(10)).clip(CircleShape).background(cores.primary))
            }
        }
    }
}

internal fun iconeDoTipo(tipo: String): ImageVector = when (tipo) {
    TiposNotificacao.NOVO_ATENDIMENTO -> Icons.Outlined.NoteAdd
    TiposNotificacao.ATRIBUIDO -> Icons.Outlined.AssignmentInd
    TiposNotificacao.AGENDADO -> Icons.Outlined.Event
    TiposNotificacao.CADASTRO_APROVADO -> Icons.Outlined.CheckCircle
    TiposNotificacao.AVALIACAO_PENDENTE -> Icons.Outlined.Star
    TiposNotificacao.SINCRONIZADO -> Icons.Outlined.Sync
    else -> Icons.Outlined.Notifications
}

private val FORMATO_DATA = DateTimeFormatter.ofPattern("dd/MM/yyyy 'às' HH:mm")

/** Data e hora no fuso do aparelho. */
internal fun formatarData(instante: Instant, fuso: ZoneId = ZoneId.systemDefault()): String =
    FORMATO_DATA.format(instante.atZone(fuso))

@Preview(showBackground = true)
@Composable
private fun PreviaNotificacoes() {
    NotificacoesTela(
        estado = NotificacoesEstado(
            carregando = false,
            notificacoes = listOf(
                Notificacao(2, "a1", TiposNotificacao.AGENDADO, "O atendimento OS-0012 foi agendado.", false, Instant.parse("2026-12-02T13:30:00Z")),
                Notificacao(1, null, TiposNotificacao.CADASTRO_APROVADO, "Seu cadastro foi aprovado.", true, Instant.parse("2026-12-01T10:00:00Z")),
            ),
        ),
        aoRecarregar = {},
        aoTocar = {},
        aoMarcarTodas = {},
    )
}
