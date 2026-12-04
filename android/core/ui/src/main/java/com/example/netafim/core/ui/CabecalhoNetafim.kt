package com.example.netafim.core.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp

/**
 * Cabeçalho azul das telas principais (abas da barra inferior): logo à esquerda, sino à direita e,
 * opcionalmente, o título da tela abaixo. Passa por baixo da barra de status (edge-to-edge).
 *
 * @param naoLidas notificações sem ler; 0 esconde o contador e acima de 99 mostra "99+".
 * @param aoTocarNoSino abre as notificações; `null` esconde o sino.
 * @param acoes ícones extras à esquerda do sino (ex.: atualizar).
 */
@Composable
fun CabecalhoNetafim(
    naoLidas: Int,
    aoTocarNoSino: (() -> Unit)?,
    modifier: Modifier = Modifier,
    titulo: String? = null,
    acoes: @Composable RowScope.() -> Unit = {},
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.primary)
            .statusBarsPadding()
            .padding(start = 20.dp, end = 8.dp, bottom = if (titulo == null) 0.dp else 14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().height(56.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LogoNetafim()
            Spacer(Modifier.weight(1f))
            acoes()
            if (aoTocarNoSino != null) SinoDeNotificacoes(naoLidas, aoTocarNoSino)
        }
        if (titulo != null) {
            Text(
                titulo,
                color = MaterialTheme.colorScheme.onPrimary,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.semantics { heading() },
            )
        }
    }
}

/** Logo branco da Netafim (exportado do Figma, 90 x 27), para fundo azul. */
@Composable
fun LogoNetafim(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.logo_netafim_branco),
        contentDescription = stringResource(R.string.ui_marca),
        modifier = modifier.size(width = 90.dp, height = 27.dp),
    )
}

/** Sino branco com o número de notificações sem ler; o leitor de tela anuncia a quantidade. */
@Composable
fun SinoDeNotificacoes(naoLidas: Int, aoTocar: () -> Unit, modifier: Modifier = Modifier) {
    val descricao = if (naoLidas > 0) {
        pluralStringResource(R.plurals.ui_notificacoes_nao_lidas, naoLidas, naoLidas)
    } else {
        stringResource(R.string.ui_notificacoes)
    }
    IconButton(onClick = aoTocar, modifier = modifier.semantics { contentDescription = descricao }) {
        BadgedBox(badge = { textoDoContador(naoLidas)?.let { Badge { Text(it) } } }) {
            Icon(Icons.Outlined.Notifications, contentDescription = null, tint = Color.White)
        }
    }
}

/** Texto do contador do sino: nada para 0 (ou negativo), o número até 99 e "99+" acima disso. */
fun textoDoContador(naoLidas: Int): String? = when {
    naoLidas <= 0 -> null
    naoLidas > 99 -> "99+"
    else -> naoLidas.toString()
}

@Preview
@Composable
private fun CabecalhoNetafimPreview() {
    MaterialTheme {
        Column {
            CabecalhoNetafim(naoLidas = 3, aoTocarNoSino = {}, titulo = "Fila de atendimentos")
            CabecalhoNetafim(naoLidas = 0, aoTocarNoSino = {})
        }
    }
}
