package com.example.netafim.notificacoes.dominio

import com.example.netafim.acesso.dominio.Resultado
import java.time.Instant
import kotlinx.coroutines.flow.StateFlow

/** Uma notificação do usuário logado (`GET /notificacoes`). O texto vem pronto do banco (migração 015). */
data class Notificacao(
    val id: Int,
    val idAtendimento: String?,
    val tipo: String,
    val mensagem: String,
    val lida: Boolean,
    val dataCriacao: Instant?,
)

/** Tipos que o banco cria (seção 44.4 da documentação). `sincronizado` está reservado e ainda não é criado. */
object TiposNotificacao {
    const val NOVO_ATENDIMENTO = "novo_atendimento"
    const val ATRIBUIDO = "atribuido"
    const val AGENDADO = "agendado"
    const val SINCRONIZADO = "sincronizado"
    const val CADASTRO_APROVADO = "cadastro_aprovado"
    const val AVALIACAO_PENDENTE = "avaliacao_pendente"
}

interface RepositorioNotificacoes {
    /** Quantas não lidas havia na última leitura; null enquanto ainda não leu. Alimenta o sino da tela inicial. */
    val naoLidas: StateFlow<Int?>

    /** Todas as notificações do usuário, da mais nova para a mais antiga (a API já ordena). */
    suspend fun listar(): Resultado<List<Notificacao>>

    /** Marca uma como lida (`PATCH /notificacoes/{id}/lida`). Repetir numa já lida não muda nada. */
    suspend fun marcarComoLida(id: Int): Resultado<Notificacao>
}
