package com.example.netafim.atendimento.ui.comum

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.netafim.atendimento.R

@Composable
fun BotaoCorrigirAbertura(aoCorrigir: (() -> Unit)?) {
    if (aoCorrigir != null) {
        Spacer(Modifier.height(12.dp))
        Button(onClick = aoCorrigir, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.atendimento_correcao_abrir))
        }
    }
}
