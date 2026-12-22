package com.example.netafim.dashboard.dados

import com.example.netafim.acesso.dados.ErrosHttp
import com.example.netafim.acesso.dominio.Resultado
import com.example.netafim.dashboard.dominio.FrequenciaCategoria
import com.example.netafim.dashboard.dominio.RepositorioDashboard
import com.example.netafim.dashboard.dominio.ResumoGerencial
import kotlin.coroutines.cancellation.CancellationException
import kotlinx.serialization.json.Json

class RepositorioDashboardRemoto(
    private val api: DashboardApi,
    private val json: Json,
) : RepositorioDashboard {
    override suspend fun obterResumo(): Resultado<ResumoGerencial> = try {
        Resultado.Sucesso(api.obterResumo().paraResumo())
    } catch (erro: CancellationException) {
        throw erro
    } catch (erro: Exception) {
        Resultado.Falha(ErrosHttp.mapear(erro, json))
    }
}

private fun ResumoGerencialDto.paraResumo() = ResumoGerencial(
    anoReferencia = anoReferencia,
    atendimentosAno = atendimentosAno,
    slaMedio = slaMedio,
    satisfacaoMedia = satisfacaoMedia,
    nps = nps,
    motivoMaisRecorrente = motivoMaisRecorrente,
    frequenciaCategorias = frequenciaCategorias.map { FrequenciaCategoria(it.categoria, it.quantidade) },
    emAberto = emAberto,
    resolvidos = resolvidos,
    encerrados = encerrados,
    cancelados = cancelados,
)
