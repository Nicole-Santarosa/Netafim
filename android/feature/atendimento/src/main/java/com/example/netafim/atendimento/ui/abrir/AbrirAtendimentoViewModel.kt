package com.example.netafim.atendimento.ui.abrir

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.example.netafim.atendimento.dominio.AlteracoesDaSelecao
import com.example.netafim.atendimento.dominio.CatalogoDeProblemasNaTela
import com.example.netafim.atendimento.dominio.ErroAoSalvar
import com.example.netafim.atendimento.dominio.ErrosFormulario
import com.example.netafim.atendimento.dominio.FormularioAbertura
import com.example.netafim.atendimento.dominio.OrigemDaAbertura
import com.example.netafim.atendimento.dominio.alteracoesDaSelecao
import com.example.netafim.atendimento.dominio.comSelecaoAjustadaAoCatalogo
import com.example.netafim.atendimento.dominio.comoOrigemDaAbertura
import com.example.netafim.atendimento.dominio.comoSolicitacao
import com.example.netafim.atendimento.dominio.erroDoResultado
import com.example.netafim.atendimento.dominio.limparParaOrigem
import com.example.netafim.atendimento.dominio.observarCatalogoDeProblemas
import com.example.netafim.atendimento.dominio.validar
import com.example.netafim.atendimento.ui.lista.ESPERA_SEM_TELA_MS
import com.example.netafim.core.modelo.AtendimentoRepository
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.Cultura
import com.example.netafim.core.modelo.Distribuidor
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas
import com.example.netafim.core.modelo.ResultadoDaAcao
import com.example.netafim.core.modelo.sessao.SessaoDoUsuario
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

// Estado do formulário de abertura de atendimento.
//
// gerarId e relogio entram pelo construtor, com o valor de produção como padrão (UUID aleatório e a hora do
// aparelho), por dois motivos: o teste passa valores fixos e confere exatamente o que foi enviado, sem
// depender da hora real nem de um UUID sorteado; e a fábrica da navegação não precisa conhecer os dois.
// O UUID é gerado aqui, no aparelho, porque é ele que garante que reenviar o mesmo atendimento não duplica.
// Por isso o id da tentativa em curso é guardado (idDoEnvio) e reaproveitado em todo reenvio.
// estadoDaBusca é a situação da busca do catálogo de problemas, que vem do app. Nulo quer dizer que ninguém informou.
class AbrirAtendimentoViewModel(
    private val repositorio: AtendimentoRepository,
    private val sessao: SessaoDoUsuario,
    private val gerarId: () -> String = { UUID.randomUUID().toString() },
    private val relogio: () -> Instant = { Instant.now() },
    estadoDaBusca: StateFlow<EstadoDaBuscaDoCatalogoDeProblemas>? = null,
) : ViewModel() {

    // Catálogos guardados no aparelho, para os chips de cultura e o menu de distribuidor.
    val culturas: StateFlow<List<Cultura>> = repositorio.observarCulturas()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(ESPERA_SEM_TELA_MS), emptyList())
    val distribuidores: StateFlow<List<Distribuidor>> = repositorio.observarDistribuidores()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(ESPERA_SEM_TELA_MS), emptyList())

    // Origem da abertura de quem está logado, para a tela saber que campos desenhar (cada origem tem o seu
    // conjunto). Nula quando ninguém está logado ou quando o usuário não pode abrir (cliente ou distribuidor
    // sem organização). O valor inicial já é o da sessão atual, para a tela não piscar o formulário errado
    // antes da primeira coleta.
    val origem: StateFlow<OrigemDaAbertura?> = sessao.usuario
        .map { it?.comoOrigemDaAbertura() }
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(ESPERA_SEM_TELA_MS),
            sessao.usuario.value?.comoOrigemDaAbertura(),
        )

    private val _formulario = MutableStateFlow(FormularioAbertura())
    val formulario: StateFlow<FormularioAbertura> = _formulario.asStateFlow()

    // O catálogo de problemas dos dois motivos que têm um, com a situação da busca no servidor. Não depende do motivo
    // escolhido de propósito: trocar de motivo só muda a pergunta feita a ele, sem consulta nova e sem passar por vazio.
    // O valor inicial é o Carregando, que vale até o banco local responder.
    val catalogo: StateFlow<CatalogoDeProblemasNaTela> = repositorio.observarCatalogoDeProblemas(estadoDaBusca)
        .stateIn(
            viewModelScope,
            SharingStarted.WhileSubscribed(ESPERA_SEM_TELA_MS),
            CatalogoDeProblemasNaTela(),
        )

    // Categorias de problema aplicáveis ao motivo selecionado no formulário.
    val categorias: StateFlow<List<CategoriaDeProblema>> =
        combine(_formulario.map { it.motivo }.distinctUntilChanged(), catalogo) { motivo, catalogo ->
            catalogo.categorias(motivo)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(ESPERA_SEM_TELA_MS), emptyList())

    // O que mudou na seleção de problemas porque o catálogo mudou depois de a pessoa marcar. Sai do formulário e do
    // catálogo do motivo que está na tela, então reage aos dois: uma sincronização no meio do preenchimento ou um
    // toque que desmarca o item atualizam o aviso na hora, sem precisar de tentativa de envio. Com o catálogo
    // desconhecido (carregando ou indisponível) não há com o que comparar, e o valor é sem alterações. Com o motivo
    // sem nenhuma categoria (situação Vazio) a comparação vale, e a seleção antiga conta como removida.
    val alteracoesNaSelecao: StateFlow<AlteracoesDaSelecao> =
        combine(_formulario, catalogo) { formulario, catalogo ->
            alteracoesDaSelecao(formulario, catalogo.categoriasConhecidas(formulario.motivo))
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(ESPERA_SEM_TELA_MS), AlteracoesDaSelecao())

    // Erros por campo. Começam vazios (ninguém é avisado de erro antes de tentar enviar).
    private val _erros = MutableStateFlow(ErrosFormulario())
    val erros: StateFlow<ErrosFormulario> = _erros.asStateFlow()

    private val _enviando = MutableStateFlow(false)
    val enviando: StateFlow<Boolean> = _enviando.asStateFlow()

    // Erro do repositório ou da sessão no último envio, ou nulo.
    private val _erro = MutableStateFlow<ErroAoSalvar?>(null)
    val erro: StateFlow<ErroAoSalvar?> = _erro.asStateFlow()

    // Id do atendimento criado, quando o envio deu Sucesso (salvo no aparelho). A navegação usa para abrir o
    // detalhe dele. Nulo enquanto nada foi aberto.
    private val _aberto = MutableStateFlow<String?>(null)
    val aberto: StateFlow<String?> = _aberto.asStateFlow()

    // Depois da primeira tentativa de envio, os erros passam a ser recalculados a cada mudança, para sumirem
    // conforme a pessoa corrige os campos.
    private var tentouEnviar = false

    // Id do atendimento que está sendo aberto. Nasce no primeiro envio e é reaproveitado em todo reenvio depois
    // de um erro: se a primeira tentativa chegou a gravar o atendimento e só a resposta se perdeu, reenviar
    // com o mesmo id não cria um segundo atendimento. Não precisa ser limpo depois do Sucesso porque a tela
    // sai (e o próximo atendimento nasce de um ViewModel novo).
    private var idDoEnvio: String? = null

    init {
        // Se a origem de quem está logado mudar com o formulário aberto (outro usuário entra na sessão, por
        // exemplo), o que foi preenchido para a origem anterior e não vale na nova é descartado: um
        // distribuidor escolhido como cliente final não pode ficar escondido no estado e valer numa origem que
        // nem o desenha. Os campos comuns são mantidos. Os erros por campo voltam a zero, porque eram de outra
        // origem, e a validação só reaparece depois da próxima tentativa de envio. distinctUntilChanged evita
        // limpar quando a sessão muda sem mudar de origem (a primeira emissão só confirma o estado inicial).
        viewModelScope.launch {
            sessao.usuario
                .map { it?.comoOrigemDaAbertura()?.origem }
                .distinctUntilChanged()
                .collect { novaOrigem ->
                    _formulario.update { it.limparParaOrigem(novaOrigem) }
                    _erros.value = ErrosFormulario()
                    tentouEnviar = false
                }
        }
    }

    fun alterar(novo: FormularioAbertura) {
        _formulario.value = novo
        // Sem origem (ninguém logado ou usuário que não pode abrir) não há contra o que validar.
        val origem = sessao.usuario.value?.comoOrigemDaAbertura() ?: return
        if (tentouEnviar) _erros.value = validarNaOrigem(novo, origem)
    }

    // A pessoa aceitou o aviso de catálogo alterado: a seleção de problemas passa a seguir o catálogo atual. Passa por
    // alterar para os erros serem recalculados quando já houve uma tentativa de envio. Os itens que ainda precisam de
    // escolha (um subitem novo, por exemplo) ficam pendentes, e o envio continua barrado até a pessoa escolher.
    // Depende de o catálogo estar sendo coletado, como o resto do formulário.
    fun revisarSelecao() {
        val formulario = _formulario.value
        alterar(formulario.comSelecaoAjustadaAoCatalogo(catalogo.value.categoriasConhecidas(formulario.motivo)))
    }

    // A validação montada num lugar só, para alterar e enviar nunca cobrarem coisas diferentes: a origem diz quais
    // campos existem, o contato da sessão dispensa o campo de contato e o catálogo diz o que cada categoria de
    // problema pede.
    // As categorias saem do catálogo pelo motivo do próprio formulário que está sendo validado, então nunca são as do
    // motivo anterior. Enquanto ele não está disponível a lista é vazia, e lista vazia bloqueia Pós-venda e Digital
    // Farming, porque não há problema que sirva.
    // catalogo.value só é confiável com alguém coletando o fluxo (a tela coleta, e os testes usam manterColetando).
    // O catálogo que vai para validar continua sendo a lista do motivo, vazia enquanto o catálogo não chega: é ela que
    // mantém o envio barrado por falta de problema nessas situações, como sempre foi. Já o indicador de catálogo
    // alterado sai da comparação própria do ViewModel (categoriasConhecidas), que não confunde catálogo que ainda
    // não chegou com catálogo sem categorias.
    private fun validarNaOrigem(formulario: FormularioAbertura, origem: OrigemDaAbertura): ErrosFormulario {
        val catalogoAtual = catalogo.value
        val erros = validar(formulario, origem.origem, origem.contatoDaSessao, catalogoAtual.categorias(formulario.motivo))
        val alterado = alteracoesDaSelecao(formulario, catalogoAtual.categoriasConhecidas(formulario.motivo)).houveAlteracao
        return erros.copy(catalogoAlterado = alterado)
    }

    fun enviar() {
        // Sem usuário logado não há origem nem solicitante: não faz nada e não chama o repositório.
        val usuario = sessao.usuario.value ?: return

        tentouEnviar = true
        // Cada tentativa começa sem o aviso da anterior: se esta parar na validação, o que vale são os erros
        // dos campos, e não uma recusa antiga do servidor. Fica antes da trava porque, com um envio em
        // andamento, o erro já foi limpo quando ele começou.
        _erro.value = null
        // Cliente ou distribuidor sem organização não pode abrir (a API recusaria): mostra "sem permissão" sem
        // chamar o repositório. A regra é a do usuário da sessão, a mesma que as listas usam.
        if (usuario.semOrganizacao) {
            _erro.value = ErroAoSalvar.SemPermissao
            return
        }
        // A origem e os ids da sessão saem do usuário, e vêm antes da validação porque é a origem que diz
        // quais campos são obrigatórios. Com organização (ou sendo Netafim) ela sempre existe; o retorno só
        // cobre o tipo, que o compilador não sabe que já foi conferido acima.
        val origem = usuario.comoOrigemDaAbertura() ?: return

        val formulario = _formulario.value
        val erros = validarNaOrigem(formulario, origem)
        _erros.value = erros
        if (!erros.valido) return

        // Envio duplo: liga a trava e confere a anterior num passo só, e por isso fica depois das saídas acima
        // (usuário sem organização ou formulário inválido não podem deixar a trava ligada). Com um envio em
        // andamento o segundo toque é ignorado.
        if (!_enviando.compareAndSet(false, true)) return

        val id = idDoEnvio ?: gerarId().also { idDoEnvio = it }
        val solicitacao = comoSolicitacao(
            formulario = formulario,
            id = id,
            origem = origem,
            abertoEm = relogio(),
            // O mesmo catálogo que acabou de validar, para a solicitação levar só o que foi conferido.
            categorias = catalogo.value.categorias(formulario.motivo),
        )
        if (solicitacao == null) {
            // Não deveria acontecer (o formulário já foi validado), mas se acontecer a trava é desligada.
            _enviando.value = false
            return
        }

        viewModelScope.launch {
            val resultado = repositorio.abrirAtendimento(solicitacao)
            _erro.value = erroDoResultado(resultado)
            if (resultado == ResultadoDaAcao.Sucesso) _aberto.value = solicitacao.id
            _enviando.value = false
        }
    }

    // A tela chama quando o aviso de erro já foi lido.
    fun dispensarErro() {
        _erro.value = null
    }

    companion object {
        // Na produção vale o gerador de id e o relógio padrão; só os testes trocam.
        fun fabrica(repositorio: AtendimentoRepository, sessao: SessaoDoUsuario): ViewModelProvider.Factory =
            viewModelFactory { initializer { AbrirAtendimentoViewModel(repositorio, sessao) } }
    }
}
