-- =====================================================================
-- MIGRAÇÃO 025: a API deixa de poder chamar fn_encerrar_atendimentos_vencidos()
--
-- Autor: Rodrigo Aparecido de Almeida
-- Número: 025, citado na 012 e no infra/db/README.md desde 01/12/2026.
-- Aplicado em: pendente
-- Depende só da base. Quem aplica: o responsável pelo banco, como postgres, depois do
-- "de acordo" do grupo.
--
-- Motivo: o encerramento automático foi dispensado pelo grupo (PR #13, 30/11 e 01/12/2026) e a
-- 012 removeu o job. A elegibilidade da avaliação é conferida no registro da resposta
-- (fn_registrar_resposta_pesquisa, migração 022). Mesmo assim a função continuava com EXECUTE
-- para app_django: como é security definer e liga app.acao_sistema, quem tivesse a conexão da API
-- conseguia encerrar em lote, como "sem avaliação", os atendimentos resolvidos com prazo vencido.
-- Nenhum código do backend ou do aplicativo chama a função (conferido em 21/12/2026).
--
-- O que muda: só o privilégio. A função continua na base, sem alteração, e o postgres (dono)
-- ainda pode executá-la à mão, se o grupo precisar.
--
-- Pode ser executada mais de uma vez. Como desfazer: bloco comentado no fim.
-- =====================================================================
begin;
set local lock_timeout = '5s';

revoke execute on function public.fn_encerrar_atendimentos_vencidos() from app_django;

commit;

-- =====================================================================
-- COMO DESFAZER (devolve o privilégio que a base concedia):
-- begin;
-- grant execute on function public.fn_encerrar_atendimentos_vencidos() to app_django;
-- commit;
