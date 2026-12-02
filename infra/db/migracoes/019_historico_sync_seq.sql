-- =============================================================================
-- Migration 019: incluir o cursor global de sincronização no histórico.
--
-- Registros existentes recebem sync_seq = 0 pelo DEFAULT. Não há backfill.
-- Novos eventos consomem a sequência global public.seq_sync.
-- Aplicar como proprietário controlado do esquema (postgres), conforme o padrão
-- SECURITY DEFINER do baseline. Não concede acesso direto à sequência a app_django.
-- =============================================================================

BEGIN;

ALTER TABLE public.historico_atendimento
  ADD COLUMN sync_seq bigint NOT NULL DEFAULT 0;

CREATE FUNCTION public.fn_hist_sync_seq()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $function$
BEGIN
  NEW.sync_seq := nextval('public.seq_sync'::regclass);
  RETURN NEW;
END;
$function$;

REVOKE EXECUTE ON FUNCTION public.fn_hist_sync_seq() FROM PUBLIC;

CREATE TRIGGER trg_hist_sync_seq
BEFORE INSERT ON public.historico_atendimento
FOR EACH ROW
EXECUTE FUNCTION public.fn_hist_sync_seq();

CREATE INDEX ix_hist_sync_seq
  ON public.historico_atendimento (sync_seq);

COMMIT;
