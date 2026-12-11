package com.example.netafim.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material.icons.outlined.Lock
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Place
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import com.example.netafim.R
import com.example.netafim.acesso.ui.comum.AtalhoEmCartao
import com.example.netafim.acesso.ui.comum.AvatarDeIniciais
import com.example.netafim.acesso.ui.comum.PaginaComCabecalho
import com.example.netafim.acesso.ui.comum.TituloDeGrupo
import com.example.netafim.acesso.ui.comum.esc
import com.example.netafim.acesso.ui.comum.estilo

/**
 * Início. Não existe no Figma (os desenhos de início são de cada área, de outras pessoas do grupo);
 * usa a base do protótipo: barra azul com a saudação e, à direita, o avatar que abre o perfil. O
 * corpo traz o perfil e a organização, os atalhos que a pessoa pode usar (só aparecem os
 * permitidos) e um espaço reservado para os atendimentos, que ainda não existem neste app.
 */
@Composable
fun InicioTela(
    nome: String,
    perfil: String?,
    organizacao: String?,
    foto: ImageBitmap?,
    podeGerenciarUsuarios: Boolean,
    podeAprovarCadastros: Boolean,
    podeGerenciarPermissoes: Boolean,
    podeAtenderPedidosLgpd: Boolean,
    podeGerenciarDominios: Boolean,
    aoAbrirPerfil: () -> Unit,
    aoAbrirUsuarios: () -> Unit,
    aoAbrirAprovacao: () -> Unit,
    aoAbrirPermissoes: () -> Unit,
    aoAbrirPedidosPrivacidade: () -> Unit,
    aoAbrirDominios: () -> Unit,
    notificacoesNaoLidas: Int = 0,
    aoAbrirNotificacoes: () -> Unit = {},
    aoAbrirRelatorioExemplo: ((String) -> Unit)? = null,
    aoAbrirAtendimentos: (() -> Unit)? = null,
    podeVerFazendas: Boolean = false,
    aoAbrirFazendas: () -> Unit = {},
) {
    val descricaoPerfil = stringResource(R.string.inicio_meu_perfil)
    val primeiroNome = nome.trim().substringBefore(' ')
    PaginaComCabecalho(
        titulo = stringResource(R.string.inicio_ola, primeiroNome),
        acaoNoTopo = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                SinoDeNotificacoes(notificacoesNaoLidas, aoAbrirNotificacoes)
                AvatarDeIniciais(
                    nome = nome,
                    tamanho = 40,
                    foto = foto,
                    modifier = Modifier
                        .clip(CircleShape)
                        .background(Color.White)
                        .semantics { contentDescription = descricaoPerfil }
                        .clickable(role = Role.Button, onClick = aoAbrirPerfil),
                )
            }
        },
    ) {
        val temPerfil = !perfil.isNullOrBlank()
        val temOrganizacao = !organizacao.isNullOrBlank()
        val subtitulo = when {
            temPerfil && temOrganizacao -> stringResource(R.string.inicio_perfil_e_organizacao, perfil.orEmpty(), organizacao.orEmpty())
            temPerfil -> perfil
            temOrganizacao -> organizacao
            else -> null
        }
        subtitulo?.let {
            Text(it, color = MaterialTheme.colorScheme.onSurfaceVariant, style = estilo(13))
            Spacer(Modifier.height(esc(24)))
        }

        if (podeGerenciarUsuarios || podeAprovarCadastros || podeGerenciarPermissoes || podeAtenderPedidosLgpd || podeGerenciarDominios || podeVerFazendas) {
            TituloDeGrupo(stringResource(R.string.inicio_atalhos_titulo))
            Spacer(Modifier.height(esc(8)))
            Column(verticalArrangement = Arrangement.spacedBy(esc(12))) {
                if (podeGerenciarUsuarios) {
                    AtalhoEmCartao(
                        icone = Icons.Outlined.Person,
                        titulo = stringResource(R.string.inicio_gestao_usuarios),
                        descricao = stringResource(R.string.inicio_gestao_usuarios_descricao),
                        aoClicar = aoAbrirUsuarios,
                    )
                }
                if (podeGerenciarPermissoes) {
                    AtalhoEmCartao(
                        icone = Icons.Outlined.Lock,
                        titulo = stringResource(R.string.inicio_permissoes),
                        descricao = stringResource(R.string.inicio_permissoes_descricao),
                        aoClicar = aoAbrirPermissoes,
                    )
                }
                if (podeVerFazendas) {
                    AtalhoEmCartao(
                        icone = Icons.Outlined.Place,
                        titulo = stringResource(R.string.inicio_fazendas),
                        descricao = stringResource(R.string.inicio_fazendas_descricao),
                        aoClicar = aoAbrirFazendas,
                    )
                }
                if (podeGerenciarDominios) {
                    AtalhoEmCartao(
                        icone = Icons.Outlined.Info,
                        titulo = stringResource(R.string.inicio_dominios),
                        descricao = stringResource(R.string.inicio_dominios_descricao),
                        aoClicar = aoAbrirDominios,
                    )
                }
                if (podeAtenderPedidosLgpd) {
                    AtalhoEmCartao(
                        icone = Icons.Outlined.Info,
                        titulo = stringResource(R.string.inicio_pedidos_privacidade),
                        descricao = stringResource(R.string.inicio_pedidos_privacidade_descricao),
                        aoClicar = aoAbrirPedidosPrivacidade,
                    )
                }
                if (podeAprovarCadastros) {
                    AtalhoEmCartao(
                        icone = Icons.Outlined.CheckCircle,
                        titulo = stringResource(R.string.inicio_aprovar_cadastros),
                        descricao = stringResource(R.string.inicio_aprovar_cadastros_descricao),
                        aoClicar = aoAbrirAprovacao,
                    )
                }
            }
            Spacer(Modifier.height(esc(24)))
        }

        // TEMPORÁRIO: atalhos de teste para abrir o relatório com dados fictícios, um para
        // cada motivo de atendimento. Só aparecem quando o app entrega o callback (builds de
        // debug) e saem quando a navegação real da tela de atendimento for ligada.
        if (aoAbrirRelatorioExemplo != null) {
            AtalhoEmCartao(
                icone = Icons.Outlined.Info,
                titulo = stringResource(R.string.inicio_relatorio_exemplo_pos_venda_titulo),
                descricao = stringResource(R.string.inicio_relatorio_exemplo_descricao),
                aoClicar = { aoAbrirRelatorioExemplo("pos_venda") },
            )
            Spacer(Modifier.height(esc(12)))
            AtalhoEmCartao(
                icone = Icons.Outlined.Info,
                titulo = stringResource(R.string.inicio_relatorio_exemplo_digital_farming_titulo),
                descricao = stringResource(R.string.inicio_relatorio_exemplo_descricao),
                aoClicar = { aoAbrirRelatorioExemplo("digital_farming") },
            )
            Spacer(Modifier.height(esc(12)))
            AtalhoEmCartao(
                icone = Icons.Outlined.Info,
                titulo = stringResource(R.string.inicio_relatorio_exemplo_treinamento_titulo),
                descricao = stringResource(R.string.inicio_relatorio_exemplo_descricao),
                aoClicar = { aoAbrirRelatorioExemplo("treinamento") },
            )
            Spacer(Modifier.height(esc(24)))
        }

        if (aoAbrirAtendimentos != null) {
            AtalhoEmCartao(
                icone = Icons.Outlined.Info,
                titulo = stringResource(R.string.inicio_atendimentos_titulo),
                descricao = stringResource(R.string.inicio_atendimentos_descricao),
                aoClicar = aoAbrirAtendimentos,
            )
        }
    }
}

/** Sino da barra do início: abre as notificações e mostra quantas estão sem ler (até 99+). */
@Composable
private fun SinoDeNotificacoes(naoLidas: Int, aoAbrir: () -> Unit) {
    val descricao = if (naoLidas > 0) {
        pluralStringResource(R.plurals.inicio_notificacoes_nao_lidas, naoLidas, naoLidas)
    } else {
        stringResource(R.string.inicio_notificacoes)
    }
    IconButton(onClick = aoAbrir, modifier = Modifier.semantics { contentDescription = descricao }) {
        BadgedBox(badge = { if (naoLidas > 0) Badge { Text(if (naoLidas > 99) "99+" else naoLidas.toString()) } }) {
            Icon(Icons.Outlined.Notifications, contentDescription = null, tint = Color.White)
        }
    }
}
