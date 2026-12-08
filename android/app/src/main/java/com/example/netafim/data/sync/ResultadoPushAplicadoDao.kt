package com.example.netafim.data.sync

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query

/** Consulta e registra a aplicação local de respostas do PUSH. */
@Dao
interface ResultadoPushAplicadoDao {
    // Busca a confirmação usando proprietário e UUID da operação, sem cruzar contas.
    @Query("""
        SELECT * FROM RESULTADO_PUSH_APLICADO
        WHERE usuarioDonoId = :usuarioDonoId
        AND idOperacao = :idOperacao
        LIMIT 1
    """)
    suspend fun buscar(usuarioDonoId: Int, idOperacao: String): ResultadoPushAplicadoEntity?

    // A chave composta faz uma segunda gravação da mesma operação falhar dentro da transação.
    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun inserir(resultado: ResultadoPushAplicadoEntity): Long
}
