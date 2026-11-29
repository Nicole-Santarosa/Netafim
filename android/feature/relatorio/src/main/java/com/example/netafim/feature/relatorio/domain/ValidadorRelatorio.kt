package com.example.netafim.feature.relatorio.domain

import com.example.netafim.feature.relatorio.model.AssinaturaRegistro
import com.example.netafim.feature.relatorio.model.CatalogoMotivoCampoRelatorio
import com.example.netafim.feature.relatorio.model.EtapaEvidencia
import com.example.netafim.feature.relatorio.model.EtapaRelatorio
import com.example.netafim.feature.relatorio.model.RelatorioRascunho
import java.io.File

object ValidadorRelatorio {

    fun arquivoValidoPadrao(caminho: String?): Boolean {
        if (caminho.isNullOrBlank()) return false
        val file = File(caminho)
        return file.exists() && file.isFile && file.length() > 0L
    }

    fun assinaturaValida(
        registro: AssinaturaRegistro,
        arquivoValido: (String?) -> Boolean = ::arquivoValidoPadrao
    ): Boolean {
        return registro.confirmada && arquivoValido(registro.caminhoImagemLocal)
    }

    fun validarEtapa(
        etapa: EtapaRelatorio,
        rascunho: RelatorioRascunho,
        arquivoValido: (String?) -> Boolean = ::arquivoValidoPadrao
    ): String? {
        val config = CatalogoMotivoCampoRelatorio.configuracaoPara(rascunho.motivo)
        return when (etapa) {
            EtapaRelatorio.CONSTATACOES -> {
                if (config.tipoAtendimentoObrigatorio && rascunho.tipoAtendimento.isBlank()) {
                    return "Informe o tipo de atendimento para ${rascunho.motivo.titulo}."
                }
                if (config.descricaoConstatacoesObrigatoria && rascunho.descricaoConstatacoes.isBlank()) {
                    return "Descreva as principais constatações para ${rascunho.motivo.titulo}."
                }
                if (config.evidenciaConstatacaoObrigatoria) {
                    val temEvidenciaValida = rascunho.evidencias.any {
                        it.etapa == EtapaEvidencia.CONSTATACAO &&
                                it.disponivel &&
                                it.tamanhoBytes > 0L &&
                                arquivoValido(it.caminhoLocal)
                    }
                    if (!temEvidenciaValida) {
                        return "Adicione ao menos uma evidência válida de constatação."
                    }
                }
                if (config.tipoTreinamentoObrigatorio && rascunho.tipoTreinamento.isBlank()) {
                    return "Selecione o tipo de treinamento."
                }
                if (config.localTreinamentoObrigatorio && rascunho.localTreinamento.isBlank()) {
                    return "Informe o local do treinamento."
                }
                if (config.qtdPessoasTreinadasObrigatoria) {
                    val qtd = rascunho.qtdPessoasTreinadas.trim().toIntOrNull()
                    if (qtd == null || qtd <= 0) {
                        return "Informe um número de pessoas treinadas maior que zero."
                    }
                }
                null
            }

            EtapaRelatorio.ATIVIDADES -> {
                if (config.atividadesExecutadasObrigatoria && rascunho.atividadesExecutadas.isBlank()) {
                    return "Descreva as atividades executadas para ${rascunho.motivo.titulo}."
                }
                if (config.evidenciaAtividadeObrigatoria) {
                    val temEvidenciaAtividade = rascunho.evidencias.any {
                        it.etapa == EtapaEvidencia.ATIVIDADE &&
                                it.disponivel &&
                                it.tamanhoBytes > 0L &&
                                arquivoValido(it.caminhoLocal)
                    }
                    if (!temEvidenciaAtividade) {
                        return "Adicione ao menos uma evidência válida das atividades."
                    }
                }
                null
            }

            EtapaRelatorio.PLANO_ACAO -> {
                if (config.planoAcaoObrigatorio && rascunho.planoAcao.isBlank()) {
                    return "Preencha o plano de ação para ${rascunho.motivo.titulo}."
                }
                if (config.conclusaoVisitaObrigatoria && rascunho.conclusaoVisita.isBlank()) {
                    return "Preencha a conclusão sobre a visita."
                }
                if (config.evidenciaGeralObrigatoria) {
                    val temEvidenciaGeral = rascunho.evidencias.any {
                        (it.etapa == EtapaEvidencia.GERAL || it.etapa == EtapaEvidencia.ANEXO_EXTRA) &&
                                it.disponivel &&
                                it.tamanhoBytes > 0L &&
                                arquivoValido(it.caminhoLocal)
                    }
                    if (!temEvidenciaGeral) {
                        return "Adicione ao menos uma evidência válida para ${rascunho.motivo.titulo}."
                    }
                }
                null
            }

            EtapaRelatorio.ASSINATURA -> validarFinalizacao(rascunho, arquivoValido)
        }
    }

    fun validarFinalizacao(
        rascunho: RelatorioRascunho,
        arquivoValido: (String?) -> Boolean = ::arquivoValidoPadrao
    ): String? {
        for (etapa in listOf(
            EtapaRelatorio.CONSTATACOES,
            EtapaRelatorio.ATIVIDADES,
            EtapaRelatorio.PLANO_ACAO
        )) {
            val erroEtapa = validarEtapa(etapa, rascunho, arquivoValido)
            if (erroEtapa != null) return erroEtapa
        }

        val config = CatalogoMotivoCampoRelatorio.configuracaoPara(rascunho.motivo)
        if (config.assinaturaEspecialistaObrigatoria) {
            if (!assinaturaValida(rascunho.assinaturaEspecialista, arquivoValido)) {
                return "A assinatura do especialista com arquivo válido é obrigatória para finalizar o relatório."
            }
        }

        if (config.assinaturaClienteObrigatoria) {
            if (!assinaturaValida(rascunho.assinaturaCliente, arquivoValido)) {
                return "A assinatura do cliente com arquivo válido é obrigatória para este motivo."
            }
        }

        return null
    }
}