package com.example.netafim.feature.relatorio.model

import java.time.Instant

enum class MotivoAtendimento(val codigoBanco: String, val titulo: String) {
    DIGITAL_FARMING("digital_farming", "Digital Farming"),
    DUVIDAS("duvidas", "Dúvidas"),
    ENTREGA_TECNICA("entrega_tecnica", "Entrega Técnica"),
    POS_VENDA("pos_venda", "Pós-venda"),
    PROGRAMACAO_FEIRAS("programacao_feiras", "Programação de Feiras"),
    TREINAMENTO("treinamento", "Treinamento");

    companion object {
        // Converte o código vindo do atendimento (o mesmo texto gravado no banco) no motivo
        // correspondente. A comparação é exata, igual à do banco: "POS_VENDA" não vale como
        // "pos_venda". Quando o código falta ou não existe, devolve uma falha com a mensagem
        // pronta para a tela, em vez de escolher um motivo por conta própria. Assim um
        // relatório nunca avança para finalização com uma classificação errada sem ninguém perceber.
        fun fromCodigo(codigo: String?): Result<MotivoAtendimento> {
            if (codigo.isNullOrBlank()) {
                return Result.failure(IllegalArgumentException("Motivo do atendimento não informado."))
            }
            val motivo = entries.firstOrNull { it.codigoBanco == codigo }
            return if (motivo != null) {
                Result.success(motivo)
            } else {
                Result.failure(
                    IllegalArgumentException("Motivo do atendimento não reconhecido: \"$codigo\".")
                )
            }
        }
    }
}

enum class EtapaRelatorio(val ordem: Int, val titulo: String) {
    CONSTATACOES(1, "Constatações"),
    ATIVIDADES(2, "Atividades"),
    PLANO_ACAO(3, "Plano de Ação"),
    ASSINATURA(4, "Assinatura");

    fun proxima(): EtapaRelatorio? = entries.firstOrNull { it.ordem == this.ordem + 1 }
    fun anterior(): EtapaRelatorio? = entries.firstOrNull { it.ordem == this.ordem - 1 }
}

enum class EtapaEvidencia(val codigoBanco: String) {
    CONSTATACAO("constatacao"),
    ATIVIDADE("atividade"),
    GERAL("geral"),
    ANEXO_EXTRA("anexo_extra")
}

enum class TipoEvidencia(val codigoBanco: String) {
    FOTO("foto"),
    VIDEO("video"),
    DOCUMENTO("documento")
}

enum class OrigemCapturaEvidencia(val codigoBanco: String) {
    CAMERA_APP("camera_app"),
    ANEXO("anexo")
}

data class EvidenciaItem(
    val id: String,
    val etapa: EtapaEvidencia,
    val tipo: TipoEvidencia,
    val origemCaptura: OrigemCapturaEvidencia,
    val caminhoLocal: String,
    val nomeArquivo: String,
    val mimeType: String,
    val tamanhoBytes: Long,
    val disponivel: Boolean = true
)

// Forma como a assinatura foi colhida. São os dois valores aceitos pelo CHECK da coluna
// forma_assinatura da tabela assinatura. Por enquanto o módulo só captura por desenho.
enum class FormaAssinatura(val codigoBanco: String) {
    DESENHO("desenho"),
    NOME_DIGITADO("nome_digitado")
}

// dataHoraCaptura é o instante em que o aparelho confirmou a assinatura (captura local) e é
// o valor que vira data_hora no contrato de envio. Não é o registro definitivo do servidor:
// data_criacao, a versão do relatório assinada e o hash são calculados pelo banco, e este
// módulo nunca os preenche. A hora vem do relógio do aparelho e pode divergir da do servidor,
// o que a sincronização resolve depois. Fica nula enquanto a assinatura não é confirmada.
data class AssinaturaRegistro(
    val tipoAssinante: String, // "especialista" | "cliente"
    val caminhoImagemLocal: String?,
    val nomeAssinante: String = "",
    val confirmada: Boolean = false,
    val dataHoraCaptura: Instant? = null,
    val forma: FormaAssinatura = FormaAssinatura.DESENHO
)

data class ConfiguracaoMotivoRelatorio(
    val motivo: MotivoAtendimento,
    val tipoAtendimentoObrigatorio: Boolean = false,
    val tipoTreinamentoObrigatorio: Boolean = false,
    val descricaoConstatacoesObrigatoria: Boolean = false,
    val atividadesExecutadasObrigatoria: Boolean = false,
    val planoAcaoObrigatorio: Boolean = false,
    val conclusaoVisitaObrigatoria: Boolean = true,
    val localTreinamentoObrigatorio: Boolean = false,
    val qtdPessoasTreinadasObrigatoria: Boolean = false,
    val evidenciaConstatacaoObrigatoria: Boolean = false,
    val evidenciaAtividadeObrigatoria: Boolean = false,
    val evidenciaGeralObrigatoria: Boolean = false,
    val assinaturaEspecialistaObrigatoria: Boolean = true,
    val assinaturaClienteObrigatoria: Boolean = false
) {
    // O que aparece na tela. A "Estruturação do Formulário do Relatório do Atendimento" da
    // Netafim mostra, em cada motivo, exatamente os campos que o seed marca como obrigatórios
    // (RNF02 e RF18: só os campos pertinentes ao motivo). Por isso a exibição sai da mesma
    // configuração, sem uma segunda lista. Anexos extras e conclusão aparecem em todos.
    val exibeConstatacoes: Boolean
        get() = descricaoConstatacoesObrigatoria || evidenciaConstatacaoObrigatoria
    val exibeAtividades: Boolean
        get() = atividadesExecutadasObrigatoria || evidenciaAtividadeObrigatoria
    val exibePlanoAcao: Boolean
        get() = planoAcaoObrigatorio

    // A primeira etapa também guarda o tipo do atendimento e os dados do treinamento.
    val temEtapaConstatacoes: Boolean
        get() = exibeConstatacoes || tipoAtendimentoObrigatorio || tipoTreinamentoObrigatorio ||
            localTreinamentoObrigatorio || qtdPessoasTreinadasObrigatoria
}

/**
 * Etapas que o relatório percorre para o motivo. Uma etapa sem nenhum campo do motivo é pulada:
 * Treinamento e Programação de Feiras não têm atividades, e Feiras também não tem nada na
 * primeira etapa. Plano de Ação (onde fica a conclusão) e Assinatura existem em todos. Sem
 * motivo, mostra as quatro; o relatório não anda até haver um motivo válido.
 */
fun etapasDoRelatorio(motivo: MotivoAtendimento?): List<EtapaRelatorio> {
    if (motivo == null) return EtapaRelatorio.entries
    val config = CatalogoMotivoCampoRelatorio.configuracaoPara(motivo)
    return EtapaRelatorio.entries.filter { etapa ->
        when (etapa) {
            EtapaRelatorio.CONSTATACOES -> config.temEtapaConstatacoes
            EtapaRelatorio.ATIVIDADES -> config.exibeAtividades
            EtapaRelatorio.PLANO_ACAO, EtapaRelatorio.ASSINATURA -> true
        }
    }
}

/** Título da etapa para o motivo: sem constatações ou sem plano de ação, o nome muda junto. */
fun tituloDaEtapa(etapa: EtapaRelatorio, motivo: MotivoAtendimento?): String {
    val config = motivo?.let { CatalogoMotivoCampoRelatorio.configuracaoPara(it) } ?: return etapa.titulo
    return when {
        etapa == EtapaRelatorio.CONSTATACOES && !config.exibeConstatacoes -> "Dados do atendimento"
        etapa == EtapaRelatorio.PLANO_ACAO && !config.exibePlanoAcao -> "Conclusão"
        else -> etapa.titulo
    }
}

object CatalogoMotivoCampoRelatorio {
    // Espelha o seed da tabela motivo_campo_relatorio em infra/db/base/001_schema_inicial.sql
    // (linhas 3455 a 3494), que é a fonte da verdade. A função fn_valida_finalizacao do banco
    // percorre essa tabela para recusar a finalização; aqui o app avisa antes, campo por campo.
    // Se o seed mudar, este catálogo precisa mudar junto.
    // Assinatura do cliente: obrigatória em todos os motivos, menos Programação de Feiras,
    // como está no seed (ainda a confirmar com a Netafim).
    fun configuracaoPara(motivo: MotivoAtendimento): ConfiguracaoMotivoRelatorio =
        when (motivo) {
            MotivoAtendimento.DIGITAL_FARMING -> ConfiguracaoMotivoRelatorio(
                motivo = motivo,
                tipoAtendimentoObrigatorio = true,
                descricaoConstatacoesObrigatoria = true,
                atividadesExecutadasObrigatoria = true,
                planoAcaoObrigatorio = true,
                conclusaoVisitaObrigatoria = true,
                evidenciaConstatacaoObrigatoria = true,
                evidenciaAtividadeObrigatoria = true,
                evidenciaGeralObrigatoria = false,
                assinaturaEspecialistaObrigatoria = true,
                assinaturaClienteObrigatoria = true
            )
            MotivoAtendimento.DUVIDAS -> ConfiguracaoMotivoRelatorio(
                motivo = motivo,
                tipoAtendimentoObrigatorio = true,
                descricaoConstatacoesObrigatoria = true,
                atividadesExecutadasObrigatoria = false,
                planoAcaoObrigatorio = false,
                conclusaoVisitaObrigatoria = true,
                evidenciaConstatacaoObrigatoria = true,
                evidenciaAtividadeObrigatoria = false,
                evidenciaGeralObrigatoria = false,
                assinaturaEspecialistaObrigatoria = true,
                assinaturaClienteObrigatoria = true
            )
            MotivoAtendimento.ENTREGA_TECNICA -> ConfiguracaoMotivoRelatorio(
                motivo = motivo,
                tipoAtendimentoObrigatorio = false,
                descricaoConstatacoesObrigatoria = false,
                atividadesExecutadasObrigatoria = true,
                planoAcaoObrigatorio = true,
                conclusaoVisitaObrigatoria = true,
                evidenciaConstatacaoObrigatoria = false,
                evidenciaAtividadeObrigatoria = true,
                evidenciaGeralObrigatoria = false,
                assinaturaEspecialistaObrigatoria = true,
                assinaturaClienteObrigatoria = true
            )
            MotivoAtendimento.POS_VENDA -> ConfiguracaoMotivoRelatorio(
                motivo = motivo,
                tipoAtendimentoObrigatorio = false,
                descricaoConstatacoesObrigatoria = true,
                atividadesExecutadasObrigatoria = true,
                planoAcaoObrigatorio = true,
                conclusaoVisitaObrigatoria = true,
                evidenciaConstatacaoObrigatoria = true,
                evidenciaAtividadeObrigatoria = true,
                evidenciaGeralObrigatoria = false,
                assinaturaEspecialistaObrigatoria = true,
                assinaturaClienteObrigatoria = true
            )
            MotivoAtendimento.PROGRAMACAO_FEIRAS -> ConfiguracaoMotivoRelatorio(
                motivo = motivo,
                tipoAtendimentoObrigatorio = false,
                descricaoConstatacoesObrigatoria = false,
                atividadesExecutadasObrigatoria = false,
                planoAcaoObrigatorio = false,
                conclusaoVisitaObrigatoria = true,
                evidenciaConstatacaoObrigatoria = false,
                evidenciaAtividadeObrigatoria = false,
                evidenciaGeralObrigatoria = true,
                assinaturaEspecialistaObrigatoria = true,
                assinaturaClienteObrigatoria = false
            )
            MotivoAtendimento.TREINAMENTO -> ConfiguracaoMotivoRelatorio(
                motivo = motivo,
                tipoAtendimentoObrigatorio = false,
                tipoTreinamentoObrigatorio = true,
                descricaoConstatacoesObrigatoria = false,
                atividadesExecutadasObrigatoria = false,
                planoAcaoObrigatorio = false,
                conclusaoVisitaObrigatoria = true,
                localTreinamentoObrigatorio = true,
                qtdPessoasTreinadasObrigatoria = true,
                evidenciaConstatacaoObrigatoria = false,
                evidenciaAtividadeObrigatoria = false,
                evidenciaGeralObrigatoria = true,
                assinaturaEspecialistaObrigatoria = true,
                assinaturaClienteObrigatoria = true
            )
        }
}

/**
 * Forma como o atendimento foi realizado. Os códigos são os mesmos aceitos pelo CHECK
 * ck_atend_tipo_atendimento do banco e pelo contrato de atendimentos. O valor pertence ao
 * atendimento, não ao relatório; aqui ele só é escolhido dentro da tela do relatório.
 */
enum class TipoAtendimento(val codigoBanco: String, val titulo: String) {
    ONLINE("online", "Online"),
    PRESENCIAL("presencial", "Presencial")
}

/**
 * Um tipo de treinamento que a pessoa pode marcar no relatório. O id é o do cadastro oficial
 * (tipo_treinamento) e o nome é o rótulo que aparece na tela. A lista de opções é entregue de
 * fora para o módulo; ela nunca é fixada aqui, nem os ids.
 */
data class OpcaoTipoTreinamento(
    val id: Int,
    val nome: String
)

/**
 * Situação do catálogo oficial de tipos de treinamento no aparelho. O catálogo vem do servidor
 * (GET /api/v1/tipos-treinamento) e fica guardado no aparelho para o relatório funcionar sem rede.
 */
sealed interface EstadoCatalogoTiposTreinamento {
    /** Ainda não há catálogo guardado e a primeira busca no servidor não terminou. */
    data object Carregando : EstadoCatalogoTiposTreinamento

    /** Catálogo pronto, com ao menos um tipo e os ids do banco. */
    data class Disponivel(val opcoes: List<OpcaoTipoTreinamento>) : EstadoCatalogoTiposTreinamento

    /** Não há catálogo guardado e a busca no servidor falhou (sem rede ou resposta inválida). */
    data object Indisponivel : EstadoCatalogoTiposTreinamento
}

/**
 * Usuário logado, como o módulo precisa dele. É entregue de fora, para o módulo não depender
 * do módulo de acesso.
 */
data class UsuarioDoRelatorio(
    val id: Int,
    val nome: String,
    // Só quem é da Netafim ou de um distribuidor pode ser o responsável sem técnico atribuído.
    // Sem valor padrão de propósito: quem entrega o usuário tem de dizer.
    val daNetafimOuDistribuidor: Boolean
)

enum class PapelEspecialistaRelatorio(val codigoBanco: String) {
    RESPONSAVEL("responsavel"),
    APOIO("apoio")
}

data class EspecialistaRelatorio(
    val idEspecialista: Int,
    val papel: PapelEspecialistaRelatorio
)

data class RelatorioRascunho(
    val idRelatorio: String = "",
    val idAtendimento: String = "",
    val numeroOs: String = "",
    val dataConclusao: String = "",
    // Fica nulo até haver um motivo válido. Não existe motivo padrão: sem ele o relatório
    // pode ser guardado como rascunho, mas não pode avançar para finalização.
    val motivo: MotivoAtendimento? = null,
    // Fica nulo até a pessoa escolher Online ou Presencial.
    val tipoAtendimento: TipoAtendimento? = null,
    // Ids dos tipos de treinamento marcados. Um atendimento aceita vários tipos (tabela
    // atendimento_tipo_treinamento), por isso é um conjunto e não um texto livre.
    val tiposTreinamentoIds: Set<Int> = emptySet(),
    // Verdadeiro quando o especialista confirmou os tipos marcados: marcando ou desmarcando um
    // tipo, ou no botão de confirmar. Os tipos que vêm da abertura chegam sem confirmação, porque
    // o que for gravado na finalização vale como o treinamento ministrado.
    val tiposTreinamentoConfirmados: Boolean = false,
    val localTreinamento: String = "",
    val qtdPessoasTreinadas: String = "",
    val descricaoConstatacoes: String = "",
    val atividadesExecutadas: String = "",
    val planoAcao: String = "",
    val conclusaoVisita: String = "",
    val especialistas: List<EspecialistaRelatorio> = emptyList(),
    val evidencias: List<EvidenciaItem> = emptyList(),
    val assinaturaEspecialista: AssinaturaRegistro = AssinaturaRegistro(
        tipoAssinante = "especialista",
        caminhoImagemLocal = null
    ),
    val assinaturaCliente: AssinaturaRegistro = AssinaturaRegistro(
        tipoAssinante = "cliente",
        caminhoImagemLocal = null
    )
)

data class RelatorioUiState(
    val etapaAtual: EtapaRelatorio = EtapaRelatorio.CONSTATACOES,
    val rascunho: RelatorioRascunho = RelatorioRascunho(),
    // Catálogo oficial de tipos de treinamento. Chega de fora do módulo e começa carregando.
    val catalogoTiposTreinamento: EstadoCatalogoTiposTreinamento = EstadoCatalogoTiposTreinamento.Carregando,
    val salvando: Boolean = false,
    val salvoComSucesso: Boolean = false,
    val mensagemErro: String? = null,
    val mensagemAviso: String? = null,
    // Erro do motivo do atendimento (código ausente ou desconhecido). É persistente de
    // propósito: os atualizarX, selecionarEtapa e voltarEtapa não mexem nele, então o aviso
    // continua na tela mesmo que o usuário edite outros campos. Só some quando um motivo
    // válido é definido (iniciarRelatorio com código válido ou atualizarMotivo).
    val erroMotivo: String? = null,
    val usuarioLogado: UsuarioDoRelatorio? = null,
    // Falso até a tela entregar o usuário (definirUsuario). Enquanto for falso, a assinatura do
    // especialista mostra "carregando" em vez do aviso de bloqueio, que piscaria no primeiro frame.
    val usuarioDefinido: Boolean = false,
    // Id do especialista responsável (ver idDoResponsavel). Nulo quando não dá para saber quem é.
    val idResponsavel: Int? = null,
    // Verdadeiro quando não há técnico e o usuário logado não pode assumir o lugar dele: o
    // atendimento fica sem responsável, e a tela explica por quê.
    val semResponsavel: Boolean = false,
    // Verdadeiro quando existe um rascunho gravado para o atendimento, mesmo que a seleção de tipos
    // de treinamento esteja vazia. Serve para os tipos da abertura entrarem só quando não existe
    // rascunho: um rascunho com a seleção vazia é uma escolha do especialista e não pode ser
    // refeito a cada vez que a tela abre.
    val rascunhoRecuperado: Boolean = false,
    // Fica ligado enquanto a leitura do rascunho gravado está em andamento ou quando ela falhou,
    // para o salvamento automático não gravar o estado inicial por cima de um rascunho que existe
    // e não pôde ser lido.
    val salvamentoAutomaticoBloqueado: Boolean = false
) {
    // Etapas que este relatório percorre, conforme o motivo (ver etapasDoRelatorio).
    val etapas: List<EtapaRelatorio>
        get() = etapasDoRelatorio(rascunho.motivo)

    // Tipos que podem ser marcados agora: os do catálogo, ou nenhum enquanto ele não está pronto.
    val opcoesTipoTreinamento: List<OpcaoTipoTreinamento>
        get() = (catalogoTiposTreinamento as? EstadoCatalogoTiposTreinamento.Disponivel)?.opcoes.orEmpty()

    val podeAssinarComoEspecialista: Boolean
        get() = usuarioLogado != null && usuarioLogado.id == idResponsavel
}
