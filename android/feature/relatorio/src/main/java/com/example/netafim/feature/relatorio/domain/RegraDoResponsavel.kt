package com.example.netafim.feature.relatorio.domain

/**
 * Quem é o especialista responsável pelo relatório: o técnico atribuído ao atendimento ou, se
 * não houver nenhum, o usuário logado. Um id de técnico que não é número não vale como
 * "sem técnico": devolve nulo, e ninguém assina.
 */
fun idDoResponsavel(idTecnicoResponsavel: String, idUsuarioLogado: Int?): Int? =
    if (idTecnicoResponsavel.isBlank()) idUsuarioLogado else idTecnicoResponsavel.toIntOrNull()
