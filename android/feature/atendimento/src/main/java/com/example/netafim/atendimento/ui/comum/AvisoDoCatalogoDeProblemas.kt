package com.example.netafim.atendimento.ui.comum

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Warning
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.netafim.atendimento.R
import com.example.netafim.atendimento.dominio.EstadoDoCatalogoNaTela

// O que aparece no lugar dos problemas quando não há o que escolher. É o mesmo na abertura e na correção.
// Começa em texto neutro, porque a pessoa não errou nada. Com comErro, depois de uma tentativa de envio, é ele que
// explica por que a solicitação não saiu: cobrar "selecione um problema" seria pedir o impossível.
// Com o catálogo disponível não desenha nada, porque aí quem aparece são os chips.
@Composable
internal fun AvisoDoCatalogoDeProblemas(estado: EstadoDoCatalogoNaTela, comErro: Boolean) {
    when (estado) {
        EstadoDoCatalogoNaTela.Disponivel -> Unit
        // O indicador continua na tela mesmo com o erro, porque o carregamento não parou. O aviso entra embaixo.
        EstadoDoCatalogoNaTela.Carregando -> Column {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                // Pequeno e dentro da seção, para o resto do formulário continuar em uso. Não tem descrição própria:
                // o texto ao lado já diz o que está acontecendo ao leitor de tela.
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                TextoNeutro(R.string.atendimento_catalogo_carregando)
            }
            if (comErro) MensagemDeErro(stringResource(R.string.atendimento_catalogo_aguarde))
        }
        EstadoDoCatalogoNaTela.Vazio -> TextoOuErro(R.string.atendimento_catalogo_vazio, comErro)
        EstadoDoCatalogoNaTela.Indisponivel -> TextoOuErro(R.string.atendimento_catalogo_indisponivel, comErro)
    }
}

// Aviso de que o catálogo mudou enquanto a pessoa preenchia e que a seleção de problemas já não bate com ele. Aparece
// acima do seletor assim que a diferença existe, sem esperar uma tentativa de envio, e some quando a seleção é
// atualizada. O texto é fixo e não cita categorias, porque as que saíram do catálogo já não têm nome conhecido.
// Para o leitor de tela o texto é uma região viva educada: é anunciado quando surge, sem interromper a fala em
// andamento. O ícone é decorativo e o texto diz tudo, então nada depende só da cor. O botão tem 48dp de altura
// mínima, que é a área de toque recomendada.
// comErro é verdadeiro depois de uma tentativa de envio barrada por este motivo: aí entra, embaixo, a mensagem de
// erro igual à dos outros campos.
@Composable
internal fun AvisoDeCatalogoAlterado(comErro: Boolean, aoAtualizar: () -> Unit) {
    Column {
        Row(verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Icon(
                imageVector = Icons.Filled.Warning,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(18.dp),
            )
            Text(
                text = stringResource(R.string.atendimento_catalogo_alterado),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
            )
        }
        TextButton(onClick = aoAtualizar, modifier = Modifier.heightIn(min = 48.dp).widthIn(min = 48.dp)) {
            Text(stringResource(R.string.atendimento_catalogo_alterado_atualizar), fontWeight = FontWeight.Medium)
        }
        if (comErro) MensagemDeErro(stringResource(R.string.atendimento_catalogo_alterado_erro))
    }
}

@Preview(showBackground = true, widthDp = 360)
@Composable
private fun AvisoDeCatalogoAlteradoPreview() {
    TemaDePreview {
        Column {
            AvisoDeCatalogoAlterado(comErro = false, aoAtualizar = {})
            Spacer(Modifier.size(16.dp))
            AvisoDeCatalogoAlterado(comErro = true, aoAtualizar = {})
        }
    }
}

@Composable
private fun TextoOuErro(@StringRes texto: Int, comErro: Boolean) {
    if (comErro) MensagemDeErro(stringResource(texto)) else TextoNeutro(texto)
}

@Composable
private fun TextoNeutro(@StringRes texto: Int) {
    Text(
        text = stringResource(texto),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
