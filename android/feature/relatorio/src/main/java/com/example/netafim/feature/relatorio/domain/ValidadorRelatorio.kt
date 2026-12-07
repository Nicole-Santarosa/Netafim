package com.example.netafim.feature.relatorio.domain

import com.example.netafim.feature.relatorio.model.AssinaturaRegistro
import com.example.netafim.feature.relatorio.model.CatalogoMotivoCampoRelatorio
import com.example.netafim.feature.relatorio.model.EtapaEvidencia
import com.example.netafim.feature.relatorio.model.EtapaRelatorio
import com.example.netafim.feature.relatorio.model.EvidenciaItem
import com.example.netafim.feature.relatorio.model.OrigemCapturaEvidencia
import com.example.netafim.feature.relatorio.model.RelatorioRascunho
import com.example.netafim.feature.relatorio.model.TipoEvidencia
import java.io.File

// Regras de preenchimento do relatório de resolução. O banco é quem decide no fim
// (fn_valida_finalizacao e os CHECKs das tabelas em infra/db/base/001_schema_inicial.sql);
// aqui o app repete as mesmas regras para avisar o técnico antes, ainda offline, em vez
// de deixar o relatório ser recusado só na hora de sincronizar.
object ValidadorRelatorio {

    // MIMEs aceitos pelo CHECK ck_evid_mime do banco (linhas 645 a 648), por tipo de arquivo.
    private val MIMES_FOTO = setOf("image/jpeg", "image/png", "image/webp", "image/heic")
    private val MIMES_VIDEO = setOf("video/mp4", "video/quicktime", "video/3gpp")
    private const val MIME_PDF = "application/pdf"

    const val MENSAGEM_MOTIVO_NAO_INFORMADO = "Motivo do atendimento não informado."

    // qtd_pessoas_treinadas é smallint no banco (linha 491): acima disso o INSERT estoura.
    const val MAX_PESSOAS_TREINADAS: Int = Short.MAX_VALUE.toInt()

    fun arquivoValidoPadrao(caminho: String?): Boolean {
        if (caminho.isNullOrBlank()) return false
        val file = File(caminho)
        return file.exists() && file.isFile && file.length() > 0L
    }

    // A assinatura vale quando foi confirmada, o arquivo da imagem existe no aparelho e há o
    // nome de quem assinou. O banco só exige nome_assinante NOT NULL (linha 662); o app recusa
    // também o nome em branco, porque uma assinatura sem nome não identifica ninguém.
    fun assinaturaValida(
        registro: AssinaturaRegistro,
        arquivoValido: (String?) -> Boolean = ::arquivoValidoPadrao
    ): Boolean {
        return registro.confirmada &&
            arquivoValido(registro.caminhoImagemLocal) &&
            registro.nomeAssinante.isNotBlank()
    }

    // Diz se a combinação tipo, origem, etapa e MIME da evidência seria aceita pelo banco.
    // Repete três CHECKs da tabela evidencia:
    // - ck_evid_origem_tipo (linhas 637 a 639): foto e vídeo só nascem da câmera do app,
    //   documento só entra como anexo;
    // - ck_evid_documento (linhas 641 a 643): documento só na etapa anexo_extra e só em PDF;
    // - ck_evid_mime (linhas 645 a 648): lista fechada de MIME para cada tipo.
    // Uma evidência que falha aqui não conta para nenhuma obrigatoriedade, porque seria
    // recusada no envio e o relatório ficaria sem ela.
    fun evidenciaCompativelComBanco(item: EvidenciaItem): Boolean =
        when (item.tipo) {
            TipoEvidencia.FOTO ->
                item.origemCaptura == OrigemCapturaEvidencia.CAMERA_APP && item.mimeType in MIMES_FOTO
            TipoEvidencia.VIDEO ->
                item.origemCaptura == OrigemCapturaEvidencia.CAMERA_APP && item.mimeType in MIMES_VIDEO
            TipoEvidencia.DOCUMENTO ->
                item.origemCaptura == OrigemCapturaEvidencia.ANEXO &&
                    item.etapa == EtapaEvidencia.ANEXO_EXTRA &&
                    item.mimeType == MIME_PDF
        }

    // Procura ao menos uma evidência utilizável na etapa pedida: da etapa exata, disponível,
    // com bytes, com o arquivo presente no aparelho e compatível com o banco. O banco também
    // pede só uma por etapa (fn_valida_finalizacao, linhas 1807 a 1818), sempre pela etapa exata.
    private fun temEvidenciaValida(
        rascunho: RelatorioRascunho,
        etapa: EtapaEvidencia,
        arquivoValido: (String?) -> Boolean
    ): Boolean = rascunho.evidencias.any {
        it.etapa == etapa &&
            it.disponivel &&
            it.tamanhoBytes > 0L &&
            arquivoValido(it.caminhoLocal) &&
            evidenciaCompativelComBanco(it)
    }

    fun validarEtapa(
        etapa: EtapaRelatorio,
        rascunho: RelatorioRascunho,
        arquivoValido: (String?) -> Boolean = ::arquivoValidoPadrao
    ): String? {
        // Sem motivo não há como saber o que é obrigatório; a validação para aqui.
        val motivo = rascunho.motivo ?: return MENSAGEM_MOTIVO_NAO_INFORMADO
        val config = CatalogoMotivoCampoRelatorio.configuracaoPara(motivo)
        return when (etapa) {
            EtapaRelatorio.CONSTATACOES -> {
                if (config.tipoAtendimentoObrigatorio && rascunho.tipoAtendimento == null) {
                    return "Informe o tipo de atendimento para ${motivo.titulo}."
                }
                if (config.descricaoConstatacoesObrigatoria && rascunho.descricaoConstatacoes.isBlank()) {
                    return "Descreva as principais constatações para ${motivo.titulo}."
                }
                // evidencia_constatacao: banco exige etapa = 'constatacao' (linhas 1807 a 1810).
                if (config.evidenciaConstatacaoObrigatoria &&
                    !temEvidenciaValida(rascunho, EtapaEvidencia.CONSTATACAO, arquivoValido)
                ) {
                    return "Adicione ao menos uma evidência válida de constatação."
                }
                // O banco exige ao menos um tipo quando o motivo é treinamento
                // (fn_valida_finalizacao); um atendimento aceita vários.
                if (config.tipoTreinamentoObrigatorio && rascunho.tiposTreinamentoIds.isEmpty()) {
                    return "Selecione ao menos um tipo de treinamento."
                }
                if (config.localTreinamentoObrigatorio && rascunho.localTreinamento.isBlank()) {
                    return "Informe o local do treinamento."
                }
                // qtd_pessoas_treinadas: maior que zero (CHECK ck_relatorio_qtd, linha 501) e
                // dentro do limite do smallint (linha 491).
                if (config.qtdPessoasTreinadasObrigatoria) {
                    val qtd = rascunho.qtdPessoasTreinadas.trim().toIntOrNull()
                    if (qtd == null || qtd <= 0 || qtd > MAX_PESSOAS_TREINADAS) {
                        return "Informe um número de pessoas treinadas entre 1 e $MAX_PESSOAS_TREINADAS."
                    }
                }
                null
            }

            EtapaRelatorio.ATIVIDADES -> {
                if (config.atividadesExecutadasObrigatoria && rascunho.atividadesExecutadas.isBlank()) {
                    return "Descreva as atividades executadas para ${motivo.titulo}."
                }
                // evidencia_atividade: banco exige etapa = 'atividade' (linhas 1811 a 1814).
                if (config.evidenciaAtividadeObrigatoria &&
                    !temEvidenciaValida(rascunho, EtapaEvidencia.ATIVIDADE, arquivoValido)
                ) {
                    return "Adicione ao menos uma evidência válida das atividades."
                }
                null
            }

            EtapaRelatorio.PLANO_ACAO -> {
                if (config.planoAcaoObrigatorio && rascunho.planoAcao.isBlank()) {
                    return "Preencha o plano de ação para ${motivo.titulo}."
                }
                if (config.conclusaoVisitaObrigatoria && rascunho.conclusaoVisita.isBlank()) {
                    return "Preencha a conclusão sobre a visita."
                }
                // evidencia_geral: banco só conta etapa = 'geral' (linhas 1815 a 1818). Anexo extra
                // não serve, porque PDF só existe na etapa anexo_extra (ck_evid_documento) e essa
                // etapa nunca entra na conta da evidência geral.
                if (config.evidenciaGeralObrigatoria &&
                    !temEvidenciaValida(rascunho, EtapaEvidencia.GERAL, arquivoValido)
                ) {
                    return "Adicione ao menos uma foto ou vídeo do atendimento para ${motivo.titulo}."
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
        val motivo = rascunho.motivo ?: return MENSAGEM_MOTIVO_NAO_INFORMADO
        for (etapa in listOf(
            EtapaRelatorio.CONSTATACOES,
            EtapaRelatorio.ATIVIDADES,
            EtapaRelatorio.PLANO_ACAO
        )) {
            val erroEtapa = validarEtapa(etapa, rascunho, arquivoValido)
            if (erroEtapa != null) return erroEtapa
        }

        val config = CatalogoMotivoCampoRelatorio.configuracaoPara(motivo)
        // assinatura_especialista: obrigatória em todos os motivos no seed.
        if (config.assinaturaEspecialistaObrigatoria) {
            if (!assinaturaValida(rascunho.assinaturaEspecialista, arquivoValido)) {
                return "A assinatura do especialista com arquivo válido é obrigatória para finalizar o relatório."
            }
        }

        // assinatura_cliente: obrigatória em todos os motivos, menos Programação de Feiras.
        if (config.assinaturaClienteObrigatoria) {
            if (!assinaturaValida(rascunho.assinaturaCliente, arquivoValido)) {
                return "A assinatura do cliente com arquivo válido é obrigatória para este motivo."
            }
        }

        return null
    }
}
