package com.example.netafim.atendimento.dominio

import com.example.netafim.core.modelo.AreaDoSetor
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.OrigemAtendimento
import com.example.netafim.core.modelo.ProblemaDaSolicitacao
import com.example.netafim.core.modelo.SolicitacaoDeAbertura
import com.example.netafim.core.modelo.TipoVenda
import java.time.Instant

// Limites de tamanho do contrato da API (schema AberturaAtendimento): cidade aceita até 100
// caracteres, nome_fazenda_informado e nome_produtor até 150, contato_solicitante até 20 e numero_projeto_br
// até 30. A lista de problemas aceita até 30 itens. A descrição não tem limite no servidor, então também não
// tem aqui.
const val LIMITE_CIDADE = 100
const val LIMITE_NOME_FAZENDA = 150
const val LIMITE_NOME_PRODUTOR = 150
const val LIMITE_CONTATO = 20
const val LIMITE_NUMERO_PROJETO_BR = 30
const val LIMITE_DE_PROBLEMAS = 30

// Dados que o usuário preenche na abertura. Todos começam vazios.
// Os campos de identificação (id do atendimento, origem, id do cliente, distribuidor de origem do
// distribuidor) não são do formulário: o app os preenche com o aparelho e a sessão.
// O mesmo formulário serve às três origens, mas cada uma só preenche (e só é cobrada por) uma parte dele,
// conforme o formulário de solicitação da Netafim:
// - cliente final: cidade, nome da fazenda, cultura e motivo, mais o distribuidor da região, que é opcional;
// - distribuidor: nome do produtor, cidade, cultura e motivo;
// - Netafim: área ou setor, nome do produtor, cidade, cultura e motivo.
// Em todas o contato também é obrigatório (contato_solicitante não aceita nulo no banco), e o tipo de venda
// também, sem valor pré-selecionado (decisão da Netafim de 18/11/2026). A descrição é obrigatória em todos os
// motivos, e os problemas só em Pós-venda e Digital Farming, que são os motivos com catálogo.
data class FormularioAbertura(
    val motivo: MotivoAtendimento? = null,
    // Ids do catálogo de culturas (GET /culturas). Ao menos um.
    val culturas: Set<Int> = emptySet(),
    // Vai no campo cidade da API.
    val cidade: String = "",
    // Vai no campo nome_fazenda_informado da API.
    val nomeFazenda: String = "",
    val contato: String = "",
    // Distribuidor escolhido na lista. Só o cliente final escolhe, e é opcional: o cliente final sem
    // distribuidor padrão abre o atendimento sem ele, que vai direto para a fila do Netafim Admin.
    val idDistribuidor: Int? = null,
    // Obrigatório em todas as origens e em todos os motivos. Começa nulo: nenhuma opção vem marcada.
    val tipoVenda: TipoVenda? = null,
    // Vai no campo nome_produtor da API. Só o distribuidor e a Netafim informam.
    val nomeProdutor: String = "",
    // Vai no campo area_setor da API. Só a Netafim informa.
    val areaSetor: AreaDoSetor? = null,
    // Nº do projeto (BR), opcional. Só vale com o tipo de venda Projeto.
    val numeroProjetoBr: String = "",
    // Descritivo do problema ou da dúvida, ou a necessidade, conforme o motivo. É um campo só na tela; quem
    // monta o corpo da API escolhe a chave (descricao_problema ou necessidade).
    val descricao: String = "",
    // Problemas marcados no catálogo. O conjunto já impede repetir o mesmo par de categoria e subitem.
    val problemas: Set<ProblemaDaSolicitacao> = emptySet(),
)

enum class ErroCampo {
    OBRIGATORIO,
    MUITO_LONGO,
}

// Um erro opcional por campo validado. Culturas, área e tipo de venda só têm o erro de obrigatório,
// porque são escolhas de lista. Nos problemas, MUITO_LONGO quer dizer que passaram do limite de itens.
// subitens diz que há categoria marcada ainda sem o subitem. Basta um erro para todas, porque a tela sabe quais
// campos estão sem escolha.
// catalogoAlterado diz que o catálogo de problemas mudou depois que a pessoa marcou: há item na seleção que não
// existe mais ou que mudou (ver alteracoesDaSelecao). Não é um erro de campo como os outros, porque não é a pessoa
// que errou, e por isso é um indicador simples. Enquanto ele estiver ligado o formulário não é válido, para a
// seleção nunca ser enviada com parte dela descartada em silêncio.
// O distribuidor não tem erro: é opcional em todas as origens.
data class ErrosFormulario(
    val motivo: ErroCampo? = null,
    val cidade: ErroCampo? = null,
    val nomeFazenda: ErroCampo? = null,
    val culturas: ErroCampo? = null,
    val contato: ErroCampo? = null,
    val nomeProdutor: ErroCampo? = null,
    val areaSetor: ErroCampo? = null,
    val tipoVenda: ErroCampo? = null,
    val numeroProjetoBr: ErroCampo? = null,
    val descricao: ErroCampo? = null,
    val problemas: ErroCampo? = null,
    val subitens: ErroCampo? = null,
    val catalogoAlterado: Boolean = false,
) {
    val valido: Boolean
        get() = motivo == null && cidade == null && nomeFazenda == null && culturas == null &&
            contato == null && nomeProdutor == null && areaSetor == null && tipoVenda == null &&
            numeroProjetoBr == null && descricao == null && problemas == null && subitens == null &&
            !catalogoAlterado
}

// Só Pós-venda e Digital Farming têm catálogo de problemas. Nesses dois a lista é obrigatória e nos outros a
// API a recusa.
fun MotivoAtendimento?.temCatalogoDeProblemas(): Boolean =
    this == MotivoAtendimento.POS_VENDA || this == MotivoAtendimento.DIGITAL_FARMING

// Diz se a descrição deste motivo é uma necessidade, e não um problema ou uma dúvida. Entrega técnica e Treinamento
// são pedidos de serviço, e neles a API recebe o texto em necessidade; nos outros motivos da abertura, em
// descricao_problema. Quem escolhe a chave ao montar o corpo é o repositório do app. Aqui a mesma divisão serve para a
// tela pedir o texto com o nome certo, então as duas precisam mudar juntas.
fun MotivoAtendimento.pedeNecessidade(): Boolean =
    this == MotivoAtendimento.ENTREGA_TECNICA || this == MotivoAtendimento.TREINAMENTO

// Valida o formulário para a origem de quem está abrindo. Motivo, cidade, cultura, contato e tipo de venda valem
// para todas as origens; o resto é cobrado só da origem a que pertence. O distribuidor não é cobrado de
// nenhuma: é opcional, e o cliente final sem ele abre o atendimento normalmente. Campo que não é da origem é ignorado, mesmo que
// tenha sobrado algum valor nele (inclusive um texto longo demais): ele não é desenhado na tela nem enviado,
// então não pode travar o envio.
// Uma origem DESCONHECIDO não tem campos próprios: só os comuns são cobrados (e comoSolicitacao a recusa).
// Também são ignorados os campos que dependem de outra escolha do formulário: os problemas, quando o motivo
// não tem catálogo, e o Nº do projeto, quando o tipo de venda não é Projeto.
// contatoDaSessao é o telefone do cadastro, quando serve como contato. Com ele o campo não aparece na tela,
// então o que houver em formulario.contato não é cobrado.
// categorias é o catálogo de problemas, e nulo é diferente de vazio. Nulo quer dizer que quem chamou não informou
// o catálogo: só dá para contar os pares do formulário, sem saber o que cada categoria pede. Uma lista, mesmo
// vazia, é o catálogo conhecido: vale apenas o que está nele, e com ele vazio não há problema que sirva.
// Do catálogo informado só contam as categorias do motivo escolhido (ver doMotivo). Quem chama pode passar uma
// lista com outros motivos, ou ainda a do motivo anterior, que o resultado é o mesmo.
fun validar(
    formulario: FormularioAbertura,
    origem: OrigemAtendimento,
    contatoDaSessao: String? = null,
    categorias: List<CategoriaDeProblema>? = null,
): ErrosFormulario {
    val ehCliente = origem == OrigemAtendimento.CLIENTE_FINAL
    val ehNetafim = origem == OrigemAtendimento.NETAFIM
    val pedeProdutor = ehNetafim || origem == OrigemAtendimento.DISTRIBUIDOR
    val temCatalogo = formulario.motivo.temCatalogoDeProblemas()
    // Nulo quando o catálogo não foi informado.
    val porCategoria = categorias?.let {
        paresPorCategoriaMarcada(formulario.problemas, it.doMotivo(formulario.motivo))
    }
    // Com o catálogo, o mínimo e o limite valem sobre o que a pessoa vê marcado e sobre o que de fato vai ser
    // enviado. Sem ele, sobre os pares do formulário.
    val semProblema = porCategoria?.isEmpty() ?: formulario.problemas.isEmpty()
    val totalDeProblemas = porCategoria?.sumOf { it.size } ?: formulario.problemas.size
    return ErrosFormulario(
        // O motivo é obrigatório no contrato da API. DESCONHECIDO não é uma escolha possível (o seletor só
        // oferece os motivos da abertura), mas se chegasse aqui contaria como motivo não escolhido.
        motivo = if (formulario.motivo == null || formulario.motivo == MotivoAtendimento.DESCONHECIDO) {
            ErroCampo.OBRIGATORIO
        } else {
            null
        },
        cidade = validarTexto(formulario.cidade, LIMITE_CIDADE, obrigatorio = true),
        culturas = if (formulario.culturas.isEmpty()) ErroCampo.OBRIGATORIO else null,
        // O contato é obrigatório no contrato (contato_solicitante).
        contato = if (contatoDaSessao == null) {
            validarTexto(formulario.contato, LIMITE_CONTATO, obrigatorio = true)
        } else {
            null
        },
        // O tipo de venda é obrigatório em todo atendimento (a API responde 400 sem ele). DESCONHECIDO só
        // existe para registros vindos do servidor e não é uma escolha possível, então conta como não escolhido.
        tipoVenda = if (formulario.tipoVenda == null || formulario.tipoVenda == TipoVenda.DESCONHECIDO) {
            ErroCampo.OBRIGATORIO
        } else {
            null
        },
        // Só do cliente final.
        nomeFazenda = if (ehCliente) {
            validarTexto(formulario.nomeFazenda, LIMITE_NOME_FAZENDA, obrigatorio = true)
        } else {
            null
        },
        // Do distribuidor e da Netafim.
        nomeProdutor = if (pedeProdutor) {
            validarTexto(formulario.nomeProdutor, LIMITE_NOME_PRODUTOR, obrigatorio = true)
        } else {
            null
        },
        // Só da Netafim.
        areaSetor = if (ehNetafim && formulario.areaSetor == null) ErroCampo.OBRIGATORIO else null,
        // Opcional, e só existe em venda de projeto. Só com espaços conta como não informado.
        numeroProjetoBr = if (formulario.tipoVenda == TipoVenda.PROJETO) {
            validarTexto(formulario.numeroProjetoBr, LIMITE_NUMERO_PROJETO_BR, obrigatorio = false)
        } else {
            null
        },
        // Obrigatória em todos os motivos da abertura; só com espaços conta como vazia. Sem motivo escolhido
        // não é cobrada, porque é o motivo que diz o que descrever, e o erro do motivo já trava o envio.
        descricao = if (formulario.motivo in MotivoAtendimento.motivosDoCliente && formulario.descricao.isBlank()) {
            ErroCampo.OBRIGATORIO
        } else {
            null
        },
        problemas = when {
            !temCatalogo -> null
            semProblema -> ErroCampo.OBRIGATORIO
            totalDeProblemas > LIMITE_DE_PROBLEMAS -> ErroCampo.MUITO_LONGO
            else -> null
        },
        subitens = if (temCatalogo && porCategoria?.any { it.isEmpty() } == true) ErroCampo.OBRIGATORIO else null,
        // Item da seleção que o catálogo atual não conhece mais. Sem isto o filtro de paresPorCategoriaMarcada
        // enviaria o que sobrou e esconderia o que saiu.
        catalogoAlterado = alteracoesDaSelecao(formulario, categorias).houveAlteracao,
    )
}

// Só as categorias do motivo informado. Cada motivo tem o seu catálogo e a API recusa problema de outro, então a
// validação e a solicitação não podem depender de quem chamou ter passado a lista certa: logo depois de uma troca
// de motivo, a tela ainda pode estar com as categorias do motivo anterior. Sem motivo não sobra nenhuma.
fun List<CategoriaDeProblema>.doMotivo(motivo: MotivoAtendimento?): List<CategoriaDeProblema> =
    filter { it.aplicavelA == motivo }

// O que a seleção de problemas vale diante do catálogo: uma lista para cada categoria marcada, com os pares que vão
// para a API. Lista vazia dentro do resultado é categoria marcada que ainda espera o subitem.
// Só entra categoria que está no catálogo. Um par de categoria que saiu dele não é contado, porque o chip não é mais
// desenhado: a pessoa não teria como desmarcar.
// Da mesma forma, subitem que saiu do catálogo não conta. A categoria sem subitens vai com o subitem nulo.
// Este filtro só descreve o que vale para o envio. Quem avisa a pessoa de que algo da seleção foi descartado é
// alteracoesDaSelecao, que validar consulta antes: com alteração, o envio nem chega a usar o resultado daqui.
private fun paresPorCategoriaMarcada(
    problemas: Set<ProblemaDaSolicitacao>,
    categorias: List<CategoriaDeProblema>,
): List<List<ProblemaDaSolicitacao>> = categorias
    .filter { categoria -> problemas.any { it.idCategoria == categoria.id } }
    .map { categoria ->
        if (categoria.subcategorias.isEmpty()) {
            listOf(ProblemaDaSolicitacao(categoria.id, null))
        } else {
            categoria.subcategorias
                .map { ProblemaDaSolicitacao(categoria.id, it.id) }
                .filter { it in problemas }
        }
    }

// O que mudou na seleção de problemas por causa do catálogo, contado em três partes que a tela não precisa
// distinguir mas que ajudam a testar e a explicar cada caso:
// - categoriasRemovidas: categorias marcadas que já não existem no catálogo do motivo;
// - subitensRemovidos: subitens marcados que saíram de uma categoria que continua com subitens;
// - categoriasSemSubitens: categorias marcadas com subitem que passaram a não ter subitem nenhum.
// Categoria marcada que só espera a escolha do subitem não é alteração: é a pendência de sempre (subitens).
data class AlteracoesDaSelecao(
    val categoriasRemovidas: Int = 0,
    val subitensRemovidos: Int = 0,
    val categoriasSemSubitens: Int = 0,
) {
    val houveAlteracao: Boolean
        get() = categoriasRemovidas > 0 || subitensRemovidos > 0 || categoriasSemSubitens > 0
}

// As categorias do catálogo contra as quais a seleção pode ser comparada, ou nulo quando não há com o que comparar.
// Nulo quer dizer catálogo desconhecido: o motivo não tem catálogo, ou quem chamou não informou o catálogo (ainda
// carregando ou indisponível no aparelho). Uma lista, mesmo vazia depois de filtrar pelo motivo, é catálogo conhecido:
// vazia quer dizer que o motivo ficou sem categorias (uma sincronização tirou a última, por exemplo), e aí toda
// categoria marcada saiu dele. Tratar a lista vazia como desconhecida esconderia a seleção antiga e tiraria da pessoa
// o aviso e o botão para limpá-la.
private fun categoriasParaComparar(
    motivo: MotivoAtendimento?,
    categorias: List<CategoriaDeProblema>?,
): List<CategoriaDeProblema>? {
    if (!motivo.temCatalogoDeProblemas()) return null
    return categorias?.doMotivo(motivo)
}

// Compara os problemas marcados com o catálogo atual do motivo e conta o que não bate mais. É a regra pura, sem o
// formulário: a tela de abertura e a de correção guardam a seleção em lugares diferentes e usam esta mesma conta.
// Roda a cada mudança, e não só ao enviar, porque a tela avisa assim que o catálogo muda.
// categorias nulo quer dizer catálogo desconhecido: sem alterações.
fun alteracoesDosProblemas(
    motivo: MotivoAtendimento?,
    problemas: Set<ProblemaDaSolicitacao>,
    categorias: List<CategoriaDeProblema>?,
): AlteracoesDaSelecao {
    val doCatalogo = categoriasParaComparar(motivo, categorias) ?: return AlteracoesDaSelecao()
    var categoriasRemovidas = 0
    var subitensRemovidos = 0
    var categoriasSemSubitens = 0
    problemas.groupBy { it.idCategoria }.forEach { (idCategoria, pares) ->
        val categoria = doCatalogo.firstOrNull { it.id == idCategoria }
        when {
            categoria == null -> categoriasRemovidas++
            // Sem subitens no catálogo, qualquer subitem que sobrou na seleção é de quando ela ainda tinha.
            categoria.subcategorias.isEmpty() -> if (pares.any { it.idSubcategoria != null }) categoriasSemSubitens++
            else -> {
                val idsDosSubitens = categoria.subcategorias.map { it.id }.toSet()
                subitensRemovidos += pares.count { par ->
                    val idSubitem = par.idSubcategoria
                    idSubitem != null && idSubitem !in idsDosSubitens
                }
            }
        }
    }
    return AlteracoesDaSelecao(categoriasRemovidas, subitensRemovidos, categoriasSemSubitens)
}

// Os ids das categorias marcadas só com o par sem subitem enquanto o catálogo conhecido já lhes dá subitens. É o que
// sobra de uma categoria que não tinha subitens quando foi marcada e passou a ter: a tela que só desenha os subitens
// não mostra esse par, e o repositório recusa a seleção inteira. Não é uma alteração de catálogo (nada saiu dele) e não
// entra em alteracoesDosProblemas: na abertura esse mesmo par é a pendência normal de escolher o subitem, que já tem o
// seu erro. Quem usa esta função é a correção, que guarda a seleção solta e precisa apontar a categoria.
// Catálogo desconhecido (nulo) ou motivo sem catálogo não compara nada.
fun categoriasComSubitemPendente(
    motivo: MotivoAtendimento?,
    problemas: Set<ProblemaDaSolicitacao>,
    categorias: List<CategoriaDeProblema>?,
): Set<Int> {
    val doCatalogo = categoriasParaComparar(motivo, categorias) ?: return emptySet()
    val idsComSubitens = doCatalogo.filter { it.subcategorias.isNotEmpty() }.map { it.id }.toSet()
    return problemas.groupBy { it.idCategoria }
        .filter { (idCategoria, pares) -> idCategoria in idsComSubitens && pares.all { it.idSubcategoria == null } }
        .keys
}

// Os problemas de acordo com o catálogo atual. É o que a pessoa aprova ao tocar em Atualizar seleção:
// - o par de categoria que saiu do catálogo é removido (com o catálogo conhecido e vazio, a seleção fica vazia);
// - o subitem que saiu de uma categoria que ainda tem subitens é tirado. Se não sobrar nenhum subitem válido, a
//   categoria continua marcada, sem subitem, e o erro de subitem obrigatório pede a escolha. Se sobrar outro válido, a
//   própria escolha dele mantém a categoria marcada, sem par extra sem subitem;
// - o subitem de uma categoria que ficou sem subitens vira o par sem subitem, que é como ela vai para a API.
// Os pares que já estão de acordo ficam como estavam. Com o catálogo desconhecido devolve os próprios problemas.
fun problemasAjustadosAoCatalogo(
    motivo: MotivoAtendimento?,
    problemas: Set<ProblemaDaSolicitacao>,
    categorias: List<CategoriaDeProblema>?,
): Set<ProblemaDaSolicitacao> {
    val doCatalogo = categoriasParaComparar(motivo, categorias) ?: return problemas
    val ajustados = problemas.groupBy { it.idCategoria }.flatMap { (idCategoria, pares) ->
        val categoria = doCatalogo.firstOrNull { it.id == idCategoria } ?: return@flatMap emptyList()
        val semSubitem = ProblemaDaSolicitacao(idCategoria, null)
        if (categoria.subcategorias.isEmpty()) {
            listOf(semSubitem)
        } else {
            val idsDosSubitens = categoria.subcategorias.map { it.id }.toSet()
            val validos = pares.filter { par ->
                val idSubitem = par.idSubcategoria
                idSubitem != null && idSubitem in idsDosSubitens
            }
            validos.ifEmpty { listOf(semSubitem) }
        }
    }.toSet()
    return if (ajustados == problemas) problemas else ajustados
}

// Os problemas do formulário contra o catálogo atual do motivo. Fachada de alteracoesDosProblemas.
fun alteracoesDaSelecao(
    formulario: FormularioAbertura,
    categorias: List<CategoriaDeProblema>?,
): AlteracoesDaSelecao = alteracoesDosProblemas(formulario.motivo, formulario.problemas, categorias)

// O formulário com a seleção de problemas ajustada ao catálogo atual (ver problemasAjustadosAoCatalogo). Só mexe nos
// problemas: a descrição, o motivo e o resto do formulário ficam como estavam. Fachada de problemasAjustadosAoCatalogo.
fun FormularioAbertura.comSelecaoAjustadaAoCatalogo(categorias: List<CategoriaDeProblema>?): FormularioAbertura {
    val ajustados = problemasAjustadosAoCatalogo(motivo, problemas, categorias)
    return if (ajustados == problemas) this else copy(problemas = ajustados)
}

// Tipo de venda escolhido pelo usuário, e só ele: não há valor padrão nem regra por motivo (decisão da Netafim
// de 18/11/2026, o tipo de venda é obrigatório em todo atendimento). Devolve nulo enquanto não houver escolha.
// Um DESCONHECIDO, que o seletor não oferece, também conta como não escolhido para nunca chegar à solicitação.
fun tipoVendaEfetivo(formulario: FormularioAbertura): TipoVenda? =
    formulario.tipoVenda?.takeIf { it != TipoVenda.DESCONHECIDO }

// O tamanho conta depois de aparar os espaços das pontas, que é o que o app deve enviar.
private fun validarTexto(texto: String, limite: Int, obrigatorio: Boolean): ErroCampo? {
    val aparado = texto.trim()
    return when {
        aparado.isEmpty() -> if (obrigatorio) ErroCampo.OBRIGATORIO else null
        aparado.length > limite -> ErroCampo.MUITO_LONGO
        else -> null
    }
}

// Troca o motivo. O tipo de venda não depende do motivo (vale para todos), então a escolha já feita é
// mantida e, se ainda não houve escolha, continua nulo: nenhum valor é pré-selecionado.
// Os problemas são desmarcados quando o motivo muda, porque cada motivo tem o seu catálogo e a API recusa um
// problema de outro. Tocar de novo no motivo já escolhido não desmarca nada. A descrição fica: o campo continua
// na tela, e quem trocou de motivo não perde o que digitou.
fun FormularioAbertura.comMotivo(motivo: MotivoAtendimento): FormularioAbertura =
    copy(motivo = motivo, problemas = if (motivo == this.motivo) problemas else emptySet())

// Troca o tipo de venda. O Nº do projeto só existe em venda de projeto, então sai junto quando a escolha passa a
// ser outra.
fun FormularioAbertura.comTipoVenda(tipoVenda: TipoVenda): FormularioAbertura =
    copy(tipoVenda = tipoVenda, numeroProjetoBr = if (tipoVenda == TipoVenda.PROJETO) numeroProjetoBr else "")

// Zera os campos que não pertencem à origem informada, para nada escolhido numa origem anterior ficar
// escondido no estado e valer numa origem que não o pede (por exemplo, um distribuidor escolhido como cliente
// final seguir no formulário depois que a sessão passa a ser de distribuidor ou da Netafim). Cada origem
// guarda só o que é dela: cliente final, o distribuidor escolhido e o nome da fazenda; distribuidor e
// Netafim, o nome do produtor; só a Netafim, a área ou setor. Origem nula (ninguém logado) ou desconhecida
// não guarda nenhum desses campos. Os campos comuns (motivo, culturas, cidade, contato, tipo de venda, Nº do
// projeto, descrição e problemas) ficam como estão.
fun FormularioAbertura.limparParaOrigem(origem: OrigemAtendimento?): FormularioAbertura {
    val ehCliente = origem == OrigemAtendimento.CLIENTE_FINAL
    val ehNetafim = origem == OrigemAtendimento.NETAFIM
    val pedeProdutor = ehNetafim || origem == OrigemAtendimento.DISTRIBUIDOR
    return copy(
        idDistribuidor = if (ehCliente) idDistribuidor else null,
        nomeFazenda = if (ehCliente) nomeFazenda else "",
        nomeProdutor = if (pedeProdutor) nomeProdutor else "",
        areaSetor = if (ehNetafim) areaSetor else null,
    )
}

// Marca a cultura se ainda não estava no conjunto e desmarca se já estava (chip de seleção múltipla).
fun FormularioAbertura.comCulturaAlternada(idCultura: Int): FormularioAbertura =
    copy(culturas = if (idCultura in culturas) culturas - idCultura else culturas + idCultura)

// Marca ou desmarca uma categoria de problema (o chip). Ao marcar entra o par sem subitem: é ele que guarda que a
// categoria está marcada enquanto nenhum subitem foi escolhido, e é o que vai para a API nas categorias que não têm
// subitem. Ao desmarcar saem todos os pares dela. As outras categorias não mudam.
fun FormularioAbertura.comCategoriaAlternada(idCategoria: Int): FormularioAbertura {
    val daCategoria = problemas.filter { it.idCategoria == idCategoria }.toSet()
    val novos = if (daCategoria.isEmpty()) {
        problemas + ProblemaDaSolicitacao(idCategoria, null)
    } else {
        problemas - daCategoria
    }
    return copy(problemas = novos)
}

// A regra de escolher um subitem: o par sem subitem da mesma categoria sai e o par escolhido entra. Fica separada
// para a tela de correção, que guarda os problemas num conjunto solto e precisa da mesma troca: sem ela, o par antigo
// da categoria (de quando ela não tinha subitens) ficaria escondido no conjunto e o repositório recusaria tudo.
fun problemasComSubitemEscolhido(
    problemas: Set<ProblemaDaSolicitacao>,
    escolhido: ProblemaDaSolicitacao,
): Set<ProblemaDaSolicitacao> = problemas - ProblemaDaSolicitacao(escolhido.idCategoria, null) + escolhido

// Marca ou desmarca um subitem, podendo haver vários da mesma categoria. O primeiro substitui o par sem subitem.
// Ao desmarcar o último, o par sem subitem volta: tirar um subitem não é desistir da categoria, então o chip segue
// marcado, à espera de outra escolha. Escolher um subitem de categoria desmarcada também a marca. As outras
// categorias não mudam.
fun FormularioAbertura.comSubitemAlternado(idCategoria: Int, idSubcategoria: Int): FormularioAbertura {
    val par = ProblemaDaSolicitacao(idCategoria, idSubcategoria)
    val semSubitem = ProblemaDaSolicitacao(idCategoria, null)
    if (par !in problemas) return copy(problemas = problemasComSubitemEscolhido(problemas, par))
    val restantes = problemas - par
    val sobrouNaCategoria = restantes.any { it.idCategoria == idCategoria }
    return copy(problemas = if (sobrouNaCategoria) restantes else restantes + semSubitem)
}

// Converte o formulário na solicitação que o repositório recebe. Só converte formulário válido para a
// origem: a própria função roda validar antes e devolve nulo se houver qualquer erro, então não existe como
// obter uma solicitação de um formulário que a tela barraria. Como validar também recusa motivo e tipo de venda
// DESCONHECIDO, o tipo de venda da solicitação é sempre uma escolha real (nunca nulo) e a área só vai (e sempre
// vai) na origem Netafim, o require do core não chega a recusar o resultado. Origem DESCONHECIDO devolve nulo
// pelo mesmo motivo.
// O id (UUID do aparelho), a origem com os ids que vêm da sessão e o abertoEm (relógio do aparelho) vêm de
// fora: a função não gera nenhum deles, para ser previsível nos testes.
// Cada origem manda só o que é dela; o resto vai vazio (texto) ou nulo, que é como o core representa "não
// informado", mesmo que o formulário tenha sobrado com algum valor:
// - cliente final: nome da fazenda e o distribuidor escolhido no formulário, que pode não ter sido escolhido
//   (nulo): o atendimento nasce sem distribuidor de origem e vai para a fila do Netafim Admin;
// - distribuidor: nome do produtor e o distribuidor de origem que veio da sessão;
// - Netafim: nome do produtor e área ou setor.
// Pelo mesmo motivo, o Nº do projeto só vai em venda de projeto e os problemas só nos motivos com catálogo.
// O contato é o da sessão quando ela tem um que serve, e o digitado quando não tem.
// O texto digitado é aparado, que é o que o app deve enviar e o que validar mediu.
// Com o catálogo informado (ver validar), só vão os problemas que existem nas categorias do motivo, na ordem do
// catálogo, e categoria sem o subitem escolhido nunca chega à solicitação. Sem o catálogo, os pares do formulário
// vão como estão.
fun comoSolicitacao(
    formulario: FormularioAbertura,
    id: String,
    origem: OrigemDaAbertura,
    abertoEm: Instant,
    categorias: List<CategoriaDeProblema>? = null,
): SolicitacaoDeAbertura? {
    if (origem.origem == OrigemAtendimento.DESCONHECIDO) return null
    if (!validar(formulario, origem.origem, origem.contatoDaSessao, categorias).valido) return null
    // Depois de validar, o motivo existe; o null aqui é só para o compilador.
    val motivo = formulario.motivo ?: return null
    val tipoVenda = tipoVendaEfetivo(formulario) ?: return null
    val ehCliente = origem.origem == OrigemAtendimento.CLIENTE_FINAL
    val ehNetafim = origem.origem == OrigemAtendimento.NETAFIM
    return SolicitacaoDeAbertura(
        id = id,
        origem = origem.origem,
        motivo = motivo,
        idCliente = origem.idCliente,
        // O cliente escolhe na lista; o distribuidor é ele mesmo (sessão); a Netafim não tem.
        idDistribuidorOrigem = if (ehCliente) formulario.idDistribuidor else origem.idDistribuidorOrigem,
        nomeProdutor = if (ehCliente) "" else formulario.nomeProdutor.trim(),
        nomeFazenda = if (ehCliente) formulario.nomeFazenda.trim() else "",
        cidade = formulario.cidade.trim(),
        areaSetor = if (ehNetafim) formulario.areaSetor else null,
        contato = origem.contatoDaSessao ?: formulario.contato.trim(),
        tipoVenda = tipoVenda,
        culturas = formulario.culturas,
        abertoEm = abertoEm,
        numeroProjetoBr = if (tipoVenda == TipoVenda.PROJETO) formulario.numeroProjetoBr.trim() else "",
        descricao = formulario.descricao.trim(),
        problemas = when {
            !motivo.temCatalogoDeProblemas() -> emptyList()
            categorias == null -> formulario.problemas.toList()
            else -> paresPorCategoriaMarcada(formulario.problemas, categorias.doMotivo(motivo)).flatten()
        },
    )
}
