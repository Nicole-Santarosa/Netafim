package com.example.netafim.acesso.dados

import com.example.netafim.acesso.dominio.DadosFazenda
import com.example.netafim.acesso.dominio.Fazenda
import com.example.netafim.acesso.dominio.Opcao
import com.example.netafim.acesso.dominio.RepositorioFazendas
import com.example.netafim.acesso.dominio.Resultado
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject

/** Clientes e fazendas pela API autenticada. */
class RepositorioFazendasRemoto(
    private val api: AcessoApi,
    private val json: Json,
) : RepositorioFazendas {

    override suspend fun clientes(): Resultado<List<Opcao>> = executarApi(json) {
        todasAsPaginas { pagina -> api.clientes(pagina) }.map { Opcao(it.idCliente, it.nome) }
    }

    override suspend fun fazendas(idCliente: Int): Resultado<List<Fazenda>> = executarApi(json) {
        todasAsPaginas { pagina -> api.propriedades(idCliente, pagina) }.map { it.paraDominio() }
    }

    override suspend fun criar(idCliente: Int, dados: DadosFazenda): Resultado<Fazenda> = executarApi(json) {
        api.criarPropriedade(corpo(dados, idCliente)).paraDominio()
    }

    override suspend fun alterar(idFazenda: Int, dados: DadosFazenda): Resultado<Fazenda> = executarApi(json) {
        api.alterarPropriedade(idFazenda, corpo(dados, idCliente = null)).paraDominio()
    }

    override suspend fun excluir(idFazenda: Int): Resultado<Unit> = executarApi(json) {
        api.excluirPropriedade(idFazenda)
    }

    companion object {
        /** Coordenadas vão como texto (a API aceita decimal em texto) e, sem valor, como `null` explícito. */
        internal fun corpo(dados: DadosFazenda, idCliente: Int?): JsonObject = buildJsonObject {
            if (idCliente != null) put("id_cliente", JsonPrimitive(idCliente))
            put("nome_fazenda", JsonPrimitive(dados.nome))
            put("localizacao", JsonPrimitive(dados.localizacao))
            put("latitude", dados.latitude?.let(::JsonPrimitive) ?: JsonNull)
            put("longitude", dados.longitude?.let(::JsonPrimitive) ?: JsonNull)
        }
    }
}
