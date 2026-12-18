package com.example.netafim.feature.relatorio.ui

import android.net.Uri
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.example.netafim.feature.relatorio.data.FonteTiposTreinamento
import com.example.netafim.feature.relatorio.data.RelatorioRepositorio
import com.example.netafim.feature.relatorio.data.RelatorioRepositorioImpl

// Padrão da rota do relatório. Os quatro dados do atendimento viajam como argumentos
// de query, todos texto e com valor padrão vazio, então nenhum deles chega nulo.
private const val PADRAO_ROTA_RELATORIO =
    "$ROTA_RELATORIO_TECNICO?idAtendimento={idAtendimento}&numeroOs={numeroOs}" +
        "&dataConclusao={dataConclusao}&motivoCodigo={motivoCodigo}"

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
): String =
    "$ROTA_RELATORIO_TECNICO?idAtendimento=${Uri.encode(idAtendimento)}" +
        "&numeroOs=${Uri.encode(numeroOs)}" +
        "&dataConclusao=${Uri.encode(dataConclusao)}" +
        "&motivoCodigo=${Uri.encode(motivoCodigo)}"

// Fábrica que cria o ViewModel do relatório com o repositório entregue pelo :app. O padrão é
// provisório: ele falha de forma explícita (não finge que salvou) até a persistência local
// (Room) ser ligada.
private fun fabricaRelatorio(repositorio: () -> RelatorioRepositorio) = viewModelFactory {
    initializer { RelatorioViewModel(repositorio()) }
}

/**
 * Registra a tela do relatório no grafo de navegação. Lê os quatro argumentos da rota
 * e os repassa para a [RelatorioRota], que inicia o relatório com eles.
 *
 * Recebe também a fonte do catálogo oficial de tipos de treinamento (GET
 * /api/v1/tipos-treinamento, com cópia no aparelho). Sem fonte, o catálogo fica indisponível e
 * o relatório de treinamento não avança.
 *
 * [repositorio] é a persistência local do relatório (Room); [tiposTreinamentoDaAbertura] devolve
 * os ids dos tipos solicitados na abertura do atendimento, que entram como ponto de partida.
 * Enquanto o :app não entrega os dois, valem o repositório provisório e nenhum tipo da abertura.
 *
 * Observação: o repositório usado aqui é provisório e retorna erro explícito até a
 * Pessoa 4 integrar o Room.
 */
fun NavGraphBuilder.telaRelatorio(
    fonteTiposTreinamento: FonteTiposTreinamento? = null,
    repositorio: () -> RelatorioRepositorio = { RelatorioRepositorioImpl() },
    tiposTreinamentoDaAbertura: suspend (idAtendimento: String) -> List<Int> = { emptyList() },
) {
    composable(
        route = PADRAO_ROTA_RELATORIO,
        arguments = listOf(
            navArgument("idAtendimento") { type = NavType.StringType; defaultValue = "" },
            navArgument("numeroOs") { type = NavType.StringType; defaultValue = "" },
            navArgument("dataConclusao") { type = NavType.StringType; defaultValue = "" },
            navArgument("motivoCodigo") { type = NavType.StringType; defaultValue = "" },
        ),
    ) { entrada ->
        val argumentos = entrada.arguments
        RelatorioRota(
            viewModel = viewModel(factory = fabricaRelatorio(repositorio)),
            idAtendimento = argumentos?.getString("idAtendimento").orEmpty(),
            numeroOs = argumentos?.getString("numeroOs").orEmpty(),
            dataConclusao = argumentos?.getString("dataConclusao").orEmpty(),
            motivoCodigo = argumentos?.getString("motivoCodigo").orEmpty(),
            fonteTiposTreinamento = fonteTiposTreinamento,
            tiposTreinamentoDaAbertura = tiposTreinamentoDaAbertura,
        )
    }
}
