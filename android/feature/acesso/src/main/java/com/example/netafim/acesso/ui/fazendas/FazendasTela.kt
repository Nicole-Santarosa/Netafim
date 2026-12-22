package com.example.netafim.acesso.ui.fazendas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.netafim.acesso.R
import com.example.netafim.acesso.dominio.Fazenda
import com.example.netafim.acesso.ui.comum.BotaoCheio
import com.example.netafim.acesso.ui.comum.BotaoContorno
import com.example.netafim.acesso.ui.comum.CampoDoPrototipo
import com.example.netafim.acesso.ui.comum.CartaoDoPrototipo
import com.example.netafim.acesso.ui.comum.DetalheDeEstado
import com.example.netafim.acesso.ui.comum.MensagemErro
import com.example.netafim.acesso.ui.comum.PaginaComCabecalho
import com.example.netafim.acesso.ui.comum.TextoApoio
import com.example.netafim.acesso.ui.comum.esc
import com.example.netafim.acesso.ui.comum.estilo
import com.example.netafim.acesso.ui.comum.larguraConteudo

@Composable
fun FazendasRota(viewModel: FazendasViewModel) {
    val estado by viewModel.estado.collectAsStateWithLifecycle()
    FazendasTela(
        estado = estado,
        acoes = AcoesFazendas(
            aoRecarregar = viewModel::carregar,
            aoNova = viewModel::novaFazenda,
            aoEditar = viewModel::editar,
            aoPedirExclusao = viewModel::pedirExclusao,
            aoConfirmarExclusao = viewModel::confirmarExclusao,
            aoCancelarExclusao = viewModel::cancelarExclusao,
            aoMudarNome = viewModel::mudarNome,
            aoMudarLocalizacao = viewModel::mudarLocalizacao,
            aoMudarLatitude = viewModel::mudarLatitude,
            aoMudarLongitude = viewModel::mudarLongitude,
            aoSalvar = viewModel::salvar,
            aoFecharFormulario = viewModel::fecharFormulario,
        ),
    )
}

/** Ações da tela de fazendas, agrupadas para a assinatura não crescer a cada campo. */
data class AcoesFazendas(
    val aoRecarregar: () -> Unit = {},
    val aoNova: () -> Unit = {},
    val aoEditar: (Fazenda) -> Unit = {},
    val aoPedirExclusao: (Fazenda) -> Unit = {},
    val aoConfirmarExclusao: () -> Unit = {},
    val aoCancelarExclusao: () -> Unit = {},
    val aoMudarNome: (String) -> Unit = {},
    val aoMudarLocalizacao: (String) -> Unit = {},
    val aoMudarLatitude: (String) -> Unit = {},
    val aoMudarLongitude: (String) -> Unit = {},
    val aoSalvar: () -> Unit = {},
    val aoFecharFormulario: () -> Unit = {},
)

/**
 * Fazendas de um cliente. Quem tem `abrir_atendimento` cadastra, altera e exclui; os demais só consultam.
 * Não existe no Figma; usa a base do protótipo, como a tela de domínios.
 */
@Composable
fun FazendasTela(estado: FazendasEstado, acoes: AcoesFazendas) {
    PaginaComCabecalho(estado.nomeCliente) {
        when {
            estado.carregando && estado.fazendas.isEmpty() -> Box(Modifier.fillMaxWidth().padding(top = esc(40)), Alignment.Center) {
                CircularProgressIndicator()
            }
            estado.erro != null && estado.fazendas.isEmpty() -> {
                MensagemErro(estado.erro)
                Spacer(Modifier.height(esc(20)))
                BotaoContorno(stringResource(R.string.acesso_tentar_novamente), acoes.aoRecarregar)
            }
            else -> Lista(estado, acoes)
        }
    }
    estado.formulario?.let { Formulario(it, estado.salvando, acoes) }
    estado.paraExcluir?.let { fazenda ->
        AlertDialog(
            onDismissRequest = acoes.aoCancelarExclusao,
            title = { Text(stringResource(R.string.fazendas_excluir_titulo)) },
            text = { Text(stringResource(R.string.fazendas_excluir_texto, fazenda.nome)) },
            confirmButton = {
                TextButton(onClick = acoes.aoConfirmarExclusao, enabled = !estado.excluindo) {
                    Text(stringResource(R.string.fazendas_excluir))
                }
            },
            dismissButton = {
                TextButton(onClick = acoes.aoCancelarExclusao, enabled = !estado.excluindo) {
                    Text(stringResource(R.string.fazendas_cancelar))
                }
            },
        )
    }
}

@Composable
private fun Lista(estado: FazendasEstado, acoes: AcoesFazendas) {
    val cores = MaterialTheme.colorScheme
    TextoApoio(stringResource(if (estado.podeEditar) R.string.fazendas_explicacao else R.string.fazendas_explicacao_consulta))
    Spacer(Modifier.height(esc(16)))
    if (estado.podeEditar) {
        BotaoCheio(stringResource(R.string.fazendas_nova), acoes.aoNova)
        Spacer(Modifier.height(esc(16)))
    }
    estado.aviso?.let {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(esc(6))) {
            Icon(Icons.Outlined.Check, contentDescription = null, tint = cores.primary, modifier = Modifier.size(esc(16)))
            Text(stringResource(textoDoAviso(it)), color = cores.primary, style = estilo(13, FontWeight.Medium))
        }
        Spacer(Modifier.height(esc(12)))
    }
    estado.erroAcao?.let {
        MensagemErro(it)
        Spacer(Modifier.height(esc(12)))
    }
    if (estado.fazendas.isEmpty()) {
        DetalheDeEstado(stringResource(R.string.fazendas_vazio))
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(esc(10))) {
        estado.fazendas.forEach { fazenda -> CartaoDaFazenda(fazenda, estado.podeEditar, acoes) }
    }
}

@Composable
private fun CartaoDaFazenda(fazenda: Fazenda, podeEditar: Boolean, acoes: AcoesFazendas) {
    val cores = MaterialTheme.colorScheme
    CartaoDoPrototipo {
        Column(verticalArrangement = Arrangement.spacedBy(esc(6))) {
            Text(fazenda.nome, color = cores.onSurface, style = estilo(14, FontWeight.SemiBold))
            Text(fazenda.localizacao, color = cores.onSurfaceVariant, style = estilo(12))
            if (fazenda.latitude != null && fazenda.longitude != null) {
                Text(
                    stringResource(R.string.fazendas_coordenadas, fazenda.latitude, fazenda.longitude),
                    color = cores.onSurfaceVariant,
                    style = estilo(11),
                )
            }
            if (podeEditar) {
                Spacer(Modifier.height(esc(4)))
                Row(horizontalArrangement = Arrangement.spacedBy(esc(8))) {
                    BotaoContorno(stringResource(R.string.fazendas_alterar), { acoes.aoEditar(fazenda) }, Modifier.weight(1f))
                    BotaoContorno(stringResource(R.string.fazendas_excluir), { acoes.aoPedirExclusao(fazenda) }, Modifier.weight(1f))
                }
            }
        }
    }
}

private fun textoDoAviso(aviso: AvisoFazenda): Int = when (aviso) {
    AvisoFazenda.CRIADA -> R.string.fazendas_aviso_criada
    AvisoFazenda.ALTERADA -> R.string.fazendas_aviso_alterada
    AvisoFazenda.EXCLUIDA -> R.string.fazendas_aviso_excluida
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun Formulario(form: FormularioFazenda, salvando: Boolean, acoes: AcoesFazendas) {
    ModalBottomSheet(
        onDismissRequest = acoes.aoFecharFormulario,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        containerColor = MaterialTheme.colorScheme.background,
    ) {
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
            Column(
                modifier = Modifier
                    .widthIn(max = larguraConteudo())
                    .fillMaxWidth()
                    .navigationBarsPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(start = esc(20), end = esc(20), bottom = esc(24)),
                verticalArrangement = Arrangement.spacedBy(esc(12)),
            ) {
                Text(
                    stringResource(if (form.idFazenda == null) R.string.fazendas_nova else R.string.fazendas_alterar_titulo),
                    color = MaterialTheme.colorScheme.onSurface,
                    style = estilo(18, FontWeight.SemiBold),
                )
                form.erroGeral?.let { MensagemErro(it) }
                CampoDoPrototipo(
                    valor = form.nome,
                    aoMudar = acoes.aoMudarNome,
                    rotulo = stringResource(R.string.fazendas_campo_nome),
                    erro = form.erroNome,
                    habilitado = !salvando,
                )
                CampoDoPrototipo(
                    valor = form.localizacao,
                    aoMudar = acoes.aoMudarLocalizacao,
                    rotulo = stringResource(R.string.fazendas_campo_localizacao),
                    dica = stringResource(R.string.fazendas_campo_localizacao_dica),
                    erro = form.erroLocalizacao,
                    habilitado = !salvando,
                )
                TextoApoio(stringResource(R.string.fazendas_coordenadas_explicacao))
                CampoDoPrototipo(
                    valor = form.latitude,
                    aoMudar = acoes.aoMudarLatitude,
                    rotulo = stringResource(R.string.fazendas_campo_latitude),
                    dica = "-21.1775",
                    erro = form.erroLatitude,
                    tipoTeclado = KeyboardType.Text,
                    habilitado = !salvando,
                )
                CampoDoPrototipo(
                    valor = form.longitude,
                    aoMudar = acoes.aoMudarLongitude,
                    rotulo = stringResource(R.string.fazendas_campo_longitude),
                    dica = "-47.8103",
                    erro = form.erroLongitude,
                    tipoTeclado = KeyboardType.Text,
                    acaoIme = ImeAction.Done,
                    aoConcluir = acoes.aoSalvar,
                    habilitado = !salvando,
                )
                BotaoCheio(stringResource(R.string.fazendas_salvar), acoes.aoSalvar, carregando = salvando)
            }
        }
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 828)
@Composable
private fun FazendasTelaPreview() {
    MaterialTheme {
        FazendasTela(
            estado = FazendasEstado(
                nomeCliente = "Agropecuária Boa Vista",
                podeEditar = true,
                carregando = false,
                fazendas = listOf(
                    Fazenda(1, 1, "Fazenda Boa Vista", "Ribeirão Preto/SP", "-21.1775", "-47.8103"),
                    Fazenda(2, 1, "Sítio Santa Luzia", "Franca/SP"),
                ),
            ),
            acoes = AcoesFazendas(),
        )
    }
}
