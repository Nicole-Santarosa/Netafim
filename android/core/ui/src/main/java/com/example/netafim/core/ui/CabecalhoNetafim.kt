package com.example.netafim.core.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Notifications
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

/** Cores da faixa de cima, tiradas do Figma HD (frame "HD 02 — Fila de atendimentos"). */
object CoresNetafim {
    /** Fundo da faixa de cima (AppBar BG). É o mesmo azul do tema do :app. */
    val Azul = Color(0xFF181F4E)

    /** Ponto de notificação sem ler, sobre o sino. */
    val PontoDeNotificacao = Color(0xFFDB3D3D)
}

/**
 * Faixa azul das telas principais, como no Figma HD: logo centralizado, sino à direita com um ponto vermelho
 * quando há notificação sem ler e, opcionalmente, o título da tela à esquerda, abaixo do logo. Passa por baixo
 * da barra de status (edge-to-edge). O fundo é sempre o azul da marca, porque o logo é branco.
 *
 * @param naoLidas notificações sem ler; acima de 0 aparece o ponto, e o leitor de tela anuncia a quantidade.
 * @param aoTocarNoSino abre as notificações; `null` esconde o sino.
 * @param acoes ícones extras à esquerda do sino (ex.: atualizar). O Figma não tem nenhum.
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
            .background(CoresNetafim.Azul)
            .statusBarsPadding()
            .padding(bottom = 10.dp),
    ) {
        // Logo no centro da largura; ações e sino na ponta direita, a 24 dp da borda (o IconButton já tem 12).
        Box(modifier = Modifier.fillMaxWidth().height(48.dp)) {
            LogoNetafim(modifier = Modifier.align(Alignment.Center))
            Row(
                modifier = Modifier.align(Alignment.CenterEnd).padding(end = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                acoes()
                if (aoTocarNoSino != null) SinoDeNotificacoes(naoLidas, aoTocarNoSino)
            }
        }
        if (titulo != null) {
            Text(
                titulo,
                color = Color.White,
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp).semantics { heading() },
            )
        }
    }
}

/** Logo branco da Netafim (Figma: "netafim-white", 88 x 25), para fundo azul. */
@Composable
fun LogoNetafim(modifier: Modifier = Modifier) {
    Image(
        painter = painterResource(R.drawable.logo_netafim_branco),
        contentDescription = stringResource(R.string.ui_marca),
        modifier = modifier.size(width = 88.dp, height = 25.dp),
    )
}

/**
 * Sino branco (24 dp) com um ponto vermelho (8 dp) no canto de cima quando há notificação sem ler, como no
 * Figma. O número não aparece na tela, mas o leitor de tela anuncia a quantidade.
 */
@Composable
fun SinoDeNotificacoes(naoLidas: Int, aoTocar: () -> Unit, modifier: Modifier = Modifier) {
    val descricao = if (mostraPontoDeNotificacao(naoLidas)) {
        pluralStringResource(R.plurals.ui_notificacoes_nao_lidas, naoLidas, naoLidas)
    } else {
        stringResource(R.string.ui_notificacoes)
    }
    IconButton(onClick = aoTocar, modifier = modifier.semantics { contentDescription = descricao }) {
        Box {
            Icon(
                Icons.Outlined.Notifications,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(24.dp),
            )
            if (mostraPontoDeNotificacao(naoLidas)) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .offset(y = (-2).dp)
                        .size(8.dp)
                        .background(CoresNetafim.PontoDeNotificacao, CircleShape),
                )
            }
        }
    }
}

/** O ponto do sino aparece só quando há pelo menos uma notificação sem ler. */
fun mostraPontoDeNotificacao(naoLidas: Int): Boolean = naoLidas > 0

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
