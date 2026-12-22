package com.example.netafim.atendimento.ui.abrir

import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuAnchorType
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.netafim.atendimento.R
import com.example.netafim.atendimento.dominio.CatalogoDeProblemasNaTela
import com.example.netafim.atendimento.dominio.ErroAoSalvar
import com.example.netafim.atendimento.dominio.ErroCampo
import com.example.netafim.atendimento.dominio.ErrosFormulario
import com.example.netafim.atendimento.dominio.EstadoDoCatalogoNaTela
import com.example.netafim.atendimento.dominio.FormularioAbertura
import com.example.netafim.atendimento.dominio.LIMITE_CIDADE
import com.example.netafim.atendimento.dominio.LIMITE_CONTATO
import com.example.netafim.atendimento.dominio.LIMITE_DE_PROBLEMAS
import com.example.netafim.atendimento.dominio.LIMITE_NOME_FAZENDA
import com.example.netafim.atendimento.dominio.LIMITE_NOME_PRODUTOR
import com.example.netafim.atendimento.dominio.LIMITE_NUMERO_PROJETO_BR
import com.example.netafim.atendimento.dominio.comCategoriaAlternada
import com.example.netafim.atendimento.dominio.comCulturaAlternada
import com.example.netafim.atendimento.dominio.comMotivo
import com.example.netafim.atendimento.dominio.comSubitemAlternado
import com.example.netafim.atendimento.dominio.comTipoVenda
import com.example.netafim.atendimento.dominio.pedeNecessidade
import com.example.netafim.atendimento.dominio.temCatalogoDeProblemas
import com.example.netafim.atendimento.dominio.tipoVendaEfetivo
import com.example.netafim.atendimento.ui.comum.AvisoDeErro
import com.example.netafim.atendimento.ui.comum.AvisoDeCatalogoAlterado
import com.example.netafim.atendimento.ui.comum.AvisoDoCatalogoDeProblemas
import com.example.netafim.atendimento.ui.comum.BarraDoAtendimento
import com.example.netafim.atendimento.ui.comum.ChipDeSelecao
import com.example.netafim.atendimento.ui.comum.MensagemDeErro
import com.example.netafim.atendimento.ui.comum.Rotulo
import com.example.netafim.atendimento.ui.comum.SeletorDeProblemas
import com.example.netafim.atendimento.ui.comum.TemaDePreview
import com.example.netafim.atendimento.ui.comum.coresDoCampo
import com.example.netafim.atendimento.ui.comum.formaDoCampo
import com.example.netafim.atendimento.ui.comum.rotulo
import com.example.netafim.core.modelo.AreaDoSetor
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.Cultura
import com.example.netafim.core.modelo.Distribuidor
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.OrigemAtendimento
import com.example.netafim.core.modelo.ProblemaDaSolicitacao
import com.example.netafim.core.modelo.SubcategoriaDeProblema
import com.example.netafim.core.modelo.TipoVenda

// Formulário de abertura de atendimento. Tela sem estado: mostra o formulário e os erros que receber e
// devolve cada mudança por aoAlterar. Quem valida e quem envia é o chamador.
// "origem" diz quem está abrindo e, com isso, quais campos aparecem (cada origem tem os seus, conforme o
// formulário de solicitação da Netafim). "enviando" desabilita o botão e os campos enquanto a solicitação
// está a caminho. "erro" é o do último envio (nulo quando não há), separado dos erros por campo: é o que o
// repositório ou a sessão recusaram depois que o formulário já estava válido.
// "pedeContato" é verdadeiro quando o cadastro de quem está logado não tem um telefone que sirva de contato. Quem
// decide é o chamador, que conhece a sessão; a tela só mostra ou esconde o campo.
// "catalogo" é o catálogo de problemas do aparelho, com os dois motivos que têm um e a situação da busca. A tela pergunta
// a ele pelo motivo escolhido.
// "catalogoAlterado" diz que o catálogo mudou depois que a pessoa marcou os problemas e que a seleção já não bate com
// ele; a tela avisa e oferece "Atualizar seleção" ("aoAtualizarSelecao"). O erro de envio por esse motivo vem em
// erros.catalogoAlterado.
@Composable
fun AbrirAtendimentoTela(
    formulario: FormularioAbertura,
    origem: OrigemAtendimento,
    pedeContato: Boolean,
    erros: ErrosFormulario,
    culturas: List<Cultura>,
    distribuidores: List<Distribuidor>,
    catalogo: CatalogoDeProblemasNaTela,
    catalogoAlterado: Boolean,
    enviando: Boolean,
    erro: ErroAoSalvar?,
    aoAlterar: (FormularioAbertura) -> Unit,
    aoEnviar: () -> Unit,
    aoDispensarErro: () -> Unit,
    aoAtualizarSelecao: () -> Unit,
    aoVoltar: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val habilitado = !enviando
    // imePadding levanta o conteúdo quando o teclado abre, para ele não cobrir o botão.
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .imePadding(),
    ) {
        BarraDoAtendimento(titulo = stringResource(R.string.atendimento_abrir_titulo), aoVoltar = aoVoltar)
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            // O tipo de venda abre o formulário em todas as origens, com o Nº do projeto logo abaixo quando é Projeto.
            // Depois vem o que é de cada origem, na ordem do formulário de solicitação da Netafim:
            // - cliente final: distribuidor, cidade, nome da fazenda, cultura e motivo;
            // - distribuidor: nome do produtor, cidade, cultura e motivo;
            // - Netafim: área ou setor, nome do produtor, cidade, cultura e motivo.
            // O fim volta a ser igual para todas: os problemas e a descrição, que dependem do motivo e por isso ficam
            // abaixo dele, e o contato, só para quem não tem um telefone que sirva no cadastro.
            val ehCliente = origem == OrigemAtendimento.CLIENTE_FINAL
            val ehNetafim = origem == OrigemAtendimento.NETAFIM
            // Aparece em todos os motivos e começa sem nenhuma opção marcada. comTipoVenda, e não um copy direto,
            // porque sair de Projeto também apaga o Nº do projeto, que deixa de existir na tela.
            SecaoTipoVenda(
                escolhido = tipoVendaEfetivo(formulario),
                erro = erros.tipoVenda,
                habilitado = habilitado,
                aoEscolher = { aoAlterar(formulario.comTipoVenda(it)) },
            )
            // Nº do projeto: só existe em venda de projeto e é opcional. O único erro possível é passar do limite.
            if (formulario.tipoVenda == TipoVenda.PROJETO) {
                CampoDeTexto(
                    rotulo = stringResource(R.string.atendimento_abrir_numero_projeto_br),
                    valor = formulario.numeroProjetoBr,
                    aoMudar = { aoAlterar(formulario.copy(numeroProjetoBr = it)) },
                    erro = erros.numeroProjetoBr,
                    textoObrigatorio = null,
                    limite = LIMITE_NUMERO_PROJETO_BR,
                    teclado = KeyboardType.Text,
                    acao = ImeAction.Next,
                    habilitado = habilitado,
                )
            }
            if (ehCliente) {
                CampoDistribuidor(
                    distribuidores = distribuidores,
                    escolhido = formulario.idDistribuidor,
                    habilitado = habilitado,
                    aoEscolher = { aoAlterar(formulario.copy(idDistribuidor = it)) },
                )
            }
            if (ehNetafim) {
                SecaoAreaSetor(
                    escolhida = formulario.areaSetor,
                    erro = erros.areaSetor,
                    habilitado = habilitado,
                    aoEscolher = { aoAlterar(formulario.copy(areaSetor = it)) },
                )
            }
            // O distribuidor e a Netafim abrem em nome de um produtor; o cliente final é o próprio produtor.
            if (ehNetafim || origem == OrigemAtendimento.DISTRIBUIDOR) {
                CampoDeTexto(
                    rotulo = stringResource(R.string.atendimento_abrir_nome_produtor),
                    valor = formulario.nomeProdutor,
                    aoMudar = { aoAlterar(formulario.copy(nomeProdutor = it)) },
                    erro = erros.nomeProdutor,
                    textoObrigatorio = R.string.atendimento_abrir_erro_nome_produtor,
                    limite = LIMITE_NOME_PRODUTOR,
                    teclado = KeyboardType.Text,
                    acao = ImeAction.Next,
                    habilitado = habilitado,
                )
            }
            CampoDeTexto(
                rotulo = stringResource(R.string.atendimento_abrir_cidade),
                valor = formulario.cidade,
                aoMudar = { aoAlterar(formulario.copy(cidade = it)) },
                erro = erros.cidade,
                textoObrigatorio = R.string.atendimento_abrir_erro_cidade,
                limite = LIMITE_CIDADE,
                teclado = KeyboardType.Text,
                acao = ImeAction.Next,
                habilitado = habilitado,
            )
            // Nome da fazenda só no formulário do cliente final.
            if (ehCliente) {
                CampoDeTexto(
                    rotulo = stringResource(R.string.atendimento_abrir_nome_fazenda),
                    valor = formulario.nomeFazenda,
                    aoMudar = { aoAlterar(formulario.copy(nomeFazenda = it)) },
                    erro = erros.nomeFazenda,
                    textoObrigatorio = R.string.atendimento_abrir_erro_nome_fazenda,
                    limite = LIMITE_NOME_FAZENDA,
                    teclado = KeyboardType.Text,
                    acao = ImeAction.Next,
                    habilitado = habilitado,
                )
            }
            SecaoCulturas(
                culturas = culturas,
                marcadas = formulario.culturas,
                erro = erros.culturas,
                habilitado = habilitado,
                aoAlternar = { aoAlterar(formulario.comCulturaAlternada(it)) },
            )
            SecaoMotivo(
                escolhido = formulario.motivo,
                erro = erros.motivo,
                habilitado = habilitado,
                aoEscolher = { aoAlterar(formulario.comMotivo(it)) },
            )
            val motivo = formulario.motivo
            // Problemas: só em Pós-venda e Digital Farming, que são os motivos com catálogo. Nos outros a API recusa a
            // lista, então a seção nem aparece, e sem motivo escolhido também não.
            // O estado e as categorias saem do catálogo na hora do desenho, pelo motivo que está no formulário. Assim uma
            // troca nunca mostra os chips do motivo anterior nem passa pela mensagem de vazio.
            if (motivo.temCatalogoDeProblemas()) {
                SecaoProblemas(
                    estadoDoCatalogo = catalogo.estado(motivo),
                    categorias = catalogo.categorias(motivo),
                    selecionados = formulario.problemas,
                    erro = erros.problemas,
                    erroDoSubitem = erros.subitens,
                    catalogoAlterado = catalogoAlterado,
                    erroDoCatalogoAlterado = erros.catalogoAlterado,
                    habilitado = habilitado,
                    aoAtualizarSelecao = aoAtualizarSelecao,
                    aoAlternarCategoria = { aoAlterar(formulario.comCategoriaAlternada(it.id)) },
                    aoAlternarSubitem = { categoria, subitem ->
                        aoAlterar(formulario.comSubitemAlternado(categoria.id, subitem.id))
                    },
                )
            }
            // Descrição: só depois de escolher o motivo, porque é ele que diz o que descrever (o problema, a dúvida ou
            // a necessidade). Trocar de motivo muda o rótulo e mantém o texto já digitado.
            if (motivo != null) {
                CampoDeTexto(
                    rotulo = stringResource(rotuloDaDescricao(motivo)),
                    valor = formulario.descricao,
                    aoMudar = { aoAlterar(formulario.copy(descricao = it)) },
                    erro = erros.descricao,
                    textoObrigatorio = erroDaDescricao(motivo),
                    // A descrição não tem limite de tamanho, nem no domínio nem na API. O único erro dela é o de
                    // obrigatório, então o limite não entra na mensagem.
                    limite = 0,
                    teclado = KeyboardType.Text,
                    // Em várias linhas a tecla de ação do teclado quebra a linha, em vez de ir para o próximo campo.
                    acao = ImeAction.Default,
                    habilitado = habilitado,
                    alturaMinima = ALTURA_DA_DESCRICAO,
                )
            }
            // Contato: some quando o telefone do cadastro já serve. Nesse caso é ele que vai na solicitação, e pedir
            // de novo seria cobrar um dado que o app já tem.
            if (pedeContato) {
                CampoDeTexto(
                    rotulo = stringResource(R.string.atendimento_abrir_contato),
                    valor = formulario.contato,
                    aoMudar = { aoAlterar(formulario.copy(contato = it)) },
                    erro = erros.contato,
                    textoObrigatorio = R.string.atendimento_abrir_erro_contato,
                    limite = LIMITE_CONTATO,
                    teclado = KeyboardType.Phone,
                    acao = ImeAction.Done,
                    habilitado = habilitado,
                )
            }
            // Erro do envio logo acima do botão, depois de todos os campos: aparecer aqui não move nenhum campo.
            if (erro != null) {
                AvisoDeErro(erro = erro, aoDispensar = aoDispensarErro)
            }
            BotaoEnviar(enviando = enviando, aoEnviar = aoEnviar)
        }
    }
}

// Altura mínima da caixa da descrição, a do wireframe. Com mais texto ela cresce.
private val ALTURA_DA_DESCRICAO = 96.dp

// Nome do campo de descrição em cada motivo. A divisão entre necessidade e o resto é a do domínio, a mesma que decide
// em que campo da API o texto vai. Dúvidas vai junto com os problemas na API, mas para quem preenche é outra pergunta.
@StringRes
private fun rotuloDaDescricao(motivo: MotivoAtendimento): Int = when {
    motivo.pedeNecessidade() -> R.string.atendimento_abrir_descricao_necessidade
    motivo == MotivoAtendimento.DUVIDAS -> R.string.atendimento_abrir_descricao_duvida
    else -> R.string.atendimento_abrir_descricao_problema
}

// Erro da descrição vazia, com a mesma divisão do rótulo, para a mensagem repetir o nome que está acima do campo.
@StringRes
private fun erroDaDescricao(motivo: MotivoAtendimento): Int = when {
    motivo.pedeNecessidade() -> R.string.atendimento_abrir_erro_descricao_necessidade
    motivo == MotivoAtendimento.DUVIDAS -> R.string.atendimento_abrir_erro_descricao_duvida
    else -> R.string.atendimento_abrir_erro_descricao_problema
}

// Texto do erro de um campo. O limite entra na mensagem de "muito longo". Campo opcional não tem mensagem de
// obrigatório (nulo), porque a validação nunca aponta esse erro nele.
@Composable
private fun textoDoErro(erro: ErroCampo, @StringRes obrigatorio: Int?, limite: Int): String = when (erro) {
    ErroCampo.OBRIGATORIO -> obrigatorio?.let { stringResource(it) }.orEmpty()
    ErroCampo.MUITO_LONGO -> stringResource(R.string.atendimento_abrir_erro_muito_longo, limite)
}

// Motivo: lista de cartões de seleção única, um por motivo que o cliente pode escolher.
@Composable
private fun SecaoMotivo(
    escolhido: MotivoAtendimento?,
    erro: ErroCampo?,
    habilitado: Boolean,
    aoEscolher: (MotivoAtendimento) -> Unit,
) {
    Column {
        Rotulo(stringResource(R.string.atendimento_abrir_motivo))
        Spacer(Modifier.size(8.dp))
        // selectableGroup faz o leitor de tela anunciar o conjunto como um grupo de opções.
        Column(modifier = Modifier.selectableGroup(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MotivoAtendimento.motivosDoCliente.forEach { motivo ->
                CartaoDeMotivo(
                    motivo = motivo,
                    selecionado = motivo == escolhido,
                    habilitado = habilitado,
                    aoClicar = { aoEscolher(motivo) },
                )
            }
        }
        if (erro != null) {
            MensagemDeErro(textoDoErro(erro, R.string.atendimento_abrir_erro_motivo, limite = 0))
        }
    }
}

// Cartão de um motivo: botão de rádio à esquerda e nome em negrito. O selecionado ganha borda de 2dp
// na cor primary; os demais têm borda de 1dp em outlineVariant.
@Composable
private fun CartaoDeMotivo(
    motivo: MotivoAtendimento,
    selecionado: Boolean,
    habilitado: Boolean,
    aoClicar: () -> Unit,
) {
    val forma = RoundedCornerShape(12.dp)
    val borda = if (selecionado) {
        BorderStroke(2.dp, MaterialTheme.colorScheme.primary)
    } else {
        BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant)
    }
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .border(borda, forma)
            .clip(forma)
            .selectable(selected = selecionado, enabled = habilitado, role = Role.RadioButton, onClick = aoClicar)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // O toque é tratado pelo cartão inteiro; o rádio é só o desenho do estado.
        RadioButton(selected = selecionado, onClick = null, enabled = habilitado)
        Spacer(Modifier.width(12.dp))
        Text(
            text = stringResource(motivo.rotulo()),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Bold,
        )
    }
}

// Culturas: chips de seleção múltipla, quebrando de linha quando não cabem.
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SecaoCulturas(
    culturas: List<Cultura>,
    marcadas: Set<Int>,
    erro: ErroCampo?,
    habilitado: Boolean,
    aoAlternar: (Int) -> Unit,
) {
    Column {
        Rotulo(stringResource(R.string.atendimento_abrir_cultura))
        Spacer(Modifier.size(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            culturas.forEach { cultura ->
                ChipDeSelecao(
                    texto = cultura.nome,
                    marcado = cultura.id in marcadas,
                    habilitado = habilitado,
                    aoClicar = { aoAlternar(cultura.id) },
                )
            }
        }
        // Cultura só tem o erro de obrigatório; o limite não entra na mensagem.
        if (erro != null) {
            MensagemDeErro(textoDoErro(erro, R.string.atendimento_abrir_erro_cultura, limite = 0))
        }
    }
}

// Problemas do motivo escolhido: os chips das categorias e, em cada uma marcada, o campo dos subitens.
// Fora do Disponivel não há o que escolher, então o título fica e o aviso do estado entra no lugar dos chips.
@Composable
private fun SecaoProblemas(
    estadoDoCatalogo: EstadoDoCatalogoNaTela,
    categorias: List<CategoriaDeProblema>,
    selecionados: Set<ProblemaDaSolicitacao>,
    erro: ErroCampo?,
    erroDoSubitem: ErroCampo?,
    catalogoAlterado: Boolean,
    erroDoCatalogoAlterado: Boolean,
    habilitado: Boolean,
    aoAtualizarSelecao: () -> Unit,
    aoAlternarCategoria: (CategoriaDeProblema) -> Unit,
    aoAlternarSubitem: (CategoriaDeProblema, SubcategoriaDeProblema) -> Unit,
) {
    val titulo = stringResource(R.string.atendimento_abrir_problemas)
    if (estadoDoCatalogo == EstadoDoCatalogoNaTela.Disponivel) {
        // O aviso fica acima do seletor. A mensagem de erro de envio só aparece junto dele: se a pessoa desfez a
        // diferença sozinha (marcando de novo), o aviso some e o erro antigo some com ele.
        if (catalogoAlterado) {
            AvisoDeCatalogoAlterado(comErro = erroDoCatalogoAlterado, aoAtualizar = aoAtualizarSelecao)
            Spacer(Modifier.size(12.dp))
        }
        SeletorDeProblemas(
            rotulo = titulo,
            categorias = categorias,
            selecionados = selecionados,
            erro = erro?.let { textoDoErroDeProblemas(it) },
            // O subitem só tem o erro de falta de escolha, então o texto é um só.
            erroDoSubitem = erroDoSubitem?.let { stringResource(R.string.atendimento_abrir_erro_subitem) },
            habilitado = habilitado,
            aoAlternarCategoria = aoAlternarCategoria,
            aoAlternarSubitem = aoAlternarSubitem,
        )
    } else {
        Column {
            Rotulo(titulo)
            Spacer(Modifier.size(8.dp))
            // Com o motivo sem nenhuma categoria (Vazio) a seleção antiga ainda existe, só que escondida: o aviso e o
            // botão aparecem acima da mensagem de catálogo vazio, e o botão limpa essa seleção. Carregando e
            // Indisponivel não chegam aqui com alteração, porque nesses estados o catálogo é desconhecido.
            if (catalogoAlterado && estadoDoCatalogo == EstadoDoCatalogoNaTela.Vazio) {
                AvisoDeCatalogoAlterado(comErro = erroDoCatalogoAlterado, aoAtualizar = aoAtualizarSelecao)
                Spacer(Modifier.size(12.dp))
            }
            AvisoDoCatalogoDeProblemas(estado = estadoDoCatalogo, comErro = erro != null)
        }
    }
}

// Texto do erro da seção de problemas. Não usa o textoDoErro porque aqui MUITO_LONGO é quantidade de itens marcados, e
// aquele texto diria "caracteres".
@Composable
private fun textoDoErroDeProblemas(erro: ErroCampo): String = when (erro) {
    ErroCampo.OBRIGATORIO -> stringResource(R.string.atendimento_abrir_erro_problemas)
    ErroCampo.MUITO_LONGO ->
        stringResource(R.string.atendimento_abrir_erro_problemas_muito_longo, LIMITE_DE_PROBLEMAS)
}

// Campo de texto com o rótulo acima. O rótulo, o campo e a mensagem de erro formam um
// só item para o leitor de tela (mergeDescendants): ele lê o rótulo, o campo de edição e o erro juntos.
// textoObrigatorio é a mensagem do campo vazio. Nulo quer dizer campo opcional, e aí o rótulo sai sem o asterisco.
// alturaMinima é só para texto longo: com ela o campo aceita várias linhas, começa nessa altura e cresce com o que
// for digitado. Sem ela é o campo de uma linha, na altura padrão.
@Composable
private fun CampoDeTexto(
    rotulo: String,
    valor: String,
    aoMudar: (String) -> Unit,
    erro: ErroCampo?,
    @StringRes textoObrigatorio: Int?,
    limite: Int,
    teclado: KeyboardType,
    acao: ImeAction,
    habilitado: Boolean,
    alturaMinima: Dp? = null,
) {
    Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Rotulo(rotulo, obrigatorio = textoObrigatorio != null)
        Spacer(Modifier.size(8.dp))
        TextField(
            value = valor,
            onValueChange = aoMudar,
            modifier = Modifier
                .fillMaxWidth()
                .then(if (alturaMinima != null) Modifier.heightIn(min = alturaMinima) else Modifier),
            enabled = habilitado,
            isError = erro != null,
            singleLine = alturaMinima == null,
            shape = formaDoCampo,
            colors = coresDoCampo(),
            keyboardOptions = KeyboardOptions(keyboardType = teclado, imeAction = acao),
        )
        if (erro != null) {
            MensagemDeErro(textoDoErro(erro, textoObrigatorio, limite))
        }
    }
}

// Distribuidor: menu suspenso somente leitura com os distribuidores e a opção "Sem distribuidor". O campo é
// opcional (decisão da Netafim de 18/11/2026): quem não tem distribuidor padrão segue sem escolher, e quem já
// escolheu pode voltar atrás com "Sem distribuidor". Por ser opcional não tem erro nem asterisco; um texto de
// apoio abaixo explica para onde vai o atendimento sem distribuidor.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun CampoDistribuidor(
    distribuidores: List<Distribuidor>,
    escolhido: Int?,
    habilitado: Boolean,
    aoEscolher: (Int?) -> Unit,
) {
    // Só o abrir e fechar do menu fica guardado aqui; a escolha em si volta para o chamador.
    var aberto by remember { mutableStateOf(false) }
    // Sem escolha o valor fica vazio e o placeholder mostra "Selecione o distribuidor".
    val nomeExibido = distribuidores.firstOrNull { it.id == escolhido }?.nome.orEmpty()
    Column(modifier = Modifier.semantics(mergeDescendants = true) {}) {
        Rotulo(stringResource(R.string.atendimento_abrir_distribuidor), obrigatorio = false)
        Spacer(Modifier.size(8.dp))
        ExposedDropdownMenuBox(expanded = aberto && habilitado, onExpandedChange = { aberto = it }) {
            TextField(
                value = nomeExibido,
                onValueChange = {},
                readOnly = true,
                enabled = habilitado,
                singleLine = true,
                placeholder = { Text(stringResource(R.string.atendimento_abrir_distribuidor_selecione)) },
                shape = formaDoCampo,
                colors = coresDoCampo(),
                trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = aberto) },
                modifier = Modifier
                    .menuAnchor(MenuAnchorType.PrimaryNotEditable)
                    .fillMaxWidth(),
            )
            ExposedDropdownMenu(expanded = aberto && habilitado, onDismissRequest = { aberto = false }) {
                // Volta ao estado sem distribuidor (nulo), que é uma escolha válida.
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.atendimento_abrir_distribuidor_nenhum)) },
                    onClick = {
                        aoEscolher(null)
                        aberto = false
                    },
                )
                distribuidores.forEach { distribuidor ->
                    DropdownMenuItem(
                        text = { Text(distribuidor.nome) },
                        onClick = {
                            aoEscolher(distribuidor.id)
                            aberto = false
                        },
                    )
                }
            }
        }
        // Texto de apoio dentro da mesma coluna com mergeDescendants, para o leitor de tela ler junto do campo.
        Text(
            text = stringResource(R.string.atendimento_abrir_distribuidor_apoio),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 4.dp),
        )
    }
}

// Área ou setor da Netafim: um chip de seleção única por área, quebrando de linha quando não cabem. Só
// aparece para a origem Netafim. Usa os mesmos chips das culturas e do tipo de venda.
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SecaoAreaSetor(
    escolhida: AreaDoSetor?,
    erro: ErroCampo?,
    habilitado: Boolean,
    aoEscolher: (AreaDoSetor) -> Unit,
) {
    Column {
        Rotulo(stringResource(R.string.atendimento_abrir_area_setor))
        Spacer(Modifier.size(8.dp))
        // selectableGroup faz o leitor de tela anunciar as áreas como um grupo de opções.
        FlowRow(
            modifier = Modifier.selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            AreaDoSetor.entries.forEach { area ->
                ChipDeSelecao(
                    texto = stringResource(area.rotulo()),
                    marcado = area == escolhida,
                    habilitado = habilitado,
                    aoClicar = { aoEscolher(area) },
                )
            }
        }
        // Área só tem o erro de obrigatório; o limite não entra na mensagem.
        if (erro != null) {
            MensagemDeErro(textoDoErro(erro, R.string.atendimento_abrir_erro_area_setor, limite = 0))
        }
    }
}

// Tipo de venda: dois chips de seleção única, obrigatório e sem opção pré-marcada. "escolhido" vem de
// tipoVendaEfetivo e é nulo até o usuário escolher; sem escolha, o erro aparece depois da tentativa de envio.
@Composable
private fun SecaoTipoVenda(
    escolhido: TipoVenda?,
    erro: ErroCampo?,
    habilitado: Boolean,
    aoEscolher: (TipoVenda) -> Unit,
) {
    Column {
        Rotulo(stringResource(R.string.atendimento_abrir_tipo_venda))
        Spacer(Modifier.size(8.dp))
        // selectableGroup faz o leitor de tela anunciar as opções como um grupo.
        Row(modifier = Modifier.selectableGroup(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ChipDeSelecao(
                texto = stringResource(TipoVenda.PROJETO.rotulo()),
                marcado = escolhido == TipoVenda.PROJETO,
                habilitado = habilitado,
                aoClicar = { aoEscolher(TipoVenda.PROJETO) },
            )
            ChipDeSelecao(
                texto = stringResource(TipoVenda.VENDA_REGULAR.rotulo()),
                marcado = escolhido == TipoVenda.VENDA_REGULAR,
                habilitado = habilitado,
                aoClicar = { aoEscolher(TipoVenda.VENDA_REGULAR) },
            )
        }
        // Tipo de venda só tem o erro de obrigatório; o limite não entra na mensagem.
        if (erro != null) {
            MensagemDeErro(textoDoErro(erro, R.string.atendimento_abrir_erro_tipo_venda, limite = 0))
        }
    }
}

// Botão de envio em largura total. Enquanto envia, fica desabilitado e mostra um indicador de progresso
// pequeno no lugar do texto.
@Composable
private fun BotaoEnviar(enviando: Boolean, aoEnviar: () -> Unit) {
    Button(
        onClick = aoEnviar,
        enabled = !enviando,
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
            disabledContentColor = MaterialTheme.colorScheme.onPrimary,
        ),
    ) {
        if (enviando) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        } else {
            Text(stringResource(R.string.atendimento_abrir_enviar))
        }
    }
}

// Dados fictícios só para os previews.
private val culturasDoPreview = listOf(
    Cultura(1, "Cacau"),
    Cultura(2, "Café"),
    Cultura(3, "Cana-de-açúcar"),
    Cultura(4, "Citrus"),
    Cultura(5, "Grãos"),
    Cultura(6, "Outros"),
)
private val distribuidoresDoPreview = listOf(
    Distribuidor(10, "Distribuidora Exemplo Norte"),
    Distribuidor(11, "Revenda Exemplo Centro"),
    Distribuidor(12, "Agro Exemplo Sul"),
)

// Catálogo de exemplo, só de Pós-venda: duas categorias que pedem subitem (a de Automação com nomes compridos, para
// ver como o texto se comporta quando não cabe) e uma que não tem nenhum. Os ids só valem para os previews. Os de
// Digital Farming ficam sem categoria do seu motivo e por isso mostram que não há problemas cadastrados.
private val categoriasDoPreview = listOf(
    CategoriaDeProblema(
        id = 3,
        nome = "Automação",
        aplicavelA = MotivoAtendimento.POS_VENDA,
        subcategorias = listOf(
            SubcategoriaDeProblema(31, "Controlador (GS Max ou Max Core) sem comunicação com a central"),
            SubcategoriaDeProblema(32, "Válvula solenoide não aciona no setor"),
            SubcategoriaDeProblema(33, "Sensor de pressão com leitura instável"),
        ),
    ),
    CategoriaDeProblema(
        id = 1,
        nome = "Bombeamento",
        aplicavelA = MotivoAtendimento.POS_VENDA,
        subcategorias = listOf(SubcategoriaDeProblema(11, "Falta de pressão"), SubcategoriaDeProblema(12, "Sucção")),
    ),
    CategoriaDeProblema(2, "Chave de partida", MotivoAtendimento.POS_VENDA, emptyList()),
)
private val formularioPreenchido = FormularioAbertura(
    motivo = MotivoAtendimento.DIGITAL_FARMING,
    culturas = setOf(2, 4),
    cidade = "Arealva",
    nomeFazenda = "Fazenda Boa Vista",
    contato = "14999990000",
    idDistribuidor = 11,
    tipoVenda = TipoVenda.PROJETO,
    numeroProjetoBr = "BR-12345",
    descricao = "O controlador perde a conexão toda noite.",
)

// Formulários preenchidos do distribuidor e da Netafim, cada um só com os campos da sua origem.
private val formularioDoDistribuidor = FormularioAbertura(
    motivo = MotivoAtendimento.POS_VENDA,
    culturas = setOf(1),
    cidade = "Bauru",
    contato = "14988880000",
    nomeProdutor = "José da Silva",
    tipoVenda = TipoVenda.VENDA_REGULAR,
    descricao = "Vazamento no cavalete do setor 2.",
    // Bombeamento marcado com um subitem, para o preview mostrar os dois níveis do seletor.
    problemas = setOf(ProblemaDaSolicitacao(1, 11)),
)
private val formularioDaNetafim = FormularioAbertura(
    motivo = MotivoAtendimento.TREINAMENTO,
    culturas = setOf(3, 5),
    cidade = "Ribeirão Preto",
    contato = "16977770000",
    nomeProdutor = "Maria Souza",
    areaSetor = AreaDoSetor.ENGENHARIA,
    tipoVenda = TipoVenda.PROJETO,
    descricao = "Treinar a equipe na limpeza dos filtros.",
)

@Composable
private fun TelaDePreview(
    formulario: FormularioAbertura,
    origem: OrigemAtendimento = OrigemAtendimento.CLIENTE_FINAL,
    pedeContato: Boolean = true,
    erros: ErrosFormulario = ErrosFormulario(),
    enviando: Boolean = false,
    erro: ErroAoSalvar? = null,
    catalogo: CatalogoDeProblemasNaTela = CatalogoDeProblemasNaTela(categoriasDoPreview),
    catalogoAlterado: Boolean = false,
) {
    TemaDePreview {
        AbrirAtendimentoTela(
            formulario = formulario,
            origem = origem,
            pedeContato = pedeContato,
            erros = erros,
            culturas = culturasDoPreview,
            distribuidores = distribuidoresDoPreview,
            catalogo = catalogo,
            catalogoAlterado = catalogoAlterado,
            enviando = enviando,
            erro = erro,
            aoAlterar = {},
            aoEnviar = {},
            aoDispensarErro = {},
            aoAtualizarSelecao = {},
            aoVoltar = {},
        )
    }
}

// Catálogo que mudou depois de a pessoa marcar: o aviso aparece acima do seletor, e na segunda versão já houve uma
// tentativa de envio barrada por isso.
@Preview(showBackground = true, heightDp = 1500)
@Composable
private fun AbrirAtendimentoCatalogoAlteradoPreview() {
    TelaDePreview(formulario = formularioPreenchido, catalogoAlterado = true)
}

@Preview(showBackground = true, heightDp = 1500)
@Composable
private fun AbrirAtendimentoCatalogoAlteradoComErroPreview() {
    TelaDePreview(
        formulario = formularioPreenchido,
        catalogoAlterado = true,
        erros = ErrosFormulario(catalogoAlterado = true),
    )
}

@Preview(showBackground = true, heightDp = 1500)
@Composable
private fun AbrirAtendimentoVazioPreview() {
    TelaDePreview(formulario = FormularioAbertura())
}

@Preview(showBackground = true, heightDp = 1500)
@Composable
private fun AbrirAtendimentoPreenchidoPreview() {
    TelaDePreview(formulario = formularioPreenchido)
}

@Preview(showBackground = true, heightDp = 1500)
@Composable
private fun AbrirAtendimentoComErrosPreview() {
    TelaDePreview(
        formulario = FormularioAbertura(),
        // O que o validar devolve para o formulário vazio: todos os obrigatórios faltando.
        erros = ErrosFormulario(
            motivo = ErroCampo.OBRIGATORIO,
            cidade = ErroCampo.OBRIGATORIO,
            nomeFazenda = ErroCampo.OBRIGATORIO,
            culturas = ErroCampo.OBRIGATORIO,
            contato = ErroCampo.OBRIGATORIO,
            tipoVenda = ErroCampo.OBRIGATORIO,
        ),
    )
}

// Erros dos campos novos com o resto preenchido: cultura e tipo de venda sem escolha, e cidade e nome
// da fazenda passando do limite, para conferir a mensagem de "muito longo" com 100 e 150. O distribuidor
// fica sem escolha de propósito: é opcional e não gera erro.
@Preview(showBackground = true, heightDp = 1500)
@Composable
private fun AbrirAtendimentoErrosDosCamposNovosPreview() {
    TelaDePreview(
        formulario = formularioPreenchido.copy(
            culturas = emptySet(),
            idDistribuidor = null,
            tipoVenda = null,
            cidade = "a".repeat(LIMITE_CIDADE + 1),
            nomeFazenda = "a".repeat(LIMITE_NOME_FAZENDA + 1),
        ),
        erros = ErrosFormulario(
            cidade = ErroCampo.MUITO_LONGO,
            nomeFazenda = ErroCampo.MUITO_LONGO,
            culturas = ErroCampo.OBRIGATORIO,
            tipoVenda = ErroCampo.OBRIGATORIO,
        ),
    )
}

// Formulário válido, mas o envio voltou sem permissão (usuário de cliente sem empresa, por exemplo).
@Preview(showBackground = true, heightDp = 1700)
@Composable
private fun AbrirAtendimentoComErroNoEnvioPreview() {
    TelaDePreview(formulario = formularioPreenchido, erro = ErroAoSalvar.SemPermissao)
}

@Preview(showBackground = true, heightDp = 1500)
@Composable
private fun AbrirAtendimentoEnviandoPreview() {
    TelaDePreview(formulario = formularioPreenchido, enviando = true)
}

// Pós-venda com tudo o que ainda falta resolver: Nº do projeto um caractere acima do limite, Automação marcada sem o
// subitem e descrição em branco, cada um com a sua mensagem.
@Preview(showBackground = true, heightDp = 1700)
@Composable
private fun AbrirAtendimentoPosVendaComPendenciasPreview() {
    TelaDePreview(
        formulario = formularioPreenchido.copy(
            motivo = MotivoAtendimento.POS_VENDA,
            numeroProjetoBr = "BR-" + "1".repeat(LIMITE_NUMERO_PROJETO_BR - 2),
            problemas = setOf(ProblemaDaSolicitacao(3, null)),
            descricao = "",
        ),
        erros = ErrosFormulario(
            numeroProjetoBr = ErroCampo.MUITO_LONGO,
            subitens = ErroCampo.OBRIGATORIO,
            descricao = ErroCampo.OBRIGATORIO,
        ),
    )
}

// Pós-venda com a descrição escrita, mas sem nenhuma categoria marcada: o erro aparece na seção de problemas.
@Preview(showBackground = true, heightDp = 1700)
@Composable
private fun AbrirAtendimentoPosVendaSemProblemaPreview() {
    TelaDePreview(
        formulario = formularioPreenchido.copy(
            motivo = MotivoAtendimento.POS_VENDA,
            tipoVenda = TipoVenda.VENDA_REGULAR,
            numeroProjetoBr = "",
            descricao = "A bomba desarma depois de alguns minutos ligada.",
        ),
        erros = ErrosFormulario(problemas = ErroCampo.OBRIGATORIO),
    )
}

// O seletor cheio: todas as categorias marcadas e todos os subitens escolhidos, para ver como os dois níveis se
// acomodam quando há muita coisa aberta.
@Preview(showBackground = true, heightDp = 1700)
@Composable
private fun AbrirAtendimentoPosVendaVariosSubitensPreview() {
    TelaDePreview(
        formulario = formularioPreenchido.copy(
            motivo = MotivoAtendimento.POS_VENDA,
            tipoVenda = TipoVenda.VENDA_REGULAR,
            numeroProjetoBr = "",
            problemas = setOf(
                ProblemaDaSolicitacao(3, 31),
                ProblemaDaSolicitacao(3, 32),
                ProblemaDaSolicitacao(3, 33),
                ProblemaDaSolicitacao(1, 11),
                ProblemaDaSolicitacao(1, 12),
                ProblemaDaSolicitacao(2, null),
            ),
            descricao = "Setores 1 e 3 sem irrigar desde a queda de energia.",
        ),
    )
}

// Catálogo ainda a caminho, antes e depois de tentar enviar: o indicador fica dentro da seção, e a tentativa acrescenta
// o pedido para aguardar.
@Preview(showBackground = true, heightDp = 1700)
@Composable
private fun AbrirAtendimentoCatalogoCarregandoPreview() {
    TelaDePreview(formulario = formularioPreenchido, catalogo = CatalogoDeProblemasNaTela())
}

@Preview(showBackground = true, heightDp = 1700)
@Composable
private fun AbrirAtendimentoCatalogoCarregandoComErroPreview() {
    TelaDePreview(
        formulario = formularioPreenchido,
        catalogo = CatalogoDeProblemasNaTela(),
        erros = ErrosFormulario(problemas = ErroCampo.OBRIGATORIO),
    )
}

// Digital Farming em um aparelho sem o catálogo e com a busca falhando, depois de tentar enviar: a mensagem de
// indisponível deixa de ser neutra e passa a aparecer como erro.
@Preview(showBackground = true, heightDp = 1700)
@Composable
private fun AbrirAtendimentoDigitalFarmingSemCatalogoComErroPreview() {
    TelaDePreview(
        formulario = formularioPreenchido.copy(descricao = ""),
        catalogo = CatalogoDeProblemasNaTela(emptyList(), EstadoDaBuscaDoCatalogoDeProblemas.Falhou),
        erros = ErrosFormulario(problemas = ErroCampo.OBRIGATORIO, descricao = ErroCampo.OBRIGATORIO),
    )
}

// Dúvidas não tem seção de problemas, e o campo de texto pede a dúvida. Aqui ele foi enviado em branco.
@Preview(showBackground = true, heightDp = 1700)
@Composable
private fun AbrirAtendimentoDuvidasComErroPreview() {
    TelaDePreview(
        formulario = formularioPreenchido.copy(motivo = MotivoAtendimento.DUVIDAS, descricao = ""),
        erros = ErrosFormulario(descricao = ErroCampo.OBRIGATORIO),
    )
}

// Abertura pelo distribuidor: nome do produtor no lugar da fazenda e sem escolha de distribuidor. Este usuário tem
// telefone no cadastro, então o contato não aparece e a descrição é o último campo.
@Preview(showBackground = true, heightDp = 1500)
@Composable
private fun AbrirAtendimentoDistribuidorPreview() {
    TelaDePreview(
        formulario = formularioDoDistribuidor,
        origem = OrigemAtendimento.DISTRIBUIDOR,
        pedeContato = false,
    )
}

// Abertura pela Netafim: área ou setor e nome do produtor, sem fazenda e sem distribuidor.
@Preview(showBackground = true, heightDp = 1500)
@Composable
private fun AbrirAtendimentoNetafimPreview() {
    TelaDePreview(formulario = formularioDaNetafim, origem = OrigemAtendimento.NETAFIM)
}

// O que o validar devolve para o formulário vazio da Netafim: a área e o nome do produtor aparecem com erro
// junto dos campos comuns, e nada de fazenda nem de distribuidor.
@Preview(showBackground = true, heightDp = 1500)
@Composable
private fun AbrirAtendimentoNetafimComErrosPreview() {
    TelaDePreview(
        formulario = FormularioAbertura(),
        origem = OrigemAtendimento.NETAFIM,
        erros = ErrosFormulario(
            motivo = ErroCampo.OBRIGATORIO,
            cidade = ErroCampo.OBRIGATORIO,
            culturas = ErroCampo.OBRIGATORIO,
            contato = ErroCampo.OBRIGATORIO,
            nomeProdutor = ErroCampo.OBRIGATORIO,
            areaSetor = ErroCampo.OBRIGATORIO,
            tipoVenda = ErroCampo.OBRIGATORIO,
        ),
    )
}
