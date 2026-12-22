package com.example.netafim.ui

import com.example.netafim.core.modelo.Cultura
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.EstadoDaBuscaDoCatalogoDeProblemas
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.SubcategoriaDeProblema
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.http.GET

/** GET /culturas do módulo de atendimento (backend/apps/atendimentos/views.py, CulturasView). */
internal interface CatalogoApi {
    @GET("culturas")
    suspend fun culturas(): ResponseBody

    @GET("problemas")
    suspend fun problemas(): ResponseBody
}

/**
 * Atualiza o catálogo de problemas da abertura a partir do contrato GET /api/v1/problemas.
 *
 * Também conta como foi a última busca ([estadoDaBusca]), para as telas saberem explicar a falta do catálogo. Nada
 * do que está guardado no aparelho é apagado por uma falha ou por uma resposta vazia.
 */
class CatalogoDeProblemasDoApp(
    private val buscarProblemas: suspend () -> String,
    private val gravarProblemas: suspend (List<CategoriaDeProblema>) -> Unit,
) {
    constructor(retrofit: Retrofit, gravarProblemas: suspend (List<CategoriaDeProblema>) -> Unit) : this(
        buscarProblemas = { retrofit.create(CatalogoApi::class.java).problemas().use { it.string() } },
        gravarProblemas = gravarProblemas,
    )

    private val _estadoDaBusca = MutableStateFlow(EstadoDaBuscaDoCatalogoDeProblemas.Buscando)

    /** Resultado da última busca que terminou, ou Buscando se nenhuma terminou ainda. */
    val estadoDaBusca: StateFlow<EstadoDaBuscaDoCatalogoDeProblemas> = _estadoDaBusca.asStateFlow()

    /**
     * Busca o catálogo e grava se vier com itens. O erro é anotado em [estadoDaBusca] e segue para quem chamou.
     *
     * O estado só muda no fim, e disso saem duas garantias: enquanto tenta de novo, continua valendo o último
     * resultado (a tela não pisca a cada ciclo), e uma busca cancelada deixa tudo como estava antes dela. O
     * ensureActive cuida do cancelamento que chega quando a resposta ou o erro já estavam prontos.
     */
    suspend fun atualizar() {
        val resultado = try {
            val categorias = lerProblemas(buscarProblemas())
            // Primeiro grava, depois avisa: ConcluidaComItens quer dizer que os itens já estão no aparelho.
            if (categorias.isNotEmpty()) gravarProblemas(categorias)
            if (categorias.isNotEmpty()) {
                EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaComItens
            } else {
                EstadoDaBuscaDoCatalogoDeProblemas.ConcluidaSemItens
            }
        } catch (cancelado: CancellationException) {
            throw cancelado
        } catch (erro: Exception) {
            currentCoroutineContext().ensureActive()
            _estadoDaBusca.value = EstadoDaBuscaDoCatalogoDeProblemas.Falhou
            throw erro
        }
        currentCoroutineContext().ensureActive()
        _estadoDaBusca.value = resultado
    }

    /** Esquece o resultado anterior. Usado na troca de conta, para a conta nova não herdar a falha da antiga. */
    fun reiniciarBusca() {
        _estadoDaBusca.value = EstadoDaBuscaDoCatalogoDeProblemas.Buscando
    }
}

/**
 * Traz do servidor o catálogo de culturas e grava no banco local, para o formulário de abertura ter a lista de
 * escolha. Roda depois de cada ciclo de sincronização. Sem rede ou com resposta inválida, mantém o catálogo que
 * já estava no aparelho: quem chama trata a exceção.
 */
class CatalogoDoApp(
    private val buscarCulturas: suspend () -> String,
    private val gravarCulturas: suspend (List<Cultura>) -> Unit,
) {
    constructor(retrofit: Retrofit, gravarCulturas: suspend (List<Cultura>) -> Unit) : this(
        buscarCulturas = { retrofit.create(CatalogoApi::class.java).culturas().use { it.string() } },
        gravarCulturas = gravarCulturas,
    )

    suspend fun atualizar() {
        gravarCulturas(lerCulturas(buscarCulturas()))
    }
}

/**
 * Lê a lista `[{"id_cultura": 1, "nome": "Soja"}, ...]`. Itens sem id positivo ou sem nome são ignorados, para
 * um registro ruim não apagar o catálogo inteiro. Se o corpo não for uma lista, lança exceção e nada é gravado.
 */
internal fun lerCulturas(json: String): List<Cultura> {
    val lista = Json.parseToJsonElement(json) as? JsonArray
        ?: throw IllegalArgumentException("A resposta de /culturas não é uma lista.")
    return lista.mapNotNull { item ->
        val objeto = item as? JsonObject ?: return@mapNotNull null
        val id = objeto["id_cultura"]?.jsonPrimitive?.intOrNull ?: return@mapNotNull null
        val nome = objeto["nome"]?.jsonPrimitive?.takeIf { it.isString }?.content?.trim().orEmpty()
        if (id > 0 && nome.isNotEmpty()) Cultura(id, nome) else null
    }
}

/** Lê todas as categorias do GET /problemas; uma resposta incompatível não substitui o catálogo local. */
internal fun lerProblemas(json: String): List<CategoriaDeProblema> {
    val lista = Json.parseToJsonElement(json) as? JsonArray
        ?: throw IllegalArgumentException("A resposta de /problemas não é uma lista.")
    return lista.mapIndexed { indice, item ->
        val objeto = item as? JsonObject
            ?: throw IllegalArgumentException("A categoria na posição $indice não é um objeto.")
        val id = objeto.inteiro("id_categoria")
            ?: throw IllegalArgumentException("A categoria na posição $indice não tem id válido.")
        val nome = objeto.texto("nome")?.trim()?.takeIf(String::isNotEmpty)
            ?: throw IllegalArgumentException("A categoria na posição $indice não tem nome válido.")
        val codigoMotivo = objeto.texto("aplicavel_a")
            ?: throw IllegalArgumentException("A categoria na posição $indice não tem motivo válido.")
        val motivo = MotivoAtendimento.entries.firstOrNull { it.codigo == codigoMotivo }
            ?.takeIf { it == MotivoAtendimento.POS_VENDA || it == MotivoAtendimento.DIGITAL_FARMING }
            ?: throw IllegalArgumentException("A categoria na posição $indice tem motivo incompatível.")
        val subcategoriasJson = objeto["subcategorias"] as? JsonArray
            ?: throw IllegalArgumentException("A categoria na posição $indice não tem lista de subcategorias.")
        if (id <= 0) throw IllegalArgumentException("A categoria na posição $indice tem id inválido.")
        val subcategorias = subcategoriasJson.mapIndexed { indiceSubcategoria, subcategoriaItem ->
            val subcategoria = subcategoriaItem as? JsonObject
                ?: throw IllegalArgumentException("A subcategoria na posição $indiceSubcategoria não é um objeto.")
            val subcategoriaId = subcategoria.inteiro("id_subcategoria")
                ?: throw IllegalArgumentException("A subcategoria na posição $indiceSubcategoria não tem id válido.")
            val descricao = subcategoria.texto("descricao")?.trim()?.takeIf(String::isNotEmpty)
                ?: throw IllegalArgumentException("A subcategoria na posição $indiceSubcategoria não tem descrição válida.")
            if (subcategoriaId <= 0) {
                throw IllegalArgumentException("A subcategoria na posição $indiceSubcategoria tem id inválido.")
            }
            SubcategoriaDeProblema(subcategoriaId, descricao)
        }
        CategoriaDeProblema(id, nome, motivo, subcategorias)
    }
}

private fun JsonObject.inteiro(chave: String): Int? =
    (this[chave] as? JsonPrimitive)?.takeUnless { it.isString }?.intOrNull

private fun JsonObject.texto(chave: String): String? =
    (this[chave] as? JsonPrimitive)?.takeIf { it.isString }?.content

internal suspend fun atualizarCatalogosIndependentemente(
    atualizarCulturas: suspend () -> Unit,
    atualizarProblemas: suspend () -> Unit,
) {
    var falha: Exception? = null
    try {
        atualizarCulturas()
    } catch (cancelamento: CancellationException) {
        throw cancelamento
    } catch (erro: Exception) {
        falha = erro
    }

    try {
        atualizarProblemas()
    } catch (cancelamento: CancellationException) {
        throw cancelamento
    } catch (erro: Exception) {
        if (falha == null) falha = erro else falha.addSuppressed(erro)
    }

    falha?.let { throw it }
}
