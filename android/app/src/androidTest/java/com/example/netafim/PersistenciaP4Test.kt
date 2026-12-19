package com.example.netafim

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.example.netafim.core.modelo.AreaDoSetor
import com.example.netafim.core.modelo.AlteracaoDeAtendimento
import com.example.netafim.core.modelo.CategoriaDeProblema
import com.example.netafim.core.modelo.Cultura
import com.example.netafim.core.modelo.Distribuidor
import com.example.netafim.core.modelo.ItemDeAtendimento
import com.example.netafim.core.modelo.MotivoAtendimento
import com.example.netafim.core.modelo.Mudanca
import com.example.netafim.core.modelo.OrigemAtendimento
import com.example.netafim.core.modelo.ProblemaDaSolicitacao
import com.example.netafim.core.modelo.ResultadoDaAcao
import com.example.netafim.core.modelo.SituacaoDeSincronizacao
import com.example.netafim.core.modelo.StatusAtendimento
import com.example.netafim.core.modelo.SolicitacaoDeAbertura
import com.example.netafim.core.modelo.SubcategoriaDeProblema
import com.example.netafim.core.modelo.TipoVenda
import com.example.netafim.core.sincronizacao.CursorDoPull
import com.example.netafim.core.sincronizacao.CoordenadorDoCiclo
import com.example.netafim.core.sincronizacao.OperacaoDoPush
import com.example.netafim.core.sincronizacao.PaginaBruta
import com.example.netafim.core.sincronizacao.RespostaDaOperacao
import com.example.netafim.core.sincronizacao.ResultadoDaChamada
import com.example.netafim.core.sincronizacao.TransporteDeSincronizacao
import com.example.netafim.core.sincronizacao.ItemBruto
import com.example.netafim.core.sincronizacao.RegistroBruto
import com.example.netafim.data.local.AtendimentoEntity
import com.example.netafim.data.local.NetafimDatabase
import com.example.netafim.data.local.OrigemRegistro
import com.example.netafim.data.local.SyncStatus
import com.example.netafim.data.repository.AtendimentoRepository
import com.example.netafim.data.repository.SyncOperationRepository
import com.example.netafim.data.sync.SyncOperationEntity
import com.example.netafim.data.sync.SyncOperationStatus
import java.time.Instant
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PersistenciaP4Test {
    private lateinit var context: Context
    private lateinit var database: NetafimDatabase

    @Before
    fun configurar() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, NetafimDatabase::class.java)
            .allowMainThreadQueries()
            .build()
    }

    @After
    fun fechar() {
        database.close()
    }

    @Test
    fun filaMantemUuidTentativasFifoEIsolamento() = runBlocking {
        val fila = SyncOperationRepository(database)
        val idAtendimento = UUID.randomUUID().toString()
        val operacao = SyncOperationEntity(
            idOperacao = UUID.randomUUID().toString(),
            usuarioDonoId = 1,
            entidade = "atendimento",
            id = idAtendimento,
            tipo = "atualizar",
            versaoBase = 1,
            campos = """{"id_atendimento":"$idAtendimento"}""",
            feitoEm = "2026-12-01T10:00:00Z",
            estado = SyncOperationStatus.PENDENTE,
            idAtendimento = idAtendimento,
        )
        fila.registrarOperacao(operacao)
        fila.registrarOperacao(
            operacao.copy(
                idOperacao = UUID.randomUUID().toString(),
                entidade = "evidencia",
                id = "evidencia-1",
                tipo = "registrar",
            )
        )

        val pendentes = fila.pendentes(1)
        assertEquals(1, pendentes.size)
        assertEquals(operacao.idOperacao, pendentes.single().idOperacao.valor)
        assertEquals(operacao.campos, pendentes.single().payloadJson)

        fila.marcarEmProcessamento(1, pendentes.single().idOperacao)
        fila.devolverParaPendente(1, pendentes.single().idOperacao)
        val reencaminhada = fila.buscarOperacao(1, operacao.idOperacao)!!
        assertEquals(operacao.idOperacao, reencaminhada.idOperacao)
        assertEquals(1, reencaminhada.tentativas)
        assertEquals(SyncOperationStatus.PENDENTE, reencaminhada.estado)

        fila.marcarEmProcessamento(1, pendentes.single().idOperacao)
        fila.marcarErro(1, pendentes.single().idOperacao)
        assertTrue(fila.pendentes(1).isEmpty())
        assertEquals(SyncOperationStatus.ERRO, fila.buscarOperacao(1, operacao.idOperacao)!!.estado)
        assertTrue(fila.pendentes(2).isEmpty())
    }

    @Test
    fun pullConverteRegistroHistoricoEAplicaTombstonePelaPortaLocal() = runBlocking {
        val repository = AtendimentoRepository(database)
        val id = UUID.randomUUID().toString()
        val recebido = registro(id)

        repository.aplicarPaginaDoPull(
            usuarioDonoId = 1,
            itens = listOf(
                ItemBruto.Atualizado(recebido),
                ItemBruto.Removido(UUID.randomUUID().toString(), versao = 2, syncSeq = 101L),
            ),
        )

        val local = database.atendimentoDao().buscarPorId(1, id)!!
        assertEquals(recebido.json, local.dadosJson)
        assertEquals(4, local.versaoBase)
        assertEquals(100L, local.syncSeqServidor)
        assertEquals(OrigemRegistro.SERVIDOR, local.origemRegistro)
        assertEquals(SyncStatus.SINCRONIZADO, local.statusLocal)
        val historico = database.historicoDao().listarPorAtendimento(1, id).single()
        assertEquals(21L, historico.idHistorico)
        assertEquals("servidor", historico.origemEvento)
    }

    @Test
    fun pullInvalidoNaoGravaParteDaPagina() = runBlocking {
        val repository = AtendimentoRepository(database)
        val idValido = UUID.randomUUID().toString()
        val idInvalido = UUID.randomUUID().toString()

        val falha = runCatching {
            repository.aplicarPaginaDoPull(
                usuarioDonoId = 1,
                itens = listOf(
                    ItemBruto.Atualizado(registro(idValido)),
                    ItemBruto.Atualizado(
                        RegistroBruto(
                            json = "{",
                            idAtendimento = idInvalido,
                            versao = 1,
                            syncSeq = 102L,
                        )
                    ),
                ),
            )
        }

        assertTrue(falha.isFailure)
        assertNull(database.atendimentoDao().buscarPorId(1, idValido))
        assertTrue(database.historicoDao().listarPorAtendimento(1, idValido).isEmpty())
    }

    // Exercita o coordenador de produção com os adaptadores Room e uma resposta de transporte controlada.
    @Test
    fun coordenadorAplicaPushAntesDoPullEAvancaCursorAposPersistir() = runBlocking {
        val atendimentoId = UUID.randomUUID().toString()
        val idOperacao = UUID.randomUUID().toString()
        val recebido = registro(atendimentoId)
        val chamadas = mutableListOf<String>()
        var cursorAtual = 0L

        database.atendimentoDao().salvarLocalmente(
            AtendimentoEntity(
                usuarioDonoId = 1,
                idAtendimento = atendimentoId,
                dadosJson = """{"id_atendimento":"$atendimentoId","status":"aberto","data_abertura":"2026-12-01T10:00:00Z"}""",
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.PENDENTE_ENVIO,
                versaoBase = 0,
                dataCriacaoLocal = 1,
            )
        )
        database.syncOperationDao().inserir(
            SyncOperationEntity(
                idOperacao = idOperacao,
                usuarioDonoId = 1,
                entidade = "atendimento",
                id = atendimentoId,
                tipo = "criar",
                versaoBase = null,
                campos = """{"id_atendimento":"$atendimentoId"}""",
                feitoEm = "2026-12-01T10:00:00Z",
                estado = SyncOperationStatus.PENDENTE,
                idAtendimento = atendimentoId,
            )
        )

        val transporte = object : TransporteDeSincronizacao {
            override suspend fun enviarLote(
                operacoes: List<OperacaoDoPush>,
            ): ResultadoDaChamada<List<RespostaDaOperacao>> {
                chamadas += "push"
                return ResultadoDaChamada.Sucesso(
                    operacoes.map { RespostaDaOperacao.Criado(recebido) },
                )
            }

            override suspend fun buscarPagina(
                desde: Long,
                limite: Int,
            ): ResultadoDaChamada<PaginaBruta> {
                chamadas += "pull"
                assertEquals(0L, desde)
                return ResultadoDaChamada.Sucesso(
                    PaginaBruta(itens = emptyList(), cursor = 101L, temMais = false),
                )
            }
        }
        val cursor = object : CursorDoPull {
            override suspend fun obter(usuarioDonoId: Int): Long {
                assertEquals(1, usuarioDonoId)
                return cursorAtual
            }

            override suspend fun atualizar(usuarioDonoId: Int, cursor: Long) {
                assertEquals(1, usuarioDonoId)
                cursorAtual = maxOf(cursorAtual, cursor)
            }

            override suspend fun reiniciar(usuarioDonoId: Int) {
                assertEquals(1, usuarioDonoId)
                cursorAtual = 0L
            }
        }
        val fila = SyncOperationRepository(database)
        val aplicacao = AtendimentoRepository(database)
        val coordenador = CoordenadorDoCiclo(
            transporte = transporte,
            fila = fila,
            aplicacao = aplicacao,
            cursor = cursor,
            usuarioAtual = { 1 },
        )

        val resultado = coordenador.sincronizar()

        assertTrue(resultado is com.example.netafim.core.modelo.ResultadoDoCiclo.Concluido)
        assertEquals(listOf("push", "pull"), chamadas)
        val atendimento = database.atendimentoDao().buscarPorId(1, atendimentoId)!!
        assertEquals(recebido.json, atendimento.dadosJson)
        assertEquals(SyncStatus.SINCRONIZADO, atendimento.statusLocal)
        assertEquals(4, atendimento.versaoBase)
        assertNull(database.syncOperationDao().buscarPorId(1, idOperacao))
        assertEquals(101L, cursorAtual)
    }

    // Exercita o coordenador de produção com os adaptadores Room e uma resposta de transporte controlada.
    @Test
    fun coordenadorIgnoraRespostaObsoletaEContinuaCiclo() = runBlocking {
        val atendimentoId = UUID.randomUUID().toString()
        val idOperacao = UUID.randomUUID().toString()
        val recebido = registro(atendimentoId)
        val chamadas = mutableListOf<String>()
        var cursorAtual = 0L

        database.atendimentoDao().salvarLocalmente(
            AtendimentoEntity(
                usuarioDonoId = 1,
                idAtendimento = atendimentoId,
                dadosJson = """{"id_atendimento":"$atendimentoId","status":"aberto","data_abertura":"2026-12-01T10:00:00Z"}""",
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.PENDENTE_ENVIO,
                versaoBase = 0,
                dataCriacaoLocal = 1,
            )
        )

        database.syncOperationDao().inserir(
            SyncOperationEntity(
                idOperacao = idOperacao,
                usuarioDonoId = 1,
                entidade = "atendimento",
                id = atendimentoId,
                tipo = "criar",
                versaoBase = null,
                campos = """{"id_atendimento":"$atendimentoId"}""",
                feitoEm = "2026-12-01T10:00:00Z",
                estado = SyncOperationStatus.PENDENTE,
                idAtendimento = atendimentoId,
            )
        )

        val transporte = object : TransporteDeSincronizacao {
            override suspend fun enviarLote(
                operacoes: List<OperacaoDoPush>,
            ): ResultadoDaChamada<List<RespostaDaOperacao>> {
                chamadas += "push"

                assertEquals(1, operacoes.size)

                // Simula a operação deixando de estar em processamento
                // antes da chegada da resposta do servidor.
                val atualizadas = database.syncOperationDao().atualizarEstadoSeAtual(
                    usuarioDonoId = 1,
                    idOperacao = idOperacao,
                    estadoAtual = SyncOperationStatus.EM_PROCESSAMENTO,
                    novoEstado = SyncOperationStatus.ERRO,
                )
                assertEquals(1, atualizadas)

                return ResultadoDaChamada.Sucesso(
                    listOf(RespostaDaOperacao.Criado(recebido)),
                )
            }

            override suspend fun buscarPagina(
                desde: Long,
                limite: Int,
            ): ResultadoDaChamada<PaginaBruta> {
                chamadas += "pull"
                assertEquals(0L, desde)

                return ResultadoDaChamada.Sucesso(
                    PaginaBruta(
                        itens = emptyList(),
                        cursor = 101L,
                        temMais = false,
                    ),
                )
            }
        }

        val cursor = object : CursorDoPull {
            override suspend fun obter(usuarioDonoId: Int): Long {
                assertEquals(1, usuarioDonoId)
                return cursorAtual
            }

            override suspend fun atualizar(usuarioDonoId: Int, cursor: Long) {
                assertEquals(1, usuarioDonoId)
                cursorAtual = maxOf(cursorAtual, cursor)
            }

            override suspend fun reiniciar(usuarioDonoId: Int) {
                assertEquals(1, usuarioDonoId)
                cursorAtual = 0L
            }
        }

        val fila = SyncOperationRepository(database)
        val aplicacao = AtendimentoRepository(database)

        val coordenador = CoordenadorDoCiclo(
            transporte = transporte,
            fila = fila,
            aplicacao = aplicacao,
            cursor = cursor,
            usuarioAtual = { 1 },
        )

        val resultado = coordenador.sincronizar()

        assertTrue(resultado is com.example.netafim.core.modelo.ResultadoDoCiclo.Concluido)
        assertEquals(listOf("push", "pull"), chamadas)

        val operacaoSalva = database.syncOperationDao().buscarPorId(1, idOperacao)
        assertEquals(SyncOperationStatus.ERRO, operacaoSalva?.estado)

        val atendimentoSalvo = database.atendimentoDao().buscarPorId(1, atendimentoId)
        assertEquals(SyncStatus.PENDENTE_ENVIO, atendimentoSalvo?.statusLocal)
        assertEquals(
            """{"id_atendimento":"$atendimentoId","status":"aberto","data_abertura":"2026-12-01T10:00:00Z"}""",
            atendimentoSalvo?.dadosJson,
        )

        assertEquals(101L, cursorAtual)
    }

    @Test
    fun catalogosEAtendimentoNovoFicamDisponiveisOfflineESaoIsolados() = runBlocking {
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )
        repository.atualizarCatalogoCulturas(listOf(Cultura(3, "Soja")))
        repository.atualizarCatalogoDistribuidores(
            listOf(
                Distribuidor(10, "Ativo") to true,
                Distribuidor(11, "Inativo") to false,
            )
        )
        assertEquals(listOf(Cultura(3, "Soja")), repository.observarCulturas().first())
        assertEquals(listOf(Distribuidor(10, "Ativo")), repository.observarDistribuidores().first())

        val id = UUID.randomUUID().toString()
        val resultado = repository.abrirAtendimento(
            SolicitacaoDeAbertura(
                id = id,
                origem = OrigemAtendimento.NETAFIM,
                motivo = MotivoAtendimento.DUVIDAS,
                idCliente = null,
                idDistribuidorOrigem = null,
                nomeProdutor = "Produtor",
                nomeFazenda = "",
                cidade = "Jaú",
                areaSetor = AreaDoSetor.COMERCIAL,
                contato = "14999990000",
                tipoVenda = TipoVenda.VENDA_REGULAR,
                culturas = setOf(3),
                abertoEm = Instant.parse("2026-12-01T13:00:00Z"),
                descricao = "Preciso esclarecer uma dúvida.",
            )
        )
        assertEquals(ResultadoDaAcao.Sucesso, resultado)
        assertEquals(ResultadoDaAcao.Sucesso, repository.abrirAtendimento(
            SolicitacaoDeAbertura(
                id = id,
                origem = OrigemAtendimento.NETAFIM,
                motivo = MotivoAtendimento.DUVIDAS,
                idCliente = null,
                idDistribuidorOrigem = null,
                nomeProdutor = "Produtor",
                nomeFazenda = "",
                cidade = "Jaú",
                areaSetor = AreaDoSetor.COMERCIAL,
                contato = "14999990000",
                tipoVenda = TipoVenda.VENDA_REGULAR,
                culturas = setOf(3),
                abertoEm = Instant.parse("2026-12-01T13:00:00Z"),
                descricao = "Preciso esclarecer uma dúvida.",
            )
        ))
        val item = repository.observarAtendimento(id).first()!!.item
        assertEquals(SituacaoDeSincronizacao.PENDENTE_DE_ENVIO, item.sincronizacao)
        assertEquals(StatusAtendimento.ABERTO, item.status)
        assertEquals(1, database.syncOperationDao().contarOperacoesDeAtendimentoDoUsuario(1))

        val outroUsuario = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 2 },
            usuarioDonoIdFlow = flowOf(2),
        )
        assertNull(outroUsuario.observarAtendimento(id).first())
        assertFalse(item.id.isBlank())
    }

    @Test
    fun edicaoDeRegistroRecebidoAtualizaAtendimentoEFilaNaMesmaAcao() = runBlocking {
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )
        val id = UUID.randomUUID().toString()
        repository.aplicarPaginaDoPull(1, listOf(ItemBruto.Atualizado(registro(id))))

        assertEquals(
            ResultadoDaAcao.Sucesso,
            repository.alterarAtendimento(
                id,
                AlteracaoDeAtendimento(idTecnicoResponsavel = Mudanca.Definir(55)),
            )
        )
        val atendimento = database.atendimentoDao().buscarPorId(1, id)!!
        assertEquals(SyncStatus.PENDENTE_ENVIO, atendimento.statusLocal)
        val operacao = database.syncOperationDao().listarDoAtendimento(1, id).single()
        assertEquals("atualizar", operacao.tipo)
        assertEquals(4, operacao.versaoBase)
        assertTrue(operacao.campos.contains("id_tecnico_responsavel"))
    }

    @Test
    fun completarTipoDeVendaReativaCriacaoExistenteSemDuplicarOuCruzarUsuarios() = runBlocking {
        val id = UUID.randomUUID().toString()
        val idOperacao = UUID.randomUUID().toString()
        val idOperacaoOutroUsuario = UUID.randomUUID().toString()
        criarCriacaoSemTipoVenda(1, id, idOperacao)
        criarCriacaoSemTipoVenda(2, id, idOperacaoOutroUsuario)

        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )
        assertEquals(ResultadoDaAcao.Sucesso, repository.completarTipoDeVenda(id, TipoVenda.PROJETO))

        val atendimento = database.atendimentoDao().buscarPorId(1, id)!!
        assertEquals(SyncStatus.PENDENTE_ENVIO, atendimento.statusLocal)
        assertTrue(atendimento.dadosJson.contains("\"tipo_venda\":\"projeto\""))

        val operacao = database.syncOperationDao().buscarPorId(1, idOperacao)!!
        assertEquals(idOperacao, operacao.idOperacao)
        assertEquals(SyncOperationStatus.PENDENTE, operacao.estado)
        assertEquals(4, operacao.tentativas)
        assertTrue(operacao.campos.contains("\"tipo_venda\":\"projeto\""))
        assertEquals(1, database.syncOperationDao().contarOperacoesDoAtendimento(1, id))

        val atendimentoDoOutroUsuario = database.atendimentoDao().buscarPorId(2, id)!!
        val operacaoDoOutroUsuario =
            database.syncOperationDao().buscarPorId(2, idOperacaoOutroUsuario)!!
        assertEquals(SyncStatus.ERRO, atendimentoDoOutroUsuario.statusLocal)
        assertFalse(atendimentoDoOutroUsuario.dadosJson.contains("tipo_venda"))
        assertEquals(SyncOperationStatus.REJEITADA, operacaoDoOutroUsuario.estado)
        assertFalse(operacaoDoOutroUsuario.campos.contains("tipo_venda"))
    }

    @Test
    fun completarTipoDeVendaNaoReativaRejeicaoDeOutroCampo() = runBlocking {
        val id = UUID.randomUUID().toString()
        val idOperacao = UUID.randomUUID().toString()
        criarCriacaoSemTipoVenda(
            usuarioDonoId = 1,
            idAtendimento = id,
            idOperacao = idOperacao,
            detalhesErroJson = """{"contato_solicitante":"Informe um contato."}""",
        )
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )

        val resultado = repository.completarTipoDeVenda(id, TipoVenda.VENDA_REGULAR)

        assertTrue(resultado is ResultadoDaAcao.RegraRecusada)
        assertEquals(SyncStatus.ERRO, database.atendimentoDao().buscarPorId(1, id)!!.statusLocal)
        assertEquals(SyncOperationStatus.REJEITADA, database.syncOperationDao().buscarPorId(1, idOperacao)!!.estado)
        assertEquals(1, database.syncOperationDao().contarOperacoesDoAtendimento(1, id))
    }

    @Test
    fun completarTipoDeVendaReverteAtendimentoSeAtualizacaoDaFilaFalhar() = runBlocking {
        val id = UUID.randomUUID().toString()
        val idOperacao = UUID.randomUUID().toString()
        criarCriacaoSemTipoVenda(1, id, idOperacao)
        database.openHelper.writableDatabase.execSQL(
            """
            CREATE TRIGGER falhar_reativacao_tipo_venda
            BEFORE UPDATE OF campos ON OPERACAO_SYNC
            BEGIN
                SELECT RAISE(ABORT, 'Falha simulada ao reativar operação');
            END
            """.trimIndent(),
        )
        val atendimentoAntes = database.atendimentoDao().buscarPorId(1, id)!!
        val payloadAntes = database.syncOperationDao().buscarPorId(1, idOperacao)!!.campos
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )

        val falha = runCatching {
            repository.completarTipoDeVenda(id, TipoVenda.PROJETO)
        }

        assertTrue(falha.isFailure)
        assertEquals(
            atendimentoAntes.dadosJson,
            database.atendimentoDao().buscarPorId(1, id)!!.dadosJson,
        )
        assertEquals(SyncStatus.ERRO, database.atendimentoDao().buscarPorId(1, id)!!.statusLocal)
        assertEquals(payloadAntes, database.syncOperationDao().buscarPorId(1, idOperacao)!!.campos)
        assertEquals(
            SyncOperationStatus.REJEITADA,
            database.syncOperationDao().buscarPorId(1, idOperacao)!!.estado,
        )
    }

    @Test
    fun completarDescricaoEProblemasReativaOperacaoOriginalEmUmaTransacao() = runBlocking {
        val id = UUID.randomUUID().toString()
        val idOperacao = UUID.randomUUID().toString()
        val payloadOriginal = """{"id_atendimento":"$id","motivo":"digital_farming","tipo_venda":"projeto"}"""
        database.atendimentoDao().salvarLocalmente(
            AtendimentoEntity(
                usuarioDonoId = 1,
                idAtendimento = id,
                dadosJson = """{"id_atendimento":"$id","motivo":"digital_farming"}""",
                origemRegistro = OrigemRegistro.LOCAL,
                // A migração muda apenas o estado da operação; o snapshot pode continuar pendente.
                statusLocal = SyncStatus.PENDENTE_ENVIO,
                versaoBase = 0,
                dataCriacaoLocal = 1_795_000_000_000L,
            )
        )
        database.syncOperationDao().inserir(
            SyncOperationEntity(
                idOperacao = idOperacao,
                usuarioDonoId = 1,
                entidade = "atendimento",
                id = id,
                tipo = "criar",
                versaoBase = null,
                campos = payloadOriginal,
                feitoEm = "2026-12-01T10:00:00Z",
                tentativas = 3,
                estado = SyncOperationStatus.ERRO,
                idAtendimento = null,
                codigoErro = "abertura_incompativel",
                mensagemErro = "Abertura incompatível com o contrato atual: descricao_problema, problemas",
                detalhesErroJson = """{"descricao_problema":"Obrigatório.","problemas":"Obrigatório."}""",
                dataUltimoErro = 1_795_000_000_000L,
            )
        )
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )
        repository.atualizarCatalogoProblemas(
            listOf(
                CategoriaDeProblema(
                    id = 12,
                    nome = "Sistema hidráulico",
                    aplicavelA = MotivoAtendimento.DIGITAL_FARMING,
                    subcategorias = listOf(SubcategoriaDeProblema(34, "Falha de conectividade")),
                ),
            ),
        )

        val dadosParaCorrecao = repository.observarAberturaParaCorrecao(id).first()
        assertEquals(MotivoAtendimento.DIGITAL_FARMING, dadosParaCorrecao?.motivo)
        assertEquals("", dadosParaCorrecao?.descricao)
        assertTrue(dadosParaCorrecao?.diagnostico?.contains("problemas") == true)

        val resultado = repository.completarDescricaoEProblemasDaAbertura(
            id = id,
            descricao = "Falha de conectividade",
            problemas = listOf(ProblemaDaSolicitacao(idCategoria = 12, idSubcategoria = 34)),
        )

        assertEquals(ResultadoDaAcao.Sucesso, resultado)
        val operacao = database.syncOperationDao().buscarPorId(1, idOperacao)!!
        assertEquals(idOperacao, operacao.idOperacao)
        assertEquals(id, operacao.id)
        assertEquals(null, operacao.idAtendimento)
        assertEquals(SyncOperationStatus.PENDENTE, operacao.estado)
        assertEquals(3, operacao.tentativas)
        assertEquals(null, operacao.codigoErro)
        assertEquals(null, operacao.mensagemErro)
        assertEquals(null, operacao.detalhesErroJson)
        assertEquals(null, operacao.httpStatus)
        assertEquals(null, operacao.dataUltimoErro)
        val payloadCorrigido = org.json.JSONObject(operacao.campos)
        assertEquals("Falha de conectividade", payloadCorrigido.getString("descricao_problema"))
        assertEquals(12, payloadCorrigido.getJSONArray("problemas").getJSONObject(0).getInt("id_categoria"))
        assertEquals(34, payloadCorrigido.getJSONArray("problemas").getJSONObject(0).getInt("id_subcategoria"))
        assertEquals("projeto", payloadCorrigido.getString("tipo_venda"))
        assertEquals(1, database.syncOperationDao().contarOperacoesDoAtendimento(1, id))

        val atendimento = database.atendimentoDao().buscarPorId(1, id)!!
        assertEquals(SyncStatus.PENDENTE_ENVIO, atendimento.statusLocal)
        val snapshot = org.json.JSONObject(atendimento.dadosJson)
        assertEquals("Falha de conectividade", snapshot.getString("descricao_problema"))
        assertEquals(12, snapshot.getJSONArray("problemas").getJSONObject(0).getInt("id_categoria"))
    }

    @Test
    fun completarDescricaoNaoReativaErroDeOutroTipo() = runBlocking {
        val id = UUID.randomUUID().toString()
        val idOperacao = UUID.randomUUID().toString()
        criarCriacaoSemTipoVenda(
            usuarioDonoId = 1,
            idAtendimento = id,
            idOperacao = idOperacao,
            detalhesErroJson = """{"tipo_venda":"Informe o tipo de venda."}""",
        )
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )

        val resultado = repository.completarDescricaoEProblemasDaAbertura(
            id = id,
            descricao = "Descrição",
        )

        assertTrue(resultado is ResultadoDaAcao.RegraRecusada)
        assertEquals(SyncOperationStatus.REJEITADA, database.syncOperationDao().buscarPorId(1, idOperacao)!!.estado)
        assertEquals(1, database.syncOperationDao().contarOperacoesDoAtendimento(1, id))
    }

    @Test
    fun completarDescricaoNaoReativaErroSemClassificacaoDeAberturaIncompativel() = runBlocking {
        val id = UUID.randomUUID().toString()
        val idOperacao = UUID.randomUUID().toString()
        val diagnostico = """{"descricao_problema":"Informe a descrição."}"""
        criarCriacaoSemTipoVenda(
            usuarioDonoId = 1,
            idAtendimento = id,
            idOperacao = idOperacao,
            detalhesErroJson = diagnostico,
            estado = SyncOperationStatus.ERRO,
            codigoErro = "falha_local",
        )
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )

        val resultado = repository.completarDescricaoEProblemasDaAbertura(
            id = id,
            descricao = "Descrição corrigida",
        )

        val operacao = database.syncOperationDao().buscarPorId(1, idOperacao)!!
        assertTrue(resultado is ResultadoDaAcao.RegraRecusada)
        assertEquals(SyncOperationStatus.ERRO, operacao.estado)
        assertEquals("falha_local", operacao.codigoErro)
        assertEquals(diagnostico, operacao.detalhesErroJson)
        assertEquals(4, operacao.tentativas)
    }

    @Test
    fun payloadDeAberturaUsaCamposDoContratoAtual() = runBlocking {
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )
        repository.atualizarCatalogoCulturas(listOf(Cultura(3, "Soja")))
        repository.atualizarCatalogoProblemas(
            listOf(
                CategoriaDeProblema(
                    id = 12,
                    nome = "Sistema hidráulico",
                    aplicavelA = MotivoAtendimento.POS_VENDA,
                    subcategorias = listOf(SubcategoriaDeProblema(34, "Vazamento")),
                ),
            ),
        )
        val id = UUID.randomUUID().toString()

        assertEquals(
            ResultadoDaAcao.Sucesso,
            repository.abrirAtendimento(
                SolicitacaoDeAbertura(
                    id = id,
                    origem = OrigemAtendimento.NETAFIM,
                    motivo = MotivoAtendimento.POS_VENDA,
                    idCliente = null,
                    idDistribuidorOrigem = null,
                    nomeProdutor = "Produtor",
                    nomeFazenda = "",
                    cidade = "Jaú",
                    areaSetor = AreaDoSetor.COMERCIAL,
                    contato = "14999990000",
                    tipoVenda = TipoVenda.VENDA_REGULAR,
                    culturas = setOf(3),
                    abertoEm = Instant.parse("2026-12-01T13:00:00Z"),
                    descricao = "Vazamento no sistema",
                    problemas = listOf(ProblemaDaSolicitacao(12, 34)),
                )
            ),
        )

        val payload = org.json.JSONObject(database.syncOperationDao().listarDoAtendimento(1, id).single().campos)
        assertEquals("Vazamento no sistema", payload.getString("descricao_problema"))
        assertEquals(12, payload.getJSONArray("problemas").getJSONObject(0).getInt("id_categoria"))
        assertEquals(34, payload.getJSONArray("problemas").getJSONObject(0).getInt("id_subcategoria"))
        assertFalse(payload.has("descricao"))
        assertFalse(payload.has("numero_projeto_br"))
    }

    @Test
    fun aberturaRejeitaCategoriaDesconhecidaESubcategoriaDeOutraCategoria() = runBlocking {
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )
        repository.atualizarCatalogoCulturas(listOf(Cultura(3, "Soja")))
        repository.atualizarCatalogoProblemas(
            listOf(
                CategoriaDeProblema(
                    id = 12,
                    nome = "Sistema hidráulico",
                    aplicavelA = MotivoAtendimento.POS_VENDA,
                    subcategorias = listOf(SubcategoriaDeProblema(34, "Vazamento")),
                ),
            ),
        )

        suspend fun abrir(id: String, problema: ProblemaDaSolicitacao) = repository.abrirAtendimento(
            SolicitacaoDeAbertura(
                id = id,
                origem = OrigemAtendimento.NETAFIM,
                motivo = MotivoAtendimento.POS_VENDA,
                idCliente = null,
                idDistribuidorOrigem = null,
                nomeProdutor = "Produtor",
                nomeFazenda = "",
                cidade = "Jaú",
                areaSetor = AreaDoSetor.COMERCIAL,
                contato = "14999990000",
                tipoVenda = TipoVenda.VENDA_REGULAR,
                culturas = setOf(3),
                abertoEm = Instant.parse("2026-12-01T13:00:00Z"),
                descricao = "Vazamento no sistema",
                problemas = listOf(problema),
            ),
        )

        val idCategoriaDesconhecida = UUID.randomUUID().toString()
        val idSubcategoriaDeOutraCategoria = UUID.randomUUID().toString()
        val categoriaDesconhecida = abrir(idCategoriaDesconhecida, ProblemaDaSolicitacao(99, null))
        val subcategoriaDeOutraCategoria = abrir(
            idSubcategoriaDeOutraCategoria,
            ProblemaDaSolicitacao(12, 99),
        )

        assertTrue(categoriaDesconhecida is ResultadoDaAcao.DadosInvalidos)
        assertTrue(subcategoriaDeOutraCategoria is ResultadoDaAcao.DadosInvalidos)
        assertNull(database.atendimentoDao().buscarPorId(1, idCategoriaDesconhecida))
        assertNull(database.atendimentoDao().buscarPorId(1, idSubcategoriaDeOutraCategoria))
        assertEquals(0, database.syncOperationDao().contarOperacoesDeAtendimentoDoUsuario(1))
    }

    @Test
    fun aberturaValidaDescricaoObrigatoriaEMapeiaNecessidadePeloMotivo() = runBlocking {
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )
        repository.atualizarCatalogoCulturas(listOf(Cultura(3, "Soja")))
        val idSemDescricao = UUID.randomUUID().toString()
        val base = SolicitacaoDeAbertura(
            id = idSemDescricao,
            origem = OrigemAtendimento.NETAFIM,
            motivo = MotivoAtendimento.DUVIDAS,
            idCliente = null,
            idDistribuidorOrigem = null,
            nomeProdutor = "Produtor",
            nomeFazenda = "",
            cidade = "Jaú",
            areaSetor = AreaDoSetor.COMERCIAL,
            contato = "14999990000",
            tipoVenda = TipoVenda.VENDA_REGULAR,
            culturas = setOf(3),
            abertoEm = Instant.parse("2026-12-01T13:00:00Z"),
        )
        assertTrue(repository.abrirAtendimento(base) is ResultadoDaAcao.DadosInvalidos)
        assertNull(database.atendimentoDao().buscarPorId(1, base.id))

        val idTreinamento = UUID.randomUUID().toString()
        val treinamento = repository.abrirAtendimento(
            base.copy(
                id = idTreinamento,
                motivo = MotivoAtendimento.TREINAMENTO,
                descricao = "Treinamento de manutenção preventiva do sistema de irrigação",
            ),
        )
        assertEquals(ResultadoDaAcao.Sucesso, treinamento)
        val payload = org.json.JSONObject(database.syncOperationDao().listarDoAtendimento(1, idTreinamento).single().campos)
        assertEquals("Treinamento de manutenção preventiva do sistema de irrigação", payload.getString("necessidade"))
        assertFalse(payload.has("descricao_problema"))
        assertFalse(payload.has("problemas"))
    }

    @Test
    fun aberturaUsaOMesmoUsuarioNoRegistroLocalESnapshot() = runBlocking {
        var leiturasDoUsuario = 0
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { if (leiturasDoUsuario++ == 0) 1 else 2 },
            usuarioDonoIdFlow = flowOf(1),
        )
        repository.atualizarCatalogoCulturas(listOf(Cultura(3, "Soja")))
        val id = UUID.randomUUID().toString()

        val resultado = repository.abrirAtendimento(
            SolicitacaoDeAbertura(
                id = id,
                origem = OrigemAtendimento.NETAFIM,
                motivo = MotivoAtendimento.DUVIDAS,
                idCliente = null,
                idDistribuidorOrigem = null,
                nomeProdutor = "Produtor",
                nomeFazenda = "",
                cidade = "Jaú",
                areaSetor = AreaDoSetor.COMERCIAL,
                contato = "14999990000",
                tipoVenda = TipoVenda.VENDA_REGULAR,
                culturas = setOf(3),
                abertoEm = Instant.parse("2026-12-01T13:00:00Z"),
                descricao = "Preciso esclarecer uma dúvida.",
            ),
        )

        val atendimento = database.atendimentoDao().buscarPorId(1, id)!!
        assertEquals(ResultadoDaAcao.Sucesso, resultado)
        assertEquals(1, leiturasDoUsuario)
        assertEquals(1, org.json.JSONObject(atendimento.dadosJson).getInt("id_solicitante"))
    }


    @Test
    // Testa se o campo data_abertura é preservado no payload mesmo que seja diferente do horário atual.
    fun payloadDeAberturaPreservaDataOriginal() = runBlocking {
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )
        repository.atualizarCatalogoCulturas(listOf(Cultura(3, "Soja")))

        val dataOriginal = Instant.parse("2026-12-01T13:00:00Z")
        val id = UUID.randomUUID().toString()

        assertEquals(
            ResultadoDaAcao.Sucesso,
            repository.abrirAtendimento(
                SolicitacaoDeAbertura(
                    id = id,
                    origem = OrigemAtendimento.NETAFIM,
                    motivo = MotivoAtendimento.DUVIDAS,
                    idCliente = null,
                    idDistribuidorOrigem = null,
                    nomeProdutor = "Produtor",
                    nomeFazenda = "",
                    cidade = "Jaú",
                    areaSetor = AreaDoSetor.COMERCIAL,
                    contato = "14999990000",
                    tipoVenda = TipoVenda.VENDA_REGULAR,
                    culturas = setOf(3),
                    abertoEm = dataOriginal,
                    descricao = "Preciso esclarecer uma dúvida.",
                )
            ),
        )

        val operacaoOriginal = database.syncOperationDao().listarDoAtendimento(1, id).single()
        val payload = org.json.JSONObject(
            operacaoOriginal.campos
        )

        assertEquals(dataOriginal.toString(), payload.getString("data_abertura"))
        assertEquals(
            dataOriginal.toString(),
            org.json.JSONObject(database.atendimentoDao().buscarPorId(1, id)!!.dadosJson)
                .getString("data_abertura"),
        )

        val fila = SyncOperationRepository(database)
        val primeiraTentativa = fila.pendentes(1).single()
        fila.marcarEmProcessamento(1, primeiraTentativa.idOperacao)
        fila.devolverParaPendente(1, primeiraTentativa.idOperacao)
        val retry = fila.pendentes(1).single()
        assertEquals(primeiraTentativa.idOperacao, retry.idOperacao)
        assertEquals(primeiraTentativa.payloadJson, retry.payloadJson)
        assertEquals(dataOriginal.toString(), org.json.JSONObject(retry.payloadJson).getString("data_abertura"))
    }

    @Test
    // Testa se o campo numero_projeto_br é opcional.
    fun payloadDeAberturaIncluiNumeroProjetoBrQuandoVendaEhProjeto() = runBlocking {
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )
        repository.atualizarCatalogoCulturas(listOf(Cultura(3, "Soja")))

        val id = UUID.randomUUID().toString()

        assertEquals(
            ResultadoDaAcao.Sucesso,
            repository.abrirAtendimento(
                SolicitacaoDeAbertura(
                    id = id,
                    origem = OrigemAtendimento.NETAFIM,
                    motivo = MotivoAtendimento.DUVIDAS,
                    idCliente = null,
                    idDistribuidorOrigem = null,
                    nomeProdutor = "Produtor",
                    nomeFazenda = "",
                    cidade = "Jaú",
                    areaSetor = AreaDoSetor.COMERCIAL,
                    contato = "14999990000",
                    tipoVenda = TipoVenda.PROJETO,
                    culturas = setOf(3),
                    abertoEm = Instant.parse("2026-12-01T13:00:00Z"),
                    descricao = "Preciso esclarecer uma dúvida.",
                    numeroProjetoBr = "BR-12345",
                )
            ),
        )

        val payload = org.json.JSONObject(
            database.syncOperationDao()
                .listarDoAtendimento(1, id).single().campos
        )

        assertEquals("BR-12345", payload.getString("numero_projeto_br"))
    }

    @Test
    // Testa quando o campo numero_projeto_br não é informado e o tipo de venda é projeto.
    fun payloadDeAberturaOmiteNumeroProjetoBrQuandoNaoInformado() = runBlocking {
        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )
        repository.atualizarCatalogoCulturas(listOf(Cultura(3, "Soja")))

        val id = UUID.randomUUID().toString()

        assertEquals(
            ResultadoDaAcao.Sucesso,
            repository.abrirAtendimento(
                SolicitacaoDeAbertura(
                    id = id,
                    origem = OrigemAtendimento.NETAFIM,
                    motivo = MotivoAtendimento.DUVIDAS,
                    idCliente = null,
                    idDistribuidorOrigem = null,
                    nomeProdutor = "Produtor",
                    nomeFazenda = "",
                    cidade = "Jaú",
                    areaSetor = AreaDoSetor.COMERCIAL,
                    contato = "14999990000",
                    tipoVenda = TipoVenda.PROJETO,
                    culturas = setOf(3),
                    abertoEm = Instant.parse("2026-12-01T13:00:00Z"),
                    descricao = "Preciso esclarecer uma dúvida.",
                )
            ),
        )

        val payload = org.json.JSONObject(
            database.syncOperationDao()
                .listarDoAtendimento(1, id).single().campos
        )

        assertFalse(payload.has("numero_projeto_br"))
    }

    @Test
    fun observarCatalogoDeProblemasFiltraPorMotivoEPorCategoriaPreservandoOrdem() = runBlocking {
        val repository = AtendimentoRepository(database)
        val categoriaPosVendaComSub = CategoriaDeProblema(
            id = 10,
            nome = "Bombeamento",
            aplicavelA = MotivoAtendimento.POS_VENDA,
            subcategorias = listOf(
                SubcategoriaDeProblema(102, "Vazamento"),
                SubcategoriaDeProblema(101, "Sucção"),
            ),
        )
        val categoriaPosVendaSemSub = CategoriaDeProblema(
            id = 11,
            nome = "Avaliação de sistema",
            aplicavelA = MotivoAtendimento.POS_VENDA,
            subcategorias = emptyList(),
        )
        val categoriaDigital = CategoriaDeProblema(
            id = 20,
            nome = "Controlador",
            aplicavelA = MotivoAtendimento.DIGITAL_FARMING,
            subcategorias = listOf(SubcategoriaDeProblema(201, "Sem sinal")),
        )

        repository.atualizarCatalogoProblemas(
            listOf(categoriaPosVendaComSub, categoriaPosVendaSemSub, categoriaDigital),
        )

        assertEquals(
            listOf(categoriaPosVendaComSub, categoriaPosVendaSemSub),
            repository.observarCategoriasDeProblema(MotivoAtendimento.POS_VENDA).first(),
        )
        assertEquals(
            listOf(categoriaDigital),
            repository.observarCategoriasDeProblema(MotivoAtendimento.DIGITAL_FARMING).first(),
        )
        assertTrue(repository.observarCategoriasDeProblema(MotivoAtendimento.DUVIDAS).first().isEmpty())
        assertEquals(
            categoriaPosVendaComSub.subcategorias,
            repository.observarSubcategoriasDaCategoria(10).first(),
        )
        assertTrue(repository.observarSubcategoriasDaCategoria(11).first().isEmpty())
    }

    @Test
    // Atualizar o catálogo com uma lista vazia não deve apagar categorias e subcategorias existentes.
    fun atualizarCatalogoComListaVaziaPreservaCategoriasESubcategorias() = runBlocking {
        val repository = AtendimentoRepository(database)

        val categoria = CategoriaDeProblema(
            id = 10,
            nome = "Bombeamento",
            aplicavelA = MotivoAtendimento.POS_VENDA,
            subcategorias = listOf(
                SubcategoriaDeProblema(101, "Sucção"),
                SubcategoriaDeProblema(102, "Vazamento"),
            ),
        )

        repository.atualizarCatalogoProblemas(listOf(categoria))

        repository.atualizarCatalogoProblemas(emptyList())

        assertEquals(
            listOf(categoria),
            repository.observarCategoriasDeProblema(
                MotivoAtendimento.POS_VENDA,
            ).first(),
        )

        assertEquals(
            categoria.subcategorias,
            repository.observarSubcategoriasDaCategoria(10).first(),
        )
    }

    @Test
    fun atualizarCatalogoComCategoriaInvalidaPreservaDadosAnteriores() = runBlocking {
        val repository = AtendimentoRepository(database)
        val categoria = CategoriaDeProblema(
            id = 10,
            nome = "Bombeamento",
            aplicavelA = MotivoAtendimento.POS_VENDA,
            subcategorias = listOf(SubcategoriaDeProblema(101, "Sucção")),
        )
        repository.atualizarCatalogoProblemas(listOf(categoria))

        val erro = runCatching {
            repository.atualizarCatalogoProblemas(listOf(categoria.copy(id = -1)))
        }

        assertTrue(erro.isFailure)
        assertEquals(listOf(categoria), repository.observarCategoriasDeProblema(MotivoAtendimento.POS_VENDA).first())
        assertEquals(categoria.subcategorias, repository.observarSubcategoriasDaCategoria(10).first())
    }

    // Impede reativar uma criação quando o diagnóstico também contém erros de outros campos.
    @Test
    fun completarTipoDeVendaNaoReativaDiagnosticoMisto() = runBlocking {
        val id = UUID.randomUUID().toString()
        val idOperacao = UUID.randomUUID().toString()
        val diagnosticoOriginal = """
        {
            "tipo_venda": "Informe o tipo de venda.",
            "descricao_problema": "Informe a descrição."
        }
    """.trimIndent()

        criarCriacaoSemTipoVenda(
            usuarioDonoId = 1,
            idAtendimento = id,
            idOperacao = idOperacao,
            detalhesErroJson = diagnosticoOriginal,
        )

        val payloadOriginal =
            database.syncOperationDao().buscarPorId(1, idOperacao)!!.campos

        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )

        val resultado = repository.completarTipoDeVenda(id, TipoVenda.PROJETO)

        assertTrue(resultado is ResultadoDaAcao.RegraRecusada)

        val atendimento = database.atendimentoDao().buscarPorId(1, id)!!
        val operacao = database.syncOperationDao().buscarPorId(1, idOperacao)!!

        assertEquals(SyncStatus.ERRO, atendimento.statusLocal)
        assertEquals(SyncOperationStatus.REJEITADA, operacao.estado)
        assertEquals(payloadOriginal, operacao.campos)
        assertEquals(diagnosticoOriginal, operacao.detalhesErroJson)
    }

    // Impede reativar uma criação quando o diagnóstico contém erro de tipo de venda não corrigido.
    @Test
    fun completarDescricaoNaoReativaDiagnosticoMisto() = runBlocking {
        val id = UUID.randomUUID().toString()
        val idOperacao = UUID.randomUUID().toString()
        val diagnosticoOriginal = """
        {
            "descricao_problema": "Informe a descrição.",
            "tipo_venda": "Informe o tipo de venda."
        }
    """.trimIndent()

        criarCriacaoSemTipoVenda(
            usuarioDonoId = 1,
            idAtendimento = id,
            idOperacao = idOperacao,
            detalhesErroJson = diagnosticoOriginal,
        )

        val payloadOriginal =
            database.syncOperationDao().buscarPorId(1, idOperacao)!!.campos

        val repository = AtendimentoRepository(
            banco = database,
            usuarioDonoIdAtual = { 1 },
            usuarioDonoIdFlow = flowOf(1),
        )

        val resultado = repository.completarDescricaoEProblemasDaAbertura(
            id = id,
            descricao = "Descrição corrigida",
        )

        assertTrue(resultado is ResultadoDaAcao.RegraRecusada)

        val atendimento = database.atendimentoDao().buscarPorId(1, id)!!
        val operacao = database.syncOperationDao().buscarPorId(1, idOperacao)!!

        assertEquals(SyncStatus.ERRO, atendimento.statusLocal)
        assertEquals(SyncOperationStatus.REJEITADA, operacao.estado)
        assertEquals(payloadOriginal, operacao.campos)
        assertEquals(diagnosticoOriginal, operacao.detalhesErroJson)
    }

    // Recria uma criação antiga que foi recusada porque ainda não tinha tipo_venda.
    private suspend fun criarCriacaoSemTipoVenda(
        usuarioDonoId: Int,
        idAtendimento: String,
        idOperacao: String,
        detalhesErroJson: String = """{"tipo_venda":"Informe o tipo de venda."}""",
        estado: String = SyncOperationStatus.REJEITADA,
        codigoErro: String? = null,
    ) {
        database.atendimentoDao().salvarLocalmente(
            AtendimentoEntity(
                usuarioDonoId = usuarioDonoId,
                idAtendimento = idAtendimento,
                dadosJson = """{"id_atendimento":"$idAtendimento","origem":"netafim","status":"aberto"}""",
                origemRegistro = OrigemRegistro.LOCAL,
                statusLocal = SyncStatus.ERRO,
                versaoBase = 0,
                dataCriacaoLocal = 1_795_000_000_000L,
            )
        )
        database.syncOperationDao().inserir(
            SyncOperationEntity(
                idOperacao = idOperacao,
                usuarioDonoId = usuarioDonoId,
                entidade = "atendimento",
                id = idAtendimento,
                tipo = "criar",
                versaoBase = null,
                campos = """{"id_atendimento":"$idAtendimento","origem":"netafim","motivo":"duvidas"}""",
                feitoEm = "2026-12-01T10:00:00Z",
                tentativas = 4,
                estado = estado,
                idAtendimento = idAtendimento,
                codigoErro = codigoErro,
                mensagemErro = "Informe o tipo de venda.",
                detalhesErroJson = detalhesErroJson,
                httpStatus = 400,
                dataUltimoErro = 1_795_000_000_000L,
            )
        )
    }
    private fun registro(id: String): RegistroBruto {
        val json = """
            {
              "id_atendimento": "$id",
              "numero_protocolo": "OS-1042",
              "origem": "netafim",
              "motivo": "duvidas",
              "status": "aberto",
              "data_abertura": "2026-12-01T10:00:00-03:00",
              "nome_produtor": "Produtor",
              "cidade": "Jaú",
              "area_setor": "comercial",
              "tipo_venda": "venda_regular",
              "culturas": [{"id_cultura": 3, "nome": "Soja"}],
              "historico": [{
                "id_historico": 21,
                "tipo_evento": "status_alterado",
                "origem_evento": "servidor",
                "valor_anterior": "aberto",
                "valor_novo": "agendado",
                "data_evento": "2026-12-01T11:00:00-03:00"
              }]
            }
        """.trimIndent()
        return RegistroBruto(json, id, versao = 4, syncSeq = 100L)
    }
}
