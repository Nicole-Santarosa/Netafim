package com.example.netafim.feature.relatorio.data

import com.example.netafim.feature.relatorio.model.RelatorioRascunho
import java.io.IOException

/**
 * Implementação pendente de integração com o Room da Pessoa 4 (RELATORIO_LOCAL, EVIDENCIA_LOCAL, ASSINATURA_LOCAL).
 * Não simula sucesso (não retorna Result.success sem gravação real).
 */
// A persistência em Room ainda será integrada; até lá as falhas abaixo trazem texto próprio
// para o usuário, sem citar detalhes internos.
class RelatorioRepositorioImpl : RelatorioRepositorio {

    override suspend fun salvarRelatorio(rascunho: RelatorioRascunho): Result<Unit> {
        return Result.failure(
            IOException("Não foi possível salvar o relatório neste aparelho ainda.")
        )
    }

    override suspend fun salvarRascunho(rascunho: RelatorioRascunho): Result<Unit> {
        return Result.failure(
            IOException("Não foi possível salvar o rascunho neste aparelho ainda.")
        )
    }

    // Como nada é gravado ainda, também não há rascunho para recuperar: devolve "nada gravado"
    // em vez de erro, para a tela não mostrar uma falha toda vez que é aberta.
    override suspend fun recuperarRelatorio(idAtendimento: String): Result<RelatorioRascunho?> {
        return Result.success(null)
    }
}