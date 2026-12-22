package com.example.netafim.core.modelo

/**
 * Em que pé está a busca do catálogo de problemas no servidor (GET /api/v1/problemas).
 *
 * Fala só da busca, e não do que está guardado no aparelho: quem usa precisa juntar as duas coisas. Uma busca que
 * falhou não quer dizer que falta catálogo, porque a cópia de uma busca anterior continua valendo.
 *
 * Numa nova tentativa o valor continua sendo o do último resultado, até a tentativa terminar.
 */
enum class EstadoDaBuscaDoCatalogoDeProblemas {
    /** Ainda não há resultado nenhum: a primeira busca desta conta não começou ou não terminou. */
    Buscando,

    /** O servidor respondeu com categorias, e elas já foram guardadas no aparelho. */
    ConcluidaComItens,

    /** O servidor respondeu sem nenhuma categoria. Nada foi gravado, e o que havia no aparelho foi mantido. */
    ConcluidaSemItens,

    /** A busca não deu certo: sem rede, resposta inválida ou erro ao gravar. O que havia no aparelho foi mantido. */
    Falhou,
}
