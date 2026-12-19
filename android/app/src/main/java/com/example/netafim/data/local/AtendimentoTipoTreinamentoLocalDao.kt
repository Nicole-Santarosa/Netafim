package com.example.netafim.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update

@Dao
interface AtendimentoTipoTreinamentoLocalDao {
    @Query("""
        SELECT * FROM ATENDIMENTO_TIPO_TREINAMENTO_LOCAL
        WHERE usuarioDonoId = :usuarioDonoId AND idAtendimento = :idAtendimento
        ORDER BY idTipoTreinamento
    """)
    suspend fun listar(usuarioDonoId: Int, idAtendimento: String): List<AtendimentoTipoTreinamentoLocalEntity>

    @Insert(onConflict = OnConflictStrategy.ABORT)
    suspend fun inserir(associacao: AtendimentoTipoTreinamentoLocalEntity)

    @Update
    suspend fun atualizar(associacao: AtendimentoTipoTreinamentoLocalEntity): Int
}
