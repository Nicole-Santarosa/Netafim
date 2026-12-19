package com.example.netafim.feature.relatorio.ui.etapas

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.example.netafim.feature.relatorio.model.CatalogoMotivoCampoRelatorio
import com.example.netafim.feature.relatorio.model.EtapaEvidencia
import com.example.netafim.feature.relatorio.model.EvidenciaItem
import com.example.netafim.feature.relatorio.model.RelatorioRascunho
import com.example.netafim.feature.relatorio.model.TipoEvidencia

@Composable
fun PlanoAcaoEtapa(
    rascunho: RelatorioRascunho,
    onPlanoAcaoChange: (String) -> Unit,
    onConclusaoVisitaChange: (String) -> Unit,
    // Abrem a câmera do sistema para foto ou vídeo na etapa geral. Só são usados quando o
    // motivo exige evidência geral; nos outros motivos a seção nem aparece.
    onCapturarFotoGeral: () -> Unit,
    onCapturarVideoGeral: () -> Unit,
    onSelecionarPdfAnexo: () -> Unit,
    onRemoverEvidencia: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    // Fotos e vídeos do atendimento (etapa 'geral') e anexos em PDF (etapa 'anexo_extra')
    // ficam em listas separadas: só a primeira conta como evidência geral no banco
    // (fn_valida_finalizacao, linha 1817), e PDF só existe como anexo extra (ck_evid_documento).
    val evidenciasGerais = rascunho.evidencias.filter { it.etapa == EtapaEvidencia.GERAL }
    val anexosPdf = rascunho.evidencias.filter { it.etapa == EtapaEvidencia.ANEXO_EXTRA }
    // Sem motivo definido não há evidência geral a exigir; a seção simplesmente não aparece.
    val config = rascunho.motivo?.let { CatalogoMotivoCampoRelatorio.configuracaoPara(it) }
    val exigeEvidenciaGeral = config?.evidenciaGeralObrigatoria ?: false
    // Plano de ação só nos motivos em que o formulário da Netafim tem o campo (Digital Farming,
    // Entrega Técnica e Pós-venda). Sem motivo, a tela não esconde nada.
    val exibePlanoAcao = config?.exibePlanoAcao ?: true

    Column(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (exibePlanoAcao) {
            OutlinedTextField(
                value = rascunho.planoAcao,
                onValueChange = onPlanoAcaoChange,
                label = { Text("Plano de ação") },
                modifier = Modifier.fillMaxWidth()
            )
        }
        OutlinedTextField(
            value = rascunho.conclusaoVisita,
            onValueChange = onConclusaoVisitaChange,
            label = { Text("Conclusão sobre a visita") },
            modifier = Modifier.fillMaxWidth()
        )

        // Seção de fotos e vídeos do atendimento: aparece só em Programação de Feiras e
        // Treinamento, os motivos em que o seed de motivo_campo_relatorio exige
        // evidencia_geral (linhas 3485 e 3491). Mesmo padrão de botões das Constatações.
        if (exigeEvidenciaGeral) {
            Text(text = "Fotos e vídeos do atendimento (obrigatório)")
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(onClick = onCapturarFotoGeral) { Text("Foto (Câmera)") }
                OutlinedButton(onClick = onCapturarVideoGeral) { Text("Vídeo") }
            }
            ListaEvidenciasEtapa(itens = evidenciasGerais, onRemover = onRemoverEvidencia)
        }

        // Anexos em PDF continuam disponíveis em todos os motivos, mas são complemento:
        // não contam como foto ou vídeo do atendimento.
        Text(text = "Anexos em PDF (opcional). O PDF não substitui foto ou vídeo do atendimento.")
        OutlinedButton(onClick = onSelecionarPdfAnexo) {
            Text("Anexar PDF")
        }
        ListaEvidenciasEtapa(itens = anexosPdf, onRemover = onRemoverEvidencia)
    }
}

@Composable
internal fun ListaEvidenciasEtapa(
    itens: List<EvidenciaItem>,
    onRemover: (String) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // Contagem por tipo dentro da lista exibida, para numerar "Foto 1", "Foto 2", "Vídeo 1"...
        val contagemPorTipo = mutableMapOf<TipoEvidencia, Int>()
        itens.forEach { item ->
            val posicao = (contagemPorTipo[item.tipo] ?: 0) + 1
            contagemPorTipo[item.tipo] = posicao
            val rotulo = rotuloEvidencia(item.tipo, posicao)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                val textoItem = if (item.disponivel) rotulo else "$rotulo (indisponível)"
                Text(text = textoItem)
                OutlinedButton(onClick = { onRemover(item.id) }) {
                    Text("Remover")
                }
            }
        }
    }
}