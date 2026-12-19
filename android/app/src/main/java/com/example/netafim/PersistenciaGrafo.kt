package com.example.netafim

import android.content.Context
import androidx.datastore.preferences.preferencesDataStore
import com.example.netafim.acesso.AcessoGrafo
import com.example.netafim.core.modelo.AtendimentoRepository as AtendimentoRepositoryContract
import com.example.netafim.core.modelo.CoordenadorDeSincronizacao
import com.example.netafim.core.sincronizacao.AplicacaoLocal
import com.example.netafim.core.sincronizacao.ClienteDeSincronizacao
import com.example.netafim.core.sincronizacao.CoordenadorDoCiclo
import com.example.netafim.core.sincronizacao.CursorDoPull
import com.example.netafim.core.sincronizacao.FilaDeOperacoes
import com.example.netafim.data.sync.CursorGlobalDataStore
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.repository.AtendimentoRepository
import com.example.netafim.data.repository.SyncOperationRepository
import com.example.netafim.data.repository.SyncConflictRepository
import com.example.netafim.data.repository.HistoricoRepository
import com.example.netafim.data.repository.EvidenciaSyncRepository
import com.example.netafim.data.repository.RelatorioRepositorioImpl
import com.example.netafim.feature.relatorio.data.RelatorioRepositorio
import kotlinx.coroutines.flow.map
import java.io.File

// Cria uma instância do DataStore para armazenar o cursor global.
private val Context.cursorGlobalDataStore by preferencesDataStore(
    name = "cursor_global"
)

/**
 * Centraliza a inicialização dos repositórios de persistência local.
 *
 * Esta classe pertence ao módulo :app. Assim, o módulo
 * :feature:acesso permanece independente do Room.
 */
object PersistenciaGrafo {
    private lateinit var atendimentoLocal: AtendimentoRepository // Repositório de atendimentos.
    private lateinit var operacoesSyncLocal: SyncOperationRepository // Repositório da fila de operações de sincronização.
    private lateinit var conflitosSyncLocal: SyncConflictRepository // Repositório de conflitos de sincronização.
    private lateinit var historicoLocal: HistoricoRepository // Repositório de histórico dos atendimentos.
    private lateinit var evidenciasSyncLocal: EvidenciaSyncRepository // Registro e dependências das evidências.
    private lateinit var fabricaRelatorioLocal: (Int) -> RelatorioRepositorio
    private lateinit var cursorGlobalLocal: CursorGlobalDataStore // Repositório do cursor global.

    // Cria o cliente autenticado só quando a aplicação pedir o coordenador, após configurar o acesso.
    private val coordenadorSyncLocal: CoordenadorDeSincronizacao by lazy {
        CoordenadorDoCiclo(
            transporte = ClienteDeSincronizacao(AcessoGrafo.retrofitAutenticado),
            fila = operacoesSyncLocal,
            aplicacao = atendimentoLocal,
            cursor = cursorGlobalLocal,
            usuarioAtual = { AcessoGrafo.repositorio.sessao.value?.usuario?.id },
        )
    }

    private var inicializado = false // Indica se a persistência local já foi inicializada.

    /**
     * Inicializa o banco local e os respectivos repositórios.
     */
    fun inicializar(contexto: Context) {
        if (inicializado) return

        //  Inicializa o banco local.
        val bancoLocal = NetafimDatabase.getDatabase(
            contexto.applicationContext
        )

        // Repositório de atendimentos.
        atendimentoLocal = AtendimentoRepository(
            banco = bancoLocal,
            usuarioDonoIdAtual = { AcessoGrafo.repositorio.sessao.value?.usuario?.id },
            usuarioDonoIdFlow = AcessoGrafo.repositorio.sessao.map { it?.usuario?.id },
        )

        // Injeta o DAO da fila usando o nome esperado pelo construtor do repositório.
        operacoesSyncLocal = SyncOperationRepository(
            banco = bancoLocal,
        )

        // Repositório de conflitos de sincronização.
        conflitosSyncLocal = SyncConflictRepository(
            dao = bancoLocal.syncConflictDao()
        )

        // Repositório de histórico dos atendimentos.
        historicoLocal = HistoricoRepository(
            historicoDao = bancoLocal.historicoDao()
        )

        // Mantém a confirmação dos metadados separada do status de upload.
        evidenciasSyncLocal = EvidenciaSyncRepository(
            banco = bancoLocal
        )

        val diretorioAssinaturas = File(contexto.applicationContext.filesDir, "relatorio/assinaturas")
        fabricaRelatorioLocal = { usuarioDonoId ->
            RelatorioRepositorioImpl(
                banco = bancoLocal,
                // Uma tela antiga não pode gravar seu rascunho na conta que entrou depois.
                usuarioDonoIdAtual = {
                    AcessoGrafo.repositorio.sessao.value?.usuario?.id?.takeIf { it == usuarioDonoId }
                },
                diretorioAssinaturas = diretorioAssinaturas,
            )
        }

        // Repositório do cursor global de sincronização.
        cursorGlobalLocal = CursorGlobalDataStore(
            dataStore = contexto.applicationContext.cursorGlobalDataStore
        )

        inicializado = true // Marca a persistência local como inicializada.
    }

    /**
     * Disponibiliza o repositório de atendimentos.
     */
    val repositorioAtendimentoLocal: AtendimentoRepository
        get() {
            check(inicializado) {
                "PersistenciaGrafo ainda não foi inicializado."
            }
            return atendimentoLocal // Retorna o repositório de atendimentos.
        }

    /** Porta de leitura e escrita offline-first usada pelas telas de atendimento. */
    val repositorioAtendimento: AtendimentoRepositoryContract
        get() {
            check(inicializado) { "PersistenciaGrafo ainda não foi inicializado." }
            return atendimentoLocal
        }

    /** Implementação local consumida pelo coordenador PUSH/PULL. */
    val aplicacaoLocalAtendimento: AplicacaoLocal
        get() {
            check(inicializado) { "PersistenciaGrafo ainda não foi inicializado." }
            return atendimentoLocal
        }

    /** Porta da fila de operações de atendimento para o coordenador de sincronização. */
    val filaDeOperacoes: FilaDeOperacoes
        get() {
            check(inicializado) { "PersistenciaGrafo ainda não foi inicializado." }
            return operacoesSyncLocal
        }

    /** Porta do cursor global persistido por usuário. */
    val cursorDoPull: CursorDoPull
        get() {
            check(inicializado) { "PersistenciaGrafo ainda não foi inicializado." }
            return cursorGlobalLocal
        }

    /** Disponibiliza o ciclo PUSH/PULL ligado ao Retrofit autenticado e aos repositórios locais. */
    val coordenadorDeSincronizacao: CoordenadorDeSincronizacao
        get() {
            check(inicializado) { "PersistenciaGrafo ainda não foi inicializado." }
            return coordenadorSyncLocal
        }
    /**
     * Disponibiliza o repositório da fila de sincronização.
     */
    val repositorioOperacoesSync: SyncOperationRepository
        get() {
            check(inicializado) {
                "PersistenciaGrafo ainda não foi inicializado."
            }
            return operacoesSyncLocal // Retorna o repositório da fila de operações de sincronização.
        }

    /**
     * Disponibiliza o repositório de conflitos.
     */
    val repositorioConflitosSync: SyncConflictRepository
        get() {
            check(inicializado) {
                "PersistenciaGrafo ainda não foi inicializado."
            }
            return conflitosSyncLocal // Retorna o repositório de conflitos de sincronização.
        }

    /**
     * Disponibiliza o repositório de histórico dos atendimentos.
     */
    val repositorioHistoricoLocal: HistoricoRepository
        get() {
            check(inicializado) {
                "PersistenciaGrafo ainda não foi inicializado."
            }
            return historicoLocal
        }

    /** Disponibiliza o repositório de evidências. */
    val repositorioEvidenciasSync: EvidenciaSyncRepository
        get() {
            check(inicializado) { "PersistenciaGrafo ainda não foi inicializado." }
            return evidenciasSyncLocal
        }

    /** Vincula o repositório à conta que abriu a tela do relatório. */
    fun criarRepositorioRelatorio(usuarioDonoId: Int): RelatorioRepositorio {
        check(inicializado) { "PersistenciaGrafo ainda não foi inicializado." }
        return fabricaRelatorioLocal(usuarioDonoId)
    }

    /**
     * Disponibiliza o armazenamento do cursor global.
     */
    val repositorioCursorGlobal: CursorGlobalDataStore
        get() {
            check(inicializado) {
                "PersistenciaGrafo ainda não foi inicializado."
            }
            return cursorGlobalLocal
        }
}
