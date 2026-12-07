package com.example.netafim.atendimento.ui

import com.example.netafim.core.modelo.sessao.TipoDeOrganizacao
import com.example.netafim.core.modelo.sessao.UsuarioDaSessao
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

// Testes das rotas do módulo, da escolha da tela inicial e da escolha da tela de detalhe por perfil. As duas
// escolhas são funções puras (rotaInicialDoAtendimento e tipoDeDetalhePara), então dá para testar a regra dos
// seis perfis sem montar nada. O grafo em si (o NavHost montado com telasAtendimento) continua sem teste: isso
// pediria navigation-testing ou um teste instrumentado, que o módulo não tem.
class RotasAtendimentoTest {

    private fun usuario(tipo: TipoDeOrganizacao, ehAdmin: Boolean) = UsuarioDaSessao(
        id = 1,
        nome = "Usuário de teste",
        tipoDeOrganizacao = tipo,
        idDaOrganizacao = if (tipo == TipoDeOrganizacao.NETAFIM) null else 10,
        ehAdmin = ehAdmin,
        permissoes = emptySet(),
    )

    // Todas as constantes de rota do objeto, na ordem em que foram declaradas.
    private val todasAsRotas = listOf(
        RotasAtendimento.FILA_DO_TECNICO,
        RotasAtendimento.MEUS_ATENDIMENTOS,
        RotasAtendimento.REGIAO,
        RotasAtendimento.LISTA_DO_ADMIN,
        RotasAtendimento.ABRIR,
        RotasAtendimento.DETALHE,
        RotasAtendimento.EDICAO,
    )

    @Test
    fun netafimAdminComecaNaListaDoAdmin() {
        assertEquals(
            RotasAtendimento.LISTA_DO_ADMIN,
            rotaInicialDoAtendimento(usuario(TipoDeOrganizacao.NETAFIM, ehAdmin = true)),
        )
    }

    @Test
    fun netafimSemAdminComecaNaFilaDoTecnico() {
        // Regra provisória: a sessão não diz quem é técnico, então Netafim sem admin conta como técnico.
        assertEquals(
            RotasAtendimento.FILA_DO_TECNICO,
            rotaInicialDoAtendimento(usuario(TipoDeOrganizacao.NETAFIM, ehAdmin = false)),
        )
    }

    @Test
    fun distribuidorAdminComecaNaRegiaoEDistribuidorUsuarioNaFilaDoTecnico() {
        // O admin do distribuidor acompanha a região inteira.
        assertEquals(
            RotasAtendimento.REGIAO,
            rotaInicialDoAtendimento(usuario(TipoDeOrganizacao.DISTRIBUIDOR, ehAdmin = true)),
        )
        // O usuário comum do distribuidor é técnico e trabalha na própria fila.
        assertEquals(
            RotasAtendimento.FILA_DO_TECNICO,
            rotaInicialDoAtendimento(usuario(TipoDeOrganizacao.DISTRIBUIDOR, ehAdmin = false)),
        )
    }

    @Test
    fun clienteComecaEmMeusAtendimentosSejaAdminOuNao() {
        assertEquals(
            RotasAtendimento.MEUS_ATENDIMENTOS,
            rotaInicialDoAtendimento(usuario(TipoDeOrganizacao.CLIENTE, ehAdmin = true)),
        )
        assertEquals(
            RotasAtendimento.MEUS_ATENDIMENTOS,
            rotaInicialDoAtendimento(usuario(TipoDeOrganizacao.CLIENTE, ehAdmin = false)),
        )
    }

    // Um teste por perfil para a tela de detalhe. Técnico é quem não é admin e não é de cliente; o Distribuidor
    // Admin tem a tela própria de leitura; o resto (Netafim Admin e cliente) fica no detalhe de acompanhamento.

    @Test
    fun netafimAdminVeODetalheDeAcompanhamento() {
        assertEquals(TipoDeDetalhe.CLIENTE, tipoDeDetalhePara(usuario(TipoDeOrganizacao.NETAFIM, ehAdmin = true)))
    }

    @Test
    fun netafimUsuarioVeODetalheDoTecnico() {
        assertEquals(TipoDeDetalhe.TECNICO, tipoDeDetalhePara(usuario(TipoDeOrganizacao.NETAFIM, ehAdmin = false)))
    }

    @Test
    fun distribuidorAdminVeODetalheDoDistribuidor() {
        assertEquals(
            TipoDeDetalhe.DISTRIBUIDOR,
            tipoDeDetalhePara(usuario(TipoDeOrganizacao.DISTRIBUIDOR, ehAdmin = true)),
        )
    }

    @Test
    fun distribuidorUsuarioVeODetalheDoTecnico() {
        // É o caso que mudou: antes todo distribuidor caía na tela de leitura, agora o usuário comum tem o
        // botão de iniciar, porque também é técnico.
        assertEquals(
            TipoDeDetalhe.TECNICO,
            tipoDeDetalhePara(usuario(TipoDeOrganizacao.DISTRIBUIDOR, ehAdmin = false)),
        )
    }

    @Test
    fun clienteAdminVeODetalheDeAcompanhamento() {
        assertEquals(TipoDeDetalhe.CLIENTE, tipoDeDetalhePara(usuario(TipoDeOrganizacao.CLIENTE, ehAdmin = true)))
    }

    @Test
    fun clienteUsuarioVeODetalheDeAcompanhamento() {
        // Cliente sem admin não é técnico: a definição exclui organizações do tipo Cliente.
        assertEquals(TipoDeDetalhe.CLIENTE, tipoDeDetalhePara(usuario(TipoDeOrganizacao.CLIENTE, ehAdmin = false)))
    }

    @Test
    fun detalheMontaARotaComOId() {
        val id = "7f1c2a9e-0000-4000-8000-000000000001"
        assertEquals("atendimento/detalhe/$id", RotasAtendimento.detalhe(id))
        // A rota montada é o padrão com o argumento trocado pelo valor.
        assertEquals(RotasAtendimento.DETALHE.replace("{id}", id), RotasAtendimento.detalhe(id))
    }

    @Test
    fun edicaoMontaARotaComOId() {
        val id = "7f1c2a9e-0000-4000-8000-000000000002"
        assertEquals("atendimento/edicao/$id", RotasAtendimento.edicao(id))
        assertEquals(RotasAtendimento.EDICAO.replace("{id}", id), RotasAtendimento.edicao(id))
    }

    @Test
    fun nenhumaRotaSeRepete() {
        assertEquals(todasAsRotas.size, todasAsRotas.toSet().size)
    }

    @Test
    fun rotasSemArgumentoNaoUsamOsPrefixosDeDetalheNemDeEdicao() {
        // Uma rota fixa com esses prefixos poderia ser lida como um id de atendimento.
        todasAsRotas.filterNot { it.contains("{") }.forEach { rota ->
            assertFalse(rota, rota.startsWith("atendimento/detalhe/"))
            assertFalse(rota, rota.startsWith("atendimento/edicao/"))
        }
    }
}
