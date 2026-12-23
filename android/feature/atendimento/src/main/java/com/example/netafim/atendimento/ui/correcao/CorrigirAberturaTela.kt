package com.example.netafim.atendimento.ui.correcao

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.netafim.atendimento.R
import com.example.netafim.atendimento.dominio.CatalogoDeProblemasNaTela
import com.example.netafim.atendimento.dominio.EstadoDoCatalogoNaTela
import com.example.netafim.atendimento.dominio.LIMITE_DE_PROBLEMAS
import com.example.netafim.atendimento.ui.comum.AvisoDeCatalogoAlterado
import com.example.netafim.atendimento.ui.comum.AvisoDeErro
import com.example.netafim.atendimento.ui.comum.AvisoDoCatalogoDeProblemas
import com.example.netafim.atendimento.ui.comum.BarraDoAtendimento
import com.example.netafim.atendimento.ui.comum.IndicadorDeCarregando
import com.example.netafim.atendimento.ui.comum.MensagemDeEstadoVazio
import com.example.netafim.core.modelo.DadosParaCorrigirAbertura
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.ProblemaDaSolicitacao
import com.example.netafim.core.modelo.SubcategoriaDeProblema

@Composable
fun CorrigirAberturaTela(viewModel: CorrigirAberturaViewModel, aoVoltar: () -> Unit) {
    val estado by viewModel.estado.collectAsStateWithLifecycle()
    val descricao by viewModel.descricao.collectAsStateWithLifecycle()
    val problemas by viewModel.problemas.collectAsStateWithLifecycle()
    val catalogo by viewModel.catalogo.collectAsStateWithLifecycle()
    val precisaDeRevisao by viewModel.precisaDeRevisao.collectAsStateWithLifecycle()
    val categoriasPendentes by viewModel.categoriasComSubitemPendente.collectAsStateWithLifecycle()
    val campoInvalido by viewModel.campoInvalido.collectAsStateWithLifecycle()
    val erro by viewModel.erro.collectAsStateWithLifecycle()
    val salvando by viewModel.salvando.collectAsStateWithLifecycle()
    val salvou by viewModel.salvou.collectAsStateWithLifecycle()

    LaunchedEffect(salvou) {
        if (salvou) aoVoltar()
    }

    when (val estadoAtual = estado) {
        EstadoDaCorrecaoAbertura.Carregando -> IndicadorDeCarregando()
        EstadoDaCorrecaoAbertura.Indisponivel ->
            MensagemDeEstadoVazio(stringResource(R.string.atendimento_correcao_indisponivel))
        is EstadoDaCorrecaoAbertura.Pronto -> ConteudoDaCorrecao(
            dados = estadoAtual.dados,
            descricao = descricao,
            problemas = problemas,
            catalogo = catalogo,
            precisaDeRevisao = precisaDeRevisao,
            categoriasPendentes = categoriasPendentes,
            campoInvalido = campoInvalido,
            erro = erro,
            salvando = salvando,
            aoAlterarDescricao = viewModel::alterarDescricao,
            aoAlternarProblema = viewModel::alternarProblema,
            aoAtualizarSelecao = viewModel::revisarSelecao,
            aoSalvar = viewModel::salvar,
            aoDispensarErro = viewModel::dispensarErro,
            aoVoltar = aoVoltar,
        )
    }
}
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ConteudoDaCorrecao(
    dados: DadosParaCorrigirAbertura,
    descricao: String,
    problemas: Set<ProblemaDaSolicitacao>,
    catalogo: CatalogoDeProblemasNaTela,
    precisaDeRevisao: Boolean,
    categoriasPendentes: Set<Int>,
    campoInvalido: CampoInvalidoDaCorrecao?,
    erro: com.example.netafim.atendimento.dominio.ErroAoSalvar?,
    salvando: Boolean,
    aoAlterarDescricao: (String) -> Unit,
    aoAlternarProblema: (ProblemaDaSolicitacao) -> Unit,
    aoAtualizarSelecao: () -> Unit,
    aoSalvar: () -> Unit,
    aoDispensarErro: () -> Unit,
    aoVoltar: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        BarraDoAtendimento(
            titulo = stringResource(R.string.atendimento_correcao_titulo),
            aoVoltar = aoVoltar,
        )
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(Modifier.height(2.dp))
            Text(
                text = stringResource(R.string.atendimento_correcao_diagnostico, dados.diagnostico),
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium,
            )
            OutlinedTextField(
                value = descricao,
                onValueChange = aoAlterarDescricao,
                label = { Text(stringResource(R.string.atendimento_correcao_descricao)) },
                minLines = 3,
                modifier = Modifier.fillMaxWidth(),
                isError = campoInvalido == CampoInvalidoDaCorrecao.DESCRICAO,
            )
            if (campoInvalido == CampoInvalidoDaCorrecao.DESCRICAO) {
                Text(
                    text = stringResource(R.string.atendimento_correcao_erro_descricao),
                    color = MaterialTheme.colorScheme.error,
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            if (dados.motivo == MotivoAtendimento.POS_VENDA ||
                dados.motivo == MotivoAtendimento.DIGITAL_FARMING
            ) {
                Text(
                    text = stringResource(R.string.atendimento_correcao_problemas),
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                )
                val estadoDoCatalogo = catalogo.estado(dados.motivo)
                val faltaProblema = campoInvalido == CampoInvalidoDaCorrecao.PROBLEMAS
                // O aviso de seleção desatualizada vem antes de tudo: com o motivo sem categorias (Vazio) a seleção antiga
                // está escondida, e o botão é a única saída. O erro de salvar só aparece junto dele.
                val podeAvisar = estadoDoCatalogo == EstadoDoCatalogoNaTela.Disponivel ||
                    estadoDoCatalogo == EstadoDoCatalogoNaTela.Vazio
                if (precisaDeRevisao && podeAvisar) {
                    AvisoDeCatalogoAlterado(
                        comErro = campoInvalido == CampoInvalidoDaCorrecao.CATALOGO_ALTERADO,
                        aoAtualizar = aoAtualizarSelecao,
                    )
                }
                AvisoDoCatalogoDeProblemas(estado = estadoDoCatalogo, comErro = faltaProblema)
                catalogo.categorias(dados.motivo).forEach { categoria ->
                    Text(text = categoria.nome, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                    // Categoria que ganhou subitens e continua só marcada: o par antigo não aparece nos chips, então o
                    // texto de subitem obrigatório diz à pessoa onde agir.
                    if (categoria.id in categoriasPendentes) {
                        Text(
                            text = stringResource(R.string.atendimento_abrir_erro_subitem),
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        if (categoria.subcategorias.isEmpty()) {
                            val problema = ProblemaDaSolicitacao(categoria.id, null)
                            FilterChip(
                                selected = problema in problemas,
                                onClick = { aoAlternarProblema(problema) },
                                label = { Text(categoria.nome) },
                            )
                        } else {
                            categoria.subcategorias.forEach { subcategoria ->
                                ChipDeProblema(categoria.id, subcategoria, problemas, aoAlternarProblema)
                            }
                        }
                    }
                }
                // Mesmo texto da abertura para o limite de problemas por atendimento.
                if (campoInvalido == CampoInvalidoDaCorrecao.PROBLEMAS_DEMAIS) {
                    Text(
                        text = stringResource(R.string.atendimento_abrir_erro_problemas_muito_longo, LIMITE_DE_PROBLEMAS),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                // Fora do Disponivel quem explica a falta é o aviso acima: não há problema na tela para selecionar.
                if (faltaProblema && estadoDoCatalogo == EstadoDoCatalogoNaTela.Disponivel) {
                    Text(
                        text = stringResource(R.string.atendimento_correcao_erro_problemas),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            if (erro != null) {
                AvisoDeErro(erro = erro, aoDispensar = aoDispensarErro)
            }
            Button(
                onClick = aoSalvar,
                enabled = !salvando,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.atendimento_correcao_salvar))
            }
            Spacer(Modifier.height(12.dp))
        }
    }
}

@Composable
private fun ChipDeProblema(
    idCategoria: Int,
    subcategoria: SubcategoriaDeProblema,
    problemas: Set<ProblemaDaSolicitacao>,
    aoAlternarProblema: (ProblemaDaSolicitacao) -> Unit,
) {
    val problema = ProblemaDaSolicitacao(idCategoria, subcategoria.id)
    FilterChip(
        selected = problema in problemas,
        onClick = { aoAlternarProblema(problema) },
        label = { Text(subcategoria.descricao) },
    )
}
