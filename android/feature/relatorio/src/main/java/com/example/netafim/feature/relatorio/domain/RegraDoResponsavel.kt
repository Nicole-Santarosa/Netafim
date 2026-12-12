package com.example.netafim.feature.relatorio.domain

import com.example.netafim.feature.relatorio.model.UsuarioDoRelatorio

/**
 * Quem é o especialista responsável pelo relatório: o técnico atribuído ao atendimento ou, se
 * não houver nenhum, o usuário logado, e só se ele for da Netafim ou de um distribuidor (mesma
 * regra do servidor). Um id de técnico que não é número não vale como "sem técnico": devolve
 * nulo, e ninguém assina.
 */
fun idDoResponsavel(idTecnicoResponsavel: String, usuario: UsuarioDoRelatorio?): Int? =
    if (idTecnicoResponsavel.isBlank()) {
        usuario?.takeIf { it.daNetafimOuDistribuidor }?.id
    } else {
        idTecnicoResponsavel.toIntOrNull()
    }
