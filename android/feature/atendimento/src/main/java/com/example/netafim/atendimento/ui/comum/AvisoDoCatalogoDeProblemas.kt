package com.example.netafim.atendimento.ui.comum

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.size
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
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
