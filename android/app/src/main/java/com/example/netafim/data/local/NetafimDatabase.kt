package com.example.netafim.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import com.example.netafim.data.sync.SyncOperationDao
import com.example.netafim.data.sync.SyncOperationEntity
import com.example.netafim.data.sync.SyncOperationStatus
import com.example.netafim.data.sync.SyncConflictDao
import com.example.netafim.data.sync.SyncConflictEntity
import com.example.netafim.data.sync.ResultadoPushAplicadoDao
import com.example.netafim.data.sync.ResultadoPushAplicadoEntity
import org.json.JSONArray
import org.json.JSONObject

// Banco local dos atendimentos, das operações de sincronização, do histórico e dos metadados de evidência.
@Database(
    entities = [
        AtendimentoEntity::class,
        SyncOperationEntity::class,
        SyncConflictEntity::class,
        HistoricoEntity::class,
        EvidenciaSyncEntity::class,
        RelatorioLocalEntity::class,
        RelatorioEspecialistaLocalEntity::class,
        AssinaturaLocalEntity::class,
        AtendimentoTipoTreinamentoLocalEntity::class,
        ResultadoPushAplicadoEntity::class,
        CulturaLocalEntity::class,
        DistribuidorLocalEntity::class,
        CategoriaProblemaLocalEntity::class,
        SubcategoriaProblemaLocalEntity::class,
    ],
    version = 9,
    exportSchema = true
)
abstract class NetafimDatabase : RoomDatabase() {

    abstract fun atendimentoDao(): AtendimentoDao

    // DAO responsável pelas operações pendentes de sincronização.
    abstract fun syncOperationDao(): SyncOperationDao

    // DAO responsável por armazenar os conflitos de sincronização.
    abstract fun syncConflictDao(): SyncConflictDao

    // DAO responsável pelas operações de histórico dos atendimentos.
    abstract fun historicoDao(): HistoricoDao

    // DAO responsável pelo registro remoto e pelo upload separado das evidências.
    abstract fun evidenciaSyncDao(): EvidenciaSyncDao

    abstract fun relatorioLocalDao(): RelatorioLocalDao

    abstract fun relatorioEspecialistaLocalDao(): RelatorioEspecialistaLocalDao

    abstract fun assinaturaLocalDao(): AssinaturaLocalDao

    abstract fun atendimentoTipoTreinamentoLocalDao(): AtendimentoTipoTreinamentoLocalDao

    // DAO que identifica respostas de PUSH já aplicadas de forma durável.
    abstract fun resultadoPushAplicadoDao(): ResultadoPushAplicadoDao

    // Catálogos disponíveis para preenchimento offline dos formulários.
    abstract fun catalogoDao(): CatalogoDao

    companion object {

        /**
         * Migração da versão 1 para a versão 2.
         *
         * Preserva a tabela ATENDIMENTO_LOCAL e seus registros, criando somente as duas novas tabelas de sincronização.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {

            // Executa a migração do banco de dados, criando as tabelas e índices necessários para a sincronização.
            override fun migrate(db: SupportSQLiteDatabase) {

                // Cria a fila local de operações de sincronização.
                db.execSQL("""
                CREATE TABLE IF NOT EXISTS `OPERACAO_SYNC` (
                    `idOperacao` TEXT NOT NULL,
                    `usuarioDonoId` INTEGER NOT NULL,
                    `entidade` TEXT NOT NULL,
                    `id` TEXT NOT NULL,
                    `tipo` TEXT NOT NULL,
                    `versaoBase` INTEGER,
                    `campos` TEXT NOT NULL,
                    `feitoEm` TEXT NOT NULL,
                    `tentativas` INTEGER NOT NULL,
                    `estado` TEXT NOT NULL,
                    PRIMARY KEY(`idOperacao`)
                )
            """)

                // Índices para filtrar operações por usuário e estado.
                db.execSQL("""
                CREATE INDEX IF NOT EXISTS
                `index_OPERACAO_SYNC_usuarioDonoId_estado`
                ON `OPERACAO_SYNC` (`usuarioDonoId`, `estado`)
            """)

                db.execSQL("""
                CREATE INDEX IF NOT EXISTS
                `index_OPERACAO_SYNC_usuarioDonoId_id`
                ON `OPERACAO_SYNC` (`usuarioDonoId`, `id`)
            """)

                // Cria a tabela que preserva os dois lados de cada conflito.
                db.execSQL("""
                CREATE TABLE IF NOT EXISTS `CONFLITO_SYNC` (
                    `idConflito` TEXT NOT NULL,
                    `usuarioDonoId` INTEGER NOT NULL,
                    `idAtendimento` TEXT NOT NULL,
                    `registroLocalJson` TEXT NOT NULL,
                    `registroServidorJson` TEXT NOT NULL,
                    `versaoLocal` INTEGER NOT NULL,
                    `versaoServidor` INTEGER NOT NULL,
                    `dataIdentificacao` INTEGER NOT NULL,
                    PRIMARY KEY(`idConflito`)
                )
            """)

                // Índices para consultar conflitos por atendimento e data.
                db.execSQL("""
                CREATE INDEX IF NOT EXISTS
                `index_CONFLITO_SYNC_usuarioDonoId_idAtendimento`
                ON `CONFLITO_SYNC` (`usuarioDonoId`, `idAtendimento`)
            """)

                db.execSQL("""
                CREATE INDEX IF NOT EXISTS
                `index_CONFLITO_SYNC_usuarioDonoId_dataIdentificacao`
                ON `CONFLITO_SYNC` (`usuarioDonoId`, `dataIdentificacao`)
            """)
            }
        }

        // Migração da versão 2 para a versão 3.
        // Cria a tabela de histórico local sem alterar os dados existentes.
        val MIGRATION_2_3 = object : Migration(2, 3) {

            override fun migrate(db: SupportSQLiteDatabase) {


                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `HISTORICO_LOCAL` (
                        `usuarioDonoId` INTEGER NOT NULL,
                        `idHistorico` INTEGER NOT NULL,
                        `idAtendimento` TEXT NOT NULL,
                        `tipoEvento` TEXT NOT NULL,
                        `origemEvento` TEXT NOT NULL,
                        `valorAnterior` TEXT,
                        `valorNovo` TEXT NOT NULL,
                        `dataEvento` TEXT NOT NULL,
                        PRIMARY KEY(`usuarioDonoId`, `idHistorico`)
                    )
                """)

                db.execSQL("""
            CREATE INDEX IF NOT EXISTS
            `index_HISTORICO_LOCAL_usuarioDonoId_idAtendimento`
            ON `HISTORICO_LOCAL` (`usuarioDonoId`, `idAtendimento`)
        """)

                db.execSQL("""
            CREATE INDEX IF NOT EXISTS
            `index_HISTORICO_LOCAL_usuarioDonoId_dataEvento`
            ON `HISTORICO_LOCAL` (`usuarioDonoId`, `dataEvento`)
        """)
            }
        }

        /**
         * Cria a associação local entre evidências, fila PUSH e finalização do relatório.
         * Operações antigas recebem idAtendimento nulo e continuam preservadas na fila.
         */
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE OPERACAO_SYNC ADD COLUMN idAtendimento TEXT")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS EVIDENCIA_SYNC (
                        usuarioDonoId INTEGER NOT NULL,
                        idAtendimento TEXT NOT NULL,
                        idEvidencia TEXT NOT NULL,
                        idOperacaoRegistro TEXT NOT NULL,
                        metadadosJson TEXT NOT NULL,
                        registroConfirmadoNoServidor INTEGER NOT NULL,
                        registroServidorJson TEXT,
                        statusUpload TEXT NOT NULL,
                        tentativasUpload INTEGER NOT NULL,
                        PRIMARY KEY(usuarioDonoId, idEvidencia)
                    )
                """)
                db.execSQL("""
                    CREATE INDEX IF NOT EXISTS
                    index_EVIDENCIA_SYNC_usuarioDonoId_idAtendimento
                    ON EVIDENCIA_SYNC (usuarioDonoId, idAtendimento)
                """)
                db.execSQL("""
                    CREATE UNIQUE INDEX IF NOT EXISTS
                    index_EVIDENCIA_SYNC_usuarioDonoId_idOperacaoRegistro
                    ON EVIDENCIA_SYNC (usuarioDonoId, idOperacaoRegistro)
                """)
            }
        }

        /**
         * Acrescenta os detalhes de falha às operações existentes sem recriar a fila.
         */
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Os campos opcionais preservam as operações já armazenadas.
                db.execSQL("ALTER TABLE OPERACAO_SYNC ADD COLUMN codigoErro TEXT")
                db.execSQL("ALTER TABLE OPERACAO_SYNC ADD COLUMN mensagemErro TEXT")
                db.execSQL("ALTER TABLE OPERACAO_SYNC ADD COLUMN detalhesErroJson TEXT")
                db.execSQL("ALTER TABLE OPERACAO_SYNC ADD COLUMN httpStatus INTEGER")
                db.execSQL("ALTER TABLE OPERACAO_SYNC ADD COLUMN dataUltimoErro INTEGER")
            }
        }

        /**
         * Registra os resultados de PUSH já aplicados sem depender da permanência da operação na fila.
         * A tabela é separada porque os sucessos removem a operação de OPERACAO_SYNC.
         */
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `RESULTADO_PUSH_APLICADO` (
                        `usuarioDonoId` INTEGER NOT NULL,
                        `idOperacao` TEXT NOT NULL,
                        `idAtendimento` TEXT NOT NULL,
                        `tipoResultado` TEXT NOT NULL,
                        `fingerprint` TEXT NOT NULL,
                        `aplicadoEm` INTEGER NOT NULL,
                        PRIMARY KEY(`usuarioDonoId`, `idOperacao`)
                    )
                """)
                db.execSQL("""
                    CREATE INDEX IF NOT EXISTS `index_RESULTADO_PUSH_APLICADO_usuarioDonoId_idAtendimento`
                    ON `RESULTADO_PUSH_APLICADO` (`usuarioDonoId`, `idAtendimento`)
                """)
            }
        }

        /** Cria os catálogos locais sem alterar os dados já persistidos. */
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS CULTURA_LOCAL (
                        id INTEGER NOT NULL,
                        nome TEXT NOT NULL,
                        PRIMARY KEY(id)
                    )
                """)
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS DISTRIBUIDOR_LOCAL (
                        id INTEGER NOT NULL,
                        nome TEXT NOT NULL,
                        ativo INTEGER NOT NULL,
                        PRIMARY KEY(id)
                    )
                """)
            }
        }

        // Cria os catálogos de problemas sem alterar os dados já persistidos.
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    """
            CREATE TABLE IF NOT EXISTS `CATEGORIA_PROBLEMA_LOCAL` (
                `id` INTEGER NOT NULL,
                `nome` TEXT NOT NULL,
                `aplicavelA` TEXT NOT NULL,
                `ordem` INTEGER NOT NULL,
                PRIMARY KEY(`id`)
            )
            """.trimIndent()
                )

                db.execSQL(
                    """
            CREATE INDEX IF NOT EXISTS `index_CATEGORIA_PROBLEMA_LOCAL_aplicavelA_ordem`
            ON `CATEGORIA_PROBLEMA_LOCAL` (`aplicavelA`, `ordem`)
            """.trimIndent()
                )

                db.execSQL(
                    """
            CREATE TABLE IF NOT EXISTS `SUBCATEGORIA_PROBLEMA_LOCAL` (
                `id` INTEGER NOT NULL,
                `categoriaId` INTEGER NOT NULL,
                `descricao` TEXT NOT NULL,
                `ordem` INTEGER NOT NULL,
                PRIMARY KEY(`categoriaId`, `id`),
                FOREIGN KEY(`categoriaId`)
                    REFERENCES `CATEGORIA_PROBLEMA_LOCAL`(`id`)
                    ON UPDATE NO ACTION
                    ON DELETE CASCADE
            )
            """.trimIndent()
                )

                db.execSQL(
                    """
            CREATE INDEX IF NOT EXISTS `index_SUBCATEGORIA_PROBLEMA_LOCAL_categoriaId_ordem`
            ON `SUBCATEGORIA_PROBLEMA_LOCAL` (`categoriaId`, `ordem`)
            """.trimIndent()
                )

                // Examina o JSON existente sem reconstruí-lo. Linhas em processamento também são
                // classificadas porque o callback de abertura as recupera para pendente logo após
                // a migração.
                data class Candidata(
                    val idOperacao: String,
                    val usuarioDonoId: Int,
                    val idAtendimento: String,
                    val campos: String,
                    val estado: String,
                )
                val candidatas = mutableListOf<Candidata>()
                db.query(
                    """
                    SELECT idOperacao, usuarioDonoId, id, campos, estado
                    FROM OPERACAO_SYNC
                    WHERE entidade = 'atendimento'
                    AND tipo = 'criar'
                    AND estado IN (?, ?)
                    """.trimIndent(),
                    arrayOf(SyncOperationStatus.PENDENTE, SyncOperationStatus.EM_PROCESSAMENTO),
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        candidatas += Candidata(
                            cursor.getString(0),
                            cursor.getInt(1),
                            cursor.getString(2),
                            cursor.getString(3),
                            cursor.getString(4),
                        )
                    }
                }

                candidatas.forEach { candidata ->
                    val detalhes = JSONObject()
                    val payload = runCatching { JSONObject(candidata.campos) }.getOrNull()
                    if (payload == null) {
                        detalhes.put("payload", "O payload da abertura não é um objeto JSON válido.")
                    } else {
                        val idPayload = payload.opt("id_atendimento") as? String
                        if (idPayload != candidata.idAtendimento) {
                            detalhes.put("id_atendimento", "O identificador do payload não corresponde à operação.")
                        }

                        val motivo = payload.opt("motivo") as? String
                        val campoDescricao = when (motivo) {
                            "pos_venda", "digital_farming", "duvidas" -> "descricao_problema"
                            "entrega_tecnica", "treinamento" -> "necessidade"
                            else -> null
                        }
                        if (campoDescricao == null) {
                            detalhes.put("motivo", "O motivo não é válido para a abertura atual.")
                        } else {
                            val descricao = payload.opt(campoDescricao) as? String
                            if (descricao.isNullOrBlank()) {
                                detalhes.put(campoDescricao, "Obrigatório quando o motivo é $motivo.")
                            }
                        }

                        val exigeProblemas = motivo == "pos_venda" || motivo == "digital_farming"
                        val listaProblemas = payload.opt("problemas") as? JSONArray
                        if (exigeProblemas && (listaProblemas == null || listaProblemas.length() == 0)) {
                            detalhes.put(
                                "problemas",
                                "Obrigatório com ao menos um item quando o motivo é $motivo.",
                            )
                        } else if (listaProblemas != null && !problemasDaAberturaValidos(listaProblemas)) {
                            detalhes.put("problemas", "A lista de problemas está fora do contrato da abertura.")
                        } else if (!exigeProblemas && payload.has("problemas") &&
                            (listaProblemas == null || listaProblemas.length() > 0)
                        ) {
                            detalhes.put("problemas", "Problemas não se aplicam ao motivo $motivo.")
                        }
                    }

                    if (detalhes.length() == 0) return@forEach

                    val camposComErro = buildList {
                        val chaves = detalhes.keys()
                        while (chaves.hasNext()) add(chaves.next())
                    }
                    val mensagem = "Abertura incompatível com o contrato atual: " +
                        camposComErro.joinToString(", ")

                    // Só muda estado e diagnóstico. UUID, proprietário, payload, tentativas e
                    // associação ao atendimento permanecem byte a byte como estavam.
                    db.execSQL(
                        """
                        UPDATE OPERACAO_SYNC
                        SET estado = ?,
                            codigoErro = ?,
                            mensagemErro = ?,
                            detalhesErroJson = ?,
                            httpStatus = NULL,
                            dataUltimoErro = ?
                        WHERE idOperacao = ?
                        AND usuarioDonoId = ?
                        AND entidade = 'atendimento'
                        AND tipo = 'criar'
                        AND estado = ?
                        """.trimIndent(),
                        arrayOf<Any?>(
                            SyncOperationStatus.ERRO,
                            "abertura_incompativel",
                            mensagem,
                            detalhes.toString(),
                            System.currentTimeMillis(),
                            candidata.idOperacao,
                            candidata.usuarioDonoId,
                            candidata.estado,
                        ),
                    )
                }
            }

            private fun problemasDaAberturaValidos(problemas: JSONArray): Boolean {
                if (problemas.length() > 30) return false
                val pares = mutableSetOf<Pair<Int, Int?>>()
                for (indice in 0 until problemas.length()) {
                    val problema = problemas.optJSONObject(indice) ?: return false
                    val idCategoria = problema.inteiroPositivo("id_categoria") ?: return false
                    val idSubcategoria = if (!problema.has("id_subcategoria") ||
                        problema.isNull("id_subcategoria")
                    ) {
                        null
                    } else {
                        problema.inteiroPositivo("id_subcategoria") ?: return false
                    }
                    if (!pares.add(idCategoria to idSubcategoria)) return false
                }
                return true
            }

            private fun JSONObject.inteiroPositivo(chave: String): Int? {
                val numero = opt(chave) as? Number ?: return null
                val valor = numero.toLong()
                if (valor <= 0 || valor > Int.MAX_VALUE || numero.toDouble() != valor.toDouble()) return null
                return valor.toInt()
            }
        }

        /** Cria a persistência local de relatórios sem reconstruir tabelas existentes. */
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE EVIDENCIA_SYNC ADD COLUMN caminhoLocal TEXT")

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `RELATORIO_LOCAL` (
                        `usuarioDonoId` INTEGER NOT NULL,
                        `idRelatorio` TEXT NOT NULL,
                        `idAtendimento` TEXT NOT NULL,
                        `dadosJson` TEXT NOT NULL,
                        `statusServidor` TEXT NOT NULL,
                        `statusSincronizacao` TEXT NOT NULL,
                        `versaoBase` INTEGER,
                        `syncSeqServidor` INTEGER,
                        `dataCriacaoLocal` INTEGER NOT NULL,
                        `dataAtualizacaoLocal` INTEGER NOT NULL,
                        PRIMARY KEY(`usuarioDonoId`, `idRelatorio`),
                        FOREIGN KEY(`usuarioDonoId`, `idAtendimento`)
                            REFERENCES `ATENDIMENTO_LOCAL`(`usuarioDonoId`, `idAtendimento`)
                            ON UPDATE NO ACTION ON DELETE NO ACTION
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE UNIQUE INDEX IF NOT EXISTS
                    `index_RELATORIO_LOCAL_usuarioDonoId_idAtendimento`
                    ON `RELATORIO_LOCAL` (`usuarioDonoId`, `idAtendimento`)
                """.trimIndent())

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `RELATORIO_ESPECIALISTA_LOCAL` (
                        `usuarioDonoId` INTEGER NOT NULL,
                        `idRelatorio` TEXT NOT NULL,
                        `idEspecialista` INTEGER NOT NULL,
                        `papel` TEXT NOT NULL,
                        PRIMARY KEY(`usuarioDonoId`, `idRelatorio`, `idEspecialista`),
                        FOREIGN KEY(`usuarioDonoId`, `idRelatorio`)
                            REFERENCES `RELATORIO_LOCAL`(`usuarioDonoId`, `idRelatorio`)
                            ON UPDATE NO ACTION ON DELETE NO ACTION
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE INDEX IF NOT EXISTS
                    `index_RELATORIO_ESPECIALISTA_LOCAL_usuarioDonoId_idRelatorio`
                    ON `RELATORIO_ESPECIALISTA_LOCAL` (`usuarioDonoId`, `idRelatorio`)
                """.trimIndent())

                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `ASSINATURA_LOCAL` (
                        `usuarioDonoId` INTEGER NOT NULL,
                        `idAssinatura` TEXT NOT NULL,
                        `idAtendimento` TEXT NOT NULL,
                        `tipoAssinante` TEXT NOT NULL,
                        `caminhoImagemLocal` TEXT NOT NULL,
                        `nomeAssinante` TEXT NOT NULL,
                        `status` TEXT NOT NULL,
                        `dataHoraCaptura` TEXT,
                        `formaAssinatura` TEXT NOT NULL,
                        `dataCriacaoLocal` INTEGER NOT NULL,
                        PRIMARY KEY(`usuarioDonoId`, `idAssinatura`),
                        FOREIGN KEY(`usuarioDonoId`, `idAtendimento`)
                            REFERENCES `ATENDIMENTO_LOCAL`(`usuarioDonoId`, `idAtendimento`)
                            ON UPDATE NO ACTION ON DELETE NO ACTION
                    )
                """.trimIndent())
                db.execSQL("""
                    CREATE UNIQUE INDEX IF NOT EXISTS
                    `index_ASSINATURA_LOCAL_usuarioDonoId_idAtendimento_tipoAssinante`
                    ON `ASSINATURA_LOCAL` (`usuarioDonoId`, `idAtendimento`, `tipoAssinante`)
                """.trimIndent())

                // A chave inclui o dono porque o atendimento local também é identificado por ele.
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `ATENDIMENTO_TIPO_TREINAMENTO_LOCAL` (
                        `usuarioDonoId` INTEGER NOT NULL,
                        `idAtendimento` TEXT NOT NULL,
                        `idTipoTreinamento` INTEGER NOT NULL,
                        `ativo` INTEGER NOT NULL,
                        `alteradoLocalmente` INTEGER NOT NULL,
                        `dataAtualizacaoLocal` INTEGER NOT NULL,
                        PRIMARY KEY(`usuarioDonoId`, `idAtendimento`, `idTipoTreinamento`),
                        FOREIGN KEY(`usuarioDonoId`, `idAtendimento`)
                            REFERENCES `ATENDIMENTO_LOCAL`(`usuarioDonoId`, `idAtendimento`)
                            ON UPDATE NO ACTION ON DELETE NO ACTION
                    )
                """.trimIndent())
            }
        }

        @Volatile // Publica a instância do banco entre threads.
        private var INSTANCE: NetafimDatabase? = null

        /**
         * Recupera operações interrompidas antes da próxima leitura da fila.
         * A atualização altera somente o estado, preservando UUID, payload e tentativas.
         */
        internal val RECUPERAR_OPERACOES_EM_PROCESSAMENTO = object : RoomDatabase.Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                super.onOpen(db)
                if (db.isReadOnly) return

                db.execSQL(
                    """
                    UPDATE `OPERACAO_SYNC`
                    SET `estado` = '${SyncOperationStatus.PENDENTE}'
                    WHERE `estado` = '${SyncOperationStatus.EM_PROCESSAMENTO}'
                    """.trimIndent()
                )
            }
        }

        // Função que retorna a instância do banco de dados, criando-a se necessário.
        fun getDatabase(context: Context): NetafimDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    NetafimDatabase::class.java,
                    "netafim_local.db"
                )
                    .addCallback(RECUPERAR_OPERACOES_EM_PROCESSAMENTO)
                    // Registra as migrações sequenciais até a versão atual sem descartar dados locais.
                    .addMigrations(
                        MIGRATION_1_2,
                        MIGRATION_2_3,
                        MIGRATION_3_4,
                        MIGRATION_4_5,
                        MIGRATION_5_6,
                        MIGRATION_6_7,
                        MIGRATION_7_8,
                        MIGRATION_8_9,
                    )
                    .build().also { INSTANCE = it }
            }
        }
    }
}
