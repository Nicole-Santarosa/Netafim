package com.example.netafim.atendimentos

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.example.netafim.BuildConfig
import com.example.netafim.acesso.AcessoGrafo
import com.example.netafim.acesso.dominio.Sessao
import com.example.netafim.atendimento.ui.abrir.AbrirAtendimentoTela
import com.example.netafim.atendimento.ui.abrir.AbrirAtendimentoViewModel
import com.example.netafim.atendimento.ui.admin.ListaDoAdminTela
import com.example.netafim.atendimento.ui.detalhe.DetalheAtendimentoTela
import com.example.netafim.atendimento.ui.detalhe.DetalheAtendimentoViewModel
import com.example.netafim.atendimento.ui.detalhe.EstadoDoDetalhe
import com.example.netafim.atendimento.ui.lista.ListaDoAdminViewModel
import com.example.netafim.atendimento.ui.lista.MeusAtendimentosViewModel
import com.example.netafim.atendimento.ui.meus.MeusAtendimentosTela
import com.example.netafim.core.modelo.AtendimentoRepository
import com.example.netafim.core.modelo.sessao.SessaoDoUsuario
import com.example.netafim.core.modelo.sessao.TipoDeOrganizacao
import com.example.netafim.core.modelo.sessao.UsuarioDaSessao
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Usuário logado no formato das telas de atendimento, lido da sessão do módulo de acesso. */
object SessaoDoUsuarioDoAcesso : SessaoDoUsuario {
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override val usuario: StateFlow<UsuarioDaSessao?> by lazy {
        AcessoGrafo.repositorio.sessao
            .map { it?.paraUsuarioDaSessao() }
            .stateIn(escopo, SharingStarted.Eagerly, AcessoGrafo.repositorio.sessao.value?.paraUsuarioDaSessao())
    }

    private fun Sessao.paraUsuarioDaSessao(): UsuarioDaSessao? {
        val u = usuario
        val tipo = when ((u.organizacao?.tipo ?: u.perfil?.tipoOrganizacao)?.lowercase()) {
            "netafim" -> TipoDeOrganizacao.NETAFIM
            "distribuidor" -> TipoDeOrganizacao.DISTRIBUIDOR
            "cliente" -> TipoDeOrganizacao.CLIENTE
            else -> return null
        }
        return UsuarioDaSessao(
            id = u.id,
            nome = u.nome,
            tipoDeOrganizacao = tipo,
            idDaOrganizacao = if (tipo == TipoDeOrganizacao.NETAFIM) null else u.organizacao?.id,
            ehAdmin = u.perfil?.ehAdmin == true,
            permissoes = u.permissoes,
        )
    }
}

/** Injeção manual das telas de atendimento (PROVISÓRIO: repositório online, sem Room). */
object AtendimentosGrafo {
    val repositorio: AtendimentoRepository by lazy {
        RepositorioAtendimentosOnline(
            cliente = AcessoGrafo.clienteAutenticado,
            urlApi = BuildConfig.URL_API,
            idUsuarioLogado = { SessaoDoUsuarioDoAcesso.usuario.value?.id },
        )
    }
    val sessao: SessaoDoUsuario get() = SessaoDoUsuarioDoAcesso
}

object RotasAtendimentos {
    const val LISTA = "atendimentos"
    const val NOVO = "atendimentos/novo"
    const val DETALHE = "atendimentos/detalhe/{id}"
    fun detalhe(id: String) = "atendimentos/detalhe/$id"
}

/** Telas de atendimento (módulo :feature:atendimento, Pessoa 2) ligadas à navegação do app. */
fun NavGraphBuilder.telasAtendimentos(navController: NavController) {
    composable(RotasAtendimentos.LISTA) {
        val usuario by SessaoDoUsuarioDoAcesso.usuario.collectAsStateWithLifecycle()
        val ehNetafimAdmin = usuario?.tipoDeOrganizacao == TipoDeOrganizacao.NETAFIM && usuario?.ehAdmin == true
        if (ehNetafimAdmin) {
            val vm: ListaDoAdminViewModel = viewModel(
                factory = ListaDoAdminViewModel.fabrica(AtendimentosGrafo.repositorio, AtendimentosGrafo.sessao),
            )
            val estado by vm.estado.collectAsStateWithLifecycle()
            val filtro by vm.filtro.collectAsStateWithLifecycle()
            Column {
                ListaDoAdminTela(
                    estado = estado,
                    filtro = filtro,
                    aoMudarFiltro = vm::trocarFiltro,
                    aoAbrir = { navController.navigate(RotasAtendimentos.detalhe(it)) },
                    aoVoltar = { navController.popBackStack() },
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { navController.navigate(RotasAtendimentos.NOVO) },
                    modifier = Modifier.padding(16.dp).align(Alignment.CenterHorizontally),
                ) { Text("Abrir atendimento") }
            }
        } else {
            val vm: MeusAtendimentosViewModel = viewModel(
                factory = MeusAtendimentosViewModel.fabrica(AtendimentosGrafo.repositorio, AtendimentosGrafo.sessao),
            )
            val estado by vm.estado.collectAsStateWithLifecycle()
            MeusAtendimentosTela(
                estado = estado,
                agora = Instant.now(),
                zona = ZoneId.systemDefault(),
                aoAbrirNovo = { navController.navigate(RotasAtendimentos.NOVO) },
                aoAbrirDetalhe = { navController.navigate(RotasAtendimentos.detalhe(it)) },
            )
        }
    }

    composable(RotasAtendimentos.NOVO) {
        val vm: AbrirAtendimentoViewModel = viewModel(
            factory = AbrirAtendimentoViewModel.fabrica(AtendimentosGrafo.repositorio, AtendimentosGrafo.sessao),
        )
        val origem by vm.origem.collectAsStateWithLifecycle()
        val formulario by vm.formulario.collectAsStateWithLifecycle()
        val erros by vm.erros.collectAsStateWithLifecycle()
        val culturas by vm.culturas.collectAsStateWithLifecycle()
        val distribuidores by vm.distribuidores.collectAsStateWithLifecycle()
        val enviando by vm.enviando.collectAsStateWithLifecycle()
        val erro by vm.erro.collectAsStateWithLifecycle()
        val aberto by vm.aberto.collectAsStateWithLifecycle()
        LaunchedEffect(aberto) {
            aberto?.let { id ->
                navController.navigate(RotasAtendimentos.detalhe(id)) {
                    popUpTo(RotasAtendimentos.NOVO) { inclusive = true }
                }
            }
        }
        val origemAtual = origem
        if (origemAtual == null) {
            Mensagem("Esta conta ainda não pode abrir atendimentos (sem empresa vinculada).")
        } else {
            AbrirAtendimentoTela(
                formulario = formulario,
                origem = origemAtual.origem,
                erros = erros,
                culturas = culturas,
                distribuidores = distribuidores,
                enviando = enviando,
                erro = erro,
                aoAlterar = vm::alterar,
                aoEnviar = vm::enviar,
                aoDispensarErro = vm::dispensarErro,
                aoVoltar = { navController.popBackStack() },
            )
        }
    }

    composable(
        RotasAtendimentos.DETALHE,
        arguments = listOf(navArgument("id") { type = NavType.StringType }),
    ) { entrada ->
        val id = entrada.arguments?.getString("id").orEmpty()
        val vm: DetalheAtendimentoViewModel = viewModel(
            factory = DetalheAtendimentoViewModel.fabrica(id, AtendimentosGrafo.repositorio, AtendimentosGrafo.sessao),
        )
        val estado by vm.estado.collectAsStateWithLifecycle()
        when (val e = estado) {
            is EstadoDoDetalhe.Pronto -> DetalheAtendimentoTela(
                atendimento = e.atendimento,
                aoVoltar = { navController.popBackStack() },
            )
            EstadoDoDetalhe.NaoEncontrado -> Mensagem("Atendimento não encontrado.")
            else -> Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }
        }
    }
}

@Composable
private fun Mensagem(texto: String) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(texto, style = MaterialTheme.typography.bodyLarge)
    }
}
