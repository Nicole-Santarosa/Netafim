package com.example.netafim.ui

import androidx.navigation.NavHostController
import com.example.netafim.core.modelo.Atendimento
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.StatusAtendimento
import com.example.netafim.feature.relatorio.ui.rotaRelatorio
import java.time.Clock
import java.time.LocalDate

/** Dados que a rota do relatório recebe, tirados do atendimento real. */
internal data class DadosDaRotaDoRelatorio(
    val idAtendimento: String,
    val numeroOs: String,
    val dataConclusao: String,
    val motivoCodigo: String,
    // Nulo quando o atendimento não tem técnico atribuído.
    val idTecnicoResponsavel: Int?,
)

/**
 * O técnico preenche o relatório com o atendimento em andamento. Motivo que esta versão do app
 * não conhece não abre o relatório: não dá para saber quais campos ele exige.
 */
internal fun podePreencherRelatorio(atendimento: Atendimento): Boolean =
    atendimento.item.status == StatusAtendimento.EM_ATENDIMENTO &&
        atendimento.item.motivo != MotivoAtendimento.DESCONHECIDO

/**
 * Monta os dados da rota a partir do atendimento. A data de conclusão é a do atendimento, se
 * ele já tiver uma; senão, o dia de hoje, que é quando o relatório é preenchido. Atendimento
 * criado offline ainda não tem protocolo: a OS fica vazia até o servidor gerar.
 */
internal fun dadosDaRotaDoRelatorio(
    atendimento: Atendimento,
    relogio: Clock = Clock.systemDefaultZone(),
): DadosDaRotaDoRelatorio? {
    if (!podePreencherRelatorio(atendimento)) return null
    val item = atendimento.item
    val data = atendimento.dataConclusao?.atZone(relogio.zone)?.toLocalDate() ?: LocalDate.now(relogio)
    return DadosDaRotaDoRelatorio(
        idAtendimento = item.id,
        numeroOs = item.protocolo.orEmpty(),
        dataConclusao = data.toString(),
        motivoCodigo = item.motivo.codigo,
        idTecnicoResponsavel = item.idTecnicoResponsavel,
    )
}

/**
 * Abre o relatório do atendimento. É o que o botão "Preencher relatório" do detalhe do técnico
 * chama. Fora das condições de [podePreencherRelatorio], não faz nada.
 */
internal fun NavHostController.abrirRelatorio(atendimento: Atendimento) {
    val dados = dadosDaRotaDoRelatorio(atendimento) ?: return
    navigate(
        rotaRelatorio(
            idAtendimento = dados.idAtendimento,
            numeroOs = dados.numeroOs,
            dataConclusao = dados.dataConclusao,
            motivoCodigo = dados.motivoCodigo,
            idTecnicoResponsavel = dados.idTecnicoResponsavel,
        )
    ) { launchSingleTop = true }
}
