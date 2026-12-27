package com.example.netafim.data.repository

import android.graphics.BitmapFactory
import androidx.room.withTransaction
import com.example.netafim.data.local.AssinaturaLocalEntity
import com.example.netafim.data.local.AtendimentoEntity
import com.example.netafim.data.local.AtendimentoTipoTreinamentoLocalEntity
import com.example.netafim.data.local.EvidenciaSyncEntity
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.local.PapelEspecialistaRelatorio as PapelEspecialistaLocal
import com.example.netafim.data.local.RelatorioEspecialistaLocalEntity
import com.example.netafim.data.local.RelatorioLocalEntity
import com.example.netafim.data.local.StatusAssinaturaLocal
import com.example.netafim.data.local.StatusServidorRelatorio
import com.example.netafim.data.local.StatusSincronizacaoRelatorio
import com.example.netafim.feature.relatorio.data.RelatorioRepositorio
import com.example.netafim.feature.relatorio.model.AssinaturaRegistro
import com.example.netafim.feature.relatorio.model.EspecialistaRelatorio
import com.example.netafim.feature.relatorio.model.EtapaEvidencia
import com.example.netafim.feature.relatorio.model.EvidenciaItem
import com.example.netafim.feature.relatorio.model.FormaAssinatura
import com.example.netafim.feature.relatorio.model.MotivoAtendimento
import com.example.netafim.feature.relatorio.model.OrigemCapturaEvidencia
import com.example.netafim.feature.relatorio.model.PapelEspecialistaRelatorio
import com.example.netafim.feature.relatorio.model.RelatorioRascunho
import com.example.netafim.feature.relatorio.model.TipoAtendimento
import com.example.netafim.feature.relatorio.model.TipoEvidencia
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.UUID

/** Adapta o contrato da feature ao banco Room, isolando cada consulta pelo usuário ativo. */
class RelatorioRepositorioImpl(
    private val banco: NetafimDatabase,
    private val usuarioDonoIdAtual: () -> Int?,
    private val diretorioAssinaturas: File,
    private val relogio: () -> Long = System::currentTimeMillis,
) : RelatorioRepositorio {

    private val relatorioDao = banco.relatorioLocalDao()
    private val especialistaDao = banco.relatorioEspecialistaLocalDao()
    private val assinaturaDao = banco.assinaturaLocalDao()
    private val evidenciaDao = banco.evidenciaSyncDao()
    private val atendimentoDao = banco.atendimentoDao()
    private val tipoTreinamentoDao = banco.atendimentoTipoTreinamentoLocalDao()

    // Cada tela recebe seu próprio repositório. Só ela conhece a última revisão que conseguiu ler ou gravar.
    private val acesso = Mutex()
    private val revisoes = mutableMapOf<Pair<Int, String>, Long>()

    override suspend fun salvarRascunho(rascunho: RelatorioRascunho): Result<Unit> =
        salvar(rascunho, completo = false)

    override suspend fun salvarRelatorio(rascunho: RelatorioRascunho): Result<Unit> =
        salvar(rascunho, completo = true)

    private suspend fun salvar(rascunho: RelatorioRascunho, completo: Boolean): Result<Unit> {
        return try {
            val usuarioDonoId = usuarioDonoIdAtual()
                ?.takeIf { it > 0 }
                ?: throw IllegalStateException("Não há um usuário ativo para salvar o relatório.")
            validarRascunho(rascunho)
            if (completo && rascunho.motivo == MotivoAtendimento.TREINAMENTO) {
                require(rascunho.tiposTreinamentoIds.isNotEmpty() && rascunho.tiposTreinamentoConfirmados) {
                    "Selecione e confirme os tipos de treinamento antes de salvar o relatório."
                }
            }
            validarNovasAssinaturas(rascunho)
            acesso.withLock { gravarNaSessao(usuarioDonoId, rascunho, completo) }
            Result.success(Unit)
        } catch (erro: CancellationException) {
            throw erro
        } catch (erro: Exception) {
            Result.failure(erro)
        }
    }

    private suspend fun gravarNaSessao(usuarioDonoId: Int, rascunho: RelatorioRascunho, completo: Boolean) {
        val chave = usuarioDonoId to rascunho.idAtendimento
        val (revisao, arquivosAntigos) = banco.withTransaction {
            conferirSessao(usuarioDonoId)
            val atendimento = atendimentoDao.buscarPorId(usuarioDonoId, rascunho.idAtendimento)
                ?: throw IllegalStateException("O atendimento não está salvo neste aparelho.")
            val existente = relatorioDao.buscarPorAtendimento(usuarioDonoId, rascunho.idAtendimento)
            // Até um UUID coincidente pode vir de uma tela cuja leitura falhou.
            check(existente?.dataAtualizacaoLocal == revisoes[chave] &&
                (existente == null || existente.idRelatorio == rascunho.idRelatorio)
            ) {
                "Recupere o rascunho salvo antes de gravar o relatório. Os dados existentes foram preservados."
            }
            validarVinculos(rascunho, atendimento, usuarioDonoId)

            val idRelatorio = existente?.idRelatorio ?: gerarOuValidarId(rascunho.idRelatorio)
            val colisao = relatorioDao.buscarPorId(usuarioDonoId, idRelatorio)
            check(colisao == null || colisao.idAtendimento == rascunho.idAtendimento) {
                "O identificador do relatório já pertence a outro atendimento."
            }

            val dadosJson = codificarDados(rascunho, atendimento)
            val especialistasAtuais = existente?.let {
                especialistaDao.listarDoRelatorio(usuarioDonoId, idRelatorio)
            }.orEmpty()
            val especialistasNovos = rascunho.especialistas
                .map { it.paraEntidade(usuarioDonoId, idRelatorio) }
                .sortedWith(compareBy({ it.papel }, { it.idEspecialista }))
            val tiposAtuais = tipoTreinamentoDao.listar(usuarioDonoId, rascunho.idAtendimento)
            val tiposAtivos = tiposAtuais.filter { it.ativo }.map { it.idTipoTreinamento }.toSet()
            if (existente == null && tiposAtivos.isNotEmpty() && !rascunho.tiposTreinamentoConfirmados) {
                check(rascunho.tiposTreinamentoIds == tiposAtivos) {
                    "Recupere a seleção de treinamento do atendimento antes de gravar o relatório."
                }
            }
            val conteudoAlterado = existente != null &&
                (conteudoAssinado(existente.dadosJson) != conteudoAssinado(dadosJson) ||
                    especialistasAtuais != especialistasNovos ||
                    tiposAtivos != rascunho.tiposTreinamentoIds)
            val assinaturas = assinaturaDao.listarPorAtendimento(usuarioDonoId, rascunho.idAtendimento)
                .associateBy { it.tipoAssinante }
            val entradas = listOf(rascunho.assinaturaEspecialista, rascunho.assinaturaCliente)
            if (completo) {
                entradas.filter { it.confirmada }.forEach { entrada ->
                    val anterior = assinaturas[entrada.tipoAssinante]
                    check(anterior?.caminhoImagemLocal != entrada.caminhoImagemLocal ||
                        (!conteudoAlterado && anterior?.status != StatusAssinaturaLocal.INVALIDADA)
                    ) { "O conteúdo foi alterado. Capture novamente as assinaturas invalidadas." }
                }
            }
            if (existente?.statusServidor == StatusServidorRelatorio.FINALIZADO) {
                val assinaturasAlteradas = entradas.any { entrada ->
                    val atual = assinaturas[entrada.tipoAssinante]
                    entrada.confirmada != (atual != null && atual.status != StatusAssinaturaLocal.INVALIDADA) ||
                        (entrada.confirmada && entrada.caminhoImagemLocal != atual?.caminhoImagemLocal)
                }
                check(!conteudoAlterado && !assinaturasAlteradas) {
                    "Relatório finalizado. A edição exige autorização do Administrador Netafim no servidor."
                }
                conferirSessao(usuarioDonoId)
                return@withTransaction existente.dataAtualizacaoLocal to emptyList<String>()
            }
            // A revisão local avança inclusive em gravações no mesmo milissegundo.
            val agora = maxOf(relogio(), (existente?.dataAtualizacaoLocal ?: 0L) + 1)

            val registro = RelatorioLocalEntity(
                usuarioDonoId = usuarioDonoId,
                idRelatorio = idRelatorio,
                idAtendimento = rascunho.idAtendimento,
                dadosJson = dadosJson,
                statusServidor = existente?.statusServidor ?: StatusServidorRelatorio.RASCUNHO,
                statusSincronizacao = if (conteudoAlterado &&
                    existente?.statusSincronizacao == StatusSincronizacaoRelatorio.SINCRONIZADO
                ) {
                    StatusSincronizacaoRelatorio.LOCAL
                } else existente?.statusSincronizacao ?: StatusSincronizacaoRelatorio.LOCAL,
                versaoBase = existente?.versaoBase,
                syncSeqServidor = existente?.syncSeqServidor,
                dataCriacaoLocal = existente?.dataCriacaoLocal ?: agora,
                dataAtualizacaoLocal = agora,
            )
            if (existente == null) {
                relatorioDao.inserir(registro)
            } else {
                check(relatorioDao.atualizar(registro) == 1) {
                    "Não foi possível atualizar o rascunho local."
                }
            }

            salvarEvidenciasLocais(usuarioDonoId, rascunho)
            salvarTiposTreinamento(usuarioDonoId, rascunho, tiposAtuais, agora)

            if (especialistasAtuais != especialistasNovos) {
                especialistaDao.removerDoRelatorio(usuarioDonoId, idRelatorio)
                if (especialistasNovos.isNotEmpty()) {
                    especialistaDao.inserirTodos(especialistasNovos)
                }
            }

            val substituidos = salvarAssinaturas(
                usuarioDonoId = usuarioDonoId,
                rascunho = rascunho,
                conteudoAlterado = conteudoAlterado,
                existentes = assinaturas,
            )
            conferirSessao(usuarioDonoId)
            agora to substituidos
        }
        revisoes[chave] = revisao
        removerArquivosSubstituidos(arquivosAntigos)
    }

    override suspend fun recuperarRelatorio(idAtendimento: String): Result<RelatorioRascunho?> {
        return try {
            val usuarioDonoId = usuarioDonoIdAtual()
                ?.takeIf { it > 0 }
                ?: throw IllegalStateException("Não há um usuário ativo para recuperar o relatório.")
            require(idAtendimento.isNotBlank()) { "O ID do atendimento não pode ser vazio." }

            val rascunho = acesso.withLock {
                val chave = usuarioDonoId to idAtendimento
                revisoes.remove(chave)
                val recuperado = banco.withTransaction {
                    conferirSessao(usuarioDonoId)
                    val relatorio = relatorioDao.buscarPorAtendimento(usuarioDonoId, idAtendimento)
                        ?: return@withTransaction null
                    val atendimento = atendimentoDao.buscarPorId(usuarioDonoId, idAtendimento)
                        ?: throw IllegalStateException("O atendimento associado ao relatório não foi encontrado.")
                    val especialistas = especialistaDao.listarDoRelatorio(usuarioDonoId, relatorio.idRelatorio)
                    val tipos = tipoTreinamentoDao.listarIdsAtivos(usuarioDonoId, idAtendimento).toSet()
                    val assinaturas = assinaturaDao.listarPorAtendimento(usuarioDonoId, idAtendimento)
                        .associateBy { it.tipoAssinante }
                    val evidenciasPorId = evidenciaDao.listarPorAtendimento(usuarioDonoId, idAtendimento)
                        .associateBy { it.idEvidencia }
                    val dados = decodificarRascunho(relatorio, atendimento, especialistas, tipos, assinaturas, evidenciasPorId)
                    relatorio.dataAtualizacaoLocal to dados
                }
                conferirSessao(usuarioDonoId)
                recuperado?.let { (revisao, dados) ->
                    revisoes[chave] = revisao
                    dados
                }
            }
            Result.success(rascunho)
        } catch (erro: CancellationException) {
            throw erro
        } catch (erro: Exception) {
            Result.failure(erro)
        }
    }

    private fun conferirSessao(usuarioDonoId: Int) {
        check(usuarioDonoIdAtual() == usuarioDonoId) { "A sessão mudou durante a operação do relatório." }
    }

    private fun validarVinculos(rascunho: RelatorioRascunho, atendimento: AtendimentoEntity, usuarioDonoId: Int) {
        val dados = JSONObject(atendimento.dadosJson)
        val motivo = dados.stringOrNull("motivo")
        require(motivo == null || rascunho.motivo == null || motivo == rascunho.motivo?.codigoBanco) {
            "O motivo do relatório diverge do atendimento."
        }
        if (rascunho.assinaturaEspecialista.confirmada) {
            val responsavel = rascunho.especialistas.singleOrNull { it.papel == PapelEspecialistaRelatorio.RESPONSAVEL }
            val designado = dados.optInt("id_tecnico_responsavel").takeIf { it > 0 }
            require(responsavel?.idEspecialista == usuarioDonoId && (designado == null || designado == usuarioDonoId)) {
                "Só o especialista responsável pode assinar o relatório."
            }
        }
    }

    private fun validarRascunho(rascunho: RelatorioRascunho) {
        require(rascunho.idAtendimento.isNotBlank()) { "O ID do atendimento não pode ser vazio." }
        require(rascunho.idRelatorio.isBlank() || runCatching { UUID.fromString(rascunho.idRelatorio) }.isSuccess) {
            "O ID do relatório precisa ser um UUID válido."
        }
        require(rascunho.especialistas.map { it.idEspecialista }.distinct().size == rascunho.especialistas.size) {
            "A lista de especialistas contém identificadores repetidos."
        }
        require(rascunho.especialistas.all { it.idEspecialista > 0 }) {
            "O ID de cada especialista deve ser positivo."
        }
        require(rascunho.especialistas.count { it.papel == PapelEspecialistaRelatorio.RESPONSAVEL } <= 1) {
            "O relatório pode ter no máximo um especialista responsável."
        }
        require(rascunho.tiposTreinamentoIds.all { it > 0 }) {
            "O ID do tipo de treinamento deve ser positivo."
        }
        require(rascunho.tiposTreinamentoIds.isEmpty() || rascunho.motivo == MotivoAtendimento.TREINAMENTO) {
            "Os tipos de treinamento só se aplicam ao motivo Treinamento."
        }
        require(rascunho.assinaturaEspecialista.tipoAssinante == "especialista" &&
            rascunho.assinaturaCliente.tipoAssinante == "cliente"
        ) { "Tipo de assinatura incompatível com o assinante." }
        require(rascunho.evidencias.map { it.id }.distinct().size == rascunho.evidencias.size) {
            "A lista de evidências contém identificadores repetidos."
        }
    }

    private suspend fun validarNovasAssinaturas(rascunho: RelatorioRascunho) {
        listOf(rascunho.assinaturaEspecialista, rascunho.assinaturaCliente)
            .filter { it.confirmada }
            .forEach { assinatura ->
                require(assinatura.nomeAssinante.isNotBlank() && assinatura.dataHoraCaptura != null) {
                    "A assinatura precisa do nome e da data de captura."
                }
                val caminho = assinatura.caminhoImagemLocal
                    ?.takeIf { it.isNotBlank() }
                    ?: throw IllegalArgumentException("A assinatura confirmada não possui arquivo local.")
                val pngValido = withContext(Dispatchers.IO) { arquivoPngValido(caminho) }
                require(pngValido) { "O arquivo da assinatura não é um PNG válido." }
            }
    }

    private suspend fun salvarEvidenciasLocais(
        usuarioDonoId: Int,
        rascunho: RelatorioRascunho,
    ) {
        rascunho.evidencias.forEach { item ->
            require(item.id.isNotBlank()) { "A evidência precisa ter um identificador." }
            val existente = evidenciaDao.buscarPorId(usuarioDonoId, item.id)
            if (existente == null) {
                evidenciaDao.inserir(
                    EvidenciaSyncEntity(
                        usuarioDonoId = usuarioDonoId,
                        idAtendimento = rascunho.idAtendimento,
                        idEvidencia = item.id,
                        idOperacaoRegistro = UUID.randomUUID().toString(),
                        metadadosJson = codificarMetadadosEvidencia(item),
                        caminhoLocal = item.caminhoLocal.takeIf { it.isNotBlank() },
                    )
                )
            } else {
                check(existente.idAtendimento == rascunho.idAtendimento) {
                    "A evidência já está associada a outro atendimento deste usuário."
                }
                val atualizadas = evidenciaDao.atualizarDadosLocais(
                    usuarioDonoId = usuarioDonoId,
                    idAtendimento = rascunho.idAtendimento,
                    idEvidencia = item.id,
                    caminhoLocal = item.caminhoLocal.takeIf { it.isNotBlank() },
                )
                check(atualizadas == 1) { "Não foi possível preservar o caminho local da evidência." }
            }
        }
    }

    private suspend fun salvarTiposTreinamento(
        usuarioDonoId: Int,
        rascunho: RelatorioRascunho,
        existentes: List<AtendimentoTipoTreinamentoLocalEntity>,
        agora: Long,
    ) {
        val porId = existentes.associateBy { it.idTipoTreinamento }
        // Desmarcar mantém a linha. Marcar novamente reativa a mesma associação.
        existentes.forEach { associacao ->
            val ativo = associacao.idTipoTreinamento in rascunho.tiposTreinamentoIds
            if (associacao.ativo != ativo) {
                check(tipoTreinamentoDao.atualizar(associacao.copy(
                    ativo = ativo,
                    alteradoLocalmente = true,
                    dataAtualizacaoLocal = agora,
                )) == 1) { "Não foi possível atualizar o tipo de treinamento." }
            }
        }
        (rascunho.tiposTreinamentoIds - porId.keys).forEach { id ->
            tipoTreinamentoDao.inserir(AtendimentoTipoTreinamentoLocalEntity(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = rascunho.idAtendimento,
                idTipoTreinamento = id,
                ativo = true,
                alteradoLocalmente = true,
                dataAtualizacaoLocal = agora,
            ))
        }
    }

    private suspend fun salvarAssinaturas(
        usuarioDonoId: Int,
        rascunho: RelatorioRascunho,
        conteudoAlterado: Boolean,
        existentes: Map<String, AssinaturaLocalEntity>,
    ): List<String> {
        val caminhosAntigos = mutableListOf<String>()

        listOf(rascunho.assinaturaEspecialista, rascunho.assinaturaCliente).forEach { entrada ->
            val existente = existentes[entrada.tipoAssinante]
            val caminhoNovo = entrada.caminhoImagemLocal?.takeIf { it.isNotBlank() }

            if (caminhoNovo != null && entrada.confirmada && existente?.caminhoImagemLocal != caminhoNovo) {
                require(!assinaturaDao.arquivoDeOutroUsuario(caminhoNovo, usuarioDonoId)) {
                    "O arquivo da assinatura pertence a outro usuário."
                }
                if (existente != null) caminhosAntigos += existente.caminhoImagemLocal
                assinaturaDao.substituir(
                    AssinaturaLocalEntity(
                        usuarioDonoId = usuarioDonoId,
                        idAssinatura = UUID.randomUUID().toString(),
                        idAtendimento = rascunho.idAtendimento,
                        tipoAssinante = entrada.tipoAssinante,
                        caminhoImagemLocal = caminhoNovo,
                        nomeAssinante = entrada.nomeAssinante,
                        status = StatusAssinaturaLocal.LOCAL,
                        dataHoraCaptura = entrada.dataHoraCaptura?.toString(),
                        formaAssinatura = entrada.forma.codigoBanco,
                        dataCriacaoLocal = relogio(),
                    )
                )
            } else if (existente != null &&
                (conteudoAlterado || caminhoNovo == null || !entrada.confirmada)
            ) {
                assinaturaDao.invalidarAtual(
                    usuarioDonoId = usuarioDonoId,
                    idAtendimento = rascunho.idAtendimento,
                    tipoAssinante = entrada.tipoAssinante,
                    statusInvalidada = StatusAssinaturaLocal.INVALIDADA,
                )
            }
        }
        return caminhosAntigos
    }

    private suspend fun removerArquivosSubstituidos(caminhos: List<String>) {
        caminhos.distinct().forEach { caminho ->
            try {
                // Uma referência pode ter sido criada entre o commit e a limpeza.
                banco.withTransaction {
                    val arquivo = File(caminho).canonicalFile
                    if (arquivo.parentFile == diretorioAssinaturas.canonicalFile &&
                        !assinaturaDao.arquivoEmUso(caminho)
                    ) arquivo.delete()
                }
            } catch (erro: CancellationException) {
                throw erro
            } catch (_: Exception) {
                // A gravação já foi confirmada. Na dúvida, preserve o arquivo.
            }
        }
    }

    private fun gerarOuValidarId(idRelatorio: String): String =
        if (idRelatorio.isBlank()) UUID.randomUUID().toString() else UUID.fromString(idRelatorio).toString()

    private fun EspecialistaRelatorio.paraEntidade(
        usuarioDonoId: Int,
        idRelatorio: String,
    ) = RelatorioEspecialistaLocalEntity(
        usuarioDonoId = usuarioDonoId,
        idRelatorio = idRelatorio,
        idEspecialista = idEspecialista,
        papel = when (papel) {
            PapelEspecialistaRelatorio.RESPONSAVEL -> PapelEspecialistaLocal.RESPONSAVEL
            PapelEspecialistaRelatorio.APOIO -> PapelEspecialistaLocal.APOIO
        },
    )

    private fun conteudoAssinado(json: String): String = JSONObject(json).apply {
        remove("tipos_treinamento_confirmados")
        remove("numero_os_local")
        remove("data_conclusao_local")
    }.toString()

    private fun codificarDados(rascunho: RelatorioRascunho, atendimento: AtendimentoEntity): String {
        val idsEvidencias = JSONArray()
        rascunho.evidencias.forEach { idsEvidencias.put(it.id) }
        val dadosAtendimento = runCatching { JSONObject(atendimento.dadosJson) }.getOrDefault(JSONObject())
        val numeroAtendimento = dadosAtendimento.stringOrEmpty("numero_os")
            .ifBlank { atendimento.numeroProtocolo.orEmpty() }
            .ifBlank { dadosAtendimento.stringOrEmpty("numero_protocolo") }
        return JSONObject()
            .put("motivo", rascunho.motivo?.codigoBanco ?: JSONObject.NULL)
            .put("tipo_atendimento", rascunho.tipoAtendimento?.codigoBanco ?: JSONObject.NULL)
            .put("tipos_treinamento_confirmados", rascunho.tiposTreinamentoConfirmados)
            .put("local_treinamento", rascunho.localTreinamento)
            .put("qtd_pessoas_treinadas", rascunho.qtdPessoasTreinadas)
            .put("descricao_constatacoes", rascunho.descricaoConstatacoes)
            .put("atividades_executadas", rascunho.atividadesExecutadas)
            .put("plano_acao", rascunho.planoAcao)
            .put("conclusao_visita", rascunho.conclusaoVisita)
            .put("evidencias", idsEvidencias)
            .apply {
                // Alguns atendimentos locais ainda não têm esses dados no JSON de origem.
                if (numeroAtendimento.isBlank() && rascunho.numeroOs.isNotBlank()) put("numero_os_local", rascunho.numeroOs)
                if (dadosAtendimento.stringOrEmpty("data_conclusao").isBlank() && rascunho.dataConclusao.isNotBlank()) {
                    put("data_conclusao_local", rascunho.dataConclusao)
                }
            }
            .toString()
    }

    private fun codificarMetadadosEvidencia(item: EvidenciaItem): String = JSONObject()
        .put("id_evidencia", item.id)
        .put("etapa", item.etapa.codigoBanco)
        .put("tipo_arquivo", item.tipo.codigoBanco)
        .put("origem_captura", item.origemCaptura.codigoBanco)
        .put("nome_arquivo", item.nomeArquivo)
        .put("mime_type", item.mimeType)
        .put("tamanho_bytes", item.tamanhoBytes)
        .toString()

    private suspend fun decodificarRascunho(
        relatorio: RelatorioLocalEntity,
        atendimento: AtendimentoEntity,
        especialistas: List<RelatorioEspecialistaLocalEntity>,
        tiposTreinamento: Set<Int>,
        assinaturas: Map<String, AssinaturaLocalEntity>,
        evidenciasPorId: Map<String, EvidenciaSyncEntity>,
    ): RelatorioRascunho {
        val dados = JSONObject(relatorio.dadosJson)
        val idsEvidencias = dados.optJSONArray("evidencias") ?: JSONArray()
        val evidencias = (0 until idsEvidencias.length()).map { indice ->
            val id = idsEvidencias.getString(indice)
            val registro = evidenciasPorId[id]
                ?: throw IOException("Os metadados locais da evidência $id não foram encontrados.")
            decodificarEvidencia(registro)
        }
        val dadosAtendimento = runCatching { JSONObject(atendimento.dadosJson) }.getOrDefault(JSONObject())
        val numeroOs = dadosAtendimento.stringOrEmpty("numero_os")
            .ifBlank { atendimento.numeroProtocolo.orEmpty() }
            .ifBlank { dadosAtendimento.stringOrEmpty("numero_protocolo") }
            .ifBlank { dados.stringOrEmpty("numero_os_local") }

        return RelatorioRascunho(
            idRelatorio = relatorio.idRelatorio,
            idAtendimento = relatorio.idAtendimento,
            numeroOs = numeroOs,
            dataConclusao = dadosAtendimento.stringOrEmpty("data_conclusao")
                .ifBlank { dados.stringOrEmpty("data_conclusao_local") },
            motivo = MotivoAtendimento.entries.firstOrNull {
                it.codigoBanco == dados.stringOrNull("motivo")
            },
            tipoAtendimento = TipoAtendimento.entries.firstOrNull {
                it.codigoBanco == dados.stringOrNull("tipo_atendimento")
            },
            tiposTreinamentoIds = tiposTreinamento,
            tiposTreinamentoConfirmados = dados.optBoolean("tipos_treinamento_confirmados", false),
            localTreinamento = dados.stringOrEmpty("local_treinamento"),
            qtdPessoasTreinadas = dados.stringOrEmpty("qtd_pessoas_treinadas"),
            descricaoConstatacoes = dados.stringOrEmpty("descricao_constatacoes"),
            atividadesExecutadas = dados.stringOrEmpty("atividades_executadas"),
            planoAcao = dados.stringOrEmpty("plano_acao"),
            conclusaoVisita = dados.stringOrEmpty("conclusao_visita"),
            especialistas = especialistas.mapNotNull { entidade ->
                val papel = PapelEspecialistaRelatorio.entries.firstOrNull {
                    it.codigoBanco == entidade.papel
                } ?: return@mapNotNull null
                EspecialistaRelatorio(entidade.idEspecialista, papel)
            },
            evidencias = evidencias,
            assinaturaEspecialista = assinaturas["especialista"].paraRegistro("especialista"),
            assinaturaCliente = assinaturas["cliente"].paraRegistro("cliente"),
        )
    }

    private fun decodificarEvidencia(registro: EvidenciaSyncEntity): EvidenciaItem {
        val json = JSONObject(registro.metadadosJson)
        val etapaCodigo = json.stringFirst("etapa")
        val tipoCodigo = json.stringFirst("tipo_arquivo", "tipo")
        val origemCodigo = json.stringFirst("origem_captura", "origemCaptura")
        return EvidenciaItem(
            id = registro.idEvidencia,
            etapa = EtapaEvidencia.entries.firstOrNull { it.codigoBanco == etapaCodigo }
                ?: throw IOException("A etapa da evidência ${registro.idEvidencia} não é reconhecida."),
            tipo = TipoEvidencia.entries.firstOrNull { it.codigoBanco == tipoCodigo }
                ?: throw IOException("O tipo da evidência ${registro.idEvidencia} não é reconhecido."),
            origemCaptura = OrigemCapturaEvidencia.entries.firstOrNull { it.codigoBanco == origemCodigo }
                ?: throw IOException("A origem da evidência ${registro.idEvidencia} não é reconhecida."),
            caminhoLocal = registro.caminhoLocal.orEmpty(),
            nomeArquivo = json.stringFirst("nome_arquivo", "nomeArquivo"),
            mimeType = json.stringFirst("mime_type", "mimeType"),
            tamanhoBytes = json.longFirst("tamanho_bytes", "tamanhoBytes"),
        )
    }

    private suspend fun AssinaturaLocalEntity?.paraRegistro(tipo: String): AssinaturaRegistro {
        if (this == null) return AssinaturaRegistro(tipoAssinante = tipo, caminhoImagemLocal = null)
        val forma = FormaAssinatura.entries.firstOrNull { it.codigoBanco == formaAssinatura }
            ?: FormaAssinatura.DESENHO
        val dataHora = dataHoraCaptura?.let { runCatching { java.time.Instant.parse(it) }.getOrNull() }
        val valida = status != StatusAssinaturaLocal.INVALIDADA && dataHora != null &&
            nomeAssinante.isNotBlank() && arquivoPngValido(caminhoImagemLocal) &&
            !assinaturaDao.arquivoDeOutroUsuario(caminhoImagemLocal, usuarioDonoId)
        return AssinaturaRegistro(
            tipoAssinante = tipo,
            caminhoImagemLocal = caminhoImagemLocal.takeIf { valida || status == StatusAssinaturaLocal.INVALIDADA },
            nomeAssinante = nomeAssinante,
            confirmada = valida,
            dataHoraCaptura = dataHora,
            forma = forma,
        )
    }

    private fun arquivoPngValido(caminho: String): Boolean {
        val assinaturaPng = byteArrayOf(0x89.toByte(), 0x50, 0x4e, 0x47, 0x0d, 0x0a, 0x1a, 0x0a)
        val arquivo = runCatching { File(caminho).canonicalFile }.getOrNull() ?: return false
        // O Android pode expor a mesma pasta por /data/user/0 e /data/data.
        if (arquivo.parentFile != diretorioAssinaturas.canonicalFile) return false
        if (File(caminho).parentFile != diretorioAssinaturas.absoluteFile && arquivo.absolutePath != caminho) return false
        if (!arquivo.isFile || arquivo.length() < assinaturaPng.size) return false
        return runCatching {
            val cabecalhoValido = arquivo.inputStream().use { entrada ->
                val cabecalho = ByteArray(assinaturaPng.size)
                entrada.read(cabecalho) == assinaturaPng.size && cabecalho.contentEquals(assinaturaPng)
            }
            cabecalhoValido && BitmapFactory.decodeFile(arquivo.absolutePath)?.let { imagem ->
                val valida = imagem.width > 0 && imagem.height > 0
                imagem.recycle()
                valida
            } == true
        }.getOrDefault(false)
    }

    private fun JSONObject.stringOrEmpty(chave: String): String =
        if (has(chave) && !isNull(chave)) optString(chave, "") else ""

    private fun JSONObject.stringOrNull(chave: String): String? =
        if (has(chave) && !isNull(chave)) optString(chave).takeIf { it.isNotBlank() } else null

    private fun JSONObject.stringFirst(vararg chaves: String): String =
        chaves.firstNotNullOfOrNull { stringOrNull(it) }
            ?: throw IOException("Metadado obrigatório da evidência ausente: ${chaves.first()}.")

    private fun JSONObject.longFirst(vararg chaves: String): Long =
        chaves.firstNotNullOfOrNull { chave ->
            if (has(chave) && !isNull(chave)) optLong(chave).takeIf { it > 0L } else null
        } ?: throw IOException("Metadado obrigatório da evidência ausente: ${chaves.first()}.")

}
