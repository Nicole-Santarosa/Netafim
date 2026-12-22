# Dashboard gerencial

`GET /api/v1/dashboard/gerencial/` usa os querysets Django das tabelas de atendimento,
vínculo de categoria e pesquisa de satisfação. As tabelas têm RLS; os agregados refletem
somente as linhas visíveis ao perfil autenticado. A permissão `dashboard_gerencial` é exigida.

Todas as janelas anuais usam `America/Sao_Paulo`, com início inclusivo em 1º de janeiro e
fim exclusivo em 1º de janeiro do ano seguinte. Atendimentos logicamente excluídos não entram.
O total anual inclui todos os status, inclusive cancelados.

- `sla_medio` é a média de `(data_conclusao - data_abertura)` em horas para resolvidos,
  encerrados e encerrados sem avaliação da base anual. A abertura pode vir do relógio do aparelho
  quando o atendimento é criado offline, enquanto a conclusão usa o relógio do servidor. O valor
  é a diferença registrada, sem correção de relógio ou pausas; isso pode afetar a média.
- `satisfacao_media` usa `nota_geral` de pesquisas respondidas no ano de `data_resposta`.
- `nps` inclui respostas do ano de `data_resposta`; calcula promotores (9–10) menos detratores
  (0–6), divididos pelo total de respostas, e arredonda o resultado ao inteiro mais próximo.
  **As faixas foram indicadas pelo Rafael, mas ainda aguardam confirmação da Netafim.**
- `motivo_mais_recorrente` usa `atendimento.motivo` na base anual sem cancelados. Valores nulos
  ou em branco são ignorados; empate ou ausência de valor retorna `null`.
- `frequencia_categorias` conta atendimentos distintos por vínculo não excluído. Um atendimento
  com dois subitens da mesma categoria conta uma vez nela; categorias diferentes contam separadas.
  Os quatro status (`em_aberto`, `resolvidos`, `encerrados`, `cancelados`) contam a base anual e
  formam grupos disjuntos que cobrem os oito status.

## Diferença visual pendente

O protótipo 95:2 apresenta dois cards de status. A definição funcional confirmada solicita quatro
cards: Em aberto, Resolvidos, Encerrados e Cancelados. O Android os exibe em duas linhas mantendo
cores, ícones e estilo dos cards atuais. Essa divergência do Figma fica documentada até aprovação
da atualização visual.
