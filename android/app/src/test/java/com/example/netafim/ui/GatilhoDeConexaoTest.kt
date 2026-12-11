package com.example.netafim.ui

import org.junit.Assert.assertEquals
import org.junit.Test

// Regra de quando a volta da internet dispara uma sincronização. Cada teste conta quantas vezes a ação foi chamada.
// As redes são textos ("wifi", "dados"): o gatilho só compara a rede por igualdade, então qualquer identificador
// serve no lugar do Network do Android.
class GatilhoDeConexaoTest {

    private var disparos = 0

    private fun gatilho(temInternetNoInicio: Boolean, redeInicial: Any? = "wifi") =
        GatilhoDeConexao(temInternetNoInicio, redeInicial) { disparos++ }

    @Test
    fun `comeca com internet e recebe com internet nao dispara`() {
        // É o aviso que o Android manda logo depois do registro, repetindo o estado atual.
        gatilho(temInternetNoInicio = true).atualizar("wifi", true)
        assertEquals(0, disparos)
    }

    @Test
    fun `comeca sem internet e recebe com internet dispara uma vez`() {
        gatilho(temInternetNoInicio = false).atualizar("wifi", true)
        assertEquals(1, disparos)
    }

    @Test
    fun `recebe com internet varias vezes seguidas dispara so uma vez`() {
        val gatilho = gatilho(temInternetNoInicio = false)
        repeat(4) { gatilho.atualizar("wifi", true) }
        assertEquals(1, disparos)
    }

    @Test
    fun `com sem com dispara de novo na segunda volta`() {
        val gatilho = gatilho(temInternetNoInicio = true)
        gatilho.atualizar("wifi", false)
        gatilho.atualizar("wifi", true)
        assertEquals(1, disparos)
        gatilho.atualizar("wifi", false)
        gatilho.atualizar("wifi", true)
        assertEquals(2, disparos)
    }

    @Test
    fun `comeca sem internet e recebe sem internet nao dispara`() {
        gatilho(temInternetNoInicio = false).atualizar("wifi", false)
        assertEquals(0, disparos)
    }

    @Test
    fun `troca de wifi para dados sem perda efetiva nao dispara`() {
        // Prova o caso que motivou a correção: os dados viram a rede atual e só depois chega a perda do Wi-Fi.
        // Como o Wi-Fi já não é a rede atual, a perda é ignorada e o aviso seguinte dos dados não é uma volta.
        val gatilho = gatilho(temInternetNoInicio = true)
        gatilho.atualizar("dados", true)
        gatilho.perdeu("wifi")
        gatilho.atualizar("dados", true)
        assertEquals(0, disparos)
    }

    @Test
    fun `perda da rede antiga nao derruba o estado e a queda real da nova ainda conta`() {
        // Mesma sequência da troca de rede. Prova que, depois de ignorar a perda do Wi-Fi, o gatilho continua
        // acompanhando os dados: uma queda real dos dados seguida da volta dispara uma vez, nem zero nem duas.
        val gatilho = gatilho(temInternetNoInicio = true)
        gatilho.atualizar("dados", true)
        gatilho.perdeu("wifi")
        gatilho.atualizar("dados", true)
        assertEquals(0, disparos)
        gatilho.perdeu("dados")
        gatilho.atualizar("dados", true)
        assertEquals(1, disparos)
    }

    @Test
    fun `perda da rede atual seguida de volta por outra rede dispara uma vez`() {
        // Prova a ordem inversa: o Wi-Fi, que era a rede atual, cai antes do aviso dos dados. Houve um intervalo
        // real sem rede padrão, então a chegada dos dados é uma volta e dispara.
        val gatilho = gatilho(temInternetNoInicio = true)
        gatilho.perdeu("wifi")
        gatilho.atualizar("dados", true)
        assertEquals(1, disparos)
    }

    @Test
    fun `perda de uma rede desconhecida e ignorada`() {
        // Prova que a perda de uma rede que o gatilho nunca teve como atual não mexe no estado: o aviso seguinte
        // do Wi-Fi, que continua com internet, não vira uma volta falsa.
        val gatilho = gatilho(temInternetNoInicio = true)
        gatilho.perdeu("outra")
        gatilho.atualizar("wifi", true)
        assertEquals(0, disparos)
    }

    @Test
    fun `rede inicial sem internet validada que passa a validada dispara uma vez`() {
        // Prova o caso do portal cativo: o Wi-Fi já é a rede atual no registro, mas ainda sem internet validada.
        // Quando a validação chega pela mesma rede, é uma volta real da internet e dispara.
        val gatilho = gatilho(temInternetNoInicio = false)
        gatilho.atualizar("wifi", true)
        assertEquals(1, disparos)
    }
}
