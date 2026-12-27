package com.example.netafim.ui

import androidx.compose.foundation.layout.WindowInsets
import com.example.netafim.atendimento.ui.RotasAtendimento
import com.example.netafim.R
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.material3.Icon
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.Icons
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import com.example.netafim.BuildConfig
import com.example.netafim.PersistenciaGrafo
import com.example.netafim.atendimento.ui.rotaInicialDoAtendimento
import com.example.netafim.atendimento.ui.telasAtendimento
import com.example.netafim.acesso.AcessoGrafo
import com.example.netafim.acesso.ui.RotasAcesso
import com.example.netafim.acesso.ui.grafoAcesso
import com.example.netafim.acesso.ui.telaAprovacao
import com.example.netafim.acesso.ui.telaPerfil
import com.example.netafim.acesso.ui.telasFilaPrivacidade
import com.example.netafim.acesso.ui.telaDominios
import com.example.netafim.acesso.ui.telasPermissoes
import com.example.netafim.acesso.ui.telasPrivacidade
import com.example.netafim.acesso.ui.telasUsuarios
import com.example.netafim.acesso.dominio.podeAtenderPedidosLgpd
import com.example.netafim.acesso.dominio.podeGerenciarDominios
import com.example.netafim.acesso.dominio.podeGerenciarPermissoes
import com.example.netafim.acesso.ui.usuarios.podeGerenciarUsuarios
import com.example.netafim.acesso.dominio.Permissoes
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas
import com.example.netafim.core.modelo.sessao.TipoDeOrganizacao
import com.example.netafim.notificacoes.NotificacoesGrafo
import com.example.netafim.notificacoes.ui.RotasNotificacoes
import com.example.netafim.notificacoes.ui.telaNotificacoes
import com.example.netafim.feature.relatorio.model.UsuarioDoRelatorio
import com.example.netafim.feature.relatorio.ui.rotaRelatorio
import com.example.netafim.feature.relatorio.ui.telaRelatorio
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow

/** Rotas do app. PROVISÓRIO: "inicio" deve ser substituída pela tela do módulo responsável. */
object RotasApp {
    const val INICIO = "inicio"
    const val SINCRONIZAR = "sincronizar"
}

/** Peças do app que ligam o acesso às telas de atendimento e à sincronização. Criadas uma vez por processo. */
internal object AtendimentoNoApp {
    private val escopo = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** Sessão do acesso no formato do :core:modelo, para as telas de atendimento. */
    val sessao: SessaoDoAtendimento by lazy { SessaoDoAtendimento(AcessoGrafo.repositorio.sessao, escopo) }

    /** Catálogo de culturas do formulário de abertura, trazido do servidor. */
    private val catalogo: CatalogoDoApp by lazy {
        CatalogoDoApp(AcessoGrafo.retrofitAutenticado, PersistenciaGrafo.repositorioAtendimentoLocal::atualizarCatalogoCulturas)
    }

    /** Categorias e subcategorias para a correção local de aberturas incompatíveis. */
    private val catalogoProblemas: CatalogoDeProblemasDoApp by lazy {
        CatalogoDeProblemasDoApp(
            AcessoGrafo.retrofitAutenticado,
            PersistenciaGrafo.repositorioAtendimentoLocal::atualizarCatalogoProblemas,
        )
    }

    /** Como foi a última busca do catálogo de problemas, para a abertura e a correção explicarem a falta dele. */
    val estadoDaBuscaDoCatalogo: StateFlow<EstadoDaBuscaDoCatalogoDeProblemas>
        get() = catalogoProblemas.estadoDaBusca

    /** Ciclo PUSH/PULL do coordenador, um por vez, seguido da atualização do catálogo. */
    val sincronizacao: SincronizacaoDoApp by lazy {
        SincronizacaoDoApp(
            coordenador = { PersistenciaGrafo.coordenadorDeSincronizacao },
            escopo = escopo,
            usuarioAtual = { AcessoGrafo.repositorio.sessao.value?.usuario?.id },
            depoisDoCiclo = {
                atualizarCatalogosIndependentemente(catalogo::atualizar, catalogoProblemas::atualizar)
            },
            aoTrocarDeConta = catalogoProblemas::reiniciarBusca,
        )
    }
}

@Composable
fun NavegacaoRaiz(iniciarLogado: Boolean, navController: NavHostController = rememberNavController()) {
    val sessao by AcessoGrafo.repositorio.sessao.collectAsStateWithLifecycle()
    val entrada by navController.currentBackStackEntryAsState()

    // Sessão expirou ou foi revogada com o app aberto: volta para o login.
    LaunchedEffect(sessao, entrada) {
        val rota = entrada?.destination?.route ?: return@LaunchedEffect
        if (sessao == null && RotasAcesso.exigeSessao(rota)) {
            navController.navigate(RotasAcesso.GRAFO) {
                popUpTo(0) { inclusive = true }
                launchSingleTop = true
            }
        }
    }

    // Sincroniza sozinho ao entrar (login ou app aberto já logado). Ao sair ou trocar de conta, o ciclo da conta
    // anterior é cancelado antes (ver SincronizacaoDoApp.trocarDeSessao).
    val idDoUsuario = sessao?.usuario?.id
    LaunchedEffect(idDoUsuario) {
        AtendimentoNoApp.sincronizacao.trocarDeSessao(idDoUsuario)
    }

    // Catálogo oficial de tipos de treinamento do relatório. Ao entrar, traz a lista do servidor
    // e guarda no aparelho, para o relatório de Treinamento abrir depois mesmo sem rede.
    val tiposTreinamento = TiposTreinamentoNoApp.fonte(LocalContext.current)
    LaunchedEffect(idDoUsuario) {
        if (idDoUsuario != null) tiposTreinamento.atualizar()
    }

    val usuarioDoAtendimento by AtendimentoNoApp.sessao.usuario.collectAsStateWithLifecycle()
    val rotaAtual = entrada?.destination?.route
    val abas = usuarioDoAtendimento?.let { abasPara(it) }.orEmpty()
    val mostrarBarra = abas.isNotEmpty() && rotaAtual in rotasComBarraInferior
    val mostrarBotaoDeAbrir = usuarioDoAtendimento?.let { mostraBotaoDeAbrir(it, rotaAtual) } ?: false

    Scaffold(
        // Cada tela cuida das barras do sistema; o Scaffold só reserva o espaço da barra de baixo.
        contentWindowInsets = WindowInsets(0),
        floatingActionButton = {
            if (mostrarBotaoDeAbrir) {
                FloatingActionButton(onClick = { navController.navigate(RotasAtendimento.ABRIR) }) {
                    Icon(Icons.Filled.Add, contentDescription = stringResource(R.string.abrir_atendimento_botao))
                }
            }
        },
        bottomBar = {
            if (mostrarBarra) {
                BarraInferiorNetafim(abas = abas, rotaAtual = rotaAtual) { aba ->
                    navController.navigate(aba.rota) {
                        popUpTo(RotasApp.INICIO) { saveState = true }
                        launchSingleTop = true
                        restoreState = true
                    }
                }
            }
        },
    ) { espaco ->
    NavHost(
        navController = navController,
        startDestination = if (iniciarLogado) RotasApp.INICIO else RotasAcesso.GRAFO,
        modifier = Modifier.padding(espaco),
    ) {
        grafoAcesso(navController) {
            navController.navigate(RotasApp.INICIO) {
                popUpTo(RotasAcesso.GRAFO) { inclusive = true }
            }
        }
        telaPerfil(navController)
        telaAprovacao(navController)
        telasUsuarios(navController)
        telasPermissoes(navController)
        telaDominios(navController)
        telasPrivacidade(navController)
        telasFilaPrivacidade(navController)
        telaNotificacoes()
        telasAtendimento(
            navController = navController,
            repositorio = PersistenciaGrafo.repositorioAtendimento,
            estadoDaBuscaDoCatalogo = AtendimentoNoApp.estadoDaBuscaDoCatalogo,
            sessao = AtendimentoNoApp.sessao,
        )
        composable(RotasApp.SINCRONIZAR) {
            val estado by AtendimentoNoApp.sincronizacao.estado.collectAsStateWithLifecycle()
            val naoLidas by NotificacoesGrafo.repositorio.naoLidas.collectAsStateWithLifecycle()
            SincronizarTela(
                estado = estado,
                aoSincronizar = AtendimentoNoApp.sincronizacao::sincronizar,
                naoLidas = naoLidas ?: 0,
                aoTocarNoSino = { navController.navigate(RotasNotificacoes.NOTIFICACOES) { launchSingleTop = true } },
            )
        }
        // Registra a tela do relatório de resolução no grafo do app, com o catálogo oficial de
        // tipos de treinamento (GET /api/v1/tipos-treinamento, com cópia no aparelho).
        telaRelatorio(
            criarRepositorio = PersistenciaGrafo::criarRepositorioRelatorio,
            fonteTiposTreinamento = tiposTreinamento,
            tiposTreinamentoDaAbertura = { idAtendimento ->
                PersistenciaGrafo.repositorioAtendimentoLocal
                    .tiposTreinamentoDaAbertura(checkNotNull(idDoUsuario), idAtendimento)
            },
            usuarioLogado = {
                sessao?.usuario?.let {
                    // Conta ainda sem organização definida não conta como Netafim nem distribuidor.
                    val organizacao = it.paraUsuarioDaSessao()?.tipoDeOrganizacao
                    UsuarioDoRelatorio(
                        id = it.id,
                        nome = it.nome,
                        daNetafimOuDistribuidor = organizacao == TipoDeOrganizacao.NETAFIM ||
                            organizacao == TipoDeOrganizacao.DISTRIBUIDOR,
                    )
                }
            },
        )
        composable(RotasApp.INICIO) {
            val usuario = sessao?.usuario
            // Contagem do sino: lida de novo sempre que a pessoa volta ao início (ex.: depois de ler as notificações).
            val naoLidas by NotificacoesGrafo.repositorio.naoLidas.collectAsStateWithLifecycle()
            LaunchedEffect(usuario?.id) {
                if (usuario != null) NotificacoesGrafo.repositorio.listar()
            }
            val alteracoesDeFoto by AcessoGrafo.fotos.alteracoes.collectAsStateWithLifecycle()
            var foto by remember { mutableStateOf<ImageBitmap?>(null) }
            LaunchedEffect(usuario?.id, alteracoesDeFoto) {
                foto = usuario?.id?.let { AcessoGrafo.fotos.carregar(it) }?.asImageBitmap()
            }
            InicioTela(
                nome = usuario?.nome.orEmpty(),
                perfil = usuario?.perfil?.nome,
                organizacao = usuario?.organizacao?.nome,
                foto = foto,
                podeGerenciarUsuarios = usuario?.podeGerenciarUsuarios() == true,
                podeAprovarCadastros = usuario?.temPermissao(Permissoes.APROVAR_CADASTRO) == true,
                podeGerenciarPermissoes = usuario?.podeGerenciarPermissoes() == true,
                podeAtenderPedidosLgpd = usuario?.podeAtenderPedidosLgpd() == true,
                podeGerenciarDominios = usuario?.podeGerenciarDominios() == true,
                aoAbrirPerfil = { navController.navigate(RotasAcesso.PERFIL) },
                aoAbrirUsuarios = { navController.navigate(RotasAcesso.USUARIOS) },
                aoAbrirAprovacao = { navController.navigate(RotasAcesso.APROVACAO) },
                aoAbrirPermissoes = { navController.navigate(RotasAcesso.PERMISSOES) },
                aoAbrirPedidosPrivacidade = { navController.navigate(RotasAcesso.FILA_PRIVACIDADE) },
                aoAbrirDominios = { navController.navigate(RotasAcesso.DOMINIOS) },
                notificacoesNaoLidas = naoLidas ?: 0,
                aoAbrirNotificacoes = { navController.navigate(RotasNotificacoes.NOTIFICACOES) },
                // TEMPORÁRIO: atalhos que só existem em debug e abrem o relatório com um
                // atendimento fictício, um para cada motivo. Serão trocados pela navegação
                // real da tela de atendimento, que passará os dados verdadeiros.
                aoAbrirRelatorioExemplo = if (BuildConfig.DEBUG) {
                    { motivoCodigo ->
                        navController.navigate(
                            rotaRelatorio(
                                idAtendimento = "EXEMPLO-TEMP-0001",
                                numeroOs = "OS-EXEMPLO-0001",
                                dataConclusao = "2026-12-04",
                                motivoCodigo = motivoCodigo,
                                // Só em debug: pós-venda usa o logado como técnico,
                                // digital farming um técnico fictício e treinamento
                                // fica sem técnico.
                                // TODO: o técnico virá do id_tecnico_responsavel do
                                // detalhe do atendimento (PR do Rafael).
                                idTecnicoResponsavel = when (motivoCodigo) {
                                    "pos_venda" -> usuario?.id
                                    "treinamento" -> null
                                    else -> 9999
                                },
                            )
                        )
                    }
                } else null,
                aoAbrirAtendimentos = usuarioDoAtendimento?.let { atual ->
                    { navController.navigate(rotaInicialDoAtendimento(atual)) }
                },
            )
        }
    }
    }
}
