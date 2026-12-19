package com.example.netafim.feature.relatorio.ui

import android.net.Uri
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.example.netafim.feature.relatorio.data.RelatorioRepositorioImpl
import com.example.netafim.feature.relatorio.model.OpcaoTipoTreinamento
import com.example.netafim.feature.relatorio.model.UsuarioDoRelatorio

// Padrão da rota do relatório. Os dados do atendimento viajam como argumentos
// de query, todos texto e com valor padrão vazio, então nenhum deles chega nulo.
// No id do técnico, vazio significa atendimento sem técnico.
private const val PADRAO_ROTA_RELATORIO =
    "$ROTA_RELATORIO_TECNICO?idAtendimento={idAtendimento}&numeroOs={numeroOs}" +
        "&dataConclusao={dataConclusao}&motivoCodigo={motivoCodigo}" +
        "&idTecnicoResponsavel={idTecnicoResponsavel}"

/**
 * Monta a rota concreta do relatório para um atendimento. Cada valor é codificado com
 * [Uri.encode], assim espaços, barras e outros caracteres não quebram a rota, e quem
 * navega (o :app) não precisa conhecer o formato dela.
 */
fun rotaRelatorio(
    idAtendimento: String,
    numeroOs: String,
    dataConclusao: String,
    motivoCodigo: String,
    // Nulo quando o atendimento não tem técnico atribuído.
    idTecnicoResponsavel: Int? = null,
): String =
    "$ROTA_RELATORIO_TECNICO?idAtendimento=${Uri.encode(idAtendimento)}" +
        "&numeroOs=${Uri.encode(numeroOs)}" +
        "&dataConclusao=${Uri.encode(dataConclusao)}" +
        "&motivoCodigo=${Uri.encode(motivoCodigo)}" +
        "&idTecnicoResponsavel=${idTecnicoResponsavel?.toString().orEmpty()}"

// Fábrica que cria o ViewModel do relatório com o repositório atual. O repositório é
// provisório: ele falha de forma explícita (não finge que salvou) até a Pessoa 4
// integrar o Room.
private val fabricaRelatorio = viewModelFactory {
    initializer { RelatorioViewModel(RelatorioRepositorioImpl()) }
}

/**
 * Registra a tela do relatório no grafo de navegação. Lê os argumentos da rota
 * e os repassa para a [RelatorioRota], que inicia o relatório com eles.
 *
 * Recebe também a lista de tipos de treinamento, que virá da fonte oficial ainda a definir
 * (#57). Enquanto ela não for entregue o padrão é vazio, e o relatório de treinamento não
 * avança sem a lista.
 *
 * [usuarioLogado] diz quem está usando o app; só o especialista responsável assina como
 * especialista.
 *
 * Observação: o repositório usado aqui é provisório e retorna erro explícito até a
 * Pessoa 4 integrar o Room.
 */
fun NavGraphBuilder.telaRelatorio(
    opcoesTipoTreinamento: List<OpcaoTipoTreinamento> = emptyList(),
    usuarioLogado: () -> UsuarioDoRelatorio? = { null },
) {
    composable(
        route = PADRAO_ROTA_RELATORIO,
        arguments = listOf(
            navArgument("idAtendimento") { type = NavType.StringType; defaultValue = "" },
            navArgument("numeroOs") { type = NavType.StringType; defaultValue = "" },
            navArgument("dataConclusao") { type = NavType.StringType; defaultValue = "" },
            navArgument("motivoCodigo") { type = NavType.StringType; defaultValue = "" },
            navArgument("idTecnicoResponsavel") { type = NavType.StringType; defaultValue = "" },
        ),
    ) { entrada ->
        val argumentos = entrada.arguments
        RelatorioRota(
            viewModel = viewModel(factory = fabricaRelatorio),
            idAtendimento = argumentos?.getString("idAtendimento").orEmpty(),
            numeroOs = argumentos?.getString("numeroOs").orEmpty(),
            dataConclusao = argumentos?.getString("dataConclusao").orEmpty(),
            motivoCodigo = argumentos?.getString("motivoCodigo").orEmpty(),
            opcoesTipoTreinamento = opcoesTipoTreinamento,
            usuarioLogado = usuarioLogado(),
            // Vazio ou não numérico vira nulo (sem técnico), em vez de derrubar o app.
            idTecnicoResponsavel = argumentos?.getString("idTecnicoResponsavel")?.toIntOrNull(),
        )
    }
}
