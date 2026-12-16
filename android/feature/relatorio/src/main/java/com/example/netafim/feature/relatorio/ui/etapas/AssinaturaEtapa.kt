package com.example.netafim.feature.relatorio.ui.etapas

import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import com.example.netafim.feature.relatorio.model.AssinaturaRegistro
import java.io.File

@Composable
fun AssinaturaEtapa(
    assinaturaEspecialista: AssinaturaRegistro,
    assinaturaCliente: AssinaturaRegistro,
    // Nome do usuário logado, que preenche a assinatura do especialista.
    nomeEspecialista: String,
    podeAssinarComoEspecialista: Boolean,
    // Verdadeiro enquanto o usuário logado ainda não chegou: mostra carregando, e não o aviso.
    carregandoEspecialista: Boolean,
    // Mostrado quando quem está logado não pode assinar como especialista.
    avisoEspecialistaBloqueado: String,
    // nomeAssinante: nome digitado de quem assinou, gravado em nome_assinante (linha 662 do banco).
    onExportarAssinaturaEspecialista: (
        tracos: List<List<Pair<Float, Float>>>,
        larguraCanvas: Float,
        alturaCanvas: Float,
        nomeAssinante: String
    ) -> Unit,
    onLimparAssinaturaEspecialista: () -> Unit,
    onExportarAssinaturaCliente: (
        tracos: List<List<Pair<Float, Float>>>,
        larguraCanvas: Float,
        alturaCanvas: Float,
        nomeAssinante: String
    ) -> Unit,
    onLimparAssinaturaCliente: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.fillMaxWidth().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp)
    ) {
        BlocoAssinaturaIndependente(
            titulo = "Assinatura do Especialista",
            registro = assinaturaEspecialista,
            nomeFixo = nomeEspecialista,
            habilitado = podeAssinarComoEspecialista && !carregandoEspecialista,
            carregando = carregandoEspecialista,
            avisoDesabilitado = avisoEspecialistaBloqueado,
            onConfirmarTracos = onExportarAssinaturaEspecialista,
            onLimpar = onLimparAssinaturaEspecialista
        )

        BlocoAssinaturaIndependente(
            titulo = "Assinatura do Cliente",
            registro = assinaturaCliente,
            onConfirmarTracos = onExportarAssinaturaCliente,
            onLimpar = onLimparAssinaturaCliente
        )
    }
}

@Composable
private fun BlocoAssinaturaIndependente(
    titulo: String,
    registro: AssinaturaRegistro,
    onConfirmarTracos: (List<List<Pair<Float, Float>>>, Float, Float, String) -> Unit,
    onLimpar: () -> Unit,
    // Quando informado, o nome vem pronto e não pode ser editado.
    nomeFixo: String? = null,
    habilitado: Boolean = true,
    // Enquanto carrega, o bloco fica desabilitado sem mostrar o aviso de bloqueio.
    carregando: Boolean = false,
    avisoDesabilitado: String = ""
) {
    // Nome de quem assina, digitado à mão quando não há nome fixo. Começa com o nome
    // já gravado no registro e é reiniciado junto com os traços quando a assinatura muda.
    var nome by remember(registro.caminhoImagemLocal, registro.confirmada) {
        mutableStateOf(registro.nomeAssinante)
    }
    val tracos = remember(registro.caminhoImagemLocal, registro.confirmada) {
        mutableStateListOf<List<Pair<Float, Float>>>()
    }
    var tracoAtual by remember(registro.caminhoImagemLocal, registro.confirmada) {
        mutableStateOf<List<Pair<Float, Float>>>(emptyList())
    }
    // Assinatura já confirmada mostra o nome gravado nela, e não o de quem está olhando.
    val nomeExibido = when {
        nomeFixo == null -> nome
        registro.confirmada -> registro.nomeAssinante
        else -> nomeFixo
    }
    var larguraCanvas by remember { mutableFloatStateOf(1f) }
    var alturaCanvas by remember { mutableFloatStateOf(1f) }

    val bitmapSalvo = remember(registro.caminhoImagemLocal) {
        val caminho = registro.caminhoImagemLocal
        if (!caminho.isNullOrBlank()) {
            val file = File(caminho)
            if (file.exists() && file.length() > 0L) {
                BitmapFactory.decodeFile(caminho)?.asImageBitmap()
            } else null
        } else null
    }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(text = titulo, style = MaterialTheme.typography.titleSmall)

        if (carregando) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                Text(text = "Carregando usuário...", style = MaterialTheme.typography.bodyMedium)
            }
        } else if (!habilitado) {
            Text(
                text = avisoDesabilitado,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyMedium
            )
        }

        // O banco exige o nome de quem assina (nome_assinante, linha 662). Depois de
        // confirmada, a assinatura fica travada: para mudar o nome, é preciso limpar e assinar de novo.
        OutlinedTextField(
            value = nomeExibido,
            onValueChange = { nome = it },
            label = { Text("Nome de quem assina") },
            readOnly = registro.confirmada || nomeFixo != null,
            singleLine = true,
            modifier = Modifier.fillMaxWidth()
        )

        if (bitmapSalvo != null && registro.confirmada) {
            Image(
                bitmap = bitmapSalvo,
                contentDescription = "$titulo confirmada",
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                    .background(Color.White, RoundedCornerShape(8.dp))
            )
        } else {
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(140.dp)
                    .border(1.dp, MaterialTheme.colorScheme.outline, RoundedCornerShape(8.dp))
                    .background(Color.White, RoundedCornerShape(8.dp))
                    .onSizeChanged { size ->
                        larguraCanvas = size.width.toFloat().coerceAtLeast(1f)
                        alturaCanvas = size.height.toFloat().coerceAtLeast(1f)
                    }
                    .pointerInput(titulo, habilitado) {
                        if (!habilitado) return@pointerInput
                        detectDragGestures(
                            onDragStart = { offset ->
                                tracoAtual = listOf(offset.x to offset.y)
                            },
                            onDrag = { change, _ ->
                                change.consume()
                                tracoAtual = tracoAtual + (change.position.x to change.position.y)
                            },
                            onDragEnd = {
                                if (tracoAtual.isNotEmpty()) {
                                    tracos.add(tracoAtual)
                                    tracoAtual = emptyList()
                                }
                            },
                            onDragCancel = {
                                tracoAtual = emptyList()
                            }
                        )
                    }
            ) {
                val todosTracos = tracos + listOfNotNull(tracoAtual.takeIf { it.isNotEmpty() })
                todosTracos.forEach { pontos ->
                    if (pontos.isNotEmpty()) {
                        val path = Path()
                        pontos.forEachIndexed { idx, (x, y) ->
                            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        drawPath(
                            path = path,
                            color = Color.Black,
                            style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                        )
                    }
                }
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            // Só dá para confirmar com o nome preenchido; o nome segue sem espaços nas pontas.
            Button(
                onClick = {
                    val listaCompleta = tracos.toList() + listOfNotNull(tracoAtual.takeIf { it.isNotEmpty() })
                    onConfirmarTracos(listaCompleta, larguraCanvas, alturaCanvas, nomeExibido.trim())
                },
                enabled = habilitado && nomeExibido.isNotBlank()
            ) {
                Text("Confirmar assinatura")
            }
            // Limpar apaga os traços e o nome digitado, além do registro no ViewModel.
            OutlinedButton(
                onClick = {
                    tracos.clear()
                    tracoAtual = emptyList()
                    nome = ""
                    onLimpar()
                },
                enabled = habilitado
            ) {
                Text("Limpar")
            }
        }
    }
}