package com.example.netafim.core.modelo

import java.time.Instant

/** Dados que o repositório persiste ao abrir um atendimento offline. */
data class SolicitacaoDeAbertura(
    // UUID criado no aparelho e reutilizado em novas tentativas.
    val id: String,
    val origem: OrigemAtendimento,
    val motivo: MotivoAtendimento,
    val idCliente: Int?,
    // Obrigatório para a origem Distribuidor; opcional para as demais.
    val idDistribuidorOrigem: Int?,
    val nomeProdutor: String,
    val nomeFazenda: String,
    val cidade: String,
    // Só é preenchida quando a origem é Netafim.
    val areaSetor: AreaDoSetor?,
    val contato: String,
    // Obrigatório em todas as origens.
    val tipoVenda: TipoVenda,
    val culturas: Set<Int>,
    // Instante capturado na abertura e reutilizado nos reenvios.
    val abertoEm: Instant,
    // Só se aplica ao tipo de venda Projeto; vazio significa não informado.
    val numeroProjetoBr: String = "",
    // O repositório envia como descricao_problema ou necessidade, conforme o motivo.
    val descricao: String = "",
    // Só se aplica a Pós-venda e Digital Farming. Cada par categoria/subcategoria é único.
    val problemas: List<ProblemaDaSolicitacao> = emptyList(),
) {
    init {
        require(origem != OrigemAtendimento.DESCONHECIDO) { "A origem do atendimento não pode ser DESCONHECIDO." }
        require(motivo != MotivoAtendimento.DESCONHECIDO) { "O motivo do atendimento não pode ser DESCONHECIDO." }
        require(tipoVenda != TipoVenda.DESCONHECIDO) { "O tipo de venda não pode ser DESCONHECIDO." }
        if (origem == OrigemAtendimento.NETAFIM) {
            require(areaSetor != null) { "A origem Netafim exige a área ou setor." }
        } else {
            require(areaSetor == null) { "Só a origem Netafim informa a área ou setor." }
        }
        if (origem == OrigemAtendimento.DISTRIBUIDOR) {
            require(idDistribuidorOrigem != null) { "A origem Distribuidor exige o idDistribuidorOrigem." }
        }
        if (numeroProjetoBr.isNotBlank()) {
            require(tipoVenda == TipoVenda.PROJETO) { "O Nº do projeto só se aplica ao tipo de venda Projeto." }
        }
        if (problemas.isNotEmpty()) {
            require(motivo == MotivoAtendimento.POS_VENDA || motivo == MotivoAtendimento.DIGITAL_FARMING) {
                "Problemas só se aplicam aos motivos Pós-venda e Digital Farming."
            }
        }
        require(problemas.size == problemas.toSet().size) { "Os problemas da solicitação não podem se repetir." }
    }
}

/** Problema selecionado no catálogo; a subcategoria fica nula quando a categoria não tem subitens. */
data class ProblemaDaSolicitacao(val idCategoria: Int, val idSubcategoria: Int?)
