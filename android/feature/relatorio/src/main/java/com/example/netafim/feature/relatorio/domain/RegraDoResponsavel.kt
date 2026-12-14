package com.example.netafim.feature.relatorio.domain

import com.example.netafim.feature.relatorio.model.UsuarioDoRelatorio

/**
 * Quem é o especialista responsável pelo relatório: o técnico atribuído ao atendimento ou, se
 * não houver nenhum, o usuário logado, e só se ele for da Netafim ou de um distribuidor (mesma
 * regra do servidor). [idTecnicoResponsavel] nulo significa atendimento sem técnico.
 */
fun idDoResponsavel(idTecnicoResponsavel: Int?, usuario: UsuarioDoRelatorio?): Int? =
    idTecnicoResponsavel ?: usuario?.takeIf { it.daNetafimOuDistribuidor }?.id
