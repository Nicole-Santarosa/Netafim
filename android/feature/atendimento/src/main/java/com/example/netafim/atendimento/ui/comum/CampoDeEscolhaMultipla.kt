package com.example.netafim.atendimento.ui.comum

import androidx.compose.foundation.focusable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuAnchorType
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.error
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

// Campo obrigatório de escolha múltipla: um menu suspenso em que se marca uma ou mais opções da lista, sem
// digitação. Serve a qualquer tipo de opção; textoDaOpcao diz o que mostrar de cada uma.
// O visual é o mesmo do campo de distribuidor da abertura. As opções marcadas aparecem no campo separadas por
// vírgula, na ordem em que vierem em escolhidas, e sem nenhuma aparece o placeholder. O erro chega como texto pronto.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun <T> CampoDeEscolhaMultipla(
    rotulo: String,
    placeholder: String,
    opcoes: List<T>,
    escolhidas: List<T>,
    textoDaOpcao: (T) -> String,
    erro: String?,
    habilitado: Boolean,
    aoAlternar: (T) -> Unit,
    modifier: Modifier = Modifier,
) {
    // Só o abrir e fechar do menu fica guardado aqui; as escolhas voltam para quem chamou.
    var aberto by remember { mutableStateOf(false) }
    val menuVisivel = aberto && habilitado
    // Diz ao desenho do campo quando ele está com o foco.
    val interacao = remember { MutableInteractionSource() }
    val cores = coresDoCampo()
    val texto = escolhidas.joinToString { textoDaOpcao(it) }
    val focos = LocalFocusManager.current
    // mergeDescendants junta o rótulo e o erro num item só para o leitor de tela. O campo em si é outro item.
    Column(modifier = modifier.semantics(mergeDescendants = true) {}) {
        Rotulo(rotulo)
        Spacer(Modifier.size(8.dp))
        ExposedDropdownMenuBox(
            expanded = menuVisivel,
            onExpandedChange = { abrir ->
                // Tira o foco de um campo de texto anterior antes de abrir o menu, para o teclado dele fechar, como
                // acontece no campo de distribuidor.
                if (abrir && habilitado) focos.clearFocus()
                aberto = abrir
            },
        ) {
            // O TextField não sabe cortar com reticências um texto que não cabe. Por isso aqui vai um Text comum
            // dentro do DecorationBox, que é a mesma moldura que o TextField usa por dentro.
            Box(
                modifier = Modifier
                    .menuAnchor(ExposedDropdownMenuAnchorType.PrimaryNotEditable, enabled = habilitado)
                    .focusable(enabled = habilitado, interactionSource = interacao)
                    // Faz do campo um item próprio para o leitor de tela, separado do rótulo, como um TextField.
                    .semantics(mergeDescendants = true) {
                        // Anuncia o campo como desativado, por exemplo durante o envio.
                        if (!habilitado) disabled()
                        // Marca o campo como inválido e entrega ao leitor de tela a mesma mensagem mostrada abaixo.
                        if (erro != null) error(erro)
                    }
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = TextFieldDefaults.MinHeight),
                propagateMinConstraints = true,
            ) {
                TextFieldDefaults.DecorationBox(
                    value = texto,
                    innerTextField = {
                        Text(
                            text = texto,
                            style = LocalTextStyle.current,
                            color = if (habilitado) cores.unfocusedTextColor else cores.disabledTextColor,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    enabled = habilitado,
                    singleLine = true,
                    visualTransformation = VisualTransformation.None,
                    interactionSource = interacao,
                    isError = erro != null,
                    placeholder = { Text(placeholder) },
                    trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = menuVisivel) },
                    shape = formaDoCampo,
                    colors = cores,
                )
            }
            ExposedDropdownMenu(expanded = menuVisivel, onDismissRequest = { aberto = false }) {
                opcoes.forEach { opcao ->
                    val marcada = opcao in escolhidas
                    // Tocar numa opção não fecha o menu, para dar para marcar várias de uma vez.
                    // O toque é tratado pelo item inteiro e a caixa é só o desenho. Por isso é o item que diz ao
                    // leitor de tela que é uma caixa de seleção e se está marcada.
                    DropdownMenuItem(
                        text = { Text(textoDaOpcao(opcao)) },
                        onClick = { aoAlternar(opcao) },
                        leadingIcon = { Checkbox(checked = marcada, onCheckedChange = null) },
                        modifier = Modifier.semantics {
                            role = Role.Checkbox
                            toggleableState = ToggleableState(marcada)
                        },
                    )
                }
            }
        }
        if (erro != null) {
            MensagemDeErro(erro)
        }
    }
}
