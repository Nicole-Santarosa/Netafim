package com.example.netafim.core.modelo

// Cultura do catálogo (GET /culturas). A lista fica guardada no aparelho para a abertura funcionar offline.
data class Cultura(val id: Int, val nome: String)

// Distribuidor ou revenda que o cliente pode escolher na abertura (GET /distribuidores). O repositório só
// entrega os ativos.
data class Distribuidor(val id: Int, val nome: String)

// Subitem de uma categoria de problema (GET /problemas). Na abertura, o id vai em id_subcategoria.
data class SubcategoriaDeProblema(val id: Int, val descricao: String)

// Categoria do catálogo de problemas (GET /problemas), usada na abertura dos motivos pós-venda e Digital Farming.
// A API devolve as categorias e os subitens já ordenados (pela ordem do catálogo e depois pelo nome ou pela
// descrição), e quem guarda ou mostra esta lista deve preservar essa ordem em vez de reordenar. Subcategorias
// vazia significa que a categoria não tem subitem: nesse caso a abertura manda o problema com o subitem nulo.
// aplicavelA diz em qual motivo a categoria aparece e só pode ser pos_venda ou digital_farming, os únicos
// motivos que têm catálogo de problemas no banco.
data class CategoriaDeProblema(
    val id: Int,
    val nome: String,
    val aplicavelA: MotivoAtendimento,
    val subcategorias: List<SubcategoriaDeProblema>,
) {
    // Uma categoria de outro motivo (ou de um código que o app não reconhece) não teria onde aparecer no
    // formulário e seria recusada pela API, então nem chega a existir como valor do modelo.
    init {
        require(aplicavelA == MotivoAtendimento.POS_VENDA || aplicavelA == MotivoAtendimento.DIGITAL_FARMING) {
            "A categoria de problema só se aplica aos motivos Pós-venda e Digital Farming."
        }
    }
}

/** Conteúdo recuperável de uma abertura incompatível, montado a partir da operação local original. */
data class DadosParaCorrigirAbertura(
    val motivo: MotivoAtendimento,
    val descricao: String,
    val problemas: List<ProblemaDaSolicitacao>,
    val diagnostico: String,
)
