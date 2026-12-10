package com.example.netafim.acesso.ui.fazendas

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.netafim.acesso.R
import com.example.netafim.acesso.dominio.Opcao
import com.example.netafim.acesso.ui.comum.BotaoContorno
import com.example.netafim.acesso.ui.comum.CampoDoPrototipo
import com.example.netafim.acesso.ui.comum.CartaoDoPrototipo
import com.example.netafim.acesso.ui.comum.DetalheDeEstado
import com.example.netafim.acesso.ui.comum.MensagemErro
import com.example.netafim.acesso.ui.comum.PaginaComCabecalho
import com.example.netafim.acesso.ui.comum.TextoApoio
import com.example.netafim.acesso.ui.comum.esc
import com.example.netafim.acesso.ui.comum.estilo

@Composable
fun ClientesRota(viewModel: ClientesViewModel, aoAbrirCliente: (Opcao) -> Unit) {
    val estado by viewModel.estado.collectAsStateWithLifecycle()
    ClientesTela(estado, viewModel::carregar, viewModel::mudarBusca, aoAbrirCliente)
}

/**
 * Clientes que a pessoa enxerga (Netafim: todos; distribuidor: a carteira; cliente: a própria empresa).
 * Não existe no Figma; usa a base do protótipo, como a tela de domínios.
 */
@Composable
fun ClientesTela(
    estado: ClientesEstado,
    aoRecarregar: () -> Unit,
    aoMudarBusca: (String) -> Unit,
    aoAbrirCliente: (Opcao) -> Unit,
) {
    PaginaComCabecalho(stringResource(R.string.clientes_titulo)) {
        when {
            estado.carregando && estado.clientes.isEmpty() -> Box(Modifier.fillMaxWidth().padding(top = esc(40)), Alignment.Center) {
                CircularProgressIndicator()
            }
            estado.erro != null && estado.clientes.isEmpty() -> {
                MensagemErro(estado.erro)
                Spacer(Modifier.height(esc(20)))
                BotaoContorno(stringResource(R.string.acesso_tentar_novamente), aoRecarregar)
            }
            else -> {
                TextoApoio(stringResource(R.string.clientes_explicacao))
                Spacer(Modifier.height(esc(16)))
                if (estado.clientes.size > 1) {
                    CampoDoPrototipo(
                        valor = estado.busca,
                        aoMudar = aoMudarBusca,
                        rotulo = stringResource(R.string.clientes_busca),
                        acaoIme = ImeAction.Search,
                    )
                    Spacer(Modifier.height(esc(16)))
                }
                val visiveis = estado.visiveis
                if (visiveis.isEmpty()) {
                    DetalheDeEstado(
                        stringResource(if (estado.clientes.isEmpty()) R.string.clientes_vazio else R.string.clientes_busca_vazia),
                    )
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(esc(10))) {
                        visiveis.forEach { cliente -> CartaoDoCliente(cliente) { aoAbrirCliente(cliente) } }
                    }
                }
            }
        }
    }
}

@Composable
private fun CartaoDoCliente(cliente: Opcao, aoClicar: () -> Unit) {
    CartaoDoPrototipo(
        Modifier
            .clip(RoundedCornerShape(esc(10)))
            .clickable(role = Role.Button, onClick = aoClicar),
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(esc(4))) {
            Text(cliente.nome, color = MaterialTheme.colorScheme.onSurface, style = estilo(14, FontWeight.SemiBold))
            Text(
                stringResource(R.string.clientes_ver_fazendas),
                color = MaterialTheme.colorScheme.primary,
                style = estilo(11, FontWeight.Medium),
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 640)
@Composable
private fun ClientesTelaPreview() {
    MaterialTheme {
        ClientesTela(
            estado = ClientesEstado(
                carregando = false,
                clientes = listOf(Opcao(1, "Agropecuária Boa Vista"), Opcao(2, "Sítio Santa Luzia")),
            ),
            aoRecarregar = {}, aoMudarBusca = {}, aoAbrirCliente = {},
        )
    }
}
