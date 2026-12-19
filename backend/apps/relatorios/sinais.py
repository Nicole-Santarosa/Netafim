"""Ponto de extensão do módulo de relatórios para outros módulos.

``pdf_do_relatorio_gerado`` é enviado quando o servidor grava o PDF de uma versão do relatório
finalizado. É o gancho para o envio ao cliente (e-mail e WhatsApp, tabela envio_comunicacao):
o módulo de comunicação conecta um receptor, sem o módulo de relatórios conhecer esse código.

    from django.dispatch import receiver
    from apps.relatorios.sinais import pdf_do_relatorio_gerado

    @receiver(pdf_do_relatorio_gerado)
    def agendar_envio(sender, id_relatorio_pdf, id_atendimento, versao, **kwargs):
        ...

Como o receptor roda:
- dentro da transação da requisição, com o mesmo ator do RLS, logo depois do insert em
  relatorio_pdf. Um insert em envio_comunicacao feito ali passa pelas políticas normais;
- junto com o PDF: se o receptor levantar exceção, o PDF daquela tentativa é desfeito (savepoint)
  e gerado de novo na próxima oportunidade (próximo envio de arquivo ou GET do PDF), e o
  receptor é chamado de novo. Por isso ele não deve mandar mensagem direto daqui: deve só
  registrar o envio pendente, para outro processo mandar depois do commit;
- uma vez por versão do relatório: o Netafim Admin altera um relatório finalizado, a versão
  sobe e sai um PDF novo, com um novo ``id_relatorio_pdf``.

Argumentos: ``id_relatorio_pdf`` (int, a FK de envio_comunicacao), ``id_atendimento`` (UUID) e
``versao`` (int). Para ler o arquivo, use ``servicos.ler_pdf(id_relatorio_pdf)``.
"""

from django.dispatch import Signal

pdf_do_relatorio_gerado = Signal()
