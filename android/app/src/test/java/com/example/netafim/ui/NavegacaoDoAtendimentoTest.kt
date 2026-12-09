package com.example.netafim.ui

import com.example.netafim.acesso.dominio.Organizacao
import com.example.netafim.acesso.dominio.Perfil
import com.example.netafim.acesso.dominio.Usuario
import com.example.netafim.atendimento.ui.RotasAtendimento
import com.example.netafim.core.modelo.sessao.TipoDeOrganizacao
import com.example.netafim.notificacoes.ui.RotasNotificacoes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NavegacaoDoAtendimentoTest {

    private fun usuario(
        tipo: String?,
        nivel: String = "usuario",
        idOrganizacao: Int? = null,
        permissoes: Set<String> = emptySet(),
    ) = Usuario(
        id = 7,
        nome = "Pessoa Teste",
        email = "pessoa@exemplo.com",
        telefone = null,
        situacao = "ativo",
        perfil = tipo?.let { Perfil(id = 1, nome = "Perfil", tipoOrganizacao = it, nivel = nivel) },
        organizacao = tipo?.let { Organizacao(tipo = it, id = idOrganizacao, nome = "Org") },
        permissoes = permissoes,
        exigeTrocaSenha = false,
    )

    @Test
    fun `converte o tecnico do distribuidor com a organizacao`() {
        val convertido = usuario("distribuidor", idOrganizacao = 2).paraUsuarioDaSessao()!!
        assertEquals(TipoDeOrganizacao.DISTRIBUIDOR, convertido.tipoDeOrganizacao)
        assertEquals(2, convertido.idDaOrganizacao)
        assertFalse(convertido.ehAdmin)
        assertEquals(7, convertido.id)
    }

    @Test
    fun `netafim fica sem organizacao dona e admin vem do nivel`() {
        val convertido = usuario("netafim", nivel = "admin", idOrganizacao = 99).paraUsuarioDaSessao()!!
        assertEquals(TipoDeOrganizacao.NETAFIM, convertido.tipoDeOrganizacao)
        assertNull(convertido.idDaOrganizacao)
        assertTrue(convertido.ehAdmin)
    }

    @Test
    fun `conta sem organizacao definida nao vira usuario de atendimento`() {
        assertNull(usuario(null).paraUsuarioDaSessao())
    }

    @Test
    fun `tecnico ve a fila nas quatro abas`() {
        val abas = abasPara(usuario("netafim").paraUsuarioDaSessao()!!)
        assertEquals(
            listOf(TipoDeAba.INICIO, TipoDeAba.ATENDIMENTOS, TipoDeAba.SINCRONIZAR, TipoDeAba.AVISOS),
            abas.map { it.tipo },
        )
        assertEquals(RotasAtendimento.FILA_DO_TECNICO, abas[1].rota)
        assertEquals(RotasNotificacoes.NOTIFICACOES, abas.last().rota)
    }

    @Test
    fun `cliente com permissao de abrir ve meus atendimentos e nenhuma aba abrir`() {
        val abas = abasPara(
            usuario("cliente", idOrganizacao = 2, permissoes = setOf("abrir_atendimento")).paraUsuarioDaSessao()!!,
        )
        assertEquals(
            listOf(TipoDeAba.INICIO, TipoDeAba.ATENDIMENTOS, TipoDeAba.SINCRONIZAR, TipoDeAba.AVISOS),
            abas.map { it.tipo },
        )
        assertEquals(RotasAtendimento.MEUS_ATENDIMENTOS, abas[1].rota)
        assertTrue(abas.none { it.rota == RotasAtendimento.ABRIR })
    }

    @Test
    fun `admins caem na lista geral ou na regiao`() {
        val netafimAdmin = abasPara(usuario("netafim", nivel = "admin").paraUsuarioDaSessao()!!)
        val distribuidorAdmin = abasPara(usuario("distribuidor", nivel = "admin", idOrganizacao = 2).paraUsuarioDaSessao()!!)
        assertEquals(RotasAtendimento.LISTA_DO_ADMIN, netafimAdmin[1].rota)
        assertEquals(RotasAtendimento.REGIAO, distribuidorAdmin[1].rota)
    }

    @Test
    fun `todas as rotas das abas mostram a barra e o formulario de abrir nao`() {
        val abas = abasPara(usuario("cliente", idOrganizacao = 2, permissoes = setOf("abrir_atendimento")).paraUsuarioDaSessao()!!)
        abas.forEach { assertTrue(it.rota in rotasComBarraInferior) }
        assertFalse(RotasAtendimento.ABRIR in rotasComBarraInferior)
    }

    @Test
    fun `resumo do erro fica na primeira linha e corta textos longos`() {
        assertEquals("Falhou ao abrir", resumoDoErro(IllegalStateException("Falhou ao abrir\n Expected:\n TableInfo")))
        assertEquals(120, resumoDoErro(IllegalStateException("x".repeat(500))).length)
        assertEquals("IllegalStateException", resumoDoErro(IllegalStateException()))
    }
}
