package com.example.netafim.ui

import com.example.netafim.acesso.dominio.Sessao
import com.example.netafim.acesso.dominio.TiposOrganizacao
import com.example.netafim.acesso.dominio.Usuario
import com.example.netafim.core.modelo.sessao.SessaoDoUsuario
import com.example.netafim.core.modelo.sessao.TipoDeOrganizacao
import com.example.netafim.core.modelo.sessao.UsuarioDaSessao
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/**
 * Converte o usuário do módulo de acesso no recorte que as telas de atendimento usam ([UsuarioDaSessao]).
 * Devolve nulo quando a conta ainda não tem organização definida (cadastro pendente): sem tipo de organização
 * não dá para escolher a tela de atendimento, e a API também não entrega atendimento nenhum.
 */
internal fun Usuario.paraUsuarioDaSessao(): UsuarioDaSessao? {
    val tipo = when (organizacao?.tipo ?: perfil?.tipoOrganizacao) {
        TiposOrganizacao.NETAFIM -> TipoDeOrganizacao.NETAFIM
        TiposOrganizacao.DISTRIBUIDOR -> TipoDeOrganizacao.DISTRIBUIDOR
        TiposOrganizacao.CLIENTE -> TipoDeOrganizacao.CLIENTE
        else -> return null
    }
    return UsuarioDaSessao(
        id = id,
        nome = nome,
        tipoDeOrganizacao = tipo,
        // A Netafim não tem organização dona; para ela o id fica nulo, como o contrato pede.
        idDaOrganizacao = if (tipo == TipoDeOrganizacao.NETAFIM) null else organizacao?.id,
        ehAdmin = perfil?.ehAdmin == true,
        permissoes = permissoes,
        // Telefone em branco conta como sem telefone, para a abertura pedir o contato.
        telefone = telefone?.trim()?.takeIf { it.isNotEmpty() },
    )
}

/**
 * Sessão no formato do :core:modelo, montada a partir da sessão do módulo de acesso. Acompanha login, logout e
 * troca de conta, porque é derivada do mesmo StateFlow.
 */
internal class SessaoDoAtendimento(origem: StateFlow<Sessao?>, escopo: CoroutineScope) : SessaoDoUsuario {
    override val usuario: StateFlow<UsuarioDaSessao?> = origem
        .map { it?.usuario?.paraUsuarioDaSessao() }
        .stateIn(escopo, SharingStarted.Eagerly, origem.value?.usuario?.paraUsuarioDaSessao())
}
