package com.example.netafim.atendimentos

import com.example.netafim.core.modelo.AlteracaoDeAtendimento
import com.example.netafim.core.modelo.Atendimento
import com.example.netafim.core.modelo.AtendimentoRepository
import com.example.netafim.core.modelo.Cultura
import com.example.netafim.core.modelo.Distribuidor
import com.example.netafim.core.modelo.FiltroDeAtendimentos
import com.example.netafim.core.modelo.ItemDeAtendimento
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.Mudanca
import com.example.netafim.core.modelo.OrigemAtendimento
import com.example.netafim.core.modelo.ResultadoDaAcao
import com.example.netafim.core.modelo.SituacaoDeSincronizacao
import com.example.netafim.core.modelo.SituacaoDoProjeto
import com.example.netafim.core.modelo.SolicitacaoDeAbertura
import com.example.netafim.core.modelo.StatusAtendimento
import com.example.netafim.core.modelo.TipoVenda
import com.example.netafim.core.modelo.buscarNosItens
import com.example.netafim.core.modelo.ordenar
import java.io.IOException
import java.time.Instant
import java.time.OffsetDateTime
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject

/**
 * PROVISÓRIO (apresentação de 02/12/2026): implementação do [AtendimentoRepository] que fala direto com a API
 * (`/atendimentos`, `/culturas`, `/distribuidores`), sem o Room e sem a sincronização. Serve para as telas do
 * módulo de atendimento funcionarem no app enquanto o repositório offline-first (Pessoa 4) não é ligado a elas.
 *
 * Diferenças em relação ao contrato offline-first: as escritas vão direto ao servidor (Sucesso = aceito pela
 * API), as listas são lidas de novo depois de cada escrita e o histórico ainda não é carregado (a API não tem
 * rota para ele).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class RepositorioAtendimentosOnline(
    private val cliente: OkHttpClient,
    urlApi: String,
    private val idUsuarioLogado: () -> Int?,
) : AtendimentoRepository {

    private val base = urlApi.trimEnd('/') + "/"
    private val tipoJson = "application/json; charset=utf-8".toMediaType()

    /** Muda a cada escrita aceita, para as telas que observam lerem de novo. */
    private val atualizacoes = MutableStateFlow(0)

    /** Versão de cada atendimento na última leitura do detalhe; o PATCH precisa dela. */
    private val versoes = ConcurrentHashMap<String, Int>()

    override fun observarAtendimento(id: String): Flow<Atendimento?> = atualizacoes.flatMapLatest {
        flow {
            val dados = runCatching { JSONObject(get("atendimentos/$id")) }.getOrNull()
            dados?.let { versoes[id] = it.optInt("versao", 1) }
            emit(dados?.paraAtendimento())
        }.flowOn(Dispatchers.IO)
    }

    override fun observarAtendimentos(filtro: FiltroDeAtendimentos): Flow<List<ItemDeAtendimento>> =
        atualizacoes.flatMapLatest {
            flow {
                val itens = runCatching { todasAsPaginas("atendimentos").map { it.paraItem() } }.getOrDefault(emptyList())
                emit(aplicar(itens, filtro))
            }.flowOn(Dispatchers.IO)
        }

    override suspend fun abrirAtendimento(solicitacao: SolicitacaoDeAbertura): ResultadoDaAcao {
        val corpo = JSONObject().apply {
            put("id_atendimento", solicitacao.id)
            put("origem", solicitacao.origem.codigo)
            put("motivo", solicitacao.motivo.codigo)
            solicitacao.idCliente?.let { put("id_cliente", it) }
            solicitacao.idDistribuidorOrigem?.let { put("id_distribuidor_origem", it) }
            if (solicitacao.nomeProdutor.isNotBlank()) put("nome_produtor", solicitacao.nomeProdutor)
            if (solicitacao.nomeFazenda.isNotBlank()) put("nome_fazenda_informado", solicitacao.nomeFazenda)
            if (solicitacao.cidade.isNotBlank()) put("cidade", solicitacao.cidade)
            solicitacao.areaSetor?.let { put("area_setor", it.codigo) }
            put("contato_solicitante", solicitacao.contato)
            put("tipo_venda", solicitacao.tipoVenda.codigo)
            put("data_abertura", solicitacao.abertoEm.toString())
            put("culturas", JSONArray(solicitacao.culturas.toList()))
        }
        return escrever { enviar("POST", "atendimentos", corpo) }
    }

    override suspend fun iniciarAtendimento(id: String): ResultadoDaAcao =
        alterarAtendimento(id, AlteracaoDeAtendimento(status = StatusAtendimento.EM_ATENDIMENTO))

    override suspend fun alterarAtendimento(id: String, alteracao: AlteracaoDeAtendimento): ResultadoDaAcao {
        val versao = versoes[id] ?: withContext(Dispatchers.IO) {
            runCatching { JSONObject(get("atendimentos/$id")).optInt("versao", 1) }.getOrNull()
        } ?: return ResultadoDaAcao.FalhaDeRede
        val corpo = JSONObject().apply {
            put("versao", versao)
            alteracao.status?.let { put("status", it.codigo) }
            alteracao.destinadoA?.let { put("destinado_a", it.codigo) }
            alteracao.idDistribuidor?.let { put("id_distribuidor", it) }
            (alteracao.idTecnicoResponsavel as? Mudanca.Definir)?.let {
                put("id_tecnico_responsavel", it.valor ?: JSONObject.NULL)
            }
            (alteracao.situacaoProjeto as? Mudanca.Definir)?.let {
                put("situacao_projeto", it.valor?.codigo ?: JSONObject.NULL)
            }
        }
        return escrever { enviar("PATCH", "atendimentos/$id", corpo) }
    }

    override fun observarCulturas(): Flow<List<Cultura>> = flow {
        val lista = runCatching { itensDe(get("culturas")) }.getOrDefault(emptyList())
        emit(lista.map { Cultura(it.getInt("id_cultura"), it.getString("nome")) })
    }.flowOn(Dispatchers.IO)

    override fun observarDistribuidores(): Flow<List<Distribuidor>> = flow {
        val lista = runCatching { todasAsPaginas("distribuidores") }.getOrDefault(emptyList())
        emit(
            lista.filter { it.optString("status", "ativo") == "ativo" }
                .mapNotNull { d -> d.inteiro("id_distribuidor")?.let { Distribuidor(it, d.optString("nome")) } },
        )
    }.flowOn(Dispatchers.IO)

    // ---------------------------------------------------------------- HTTP

    private fun get(caminho: String): String = getUrl(base + caminho)

    private fun getUrl(url: String): String {
        val requisicao = Request.Builder().url(url).get().build()
        cliente.newCall(requisicao).execute().use { r ->
            val corpo = r.body?.string().orEmpty()
            if (!r.isSuccessful) throw ErroHttp(r.code, corpo)
            return corpo
        }
    }

    private fun enviar(metodo: String, caminho: String, corpo: JSONObject) {
        val requisicao = Request.Builder().url(base + caminho)
            .method(metodo, corpo.toString().toRequestBody(tipoJson)).build()
        cliente.newCall(requisicao).execute().use { r ->
            if (!r.isSuccessful) throw ErroHttp(r.code, r.body?.string().orEmpty())
        }
    }

    private suspend fun escrever(bloco: () -> Unit): ResultadoDaAcao = withContext(Dispatchers.IO) {
        try {
            bloco()
            atualizacoes.update { it + 1 }
            ResultadoDaAcao.Sucesso
        } catch (e: ErroHttp) {
            e.paraResultado()
        } catch (e: IOException) {
            ResultadoDaAcao.FalhaDeRede
        }
    }

    private fun todasAsPaginas(caminho: String): List<JSONObject> {
        val todos = mutableListOf<JSONObject>()
        var url: String? = base + caminho
        var voltas = 0
        while (url != null && voltas < 50) {
            val corpo = getUrl(url)
            todos += itensDe(corpo)
            url = if (corpo.trimStart().startsWith("{")) {
                JSONObject(corpo).let { if (it.isNull("next")) null else it.optString("next").takeIf { n -> n.isNotBlank() } }
            } else {
                null
            }
            voltas++
        }
        return todos
    }

    /** Aceita a resposta paginada do DRF ({"results": [...]}) ou uma lista simples. */
    private fun itensDe(corpo: String): List<JSONObject> {
        val texto = corpo.trimStart()
        val lista = if (texto.startsWith("[")) JSONArray(texto) else JSONObject(texto).optJSONArray("results") ?: JSONArray()
        return (0 until lista.length()).map { lista.getJSONObject(it) }
    }

    private fun aplicar(itens: List<ItemDeAtendimento>, filtro: FiltroDeAtendimentos): List<ItemDeAtendimento> {
        var resultado = itens
        if (filtro.status.isNotEmpty()) resultado = resultado.filter { it.status in filtro.status }
        if (filtro.origem.isNotEmpty()) resultado = resultado.filter { it.origem in filtro.origem }
        if (filtro.somenteMeusComoTecnico) {
            val eu = idUsuarioLogado()
            resultado = resultado.filter { it.idTecnicoResponsavel != null && it.idTecnicoResponsavel == eu }
        }
        return ordenar(buscarNosItens(resultado, filtro.busca), filtro.ordem)
    }

    // ---------------------------------------------------------------- conversões

    private fun JSONObject.texto(campo: String): String? =
        if (!has(campo) || isNull(campo)) null else optString(campo).takeIf { it.isNotBlank() }

    private fun JSONObject.inteiro(campo: String): Int? = if (!has(campo) || isNull(campo)) null else optInt(campo)

    private fun JSONObject.instante(campo: String): Instant? =
        texto(campo)?.let { runCatching { OffsetDateTime.parse(it).toInstant() }.getOrNull() }

    private fun JSONObject.paraItem(nomeCliente: String? = null) = ItemDeAtendimento(
        id = getString("id_atendimento"),
        protocolo = texto("numero_protocolo"),
        motivo = MotivoAtendimento.deCodigo(optString("motivo")),
        status = StatusAtendimento.deCodigo(optString("status")),
        origem = OrigemAtendimento.deCodigo(optString("origem")),
        abertoEm = instante("data_abertura") ?: Instant.EPOCH,
        nomeCliente = nomeCliente ?: texto("nome_produtor"),
        local = listOfNotNull(texto("nome_fazenda_informado"), texto("cidade")).joinToString(", ").ifBlank { null },
        idTecnicoResponsavel = inteiro("id_tecnico_responsavel"),
        sincronizacao = SituacaoDeSincronizacao.SINCRONIZADO,
    )

    private fun JSONObject.paraAtendimento(): Atendimento {
        val snapshot = optJSONObject("snapshot_cliente")
        val culturas = optJSONArray("culturas") ?: JSONArray()
        return Atendimento(
            item = paraItem(nomeCliente = snapshot?.texto("nome")),
            produtor = texto("nome_produtor").orEmpty(),
            nomeFazenda = texto("nome_fazenda_informado"),
            cidade = texto("cidade"),
            culturas = (0 until culturas.length()).mapNotNull { i ->
                when (val c = culturas.get(i)) {
                    is JSONObject -> Cultura(c.optInt("id_cultura"), c.optString("nome"))
                    is Number -> Cultura(c.toInt(), "Cultura ${c.toInt()}")
                    else -> null
                }
            },
            situacaoProjeto = texto("situacao_projeto")?.let { SituacaoDoProjeto.deCodigo(it) },
            tipoVenda = texto("tipo_venda")?.let { TipoVenda.deCodigo(it) },
            historico = emptyList(),
            conflito = null,
            erroDeEnvio = null,
        )
    }

    private class ErroHttp(val codigo: Int, val corpo: String) : Exception("HTTP $codigo")

    private fun ErroHttp.paraResultado(): ResultadoDaAcao {
        val dados = runCatching { JSONObject(corpo) }.getOrNull()
        val detalhe = dados?.optString("detail")?.takeIf { it.isNotBlank() }
        return when (codigo) {
            400 -> {
                val erros = mutableMapOf<String, String>()
                dados?.keys()?.forEach { chave ->
                    if (chave != "detail" && chave != "codigo") {
                        val valor = dados.get(chave)
                        erros[chave] = if (valor is JSONArray && valor.length() > 0) valor.get(0).toString() else valor.toString()
                    }
                }
                if (erros.isEmpty()) ResultadoDaAcao.RegraRecusada(detalhe ?: "Dados inválidos.") else ResultadoDaAcao.DadosInvalidos(erros)
            }
            401, 403 -> ResultadoDaAcao.SemPermissao
            404 -> ResultadoDaAcao.NaoEncontrado
            409 -> ResultadoDaAcao.ConflitoDeVersao
            else -> ResultadoDaAcao.RegraRecusada(detalhe ?: "O servidor recusou a operação (HTTP $codigo).")
        }
    }
}
