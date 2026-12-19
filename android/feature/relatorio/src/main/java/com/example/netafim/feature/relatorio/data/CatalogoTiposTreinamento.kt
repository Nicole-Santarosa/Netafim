package com.example.netafim.feature.relatorio.data

import com.example.netafim.feature.relatorio.model.EstadoCatalogoTiposTreinamento
import com.example.netafim.feature.relatorio.model.OpcaoTipoTreinamento
import java.io.File
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive

/**
 * Fonte do catálogo oficial de tipos de treinamento que a tela do relatório usa. O módulo não
 * conhece o servidor nem o disco: quem monta o app entrega uma implementação, normalmente o
 * [RepositorioTiposTreinamento].
 */
interface FonteTiposTreinamento {
    val estado: StateFlow<EstadoCatalogoTiposTreinamento>

    /** Lê a cópia guardada no aparelho (na primeira vez) e tenta trazer a versão do servidor. */
    suspend fun atualizar()
}

/** Onde a cópia do catálogo fica guardada no aparelho, no mesmo formato JSON da resposta da API. */
interface ArmazenamentoCatalogoTiposTreinamento {
    fun ler(): String?
    fun gravar(json: String)
}

/**
 * Guarda o catálogo num arquivo da pasta interna do app. A gravação usa um arquivo temporário
 * e troca de nome no fim, para um desligamento no meio não deixar um JSON pela metade. A cópia
 * anterior nunca é apagada antes: se a gravação nova falhar, ela continua valendo.
 */
class ArquivoCatalogoTiposTreinamento(private val arquivo: File) : ArmazenamentoCatalogoTiposTreinamento {

    override fun ler(): String? = if (arquivo.isFile) arquivo.readText() else null

    override fun gravar(json: String) {
        arquivo.parentFile?.mkdirs()
        val temporario = File(arquivo.parentFile, "${arquivo.name}.tmp")
        try {
            temporario.writeText(json)
            substituir(temporario, arquivo)
        } catch (erro: IOException) {
            // A cópia anterior só é trocada quando a nova já está completa. Se algo falha,
            // ela continua no lugar e só o temporário é descartado.
            temporario.delete()
            throw IOException("Não foi possível guardar o catálogo de tipos de treinamento.", erro)
        }
    }

    /** Troca o arquivo de uma vez: ou fica a cópia nova inteira, ou continua a anterior. */
    private fun substituir(origem: File, destino: File) {
        try {
            Files.move(
                origem.toPath(),
                destino.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(origem.toPath(), destino.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        /** Caminho padrão dentro de `filesDir`. */
        fun naPastaDoApp(filesDir: File): ArquivoCatalogoTiposTreinamento =
            ArquivoCatalogoTiposTreinamento(File(File(filesDir, "relatorio"), "tipos_treinamento.json"))
    }
}

/**
 * Catálogo oficial de tipos de treinamento, vindo de GET /api/v1/tipos-treinamento e guardado
 * no aparelho.
 *
 * - Ao abrir, usa a cópia guardada, para o relatório funcionar sem rede.
 * - Depois tenta o servidor. Uma resposta válida e com ao menos um tipo substitui a cópia.
 * - Sem rede, ou com resposta inválida ou vazia, a cópia guardada continua valendo. Se não há
 *   cópia nenhuma, o estado vira [EstadoCatalogoTiposTreinamento.Indisponivel] e o relatório
 *   de treinamento não avança.
 *
 * Os ids são sempre os do banco: nenhum tipo é criado ou numerado aqui.
 */
class RepositorioTiposTreinamento(
    private val buscarDoServidor: suspend () -> String,
    private val armazenamento: ArmazenamentoCatalogoTiposTreinamento,
    private val despachante: CoroutineDispatcher = Dispatchers.IO,
) : FonteTiposTreinamento {

    private val _estado =
        MutableStateFlow<EstadoCatalogoTiposTreinamento>(EstadoCatalogoTiposTreinamento.Carregando)
    override val estado: StateFlow<EstadoCatalogoTiposTreinamento> = _estado.asStateFlow()

    private val trava = Mutex()
    private var copiaLida = false

    override suspend fun atualizar() {
        trava.withLock {
            withContext(despachante) {
                if (!copiaLida) {
                    copiaLida = true
                    lerCopiaGuardada()?.let { _estado.value = EstadoCatalogoTiposTreinamento.Disponivel(it) }
                }
                val doServidor = try {
                    val json = buscarDoServidor()
                    lerTiposTreinamento(json).takeIf { it.isNotEmpty() }?.let { json to it }
                } catch (cancelado: CancellationException) {
                    throw cancelado
                } catch (_: Exception) {
                    null
                }
                if (doServidor != null) {
                    val (json, opcoes) = doServidor
                    _estado.value = EstadoCatalogoTiposTreinamento.Disponivel(opcoes)
                    // Falha ao gravar não derruba a lista que já está na memória.
                    runCatching { armazenamento.gravar(json) }
                } else if (_estado.value !is EstadoCatalogoTiposTreinamento.Disponivel) {
                    _estado.value = EstadoCatalogoTiposTreinamento.Indisponivel
                }
            }
        }
    }

    private fun lerCopiaGuardada(): List<OpcaoTipoTreinamento>? =
        runCatching { armazenamento.ler()?.let(::lerTiposTreinamento) }
            .getOrNull()
            ?.takeIf { it.isNotEmpty() }
}

/**
 * Lê a lista `[{"id_tipo_treinamento": 1, "nome": "Agronômico"}, ...]`. Itens sem id numérico
 * positivo, sem nome ou com id repetido são ignorados, para um registro ruim não apagar o catálogo
 * inteiro. Se o corpo não for uma lista, lança exceção e nada é aproveitado.
 */
fun lerTiposTreinamento(json: String): List<OpcaoTipoTreinamento> {
    val lista = Json.parseToJsonElement(json) as? JsonArray
        ?: throw IllegalArgumentException("A resposta de /tipos-treinamento não é uma lista.")
    return lista.mapNotNull { item ->
        val objeto = item as? JsonObject ?: return@mapNotNull null
        val id = runCatching { objeto["id_tipo_treinamento"]?.jsonPrimitive?.takeIf { !it.isString }?.intOrNull }.getOrNull()
            ?: return@mapNotNull null
        val nome = runCatching {
            objeto["nome"]?.jsonPrimitive?.takeIf { it.isString }?.content?.trim()
        }.getOrNull().orEmpty()
        if (id > 0 && nome.isNotEmpty()) OpcaoTipoTreinamento(id, nome) else null
    }.distinctBy { it.id }
}
