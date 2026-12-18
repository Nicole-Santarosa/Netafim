package com.example.netafim.atendimento.ui.comum

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.netafim.atendimento.R
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.ProblemaDaSolicitacao
import com.example.netafim.core.modelo.SubcategoriaDeProblema

// Escolha dos problemas em dois níveis: primeiro as categorias, em chips de seleção múltipla, e depois um campo de
// subitens para cada categoria marcada, onde dá para escolher mais de um. A categoria que não tem subitens (Chave de
// partida, por exemplo) se resolve só com o chip.
// O componente não guarda estado: mostra o que está em selecionados e avisa cada toque pelos dois callbacks. A
// categoria está marcada quando há ao menos um problema dela em selecionados, e cada subitem escolhido é um
// problema próprio. Enquanto nenhum foi escolhido, a categoria marcada chega aqui como um problema com
// idSubcategoria nulo. Para saber se falta escolher é preciso olhar o catálogo, porque a categoria sem subitens
// também usa o nulo, e nela está certo.
// As categorias e os subitens aparecem na ordem recebida, que é a do catálogo.
// erro é o da seção inteira (nenhum problema marcado, por exemplo). erroDoSubitem aparece embaixo de cada campo de
// subitens ainda sem escolha; enquanto quem chama não quiser cobrar, é só passar nulo.
// O que mostrar quando o catálogo ainda não foi baixado (categorias vazia) também fica com quem chama.
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SeletorDeProblemas(
    rotulo: String,
    categorias: List<CategoriaDeProblema>,
    selecionados: Set<ProblemaDaSolicitacao>,
    erro: String?,
    erroDoSubitem: String?,
    habilitado: Boolean,
    aoAlternarCategoria: (CategoriaDeProblema) -> Unit,
    aoAlternarSubitem: (CategoriaDeProblema, SubcategoriaDeProblema) -> Unit,
    modifier: Modifier = Modifier,
) {
    val idsMarcados = selecionados.map { it.idCategoria }.toSet()
    Column(modifier = modifier) {
        Rotulo(rotulo)
        Spacer(Modifier.size(8.dp))
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            categorias.forEach { categoria ->
                ChipDeSelecao(
                    texto = categoria.nome,
                    marcado = categoria.id in idsMarcados,
                    habilitado = habilitado,
                    aoClicar = { aoAlternarCategoria(categoria) },
                )
            }
        }
        // O erro da seção fica junto dos chips, que é onde se corrige, e não depois dos campos de subitem.
        if (erro != null) {
            MensagemDeErro(erro)
        }
        categorias.forEach { categoria ->
            if (categoria.id in idsMarcados && categoria.subcategorias.isNotEmpty()) {
                // A chave prende cada campo à sua categoria. Sem ela, marcar ou desmarcar uma categoria acima
                // poderia deixar o menu aberto no campo errado.
                key(categoria.id) {
                    // Filtrar a partir do catálogo já deixa os escolhidos na ordem das opções.
                    val escolhidos = categoria.subcategorias.filter {
                        ProblemaDaSolicitacao(categoria.id, it.id) in selecionados
                    }
                    CampoDeEscolhaMultipla(
                        rotulo = stringResource(R.string.atendimento_problemas_subitem, categoria.nome),
                        placeholder = stringResource(R.string.atendimento_problemas_subitem_escolha),
                        opcoes = categoria.subcategorias,
                        escolhidas = escolhidos,
                        textoDaOpcao = { it.descricao },
                        erro = erroDoSubitem.takeIf { escolhidos.isEmpty() },
                        habilitado = habilitado,
                        aoAlternar = { aoAlternarSubitem(categoria, it) },
                        // No desenho, o campo de subitem é uma seção como as outras do formulário. Como ele nasce
                        // dentro deste componente, o espaço de 20 dp entre as seções é repetido aqui.
                        modifier = Modifier.padding(top = 20.dp),
                    )
                }
            }
        }
    }
}
