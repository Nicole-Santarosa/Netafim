package com.example.netafim.core.modelo

import java.time.Instant

// Dados para abrir um atendimento, que o repositório grava no aparelho e põe na fila de envio. Os tipos são os
// mesmos do formulário de abertura do app: texto não informado fica vazio (o repositório não envia campo vazio), as
// escolhas de lista vão como ids e a área ou setor vai como enum (nula fora da origem Netafim).
// Os três últimos campos são o Nº do projeto (numeroProjetoBr), o texto livre (descricao) e os problemas do catálogo
// (problemas). Eles têm valor padrão porque nem toda abertura usa os três. O padrão vazio não quer dizer que sejam
// sempre opcionais: quem cobra a descrição e os problemas, conforme o motivo, são a validação do formulário e a do
// repositório.
data class SolicitacaoDeAbertura(
    // UUID gerado pelo aparelho e reutilizado em novas tentativas. Reenviar o mesmo id não duplica o atendimento.
    val id: String,
    val origem: OrigemAtendimento,
    val motivo: MotivoAtendimento,
    val idCliente: Int?,
    // Para a origem Distribuidor o campo é obrigatório e é o distribuidor da sessão: a API devolve 400 no campo
    // id_distribuidor_origem se faltar ou se for de outro distribuidor (o init abaixo cobre a falta).
    // Para Netafim e cliente final é opcional. Nulo quando o cliente final não tem distribuidor padrão ou não
    // escolheu um: o atendimento nasce sem distribuidor de origem e vai direto para a fila do Netafim Admin.
    // Quem monta o corpo da API deve omitir a chave id_distribuidor_origem sempre que for nulo.
    val idDistribuidorOrigem: Int?,
    val nomeProdutor: String,
    val nomeFazenda: String,
    val cidade: String,
    // Só é preenchida quando a origem é Netafim.
    val areaSetor: AreaDoSetor?,
    val contato: String,
    // Obrigatório em todo atendimento (decisão da Netafim de 18/11/2026): a API recusa a abertura sem ele.
    val tipoVenda: TipoVenda,
    val culturas: Set<Int>,
    // Relógio do aparelho no momento da abertura. Vai em data_abertura e fica gravado na operação da fila, então os
    // reenvios ao servidor levam o mesmo instante.
    val abertoEm: Instant,
    // Nº do projeto (BR). Vazio significa não informado. Só vale com o tipo de venda Projeto: a API recusa o
    // número com Venda regular (o init abaixo espelha a regra).
    val numeroProjetoBr: String = "",
    // Texto livre do formulário; vazio significa não informado. Guarda o descritivo do problema ou da dúvida nos
    // motivos pos_venda, digital_farming e duvidas, e a necessidade nos motivos entrega_tecnica e treinamento.
    // O modelo tem um campo só porque o formulário mostra um campo só; quem monta o payload escolhe a chave pelo
    // motivo (descricao_problema ou necessidade).
    val descricao: String = "",
    // Problemas escolhidos no catálogo. Só vale nos motivos pos_venda e digital_farming, que são os que têm
    // catálogo; nos outros fica vazia. Cada par (categoria, subitem) aparece uma vez só.
    val problemas: List<ProblemaDaSolicitacao> = emptyList(),
) {
    // O app nunca cria um atendimento com um valor que ele mesmo não entende: DESCONHECIDO só existe para
    // registros que vieram do servidor.
    init {
        require(origem != OrigemAtendimento.DESCONHECIDO) { "A origem do atendimento não pode ser DESCONHECIDO." }
        require(motivo != MotivoAtendimento.DESCONHECIDO) { "O motivo do atendimento não pode ser DESCONHECIDO." }
        require(tipoVenda != TipoVenda.DESCONHECIDO) { "O tipo de venda não pode ser DESCONHECIDO." }
        // Mesma regra do banco (ck_atend_area_netafim): a Netafim sempre diz de que área vem. As outras origens
        // não têm área; recusar aqui evita mandar um dado que não pertence ao canal.
        if (origem == OrigemAtendimento.NETAFIM) {
            require(areaSetor != null) { "A origem Netafim exige a área ou setor." }
        } else {
            require(areaSetor == null) { "Só a origem Netafim informa a área ou setor." }
        }
        // Mesma regra do servidor: quem abre como distribuidor sempre informa o próprio distribuidor. Sem isso
        // a API recusaria a abertura com 400 no campo id_distribuidor_origem, então o app nem monta o pedido.
        if (origem == OrigemAtendimento.DISTRIBUIDOR) {
            require(idDistribuidorOrigem != null) { "A origem Distribuidor exige o idDistribuidorOrigem." }
        }
        // Daqui para baixo, só a forma dos três últimos campos. Se eles são obrigatórios para o motivo é regra da
        // validação do formulário e do repositório, não do modelo: uma solicitação sem descrição ainda é
        // estruturalmente válida.
        // Mesma regra da API: o Nº do projeto só faz sentido em venda de projeto. Texto só com espaços conta como
        // não informado, porque é assim que o payload trata (não envia o campo).
        if (numeroProjetoBr.isNotBlank()) {
            require(tipoVenda == TipoVenda.PROJETO) { "O Nº do projeto só se aplica ao tipo de venda Projeto." }
        }
        // Só pós-venda e Digital Farming têm catálogo de problemas; nos outros motivos a API recusa a lista.
        if (problemas.isNotEmpty()) {
            require(motivo == MotivoAtendimento.POS_VENDA || motivo == MotivoAtendimento.DIGITAL_FARMING) {
                "Problemas só se aplicam aos motivos Pós-venda e Digital Farming."
            }
        }
        // O banco tem índice único por atendimento, categoria e subitem; um par repetido seria recusado.
        require(problemas.size == problemas.toSet().size) { "Os problemas da solicitação não podem se repetir." }
    }
}

// Um problema escolhido na abertura: a categoria do catálogo e, quando a categoria tem subitens, o subitem.
// Na solicitação, idSubcategoria nulo significa que a categoria não tem subitem. No formulário, o mesmo par sem
// subitem também marca a categoria que ainda espera essa escolha.
data class ProblemaDaSolicitacao(val idCategoria: Int, val idSubcategoria: Int?)
