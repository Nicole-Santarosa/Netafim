package com.example.netafim.atendimento.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.example.netafim.atendimento.R
import com.example.netafim.atendimento.dominio.callbackParaPreencherRelatorio
import com.example.netafim.atendimento.ui.abrir.AbrirAtendimentoTela
import com.example.netafim.atendimento.ui.abrir.AbrirAtendimentoViewModel
import com.example.netafim.atendimento.ui.admin.ListaDoAdminTela
import com.example.netafim.atendimento.ui.comum.IndicadorDeCarregando
import com.example.netafim.atendimento.ui.comum.MensagemDeContaSemEmpresa
import com.example.netafim.atendimento.ui.comum.MensagemDeEstadoVazio
import com.example.netafim.atendimento.ui.detalhe.DetalheAtendimentoTela
import com.example.netafim.atendimento.ui.detalhe.DetalheAtendimentoViewModel
import com.example.netafim.atendimento.ui.detalhe.EstadoDoDetalhe
import com.example.netafim.atendimento.ui.correcao.CorrigirAberturaTela
import com.example.netafim.atendimento.ui.correcao.CorrigirAberturaViewModel
import com.example.netafim.atendimento.ui.distribuidor.DetalheDoDistribuidorTela
import com.example.netafim.atendimento.ui.edicao.EdicaoDoAtendimentoTela
import com.example.netafim.atendimento.ui.edicao.EdicaoDoAtendimentoViewModel
import com.example.netafim.atendimento.ui.fila.FilaDoTecnicoTela
import com.example.netafim.atendimento.ui.lista.AtendimentosDaRegiaoViewModel
import com.example.netafim.atendimento.ui.lista.FilaDoTecnicoViewModel
import com.example.netafim.atendimento.ui.lista.ListaDoAdminViewModel
import com.example.netafim.atendimento.ui.lista.MeusAtendimentosViewModel
import com.example.netafim.atendimento.ui.meus.MeusAtendimentosTela
import com.example.netafim.atendimento.ui.regiao.AtendimentosDaRegiaoTela
import com.example.netafim.atendimento.ui.tecnico.DetalheDoTecnicoTela
import com.example.netafim.core.modelo.Atendimento
import com.example.netafim.core.modelo.AtendimentoRepository
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas
import com.example.netafim.core.modelo.sessao.SessaoDoUsuario
import com.example.netafim.core.modelo.sessao.TipoDeOrganizacao
import com.example.netafim.core.modelo.sessao.UsuarioDaSessao
import java.time.Instant
import java.time.ZoneId
import kotlinx.coroutines.flow.StateFlow

// Rotas do módulo de atendimento. O app raiz só precisa conhecer as cinco telas de entrada (as listas e a
// abertura) e, para saber onde começar, a função rotaInicialDoAtendimento. Detalhe e edição são rotas internas,
// alcançadas a partir das listas com o id do atendimento.
// Todas começam com "atendimento/", o mesmo costume do módulo de acesso. Detalhe e edição ganharam um segmento
// próprio ("detalhe/" e "edicao/") para que um id nunca seja confundido com uma rota fixa como "atendimento/abrir".
object RotasAtendimento {
    const val FILA_DO_TECNICO = "atendimento/fila"
    const val MEUS_ATENDIMENTOS = "atendimento/meus"
    const val REGIAO = "atendimento/regiao"
    const val LISTA_DO_ADMIN = "atendimento/admin"
    const val ABRIR = "atendimento/abrir"
    const val DETALHE = "atendimento/detalhe/{id}"
    const val EDICAO = "atendimento/edicao/{id}"
    const val CORRIGIR_ABERTURA = "atendimento/correcao-abertura/{id}"

    // Nome do argumento das rotas com id. O id é o UUID do atendimento, que é texto.
    internal const val ARGUMENTO_ID = "id"

    // Monta a rota concreta do detalhe de um atendimento, para usar no navigate.
    fun detalhe(id: String) = "atendimento/detalhe/$id"

    // Monta a rota concreta da edição de um atendimento (só o Netafim Admin chega a ela).
    fun edicao(id: String) = "atendimento/edicao/$id"

    fun corrigirAbertura(id: String) = "atendimento/correcao-abertura/$id"
}

// Primeira tela de atendimento de quem está logado. A regra vale para os seis perfis e fica isolada aqui, para
// mudar num lugar só se a definição mudar de novo:
// - Netafim Admin vê a lista geral, com filtro por origem;
// - técnico (ver ehTecnico: Netafim Usuário ou Distribuidor Usuário) vai para a fila do técnico;
// - Distribuidor Admin acompanha os atendimentos da região;
// - cliente (admin ou não) vê os atendimentos que abriu.
fun rotaInicialDoAtendimento(usuario: UsuarioDaSessao): String = when (usuario.tipoDeOrganizacao) {
    // Dentro da Netafim só há duas saídas: quem é técnico vai para a fila, e quem não é só pode ser o admin.
    TipoDeOrganizacao.NETAFIM ->
        if (usuario.ehTecnico()) RotasAtendimento.FILA_DO_TECNICO else RotasAtendimento.LISTA_DO_ADMIN
    // No distribuidor é a mesma divisão: o usuário comum trabalha como técnico na fila dele, e o admin
    // acompanha a região inteira.
    TipoDeOrganizacao.DISTRIBUIDOR ->
        if (usuario.ehTecnico()) RotasAtendimento.FILA_DO_TECNICO else RotasAtendimento.REGIAO
    TipoDeOrganizacao.CLIENTE -> RotasAtendimento.MEUS_ATENDIMENTOS
}

// Qual das três telas de detalhe cada perfil enxerga. A rota do detalhe é uma só e o ViewModel também; o que
// muda é a tela desenhada por cima do mesmo estado.
internal enum class TipoDeDetalhe {
    // Detalhe com o botão Iniciar atendimento (Netafim Usuário e Distribuidor Usuário).
    TECNICO,

    // Detalhe só de leitura, com a pílula "Somente leitura" (Distribuidor Admin).
    DISTRIBUIDOR,

    // Detalhe de acompanhamento, também só de leitura (cliente e Netafim Admin).
    CLIENTE,
}

// Escolhe a tela de detalhe pelo perfil. Ficou como função pura, fora do composable, para dar para testar a
// regra sem montar a navegação. A ordem dos testes importa: primeiro o técnico, porque um Distribuidor
// Usuário também é distribuidor e precisa cair na tela com o botão de iniciar, não na de leitura.
internal fun tipoDeDetalhePara(usuario: UsuarioDaSessao): TipoDeDetalhe = when {
    usuario.ehTecnico() -> TipoDeDetalhe.TECNICO
    // Aqui só chega o Distribuidor Admin, já que o usuário comum do distribuidor saiu no ramo de cima.
    usuario.tipoDeOrganizacao == TipoDeOrganizacao.DISTRIBUIDOR -> TipoDeDetalhe.DISTRIBUIDOR
    // Cliente, e também o Netafim Admin se chegar aqui por algum caminho: o admin trabalha na edição (a lista
    // dele leva direto para lá), então o detalhe de acompanhamento, só de leitura, basta.
    else -> TipoDeDetalhe.CLIENTE
}

// Netafim Admin: o único perfil que edita um atendimento. Usado pela rota de edição.
private fun UsuarioDaSessao.ehNetafimAdmin(): Boolean =
    tipoDeOrganizacao == TipoDeOrganizacao.NETAFIM && ehAdmin

// Técnico: quem não é admin e não pertence a uma organização do tipo Cliente, ou seja, o Netafim Usuário e o
// Distribuidor Usuário. A sessão não traz um campo próprio que diga "este usuário é técnico", então a regra sai
// do perfil (definição confirmada com o responsável pelo banco). Fica num lugar só para que a tela inicial e o
// detalhe mudem juntos se essa definição mudar.
private fun UsuarioDaSessao.ehTecnico(): Boolean =
    tipoDeOrganizacao != TipoDeOrganizacao.CLIENTE && !ehAdmin

// Registra todas as telas de atendimento no NavHost do app. O app entrega o navController e as duas
// dependências que as telas precisam: o repositório de atendimentos e a sessão de quem está logado. As duas
// são as interfaces do :core:modelo, então este módulo não sabe nada de Room, de rede nem do módulo de acesso.
// estadoDaBuscaDoCatalogo conta como foi a última busca do catálogo de problemas no servidor, e só a abertura e a
// correção usam. Nulo quer dizer que o app não informou: sem catálogo no aparelho, elas mostram que ele está
// indisponível.
//
// Os dois últimos parâmetros ligam o detalhe do técnico ao relatório, que mora em outro módulo. aoPreencherRelatorio
// abre o relatório do atendimento recebido e podePreencherRelatorio diz se aquele atendimento pode ser preenchido.
// A condição é consultada toda vez que o detalhe é desenhado, sempre com o atendimento atual, então quem a escreve
// deve ler a sessão dentro dela, e não guardar o valor antes. Sem passar nada o botão não existe.
fun NavGraphBuilder.telasAtendimento(
    navController: NavController,
    repositorio: AtendimentoRepository,
    estadoDaBuscaDoCatalogo: StateFlow<EstadoDaBuscaDoCatalogoDeProblemas>? = null,
    sessao: SessaoDoUsuario,
    aoPreencherRelatorio: ((Atendimento) -> Unit)? = null,
    podePreencherRelatorio: (Atendimento) -> Boolean = { false },
) {
    // Fábrica dos ViewModels que não dependem de id. Segue o molde do módulo de acesso: um viewModelFactory
    // com um initializer por classe, e o viewModel() de cada tela escolhe o seu pelo tipo. Ela é montada aqui
    // dentro para fechar sobre o repositório e a sessão que o app passou, sem precisar de um objeto global.
    val fabrica = viewModelFactory {
        initializer { FilaDoTecnicoViewModel(repositorio, sessao) }
        initializer { MeusAtendimentosViewModel(repositorio, sessao) }
        initializer { AtendimentosDaRegiaoViewModel(repositorio, sessao) }
        initializer { ListaDoAdminViewModel(repositorio, sessao) }
        initializer { AbrirAtendimentoViewModel(repositorio, sessao, estadoDaBusca = estadoDaBuscaDoCatalogo) }
    }

    // Detalhe e edição precisam do id do atendimento no construtor, então a fábrica deles é montada na hora,
    // já com o id que veio na rota.
    fun fabricaDoDetalhe(id: String) = viewModelFactory {
        initializer { DetalheAtendimentoViewModel(id, repositorio, sessao) }
    }
    fun fabricaDaEdicao(id: String) = viewModelFactory {
        initializer { EdicaoDoAtendimentoViewModel(id, repositorio, sessao) }
    }

    // Abrir um atendimento a partir de qualquer lista leva ao detalhe dele.
    val abrirDetalhe: (String) -> Unit = { id -> navController.navigate(RotasAtendimento.detalhe(id)) }
    // Voltar é sempre tirar a tela atual da pilha.
    val voltar: () -> Unit = { navController.popBackStack() }

    // Fila do técnico: filtro e busca vivem no ViewModel, a tela só desenha e devolve os toques.
    composable(RotasAtendimento.FILA_DO_TECNICO) {
        val viewModel: FilaDoTecnicoViewModel = viewModel(factory = fabrica)
        val estado by viewModel.estado.collectAsStateWithLifecycle()
        val filtro by viewModel.filtro.collectAsStateWithLifecycle()
        val busca by viewModel.busca.collectAsStateWithLifecycle()
        FilaDoTecnicoTela(
            estado = estado,
            filtro = filtro,
            busca = busca,
            aoMudarFiltro = viewModel::trocarFiltro,
            aoMudarBusca = viewModel::buscar,
            aoAbrir = abrirDetalhe,
        )
    }

    // Meus atendimentos do cliente. A tela pede o instante atual e o fuso para escrever "há N dias"; o instante
    // é lembrado para não mudar a cada recomposição (a conta de dias só precisa ser refeita quando a tela volta).
    composable(RotasAtendimento.MEUS_ATENDIMENTOS) {
        val viewModel: MeusAtendimentosViewModel = viewModel(factory = fabrica)
        val estado by viewModel.estado.collectAsStateWithLifecycle()
        val agora = remember { Instant.now() }
        MeusAtendimentosTela(
            estado = estado,
            agora = agora,
            zona = ZoneId.systemDefault(),
            aoAbrirNovo = { navController.navigate(RotasAtendimento.ABRIR) },
            aoAbrirDetalhe = abrirDetalhe,
        )
    }

    // Atendimentos da região do distribuidor: mesmo arranjo da fila, com os filtros próprios da região.
    composable(RotasAtendimento.REGIAO) {
        val viewModel: AtendimentosDaRegiaoViewModel = viewModel(factory = fabrica)
        val estado by viewModel.estado.collectAsStateWithLifecycle()
        val filtro by viewModel.filtro.collectAsStateWithLifecycle()
        val busca by viewModel.busca.collectAsStateWithLifecycle()
        AtendimentosDaRegiaoTela(
            estado = estado,
            filtro = filtro,
            busca = busca,
            aoMudarFiltro = viewModel::trocarFiltro,
            aoMudarBusca = viewModel::buscar,
            aoAbrir = abrirDetalhe,
        )
    }

    // Lista do Netafim Admin. Diferente das outras listas, tocar num atendimento leva direto à edição, que é a
    // tela de trabalho do admin.
    composable(RotasAtendimento.LISTA_DO_ADMIN) {
        val viewModel: ListaDoAdminViewModel = viewModel(factory = fabrica)
        val estado by viewModel.estado.collectAsStateWithLifecycle()
        val filtro by viewModel.filtro.collectAsStateWithLifecycle()
        ListaDoAdminTela(
            estado = estado,
            filtro = filtro,
            aoMudarFiltro = viewModel::trocarFiltro,
            aoAbrir = { id -> navController.navigate(RotasAtendimento.edicao(id)) },
            aoVoltar = voltar,
        )
    }

    composable(RotasAtendimento.ABRIR) {
        RotaDeAbrir(viewModel = viewModel(factory = fabrica), sessao = sessao, aoVoltar = voltar)
    }

    composable(
        route = RotasAtendimento.DETALHE,
        arguments = listOf(navArgument(RotasAtendimento.ARGUMENTO_ID) { type = NavType.StringType }),
    ) { entrada ->
        // Sem id não há o que mostrar; a rota nunca é montada assim pelo próprio módulo.
        val id = entrada.arguments?.getString(RotasAtendimento.ARGUMENTO_ID) ?: return@composable
        // A chave é o id: se a pilha tiver dois detalhes de atendimentos diferentes, cada um tem o seu ViewModel.
        val viewModel: DetalheAtendimentoViewModel = viewModel(key = id, factory = fabricaDoDetalhe(id))
        RotaDoDetalhe(
            id = id,
            viewModel = viewModel,
            repositorio = repositorio,
            sessao = sessao,
            aoVoltar = voltar,
            aoCorrigir = { navController.navigate(RotasAtendimento.corrigirAbertura(id)) },
            aoPreencherRelatorio = aoPreencherRelatorio,
            podePreencherRelatorio = podePreencherRelatorio,
        )
    }

    composable(
        route = RotasAtendimento.CORRIGIR_ABERTURA,
        arguments = listOf(navArgument(RotasAtendimento.ARGUMENTO_ID) { type = NavType.StringType }),
    ) { entrada ->
        val id = entrada.arguments?.getString(RotasAtendimento.ARGUMENTO_ID) ?: return@composable
        val viewModel: CorrigirAberturaViewModel = viewModel(
            key = "correcao-$id",
            factory = CorrigirAberturaViewModel.fabrica(id, repositorio, estadoDaBuscaDoCatalogo),
        )
        CorrigirAberturaTela(viewModel = viewModel, aoVoltar = voltar)
    }

    composable(
        route = RotasAtendimento.EDICAO,
        arguments = listOf(navArgument(RotasAtendimento.ARGUMENTO_ID) { type = NavType.StringType }),
    ) { entrada ->
        val id = entrada.arguments?.getString(RotasAtendimento.ARGUMENTO_ID) ?: return@composable
        RotaDaEdicao(id = id, fabrica = { fabricaDaEdicao(id) }, sessao = sessao, aoVoltar = voltar)
    }
}

// Abertura de atendimento. O formulário depende da origem de quem está logado, que o ViewModel tira da sessão.
@Composable
private fun RotaDeAbrir(viewModel: AbrirAtendimentoViewModel, sessao: SessaoDoUsuario, aoVoltar: () -> Unit) {
    val usuario by sessao.usuario.collectAsStateWithLifecycle()
    val origem by viewModel.origem.collectAsStateWithLifecycle()
    val formulario by viewModel.formulario.collectAsStateWithLifecycle()
    val erros by viewModel.erros.collectAsStateWithLifecycle()
    val culturas by viewModel.culturas.collectAsStateWithLifecycle()
    val distribuidores by viewModel.distribuidores.collectAsStateWithLifecycle()
    // Além de alimentar os chips, esta coleta mantém o catálogo vivo no ViewModel, que confere os problemas com ele na
    // hora de validar. Sem ninguém coletando, Pós-venda e Digital Farming nunca passariam.
    val catalogo by viewModel.catalogo.collectAsStateWithLifecycle()
    val alteracoesNaSelecao by viewModel.alteracoesNaSelecao.collectAsStateWithLifecycle()
    val enviando by viewModel.enviando.collectAsStateWithLifecycle()
    val erro by viewModel.erro.collectAsStateWithLifecycle()
    val aberto by viewModel.aberto.collectAsStateWithLifecycle()

    // Quando o envio dá certo o ViewModel guarda o id do atendimento criado, e a tela volta para a lista uma vez
    // só. A chave do efeito é o próprio id: recomposições não disparam de novo, porque a chave não muda, e não
    // há como voltar a esta mesma tela depois, porque o popBackStack tira a entrada da pilha e o ViewModel vai
    // junto. Por isso o sinal não precisa de uma função para ser consumido.
    LaunchedEffect(aberto) {
        if (aberto != null) aoVoltar()
    }

    // Ordem das checagens: sem usuário ainda (sessão carregando ou saindo da conta) mostra o carregando; com
    // usuário mas sem origem quer dizer conta de cliente ou distribuidor sem empresa vinculada, que não pode
    // abrir atendimento, então aparece a mesma mensagem das listas em vez do formulário.
    val origemAtual = origem
    when {
        usuario == null -> IndicadorDeCarregando()
        origemAtual == null -> MensagemDeContaSemEmpresa()
        else -> AbrirAtendimentoTela(
            formulario = formulario,
            origem = origemAtual.origem,
            // A origem só traz contato quando o telefone do cadastro serve. Sem ele, a tela precisa pedir um.
            pedeContato = origemAtual.contatoDaSessao == null,
            erros = erros,
            culturas = culturas,
            distribuidores = distribuidores,
            catalogo = catalogo,
            catalogoAlterado = alteracoesNaSelecao.houveAlteracao,
            enviando = enviando,
            erro = erro,
            aoAlterar = viewModel::alterar,
            aoEnviar = viewModel::enviar,
            aoDispensarErro = viewModel::dispensarErro,
            aoAtualizarSelecao = viewModel::revisarSelecao,
            aoVoltar = aoVoltar,
        )
    }
}

// Detalhe de um atendimento. É uma rota só para todos os perfis: o ViewModel é o mesmo (ele mesmo diz que
// cliente, técnico e distribuidor usam o mesmo estado) e o que muda é a tela, escolhida pelo perfil de quem
// está logado.
@Composable
private fun RotaDoDetalhe(
    id: String,
    viewModel: DetalheAtendimentoViewModel,
    repositorio: AtendimentoRepository,
    sessao: SessaoDoUsuario,
    aoVoltar: () -> Unit,
    aoCorrigir: () -> Unit,
    aoPreencherRelatorio: ((Atendimento) -> Unit)?,
    podePreencherRelatorio: (Atendimento) -> Boolean,
) {
    val usuario by sessao.usuario.collectAsStateWithLifecycle()
    val estado by viewModel.estado.collectAsStateWithLifecycle()
    val iniciando by viewModel.iniciando.collectAsStateWithLifecycle()
    val erro by viewModel.erro.collectAsStateWithLifecycle()
    val aberturaParaCorrecao by remember(id, repositorio) {
        repositorio.observarAberturaParaCorrecao(id)
    }.collectAsStateWithLifecycle(initialValue = null)
    val acaoDeCorrecao = if (aberturaParaCorrecao != null) aoCorrigir else null

    val usuarioAtual = usuario
    val estadoAtual = estado
    when {
        // Sem usuário não dá para escolher a tela; o ViewModel também fica em Carregando nesse caso.
        usuarioAtual == null -> IndicadorDeCarregando()
        estadoAtual is EstadoDoDetalhe.Carregando -> IndicadorDeCarregando()
        // Atendimento apagado ou fora do alcance de quem está logado: reaproveita o texto que o módulo já usa
        // para o erro "não encontrado".
        estadoAtual is EstadoDoDetalhe.NaoEncontrado ->
            MensagemDeEstadoVazio(stringResource(R.string.atendimento_erro_nao_encontrado))
        estadoAtual is EstadoDoDetalhe.Pronto -> {
            val atendimento = estadoAtual.atendimento
            // A escolha da tela fica em tipoDeDetalhePara, que é testada à parte; aqui só se liga cada tipo à
            // sua tela, com os mesmos parâmetros de antes.
            when (tipoDeDetalhePara(usuarioAtual)) {
                // Técnico, da Netafim ou do distribuidor: é o único detalhe com o botão Iniciar atendimento.
                TipoDeDetalhe.TECNICO ->
                    DetalheDoTecnicoTela(
                        atendimento = atendimento,
                        iniciando = iniciando,
                        erro = erro,
                        aoIniciar = viewModel::iniciar,
                        aoDispensarErro = viewModel::dispensarErro,
                        aoVoltar = aoVoltar,
                        aoCorrigir = acaoDeCorrecao,
                        aoPreencherRelatorio = callbackParaPreencherRelatorio(
                            atendimento,
                            aoPreencherRelatorio,
                            podePreencherRelatorio,
                        ),
                    )
                // O Distribuidor Admin só acompanha a região: tela de leitura, sem ações.
                TipoDeDetalhe.DISTRIBUIDOR ->
                    DetalheDoDistribuidorTela(
                        atendimento = atendimento,
                        aoVoltar = aoVoltar,
                        aoCorrigir = acaoDeCorrecao,
                    )
                // Cliente e Netafim Admin: detalhe de acompanhamento, só de leitura.
                TipoDeDetalhe.CLIENTE -> DetalheAtendimentoTela(
                    atendimento = atendimento,
                    aoVoltar = aoVoltar,
                    aoCorrigir = acaoDeCorrecao,
                )
            }
        }
    }
}

// Edição do atendimento, só do Netafim Admin. O ViewModel é criado só depois de confirmar o perfil, para nenhum
// outro usuário chegar a consultar o repositório por esta rota.
@Composable
private fun RotaDaEdicao(
    id: String,
    fabrica: () -> ViewModelProvider.Factory,
    sessao: SessaoDoUsuario,
    aoVoltar: () -> Unit,
) {
    val usuario by sessao.usuario.collectAsStateWithLifecycle()
    val usuarioAtual = usuario
    when {
        usuarioAtual == null -> IndicadorDeCarregando()
        // Perfil sem direito à edição: volta uma vez para a tela anterior, sem desenhar nada. A chave fixa faz o
        // efeito rodar só na primeira composição desta entrada.
        !usuarioAtual.ehNetafimAdmin() -> LaunchedEffect(Unit) { aoVoltar() }
        else -> {
            // Mesma ideia do detalhe: o id é a chave, um ViewModel por atendimento editado.
            val viewModel: EdicaoDoAtendimentoViewModel = viewModel(key = id, factory = fabrica())
            ConteudoDaEdicao(viewModel = viewModel, aoVoltar = aoVoltar)
        }
    }
}

@Composable
private fun ConteudoDaEdicao(viewModel: EdicaoDoAtendimentoViewModel, aoVoltar: () -> Unit) {
    val estado by viewModel.estado.collectAsStateWithLifecycle()
    val escolhida by viewModel.escolhida.collectAsStateWithLifecycle()
    val salvando by viewModel.salvando.collectAsStateWithLifecycle()
    val erro by viewModel.erro.collectAsStateWithLifecycle()
    val salvo by viewModel.salvo.collectAsStateWithLifecycle()

    // Salvou com sucesso: volta para a lista uma vez só. A chave é o próprio sinal, então o efeito só reage à
    // passagem de falso para verdadeiro; depois do popBackStack a entrada sai da pilha com o ViewModel, e o
    // sinal não fica pendurado para uma próxima visita.
    LaunchedEffect(salvo) {
        if (salvo) aoVoltar()
    }

    when (val estadoAtual = estado) {
        is EstadoDoDetalhe.Carregando -> IndicadorDeCarregando()
        is EstadoDoDetalhe.NaoEncontrado ->
            MensagemDeEstadoVazio(stringResource(R.string.atendimento_erro_nao_encontrado))
        is EstadoDoDetalhe.Pronto -> EdicaoDoAtendimentoTela(
            atendimento = estadoAtual.atendimento,
            escolhida = escolhida,
            salvando = salvando,
            erro = erro,
            aoEscolher = viewModel::escolher,
            aoSalvar = viewModel::salvar,
            aoRecarregar = viewModel::recarregar,
            aoDispensarErro = viewModel::dispensarErro,
            aoVoltar = aoVoltar,
        )
    }
}
