package com.example.netafim.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.netafim.R
import com.example.netafim.core.modelo.FalhaDeTransporte
import com.example.netafim.core.modelo.FalhaDoLote
import com.example.netafim.core.modelo.ResultadoDoCiclo
import com.example.netafim.core.ui.CabecalhoNetafim
import java.time.ZoneId
import java.time.format.DateTimeFormatter

private val formatoDaHora = DateTimeFormatter.ofPattern("dd/MM HH:mm")

/** Tela da aba Sincronizar: mostra como terminou o último ciclo e deixa a pessoa rodar outro. */
@Composable
fun SincronizarTela(
    estado: EstadoDaSincronizacao,
    aoSincronizar: () -> Unit,
    naoLidas: Int = 0,
    aoTocarNoSino: (() -> Unit)? = null,
    zona: ZoneId = ZoneId.systemDefault(),
) {
    Column(modifier = Modifier.fillMaxSize()) {
        CabecalhoNetafim(
            naoLidas = naoLidas,
            aoTocarNoSino = aoTocarNoSino,
            titulo = stringResource(R.string.sincronizar_titulo),
        )
        Column(
            modifier = Modifier.fillMaxWidth().padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                stringResource(R.string.sincronizar_explicacao),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(textoDoEstado(estado, zona), style = MaterialTheme.typography.bodyLarge)
            Spacer(Modifier.height(8.dp))
            val sincronizando = estado is EstadoDaSincronizacao.Sincronizando
            Button(onClick = aoSincronizar, enabled = !sincronizando, modifier = Modifier.fillMaxWidth()) {
                if (sincronizando) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    Text(stringResource(R.string.sincronizar_agora))
                }
            }
        }
    }
}

@Composable
private fun textoDoEstado(estado: EstadoDaSincronizacao, zona: ZoneId): String = when (estado) {
    EstadoDaSincronizacao.NuncaRodou -> stringResource(R.string.sincronizar_nunca)
    EstadoDaSincronizacao.Sincronizando -> stringResource(R.string.sincronizar_rodando)
    is EstadoDaSincronizacao.Falhou -> stringResource(
        R.string.sincronizar_erro_inesperado,
        formatoDaHora.format(estado.em.atZone(zona)),
        estado.mensagem,
    )
    is EstadoDaSincronizacao.Terminou -> {
        val hora = formatoDaHora.format(estado.em.atZone(zona))
        when (val resultado = estado.resultado) {
            is ResultadoDoCiclo.Concluido -> stringResource(
                R.string.sincronizar_concluido,
                hora,
                resultado.operacoesProcessadas,
                resultado.itensAplicados,
            )
            is ResultadoDoCiclo.Interrompido -> stringResource(
                R.string.sincronizar_interrompido,
                hora,
                when (val falha = resultado.falha) {
                    FalhaDeTransporte.SemComunicacao -> stringResource(R.string.sincronizar_falha_sem_rede)
                    FalhaDeTransporte.SessaoInvalida -> stringResource(R.string.sincronizar_falha_sessao)
                    is FalhaDeTransporte.PedidoRecusado -> falha.mensagem
                    is FalhaDoLote -> (falha as? FalhaDoLote.LoteInvalido)?.mensagem ?: falha.toString()
                },
            )
            is ResultadoDoCiclo.FalhouNoAparelho ->
                stringResource(R.string.sincronizar_falha_aparelho, hora)
        }
    }
}
