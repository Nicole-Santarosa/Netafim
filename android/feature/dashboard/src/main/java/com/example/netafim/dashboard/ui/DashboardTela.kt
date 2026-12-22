package com.example.netafim.dashboard.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.AccessTime
import androidx.compose.material.icons.outlined.Assessment
import androidx.compose.material.icons.outlined.Build
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.EmojiEvents
import androidx.compose.material.icons.outlined.Forum
import androidx.compose.material.icons.outlined.LocationOn
import androidx.compose.material.icons.outlined.Star
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.text.NumberFormat
import java.util.Locale
import com.example.netafim.dashboard.dominio.FrequenciaCategoria
import com.example.netafim.dashboard.dominio.ResumoGerencial

private val AzulNetafim = Color(0xFF181F4E)
private val AzulDestaque = Color(0xFF3B98FF)
private val TextoPrincipal = Color(0xFF1C2133)
private val TextoSecundario = Color(0xFF737885)
private val Borda = Color(0xFFD9DBE0)
private val Trilha = Color(0xFFE8EBF0)

/** Dashboard administrativo alinhado ao frame 95:2. Valores nulos permanecem como travessão. */
@Composable
fun DashboardTela(
    nomeUsuario: String = "",
    aoAbrirPerfil: () -> Unit = {},
    resumo: ResumoGerencial? = null,
    carregando: Boolean = false,
    erro: String? = null,
    aoRecarregar: () -> Unit = {},
    modifier: Modifier = Modifier,
) {
    Column(modifier.fillMaxSize().background(Color.White)) {
        Cabecalho(nomeUsuario, aoAbrirPerfil)
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 24.dp, bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(0.dp),
        ) {
            when {
                carregando && resumo == null -> Box(Modifier.fillMaxWidth().padding(bottom = 16.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = AzulNetafim) }
                erro != null && resumo == null -> {
                    Text(erro, color = TextoSecundario, fontSize = 12.sp)
                    Text("Tentar novamente", Modifier.clickable(onClick = aoRecarregar).padding(vertical = 8.dp), color = AzulDestaque, fontSize = 12.sp)
                }
                resumo == null -> {
                    Text("Resumo indisponível.", color = TextoSecundario, fontSize = 12.sp)
                    Text("Tentar novamente", Modifier.clickable(onClick = aoRecarregar).padding(vertical = 8.dp), color = AzulDestaque, fontSize = 12.sp)
                }
                erro != null -> Text(erro, color = TextoSecundario, fontSize = 12.sp, modifier = Modifier.padding(bottom = 8.dp))
            }
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    IndicadorCard("Atendimentos (ano)", resumo?.atendimentosAno?.toString(), Icons.Outlined.Forum, Modifier.weight(1f))
                    IndicadorCard("SLA médio", resumo?.slaMedio?.let(::formatarHoras), Icons.Outlined.AccessTime, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                    IndicadorCard("Satisfação média", resumo?.satisfacaoMedia?.toString(), Icons.Outlined.Star, Modifier.weight(1f))
                    IndicadorCard("NPS", resumo?.nps?.toString(), Icons.Outlined.EmojiEvents, Modifier.weight(1f))
                }
            }

            Spacer(Modifier.height(12.dp))
            MotivoRecorrenteCard(resumo?.motivoMaisRecorrente)
            Spacer(Modifier.height(20.dp))
            LocalidadeCard(resumo?.frequenciaCategorias.orEmpty())
            Spacer(Modifier.height(16.dp))
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    StatusCard("Em aberto", resumo?.emAberto?.toString(), Color(0xFFFFF2D9), Color(0xFFD98C0D), Icons.Outlined.Assessment, Modifier.weight(1f))
                    StatusCard("Resolvidos", resumo?.resolvidos?.toString(), Color(0xFFEAF3FF), AzulDestaque, Icons.Outlined.CheckCircle, Modifier.weight(1f))
                }
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    StatusCard("Encerrados", resumo?.encerrados?.toString(), Color(0xFFDEF5E5), Color(0xFF219959), Icons.Outlined.CheckCircle, Modifier.weight(1f))
                    StatusCard("Cancelados", resumo?.cancelados?.toString(), Color(0xFFFFE6E6), Color(0xFFC44545), Icons.Outlined.Assessment, Modifier.weight(1f))
                }
            }
        }
    }
}
private fun formatarHoras(horas: Double): String =
    NumberFormat.getNumberInstance(Locale.forLanguageTag("pt-BR")).apply {
        minimumFractionDigits = 1
        maximumFractionDigits = 1
    }.format(horas) + " h"

@Composable
private fun Cabecalho(nomeUsuario: String, aoAbrirPerfil: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(100.dp)
            .background(AzulNetafim)
            .padding(start = 16.dp, end = 18.dp, bottom = 8.dp),
        verticalAlignment = Alignment.Bottom,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text("Dashboard", color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.SemiBold)
        val iniciais = nomeUsuario.trim().split(Regex("\\s+")).filter(String::isNotBlank)
            .take(2).mapNotNull { it.firstOrNull()?.uppercaseChar() }.joinToString("").ifBlank { "—" }
        Surface(
            onClick = aoAbrirPerfil,
            modifier = Modifier.size(34.dp),
            shape = CircleShape,
            color = Color(0xFF314171),
            contentColor = Color.White,
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(iniciais, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}

@Composable
private fun IndicadorCard(titulo: String, valor: String?, icone: ImageVector, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier.height(104.dp).shadow(4.dp, RoundedCornerShape(16.dp)),
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = androidx.compose.foundation.BorderStroke(1.dp, Borda),
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.SpaceBetween,
        ) {
            Box(
                modifier = Modifier.size(36.dp).clip(CircleShape).background(Color(0xFFEAF3FF)),
                contentAlignment = Alignment.Center,
            ) {
                Icon(icone, contentDescription = null, tint = AzulNetafim, modifier = Modifier.size(18.dp))
            }
            Text(valor ?: "—", fontSize = 22.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold, color = TextoPrincipal)
            Text(
                titulo,
                fontSize = 10.5.sp,
                lineHeight = 13.sp,
                color = TextoSecundario,
                textAlign = TextAlign.Center,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun MotivoRecorrenteCard(motivo: String?) {
    Row(
        modifier = Modifier.fillMaxWidth().height(56.dp).clip(RoundedCornerShape(14.dp)).background(Color(0xFFDEEDFF))
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Outlined.Build, contentDescription = null, tint = AzulDestaque, modifier = Modifier.size(22.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text("Motivo mais recorrente", color = AzulDestaque, fontSize = 10.5.sp, lineHeight = 13.sp, fontWeight = FontWeight.Medium)
            Text(motivo ?: "—", color = TextoPrincipal, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun LocalidadeCard(categorias: List<FrequenciaCategoria>) {
    Card(
        modifier = Modifier.fillMaxWidth().height(260.dp).shadow(4.dp, RoundedCornerShape(18.dp)),
        shape = RoundedCornerShape(18.dp),
        colors = CardDefaults.cardColors(containerColor = Color.White),
        border = androidx.compose.foundation.BorderStroke(1.dp, Borda),
    ) {
        Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.Outlined.LocationOn, contentDescription = null, tint = AzulNetafim, modifier = Modifier.size(20.dp))
                Spacer(Modifier.width(8.dp))
                Text("Localidade do problema", color = TextoPrincipal, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
            }
            Text("Frequência de ocorrências", color = TextoSecundario, fontSize = 10.5.sp, lineHeight = 14.sp)
            Spacer(Modifier.height(14.dp))
            val maiorQuantidade = categorias.mapNotNull { it.quantidade }.maxOrNull() ?: 0
            listOf("Bombeamento", "Automação", "Filtragem", "Emissores", "Cavalete").forEach { nome ->
                val quantidade = categorias.firstOrNull { it.categoria == nome }?.quantidade
                Row(
                    modifier = Modifier.fillMaxWidth().height(30.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(nome, modifier = Modifier.width(94.dp), color = TextoPrincipal, fontSize = 10.5.sp, maxLines = 1)
                    Box(Modifier.weight(1f).height(16.dp).clip(RoundedCornerShape(8.dp)).background(Trilha)) {
                        if (quantidade != null && maiorQuantidade > 0) {
                            Box(Modifier.fillMaxWidth(quantidade.toFloat() / maiorQuantidade).height(16.dp).clip(RoundedCornerShape(8.dp)).background(AzulDestaque))
                        }
                    }
                    Text(quantidade?.toString() ?: "—", modifier = Modifier.width(24.dp), color = TextoSecundario, fontSize = 10.sp, textAlign = TextAlign.End)
                }
            }
        }
    }
}

@Composable
private fun StatusCard(
    titulo: String,
    valor: String?,
    fundo: Color,
    cor: Color,
    icone: ImageVector,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.height(64.dp).clip(RoundedCornerShape(14.dp)).background(fundo).padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icone, contentDescription = null, tint = cor, modifier = Modifier.size(20.dp))
        Spacer(Modifier.width(10.dp))
        Column {
            Text(valor ?: "—", color = cor, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
            Text(titulo, color = cor, fontSize = 10.5.sp, lineHeight = 14.sp, maxLines = 1)
        }
    }
}
