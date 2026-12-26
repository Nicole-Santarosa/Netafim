"""Ponto de extensão do módulo de relatórios para outros módulos.

``pdf_do_relatorio_gerado`` é enviado quando o servidor grava um PDF do relatório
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
  e gerado de novo na próxima oportunidade (próximo envio de arquivo, assinatura ou GET do PDF), e o
  receptor é chamado de novo. Por isso ele não deve mandar mensagem direto daqui: deve só
  registrar o envio pendente, para outro processo mandar depois do commit;
- uma vez por PDF gravado, cada um com o seu ``id_relatorio_pdf``. A mesma versão pode ter mais
  de um PDF: a versão só sobe quando um texto muda, e especialistas, assinaturas e tipos de
  treinamento mudam sem ela subir. Se o conteúdo volta a um estado que já teve PDF,
  sai outro PDF e o sinal sai de novo. Ler o PDF sem nada ter mudado não grava nem avisa.

Entre o sinal e o envio de verdade alguém do atendimento pode ser anonimizado, e aí o PDF vence:
``servicos.ler_pdf`` recusa com ``NotFound``. Quem envia deve chamar ``ler_pdf`` na hora do envio,
nunca guardar os bytes para depois, e na recusa usar ``servicos.pdf_mais_recente``.

Argumentos: ``id_relatorio_pdf`` (int, a FK de envio_comunicacao), ``id_atendimento`` (UUID) e
``versao`` (int). Para ler o arquivo, use ``servicos.ler_pdf(id_relatorio_pdf)``.
"""

from django.dispatch import Signal

pdf_do_relatorio_gerado = Signal()
