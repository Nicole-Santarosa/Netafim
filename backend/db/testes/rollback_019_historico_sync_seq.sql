-- =============================================================================
-- Rollback da migration 019.
-- Remove somente a trigger, a função, o índice e a coluna criados por esta
-- migration. Não remove public.seq_sync nem tenta restaurar valores consumidos.
-- =============================================================================

BEGIN;

DROP TRIGGER IF EXISTS trg_hist_sync_seq
  ON public.historico_atendimento;

DROP FUNCTION IF EXISTS public.fn_hist_sync_seq();

DROP INDEX IF EXISTS public.ix_hist_sync_seq;

ALTER TABLE public.historico_atendimento
  DROP COLUMN IF EXISTS sync_seq;

COMMIT;
