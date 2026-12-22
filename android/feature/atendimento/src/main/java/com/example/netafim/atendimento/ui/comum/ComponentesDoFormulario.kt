package com.example.netafim.atendimento.ui.comum

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Error
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.example.netafim.atendimento.R

// Rótulo pequeno acima de cada bloco do formulário. Campo obrigatório leva um asterisco no fim; para o leitor
// de tela o asterisco não é lido como símbolo: o texto lido é o rótulo seguido de "obrigatório".
@Composable
internal fun Rotulo(texto: String, obrigatorio: Boolean = true) {
    val descricao = if (obrigatorio) stringResource(R.string.atendimento_abrir_obrigatorio_descricao, texto) else texto
    Text(
        text = if (obrigatorio) "$texto *" else texto,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics { contentDescription = descricao },
    )
}

// Mensagem de erro de campo: ícone e texto, para a informação não depender só da cor.
@Composable
internal fun MensagemDeErro(texto: String) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Icon(
            imageVector = Icons.Filled.Error,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
            modifier = Modifier.size(16.dp),
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = texto,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.error,
        )
    }
}

// Cores dos chips de seleção: cinza claro quando solto, primary quando marcado.
@Composable
private fun coresDoChip() = FilterChipDefaults.filterChipColors(
    containerColor = MaterialTheme.colorScheme.surfaceVariant,
    labelColor = MaterialTheme.colorScheme.onSurface,
    selectedContainerColor = MaterialTheme.colorScheme.primary,
    selectedLabelColor = MaterialTheme.colorScheme.onPrimary,
    selectedLeadingIconColor = MaterialTheme.colorScheme.onPrimary,
)

// Chip sem contorno; a diferença entre marcado e solto vem da cor de fundo e do ícone de marcação.
@Composable
internal fun ChipDeSelecao(texto: String, marcado: Boolean, habilitado: Boolean, aoClicar: () -> Unit) {
    FilterChip(
        selected = marcado,
        onClick = aoClicar,
        enabled = habilitado,
        label = { Text(texto) },
        // O ícone de marcação reforça o estado para quem não distingue as cores.
        leadingIcon = if (marcado) {
            { Icon(Icons.Filled.Check, contentDescription = null, modifier = Modifier.size(18.dp)) }
        } else {
            null
        },
        colors = coresDoChip(),
        border = FilterChipDefaults.filterChipBorder(
            enabled = habilitado,
            selected = marcado,
            borderColor = Color.Transparent,
            selectedBorderColor = Color.Transparent,
        ),
    )
}

// Cantos arredondados dos campos do formulário.
internal val formaDoCampo = RoundedCornerShape(12.dp)

// Aparência dos campos: fundo cinza claro, sem sublinhado. O erro aparece na mensagem abaixo do campo, que tem o
// seu próprio ícone e o texto (MensagemDeErro), e não por linha colorida. Dentro do campo nenhum ícone aparece por
// causa do erro: nos menus, a seta que já existe só muda de cor.
@Composable
internal fun coresDoCampo(): TextFieldColors {
    val fundo = MaterialTheme.colorScheme.surfaceVariant
    return TextFieldDefaults.colors(
        focusedContainerColor = fundo,
        unfocusedContainerColor = fundo,
        disabledContainerColor = fundo,
        errorContainerColor = fundo,
        focusedIndicatorColor = Color.Transparent,
        unfocusedIndicatorColor = Color.Transparent,
        disabledIndicatorColor = Color.Transparent,
        errorIndicatorColor = Color.Transparent,
    )
}
