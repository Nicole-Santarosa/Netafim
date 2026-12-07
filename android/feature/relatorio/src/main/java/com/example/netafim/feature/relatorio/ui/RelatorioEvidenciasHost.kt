package com.example.netafim.feature.relatorio.ui

import android.content.Context
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.FileProvider
import com.example.netafim.feature.relatorio.data.EvidenciaArmazenamentoLocal
import com.example.netafim.feature.relatorio.model.EtapaEvidencia
import com.example.netafim.feature.relatorio.model.EvidenciaItem
import com.example.netafim.feature.relatorio.model.OrigemCapturaEvidencia
import com.example.netafim.feature.relatorio.model.TipoEvidencia
import java.io.File
import java.util.UUID

internal data class CapturaPendente(
    val id: String,
    val etapa: EtapaEvidencia,
    val tipo: TipoEvidencia,
    val arquivoLocal: File,
    val mimeType: String
)

class RelatorioEvidenciasControlador internal constructor(
    private val context: Context,
    private val armazenamento: EvidenciaArmazenamentoLocal,
    private val viewModel: RelatorioViewModel,
    private val aoPrepararCaptura: (CapturaPendente, Uri) -> Unit
) {
    fun iniciarCapturaFoto(etapa: EtapaEvidencia) {
        try {
            val id = UUID.randomUUID().toString()
            val arquivo = File(armazenamento.diretorioEvidencias(), "foto_${etapa.codigoBanco}_$id.jpg")
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                arquivo
            )
            aoPrepararCaptura(
                CapturaPendente(
                    id = id,
                    etapa = etapa,
                    tipo = TipoEvidencia.FOTO,
                    arquivoLocal = arquivo,
                    mimeType = "image/jpeg"
                ),
                uri
            )
        } catch (e: Exception) {
            viewModel.registrarFalhaEvidenciaOuAssinatura(
                "Não foi possível preparar a captura de foto: ${e.message ?: "erro no FileProvider"}"
            )
        }
    }

    fun iniciarCapturaVideo(etapa: EtapaEvidencia) {
        try {
            val id = UUID.randomUUID().toString()
            val arquivo = File(armazenamento.diretorioEvidencias(), "video_${etapa.codigoBanco}_$id.mp4")
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                arquivo
            )
            aoPrepararCaptura(
                CapturaPendente(
                    id = id,
                    etapa = etapa,
                    tipo = TipoEvidencia.VIDEO,
                    arquivoLocal = arquivo,
                    mimeType = "video/mp4"
                ),
                uri
            )
        } catch (e: Exception) {
            viewModel.registrarFalhaEvidenciaOuAssinatura(
                "Não foi possível preparar a captura de vídeo: ${e.message ?: "erro no FileProvider"}"
            )
        }
    }
}

@Composable
fun rememberRelatorioEvidenciasControlador(
    viewModel: RelatorioViewModel
): RelatorioEvidenciasControlador {
    val context = LocalContext.current
    val armazenamento = remember(context) { EvidenciaArmazenamentoLocal(context) }
    var capturaPendente by remember { mutableStateOf<CapturaPendente?>(null) }

    val fotoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.TakePicture()
    ) { gravou ->
        val pendente = capturaPendente
        capturaPendente = null
        if (pendente == null) return@rememberLauncherForActivityResult

        if (gravou && pendente.arquivoLocal.exists() && pendente.arquivoLocal.length() > 0L) {
            viewModel.adicionarEvidencia(
                EvidenciaItem(
                    id = pendente.id,
                    etapa = pendente.etapa,
                    tipo = pendente.tipo,
                    origemCaptura = OrigemCapturaEvidencia.CAMERA_APP,
                    caminhoLocal = pendente.arquivoLocal.absolutePath,
                    nomeArquivo = pendente.arquivoLocal.name,
                    mimeType = pendente.mimeType,
                    tamanhoBytes = pendente.arquivoLocal.length(),
                    disponivel = true
                )
            )
        } else {
            if (pendente.arquivoLocal.exists() && pendente.arquivoLocal.length() == 0L) {
                pendente.arquivoLocal.delete()
            }
            viewModel.registrarFalhaEvidenciaOuAssinatura("Captura de foto cancelada ou sem arquivo válido.")
        }
    }

    val videoLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CaptureVideo()
    ) { gravou ->
        val pendente = capturaPendente
        capturaPendente = null
        if (pendente == null) return@rememberLauncherForActivityResult

        if (gravou && pendente.arquivoLocal.exists() && pendente.arquivoLocal.length() > 0L) {
            viewModel.adicionarEvidencia(
                EvidenciaItem(
                    id = pendente.id,
                    etapa = pendente.etapa,
                    tipo = pendente.tipo,
                    origemCaptura = OrigemCapturaEvidencia.CAMERA_APP,
                    caminhoLocal = pendente.arquivoLocal.absolutePath,
                    nomeArquivo = pendente.arquivoLocal.name,
                    mimeType = pendente.mimeType,
                    tamanhoBytes = pendente.arquivoLocal.length(),
                    disponivel = true
                )
            )
        } else {
            if (pendente.arquivoLocal.exists() && pendente.arquivoLocal.length() == 0L) {
                pendente.arquivoLocal.delete()
            }
            viewModel.registrarFalhaEvidenciaOuAssinatura("Captura de vídeo cancelada ou sem arquivo válido.")
        }
    }

    return remember(context, armazenamento, viewModel) {
        RelatorioEvidenciasControlador(
            context = context,
            armazenamento = armazenamento,
            viewModel = viewModel,
            aoPrepararCaptura = { pendente, uri ->
                capturaPendente = pendente
                when (pendente.tipo) {
                    TipoEvidencia.FOTO -> fotoLauncher.launch(uri)
                    TipoEvidencia.VIDEO -> videoLauncher.launch(uri)
                    TipoEvidencia.DOCUMENTO -> Unit
                }
            }
        )
    }
}

@Composable
fun rememberPdfAnexoLauncher(
    viewModel: RelatorioViewModel
): () -> Unit {
    val context = LocalContext.current
    val armazenamento = remember(context) { EvidenciaArmazenamentoLocal(context) }

    val pdfLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent()
    ) { uri: Uri? ->
        if (uri == null) {
            viewModel.registrarFalhaEvidenciaOuAssinatura("Seleção de PDF cancelada.")
            return@rememberLauncherForActivityResult
        }

        armazenamento.importarPdfParaArmazenamentoPrivado(uri)
            .onSuccess { arquivoCopiado ->
                viewModel.adicionarEvidencia(
                    EvidenciaItem(
                        id = UUID.randomUUID().toString(),
                        etapa = EtapaEvidencia.ANEXO_EXTRA,
                        tipo = TipoEvidencia.DOCUMENTO,
                        origemCaptura = OrigemCapturaEvidencia.ANEXO,
                        caminhoLocal = arquivoCopiado.absolutePath,
                        nomeArquivo = arquivoCopiado.name,
                        mimeType = "application/pdf",
                        tamanhoBytes = arquivoCopiado.length(),
                        disponivel = true
                    )
                )
            }
            .onFailure { erro ->
                viewModel.registrarFalhaEvidenciaOuAssinatura(
                    erro.message ?: "Falha ao importar o arquivo PDF."
                )
            }
    }

    return { pdfLauncher.launch("application/pdf") }
}