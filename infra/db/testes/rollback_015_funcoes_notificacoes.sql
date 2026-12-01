-- =============================================================================
-- Rollback manual da migration 015. Execute somente após revisar dependências.
-- Remove apenas os objetos criados por 015. Não toca em INSERT grants, pois 015
-- não os revoga, nem em notificações existentes. A coluna e seus valores são
-- removidos; notificações criadas após a migration perdem chave_origem.
-- Se a migration 017 já estiver instalada, reverta-a primeiro porque o trigger
-- fn_usuario_depois depende de app_criar_notificacao().
-- =============================================================================

BEGIN;

DO $rollback_guard$
DECLARE
  v_definicao text;
BEGIN
  SELECT pg_get_functiondef('public.fn_usuario_depois()'::regprocedure)
    INTO v_definicao;
  IF v_definicao ~* 'app_criar_notificacao[[:space:]]*\(' THEN
    RAISE EXCEPTION
      'Rollback da migration 015 bloqueado: reverta primeiro a migration 017, pois fn_usuario_depois chama app_criar_notificacao.';
  END IF;
END;
$rollback_guard$;

DROP FUNCTION IF EXISTS public.app_criar_notificacao(integer, text, uuid);
DROP FUNCTION IF EXISTS public.app_admins_netafim_ativos();
DROP INDEX IF EXISTS public.ux_notificacao_usuario_tipo_chave_origem;
ALTER TABLE public.notificacao DROP COLUMN IF EXISTS chave_origem;

COMMIT;
