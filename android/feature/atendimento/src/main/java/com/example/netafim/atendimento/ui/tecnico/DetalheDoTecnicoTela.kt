package com.example.netafim.atendimento.ui.tecnico

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.example.netafim.atendimento.R
import com.example.netafim.atendimento.dominio.ErroAoSalvar
import com.example.netafim.atendimento.dominio.culturasEmTexto
import com.example.netafim.atendimento.dominio.podeIniciar
import com.example.netafim.atendimento.ui.comum.AvisoDeErro
import com.example.netafim.atendimento.ui.comum.AvisoDeSincronizacao
import com.example.netafim.atendimento.ui.comum.BarraDoAtendimento
import com.example.netafim.atendimento.ui.comum.BotaoCorrigirAbertura
import com.example.netafim.atendimento.ui.comum.CampoDeLeitura
import com.example.netafim.atendimento.ui.comum.TemaDePreview
import com.example.netafim.atendimento.ui.comum.atendimentoDePreview
import com.example.netafim.atendimento.ui.comum.comSincronizacao
import com.example.netafim.atendimento.ui.comum.rotulo
import com.example.netafim.core.modelo.Atendimento
import com.example.netafim.core.modelo.Cultura
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.SituacaoDeSincronizacao
import com.example.netafim.core.modelo.StatusAtendimento

// Detalhe do atendimento para o técnico, que pode ser da Netafim (Netafim Usuário) ou do distribuidor
// (Distribuidor Usuário); a tela é a mesma para os dois. Tela sem estado: mostra os dados que receber e
// só chama aoIniciar quando o técnico toca no botão. O que acontece depois do clique (chamada ao
// servidor e os passos seguintes do técnico) não é desta tela. O botão só aparece quando o status
// permite iniciar; nos outros status a tela é só de leitura. "iniciando" desabilita o botão e mostra o
// indicador de progresso enquanto o pedido está a caminho. "erro" é o do último pedido de iniciar (nulo
// quando não há) e aoDispensarErro avisa que o técnico fechou o aviso.
// aoPreencherRelatorio é opcional: quando vem preenchido, a tela mostra o botão Preencher relatório no mesmo lugar
// do Iniciar, e nunca os dois juntos. A tela não confere status nem motivo para isso, quem decide é quem chama.
@Composable
fun DetalheDoTecnicoTela(
    atendimento: Atendimento,
    iniciando: Boolean,
    erro: ErroAoSalvar?,
    aoIniciar: () -> Unit,
    aoDispensarErro: () -> Unit,
    aoVoltar: () -> Unit,
    modifier: Modifier = Modifier,
    aoCorrigir: (() -> Unit)? = null,
    aoPreencherRelatorio: (() -> Unit)? = null,
) {
    val naoInformado = stringResource(R.string.atendimento_tecnico_nao_informado)
    Column(
        modifier = modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background),
    ) {
        BarraDoAtendimento(titulo = stringResource(R.string.atendimento_tecnico_titulo), aoVoltar = aoVoltar)
        Column(
            modifier = Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
        ) {
            Spacer(Modifier.height(26.dp))

            // Situação do registro em relação ao servidor, antes dos campos. O espaço de baixo vai no modifier
            // para só existir quando o aviso aparece (sincronizado não desenha nada).
            AvisoDeSincronizacao(atendimento.item.sincronizacao, modifier = Modifier.padding(bottom = 16.dp))

            // Campos de leitura, na ordem do protótipo.
            // Sem protocolo (atendimento criado sem conexão) o servidor ainda não o gerou.
            CampoDeLeitura(
                stringResource(R.string.atendimento_tecnico_numero),
                atendimento.item.protocolo ?: stringResource(R.string.atendimento_protocolo_pendente),
            )
            CampoDeLeitura(stringResource(R.string.atendimento_tecnico_produtor), atendimento.produtor)
            CampoDeLeitura(stringResource(R.string.atendimento_tecnico_local), atendimento.item.local ?: naoInformado)
            CampoDeLeitura(
                stringResource(R.string.atendimento_tecnico_cultura),
                culturasEmTexto(atendimento.culturas.map { it.nome }) ?: naoInformado,
            )
            CampoDeLeitura(
                stringResource(R.string.atendimento_tecnico_motivo),
                stringResource(atendimento.item.motivo.rotulo()),
            )

            // Erro do pedido de iniciar, depois dos campos e acima do botão. Fica fora do if do botão porque o
            // status pode mudar (uma sincronização, por exemplo) e o aviso ainda precisa ser lido.
            if (erro != null) {
                Spacer(Modifier.height(16.dp))
                AvisoDeErro(erro = erro, aoDispensar = aoDispensarErro)
            }

            // Ação principal. É uma só por vez: Iniciar no status em que o back-end aceita iniciar e, fora dele,
            // Preencher relatório quando quem chama entregou o callback. O else garante que os dois não se somem,
            // mesmo que o callback venha preenchido num atendimento ainda agendado.
            val espacoDoBotao = if (erro != null) 16.dp else 34.dp
            if (podeIniciar(atendimento.item.status)) {
                Spacer(Modifier.height(espacoDoBotao))
                BotaoPrincipal(
                    texto = stringResource(R.string.atendimento_tecnico_iniciar),
                    carregando = iniciando,
                    aoClicar = aoIniciar,
                )
            } else if (aoPreencherRelatorio != null) {
                Spacer(Modifier.height(espacoDoBotao))
                // Só abre outra tela, não espera resposta de ninguém, então nunca fica carregando.
                BotaoPrincipal(
                    texto = stringResource(R.string.atendimento_tecnico_preencher_relatorio),
                    carregando = false,
                    aoClicar = aoPreencherRelatorio,
                )
            }
            BotaoCorrigirAbertura(aoCorrigir)
            Spacer(Modifier.height(24.dp))
        }
    }
}

// Mesmo padrão do botão de enviar da abertura: cor primária, versão mais clara quando desabilitado e
// indicador de progresso no lugar do texto enquanto o pedido está a caminho. Serve para o Iniciar e para o
// Preencher relatório, assim os dois têm sempre a mesma aparência.
@Composable
private fun BotaoPrincipal(texto: String, carregando: Boolean, aoClicar: () -> Unit) {
    Button(
        onClick = aoClicar,
        enabled = !carregando,
        shape = RoundedCornerShape(8.dp),
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = MaterialTheme.colorScheme.primary,
            contentColor = MaterialTheme.colorScheme.onPrimary,
            disabledContainerColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.6f),
            disabledContentColor = MaterialTheme.colorScheme.onPrimary,
        ),
    ) {
        if (carregando) {
            CircularProgressIndicator(
                modifier = Modifier.size(20.dp),
                strokeWidth = 2.dp,
                color = MaterialTheme.colorScheme.onPrimary,
            )
        } else {
            Text(
                text = texto,
                fontWeight = FontWeight.Medium,
            )
        }
    }
}

// Dados fictícios dos previews.
private fun atendimentoDoPreview(
    status: StatusAtendimento = StatusAtendimento.AGENDADO,
    cidade: String? = "Arealva, SP",
    culturas: List<Cultura> = listOf(Cultura(1, "Citrus")),
) = atendimentoDePreview(
    status = status,
    protocolo = "OS-0506",
    motivo = MotivoAtendimento.DIGITAL_FARMING,
    cidade = cidade,
    culturas = culturas,
)

@Composable
private fun TelaDePreview(
    atendimento: Atendimento,
    iniciando: Boolean = false,
    erro: ErroAoSalvar? = null,
    aoPreencherRelatorio: (() -> Unit)? = null,
) {
    TemaDePreview {
        DetalheDoTecnicoTela(
            atendimento = atendimento,
            iniciando = iniciando,
            erro = erro,
            aoIniciar = {},
            aoDispensarErro = {},
            aoVoltar = {},
            aoPreencherRelatorio = aoPreencherRelatorio,
        )
    }
}

@Preview(showBackground = true, widthDp = 360, heightDp = 828)
@Composable
private fun DetalheDoTecnicoAgendadoPreview() {
    TelaDePreview(atendimentoDoPreview())
}

@Preview(showBackground = true, widthDp = 360, heightDp = 828)
@Composable
private fun DetalheDoTecnicoIniciandoPreview() {
    TelaDePreview(atendimentoDoPreview(), iniciando = true)
}

@Preview(showBackground = true, widthDp = 360, heightDp = 828)
@Composable
private fun DetalheDoTecnicoEmAtendimentoPreview() {
    TelaDePreview(atendimentoDoPreview(status = StatusAtendimento.EM_ATENDIMENTO))
}

// Em atendimento, com o app entregando o callback: é o caso em que o botão do relatório aparece.
@Preview(showBackground = true, widthDp = 360, heightDp = 828)
@Composable
private fun DetalheDoTecnicoPreencherRelatorioPreview() {
    TelaDePreview(atendimentoDoPreview(status = StatusAtendimento.EM_ATENDIMENTO), aoPreencherRelatorio = {})
}

@Preview(showBackground = true, widthDp = 360, heightDp = 828)
@Composable
private fun DetalheDoTecnicoDestinadoPreview() {
    TelaDePreview(atendimentoDoPreview(status = StatusAtendimento.DESTINADO))
}

@Preview(showBackground = true, widthDp = 360, heightDp = 828)
@Composable
private fun DetalheDoTecnicoSemLocalNemCulturasPreview() {
    TelaDePreview(atendimentoDoPreview(cidade = null, culturas = emptyList()))
}

@Preview(showBackground = true, widthDp = 360, heightDp = 828)
@Composable
private fun DetalheDoTecnicoVariasCulturasPreview() {
    TelaDePreview(
        atendimentoDoPreview(
            culturas = listOf(
                Cultura(1, "Citrus"),
                Cultura(2, "Cana-de-açúcar"),
                Cultura(3, "Soja"),
                Cultura(4, "Milho"),
            ),
        ),
    )
}

// O pedido de iniciar foi recusado pela regra do banco e a API não mandou texto: aviso genérico acima do botão.
@Preview(showBackground = true, widthDp = 360, heightDp = 828)
@Composable
private fun DetalheDoTecnicoComErroPreview() {
    TelaDePreview(atendimentoDoPreview(), erro = ErroAoSalvar.RegraDeNegocio(""))
}

// O início do atendimento foi salvo no aparelho mas deu conflito com o servidor.
@Preview(showBackground = true, widthDp = 360, heightDp = 828)
@Composable
private fun DetalheDoTecnicoEmConflitoPreview() {
    TelaDePreview(
        atendimentoDoPreview(status = StatusAtendimento.EM_ATENDIMENTO)
            .comSincronizacao(SituacaoDeSincronizacao.CONFLITO),
    )
}
