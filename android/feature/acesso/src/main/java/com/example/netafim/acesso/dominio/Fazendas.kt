package com.example.netafim.acesso.dominio

import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Fazenda (tabela `propriedade`) de um cliente. O atendimento aponta para ela por `id_propriedade`;
 * por isso o cliente da fazenda não muda depois de cadastrada. Latitude e longitude são opcionais,
 * mas andam juntas.
 */
data class Fazenda(
    val id: Int,
    val idCliente: Int,
    val nome: String,
    val localizacao: String,
    val latitude: String? = null,
    val longitude: String? = null,
)

/** O que o formulário envia ao cadastrar ou alterar uma fazenda (coordenadas já normalizadas, com ponto). */
data class DadosFazenda(
    val nome: String,
    val localizacao: String,
    val latitude: String?,
    val longitude: String?,
)

/**
 * Clientes e fazendas pela API (`GET clientes`, `GET/POST/PATCH/DELETE propriedades`). Quem enxerga o cliente
 * consulta; quem também tem `abrir_atendimento` cadastra, altera e exclui. A exclusão é lógica no servidor.
 */
interface RepositorioFazendas {
    /** Clientes que a pessoa enxerga (todas as páginas): Netafim vê todos, distribuidor a carteira, cliente a própria empresa. */
    suspend fun clientes(): Resultado<List<Opcao>>

    suspend fun fazendas(idCliente: Int): Resultado<List<Fazenda>>

    suspend fun criar(idCliente: Int, dados: DadosFazenda): Resultado<Fazenda>

    suspend fun alterar(idFazenda: Int, dados: DadosFazenda): Resultado<Fazenda>

    suspend fun excluir(idFazenda: Int): Resultado<Unit>
}

/** Quem vê a entrada "Clientes e fazendas" no início: qualquer pessoa com perfil (a API filtra o que cada uma enxerga). */
fun Usuario.podeVerFazendas(): Boolean = perfil != null

/** Quem cadastra, altera e exclui fazendas: a mesma permissão que o banco exige (RLS de `propriedade`). */
fun Usuario.podeEditarFazendas(): Boolean = temPermissao(Permissoes.ABRIR_ATENDIMENTO)

/** Validação feita no aparelho; a API valida de novo. */
object ValidacaoFazenda {
    const val MAX_NOME = 150
    const val MAX_LOCALIZACAO = 200
    private const val CASAS = 6

    fun validarNome(valor: String): String? {
        val texto = valor.trim()
        return when {
            texto.isEmpty() -> "Informe o nome da fazenda."
            texto.length > MAX_NOME -> "Nome muito longo (até $MAX_NOME caracteres)."
            else -> null
        }
    }

    fun validarLocalizacao(valor: String): String? {
        val texto = valor.trim()
        return when {
            texto.isEmpty() -> "Informe a localização (cidade/UF ou referência)."
            texto.length > MAX_LOCALIZACAO -> "Localização muito longa (até $MAX_LOCALIZACAO caracteres)."
            else -> null
        }
    }

    /** Aceita vírgula ou ponto; devolve com ponto e no máximo 6 casas, ou null se vazio ou inválido. */
    fun normalizarCoordenada(valor: String): String? {
        val texto = valor.trim().replace(',', '.')
        if (texto.isEmpty()) return null
        return texto.toBigDecimalOrNull()?.setScale(CASAS, RoundingMode.HALF_UP)?.stripTrailingZeros()?.toPlainString()
    }

    /** Erros de latitude e longitude: as duas juntas ou nenhuma, e dentro dos limites. */
    fun validarCoordenadas(latitude: String, longitude: String): Pair<String?, String?> {
        val temLat = latitude.isNotBlank()
        val temLon = longitude.isNotBlank()
        if (!temLat && !temLon) return null to null
        val lat = normalizarCoordenada(latitude)?.let(::BigDecimal)
        val lon = normalizarCoordenada(longitude)?.let(::BigDecimal)
        val erroLat = when {
            !temLat -> "Informe a latitude junto com a longitude."
            lat == null -> "Latitude inválida. Use algo como -21.1775."
            lat.abs() > BigDecimal(90) -> "A latitude vai de -90 a 90."
            else -> null
        }
        val erroLon = when {
            !temLon -> "Informe a longitude junto com a latitude."
            lon == null -> "Longitude inválida. Use algo como -47.8103."
            lon.abs() > BigDecimal(180) -> "A longitude vai de -180 a 180."
            else -> null
        }
        return erroLat to erroLon
    }
}
