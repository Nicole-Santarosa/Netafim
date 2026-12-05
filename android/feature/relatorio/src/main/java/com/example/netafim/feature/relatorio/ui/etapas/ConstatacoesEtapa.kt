package com.example.netafim.feature.relatorio.ui.etapas

import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.example.netafim.feature.relatorio.model.EtapaEvidencia
import com.example.netafim.feature.relatorio.model.MotivoAtendimento
import com.example.netafim.feature.relatorio.model.OpcaoTipoTreinamento
import com.example.netafim.feature.relatorio.model.RelatorioRascunho
import com.example.netafim.feature.relatorio.model.TipoAtendimento

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ConstatacoesEtapa(
    rascunho: RelatorioRascunho,
    onTipoAtendimentoChange: (TipoAtendimento) -> Unit,
    onDescricaoConstatacoesChange: (String) -> Unit,
    opcoesTipoTreinamento: List<OpcaoTipoTreinamento>,
    onTipoTreinamentoChange: (Int) -> Unit,
    onLocalTreinamentoChange: (String) -> Unit,
    onQtdPessoasTreinadasChange: (String) -> Unit,
    onCapturarFotoConstatacao: () -> Unit,
    onCapturarVideoConstatacao: () -> Unit,
    onRemoverEvidencia: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val evidenciasEtapa = rascunho.evidencias.filter { it.etapa == EtapaEvidencia.CONSTATACAO }
    val motivo = rascunho.motivo

    Column(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        // Sem motivo definido a tela não mostra nenhum campo que dependa dele; o erro
        // correspondente aparece no topo da rota.
        if (motivo == null) return@Column

        Text(text = "Motivo: ${motivo.titulo}")

        if (motivo == MotivoAtendimento.DIGITAL_FARMING || motivo == MotivoAtendimento.DUVIDAS) {
            // Seleção controlada: só existem as duas opções aceitas pelo banco, então não
            // há como digitar um valor inválido.
            Text(text = "Tipo do atendimento")
            Column(modifier = Modifier.selectableGroup()) {
                TipoAtendimento.entries.forEach { opcao ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .selectable(
                                selected = rascunho.tipoAtendimento == opcao,
                                onClick = { onTipoAtendimentoChange(opcao) },
                                role = Role.RadioButton
                            )
                            .padding(vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // O clique é tratado pela linha inteira, por isso o botão em si não
                        // recebe onClick.
                        RadioButton(selected = rascunho.tipoAtendimento == opcao, onClick = null)
                        Text(text = opcao.titulo, modifier = Modifier.padding(start = 8.dp))
                    }
                }
            }
        }

        if (motivo == MotivoAtendimento.TREINAMENTO) {
            // Seleção múltipla: cada tipo recebido de fora vira um chip que liga e desliga.
            // Se a lista não chegou, avisa em vez de mostrar chips vazios.
            Text(text = "Tipos de treinamento")
            if (opcoesTipoTreinamento.isEmpty()) {
                Text(text = "Lista de tipos de treinamento indisponível no momento.")
            } else {
                FlowRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    opcoesTipoTreinamento.forEach { opcao ->
                        FilterChip(
                            selected = opcao.id in rascunho.tiposTreinamentoIds,
                            onClick = { onTipoTreinamentoChange(opcao.id) },
                            label = { Text(opcao.nome) }
                        )
                    }
                }
            }
            OutlinedTextField(
                value = rascunho.localTreinamento,
                onValueChange = onLocalTreinamentoChange,
                label = { Text("Local do Treinamento") },
                modifier = Modifier.fillMaxWidth()
            )
            OutlinedTextField(
                value = rascunho.qtdPessoasTreinadas,
                onValueChange = onQtdPessoasTreinadasChange,
                label = { Text("Número de pessoas treinadas") },
                modifier = Modifier.fillMaxWidth()
            )
        }

        if (motivo != MotivoAtendimento.ENTREGA_TECNICA && motivo != MotivoAtendimento.PROGRAMACAO_FEIRAS) {
            OutlinedTextField(
                value = rascunho.descricaoConstatacoes,
                onValueChange = onDescricaoConstatacoesChange,
                label = { Text("Principais constatações") },
                modifier = Modifier.fillMaxWidth()
            )

            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onCapturarFotoConstatacao) { Text("Foto (Câmera)") }
                OutlinedButton(onClick = onCapturarVideoConstatacao) { Text("Vídeo") }
            }
        }

        ListaEvidenciasEtapa(itens = evidenciasEtapa, onRemover = onRemoverEvidencia)
    }
}