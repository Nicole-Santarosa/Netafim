package com.example.netafim.feature.relatorio.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import com.example.netafim.feature.relatorio.data.EvidenciaArmazenamentoLocal
import com.example.netafim.feature.relatorio.data.FonteTiposTreinamento
import com.example.netafim.feature.relatorio.model.EstadoCatalogoTiposTreinamento
import com.example.netafim.feature.relatorio.model.EtapaEvidencia
import com.example.netafim.feature.relatorio.model.EtapaRelatorio
import com.example.netafim.feature.relatorio.model.UsuarioDoRelatorio
import com.example.netafim.feature.relatorio.model.tituloDaEtapa
import com.example.netafim.feature.relatorio.ui.etapas.AssinaturaEtapa
import com.example.netafim.feature.relatorio.ui.etapas.AtividadesEtapa
import com.example.netafim.feature.relatorio.ui.etapas.ConstatacoesEtapa
import com.example.netafim.feature.relatorio.ui.etapas.PlanoAcaoEtapa

const val ROTA_RELATORIO_TECNICO = "relatorio_tecnico"

@Composable
fun RelatorioRota(
    viewModel: RelatorioViewModel,
    modifier: Modifier = Modifier,
    idRelatorio: String = "",
    idAtendimento: String = "",
    numeroOs: String = "",
    dataConclusao: String = "",
    motivoCodigo: String = "",
    // Catálogo oficial de tipos de treinamento, entregue por quem usa o módulo; o módulo não
    // define nenhum tipo nem id. Sem fonte, o catálogo fica indisponível.
    fonteTiposTreinamento: FonteTiposTreinamento? = null,
    // Ids dos tipos solicitados na abertura do atendimento (ponto de partida do relatório).
    tiposTreinamentoDaAbertura: suspend (idAtendimento: String) -> List<Int> = { emptyList() },
    usuarioLogado: UsuarioDoRelatorio? = null,
    // Técnico atribuído ao atendimento; nulo quando não há nenhum.
    idTecnicoResponsavel: Int? = null
) {
    LaunchedEffect(usuarioLogado, idTecnicoResponsavel) {
        viewModel.definirUsuario(usuarioLogado, idTecnicoResponsavel)
    }

    // Repassa o catálogo ao ViewModel sempre que ele mudar.
    LaunchedEffect(fonteTiposTreinamento) {
        if (fonteTiposTreinamento == null) {
            viewModel.definirCatalogoTiposTreinamento(EstadoCatalogoTiposTreinamento.Indisponivel)
        } else {
            fonteTiposTreinamento.estado.collect { viewModel.definirCatalogoTiposTreinamento(it) }
        }
    }
    // Ao abrir a tela, tenta trazer a versão mais nova do servidor. Sem rede, vale a cópia
    // guardada no aparelho.
    LaunchedEffect(fonteTiposTreinamento) {
        fonteTiposTreinamento?.atualizar()
    }

    LaunchedEffect(idRelatorio, idAtendimento, numeroOs, dataConclusao, motivoCodigo) {
        if (
            idRelatorio.isNotBlank() ||
            idAtendimento.isNotBlank() ||
            numeroOs.isNotBlank() ||
            dataConclusao.isNotBlank() ||
            motivoCodigo.isNotBlank()
        ) {
            viewModel.iniciarRelatorio(
                idRelatorio = idRelatorio,
                idAtendimento = idAtendimento,
                numeroOs = numeroOs,
                dataConclusao = dataConclusao,
                motivoCodigo = motivoCodigo
            )
            if (idAtendimento.isNotBlank()) {
                // Traz o rascunho gravado no aparelho, se houver (app fechado no meio do
                // preenchimento). Depois, os tipos da abertura entram só se não houver rascunho
                // gravado: com um rascunho recuperado, mesmo de seleção vazia, vale o que a
                // pessoa deixou.
                // Se a leitura falhar, o ViewModel bloqueia o salvamento automático (para não
                // apagar um rascunho que existe e não pôde ser lido) e não aplica os tipos da
                // abertura; a tela segue com o aviso visível.
                viewModel.carregarRascunhoExistente(idAtendimento).join()
                viewModel.definirTiposDaAbertura(tiposTreinamentoDaAbertura(idAtendimento))
            }
        }
    }

    // App em segundo plano (ou fechado): grava o rascunho como está.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) { viewModel.salvarRascunho() }

    val context = LocalContext.current
    val armazenamento = remember(context) { EvidenciaArmazenamentoLocal(context) }
    val evidenciasControlador = rememberRelatorioEvidenciasControlador(viewModel = viewModel)
    val abrirSeletorPdf = rememberPdfAnexoLauncher(viewModel = viewModel)

    RelatorioRota(
        viewModel = viewModel,
        onCapturarFotoConstatacao = {
            evidenciasControlador.iniciarCapturaFoto(EtapaEvidencia.CONSTATACAO)
        },
        onCapturarVideoConstatacao = {
            evidenciasControlador.iniciarCapturaVideo(EtapaEvidencia.CONSTATACAO)
        },
        onCapturarFotoAtividade = {
            evidenciasControlador.iniciarCapturaFoto(EtapaEvidencia.ATIVIDADE)
        },
        onCapturarVideoAtividade = {
            evidenciasControlador.iniciarCapturaVideo(EtapaEvidencia.ATIVIDADE)
        },
        // Foto e vídeo do atendimento (etapa 'geral' no banco). Usa o mesmo controlador das
        // outras etapas, só mudando a etapa; é o que cumpre evidencia_geral em Programação de
        // Feiras e Treinamento (fn_valida_finalizacao, linhas 1815 a 1818).
        onCapturarFotoGeral = {
            evidenciasControlador.iniciarCapturaFoto(EtapaEvidencia.GERAL)
        },
        onCapturarVideoGeral = {
            evidenciasControlador.iniciarCapturaVideo(EtapaEvidencia.GERAL)
        },
        onSelecionarPdfAnexo = abrirSeletorPdf,
        // O nome digitado na tela de assinatura chega junto com os traços e segue para o
        // ViewModel, que grava em nome_assinante (NOT NULL no banco, linha 662).
        onExportarAssinaturaEspecialista = { tracos, largura, altura, nome ->
            armazenamento.exportarAssinaturaPngProporcional(tracos, largura, altura, "especialista")
                .onSuccess { caminho -> viewModel.confirmarAssinaturaEspecialista(caminho, nome) }
                .onFailure { erro ->
                    viewModel.registrarFalhaEvidenciaOuAssinatura(
                        erro.message ?: "Falha ao exportar assinatura do especialista."
                    )
                }
        },
        onExportarAssinaturaCliente = { tracos, largura, altura, nome ->
            armazenamento.exportarAssinaturaPngProporcional(tracos, largura, altura, "cliente")
                .onSuccess { caminho -> viewModel.confirmarAssinaturaCliente(caminho, nome) }
                .onFailure { erro ->
                    viewModel.registrarFalhaEvidenciaOuAssinatura(
                        erro.message ?: "Falha ao exportar assinatura do cliente."
                    )
                }
        },
        modifier = modifier
    )
}

@Composable
fun RelatorioRota(
    viewModel: RelatorioViewModel,
    onCapturarFotoConstatacao: () -> Unit,
    onCapturarVideoConstatacao: () -> Unit,
    onCapturarFotoAtividade: () -> Unit,
    onCapturarVideoAtividade: () -> Unit,
    // Captura de foto e vídeo na etapa geral; a tela de Plano de Ação só usa nos motivos
    // em que o catálogo exige evidência geral.
    onCapturarFotoGeral: () -> Unit,
    onCapturarVideoGeral: () -> Unit,
    onSelecionarPdfAnexo: () -> Unit,
    // Traços da assinatura, largura e altura do quadro e o nome de quem assinou.
    onExportarAssinaturaEspecialista: (List<List<Pair<Float, Float>>>, Float, Float, String) -> Unit,
    onExportarAssinaturaCliente: (List<List<Pair<Float, Float>>>, Float, Float, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.uiState.collectAsState()
    val rascunho = state.rascunho

    // Herda o tema do app. O fundo vem do tema, e o conteúdo respeita as barras do sistema e o
    // teclado para que o cabeçalho e os botões nunca fiquem escondidos embaixo delas.
    Surface(
        modifier = Modifier.fillMaxSize(),
        color = MaterialTheme.colorScheme.background
    ) {
        Column(
            modifier = modifier.fillMaxSize().safeDrawingPadding().padding(16.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            // As etapas ocupam o espaço que sobra e rolam; os botões abaixo ficam fixos no rodapé.
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                // Numeração e título seguem as etapas do motivo: Treinamento, por exemplo, tem três.
                Text(
                    text = "Etapa ${state.etapas.indexOf(state.etapaAtual) + 1}/${state.etapas.size}: " +
                        tituloDaEtapa(state.etapaAtual, rascunho.motivo),
                    style = MaterialTheme.typography.titleMedium
                )

                // O erro do motivo vem primeiro. Se não há motivo e nenhum erro foi registrado
                // (a rota abriu com argumentos vazios), mostra o aviso padrão.
                val erroMotivoExibido = state.erroMotivo
                    ?: RelatorioViewModel.MENSAGEM_MOTIVO_NAO_INFORMADO.takeIf { rascunho.motivo == null }
                erroMotivoExibido?.let { erro ->
                    Text(
                        text = erro,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                // Evita repetir a mesma frase quando a mensagem geral é a do próprio motivo.
                state.mensagemErro?.takeIf { it != erroMotivoExibido }?.let { erro ->
                    Text(
                        text = erro,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                state.mensagemAviso?.let { aviso ->
                    Text(
                        text = aviso,
                        color = MaterialTheme.colorScheme.tertiary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                if (state.salvoComSucesso) {
                    Text(
                        text = "Fluxo do relatório validado.",
                        color = MaterialTheme.colorScheme.primary,
                        style = MaterialTheme.typography.bodyMedium
                    )
                }

                when (state.etapaAtual) {
                    EtapaRelatorio.CONSTATACOES -> ConstatacoesEtapa(
                        rascunho = rascunho,
                        onTipoAtendimentoChange = viewModel::atualizarTipoAtendimento,
                        onDescricaoConstatacoesChange = viewModel::atualizarDescricaoConstatacoes,
                        catalogoTiposTreinamento = state.catalogoTiposTreinamento,
                        onTipoTreinamentoChange = viewModel::alternarTipoTreinamento,
                        onConfirmarTiposTreinamento = viewModel::confirmarTiposTreinamento,
                        onLocalTreinamentoChange = viewModel::atualizarLocalTreinamento,
                        onQtdPessoasTreinadasChange = viewModel::atualizarQtdPessoasTreinadas,
                        onCapturarFotoConstatacao = onCapturarFotoConstatacao,
                        onCapturarVideoConstatacao = onCapturarVideoConstatacao,
                        onRemoverEvidencia = viewModel::removerEvidencia
                    )

                    EtapaRelatorio.ATIVIDADES -> AtividadesEtapa(
                        rascunho = rascunho,
                        onAtividadesExecutadasChange = viewModel::atualizarAtividadesExecutadas,
                        onCapturarFotoAtividade = onCapturarFotoAtividade,
                        onCapturarVideoAtividade = onCapturarVideoAtividade,
                        onRemoverEvidencia = viewModel::removerEvidencia
                    )

                    EtapaRelatorio.PLANO_ACAO -> PlanoAcaoEtapa(
                        rascunho = rascunho,
                        onPlanoAcaoChange = viewModel::atualizarPlanoAcao,
                        onConclusaoVisitaChange = viewModel::atualizarConclusaoVisita,
                        onCapturarFotoGeral = onCapturarFotoGeral,
                        onCapturarVideoGeral = onCapturarVideoGeral,
                        onSelecionarPdfAnexo = onSelecionarPdfAnexo,
                        onRemoverEvidencia = viewModel::removerEvidencia
                    )

                    EtapaRelatorio.ASSINATURA -> AssinaturaEtapa(
                        assinaturaEspecialista = rascunho.assinaturaEspecialista,
                        assinaturaCliente = rascunho.assinaturaCliente,
                        nomeEspecialista = state.usuarioLogado?.nome.orEmpty(),
                        podeAssinarComoEspecialista = state.podeAssinarComoEspecialista,
                        carregandoEspecialista = !state.usuarioDefinido,
                        avisoEspecialistaBloqueado = RelatorioViewModel.avisoDeBloqueioDoEspecialista(state),
                        onExportarAssinaturaEspecialista = onExportarAssinaturaEspecialista,
                        onLimparAssinaturaEspecialista = viewModel::limparAssinaturaEspecialista,
                        onExportarAssinaturaCliente = onExportarAssinaturaCliente,
                        onLimparAssinaturaCliente = viewModel::limparAssinaturaCliente
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (state.etapas.indexOf(state.etapaAtual) > 0) {
                    OutlinedButton(
                        onClick = viewModel::voltarEtapa,
                        enabled = !state.salvando
                    ) {
                        Text("Voltar")
                    }
                }

                if (state.etapaAtual != EtapaRelatorio.ASSINATURA) {
                    Button(
                        onClick = { viewModel.avancarEtapa() },
                        enabled = !state.salvando
                    ) {
                        Text("Avançar")
                    }
                } else if (state.salvando) {
                    CircularProgressIndicator()
                } else {
                    Button(
                        onClick = viewModel::salvarRelatorio,
                        enabled = !state.salvando
                    ) {
                        Text("Salvar relatório")
                    }
                }
            }
        }
    }
}