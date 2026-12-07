package com.example.netafim.feature.relatorio.ui.etapas

import com.example.netafim.feature.relatorio.model.TipoEvidencia

// Rótulo amigável de uma evidência na lista da tela, no lugar do nome técnico do arquivo.
// A posição é a ordem do item entre os da mesma categoria, começando em 1. Só muda o que é
// exibido: o nome do arquivo gravado e o modelo da evidência continuam como estão.
internal fun rotuloEvidencia(tipo: TipoEvidencia, posicao: Int): String {
    val nome = when (tipo) {
        TipoEvidencia.FOTO -> "Foto"
        TipoEvidencia.VIDEO -> "Vídeo"
        TipoEvidencia.DOCUMENTO -> "PDF"
    }
    return "$nome $posicao"
}
