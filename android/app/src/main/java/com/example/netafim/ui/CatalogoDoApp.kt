package com.example.netafim.ui

import com.example.netafim.core.modelo.Cultura
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.ResponseBody
import retrofit2.Retrofit
import retrofit2.http.GET

/** GET /culturas do módulo de atendimento (backend/apps/atendimentos/views.py, CulturasView). */
internal interface CatalogoApi {
    @GET("culturas")
    suspend fun culturas(): ResponseBody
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
