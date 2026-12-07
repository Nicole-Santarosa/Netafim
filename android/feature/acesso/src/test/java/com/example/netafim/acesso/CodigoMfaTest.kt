package com.example.netafim.acesso

import com.example.netafim.acesso.dominio.Validacao
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class CodigoMfaTest {
    @Test
    fun `aceita codigo do aplicativo com 6 digitos`() {
        assertNull(Validacao.codigoMfa("123456"))
        assertNull(Validacao.codigoMfa("123 456"))
        assertNull(Validacao.codigoDoAplicativo("123456"))
    }

    @Test
    fun `aceita codigo de recuperacao com ou sem hifen e em minusculas`() {
        assertNull(Validacao.codigoMfa("ABCDE-23456"))
        assertNull(Validacao.codigoMfa("abcde23456"))
    }

    @Test
    fun `recusa tamanhos intermediarios e caracteres fora do alfabeto`() {
        listOf("", "12345", "1234567", "ABCDEF", "ABCDE-2345", "ABCDE-2345O", "ABCDE-23451").forEach {
            assertNotNull(it, Validacao.codigoMfa(it))
        }
    }

    @Test
    fun `ativacao nao aceita codigo de recuperacao`() {
        assertNotNull(Validacao.codigoDoAplicativo("ABCDE-23456"))
        assertNotNull(Validacao.codigoDoAplicativo("1234567"))
    }
}
