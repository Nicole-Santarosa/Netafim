-- =============================================================================
-- Teste transacional da migration 019. Execute o arquivo inteiro como
-- proprietário do esquema (por exemplo, postgres), depois de aplicar a 019.
-- O teste exige ao menos um atendimento existente para satisfazer a FK real.
--
-- Os três eventos inseridos são revertidos pelo ROLLBACK. Como seq_sync e a
-- identity de historico_atendimento não são transacionais, seus valores podem
-- avançar e não são restaurados. Nenhuma linha do histórico sofre UPDATE/DELETE.
-- =============================================================================

BEGIN;

DO $test_migration_019$
DECLARE
  v_id_atendimento uuid;
  v_token text := 'migration-019-' || txid_current()::text;
  v_id_1 bigint;
  v_id_2 bigint;
  v_id_manual bigint;
  v_sync_1 bigint;
  v_sync_2 bigint;
  v_sync_manual bigint;
  v_index_ok boolean;
BEGIN
  SELECT a.id_atendimento
    INTO v_id_atendimento
    FROM public.atendimento AS a
   ORDER BY a.id_atendimento
   LIMIT 1;

  IF NOT FOUND THEN
    RAISE EXCEPTION
      'O teste da migration 019 exige ao menos um atendimento existente para validar a FK.';
  END IF;

  INSERT INTO public.historico_atendimento (
    id_atendimento, tipo_evento, origem_evento, valor_novo,
    id_usuario_responsavel, observacao
  )
  VALUES (
    v_id_atendimento, 'editado_pos_finalizacao', 'sistema',
    'm019-first-' || v_token, NULL, 'm019-first-' || v_token
  )
  RETURNING id_historico, sync_seq INTO v_id_1, v_sync_1;

  INSERT INTO public.historico_atendimento (
    id_atendimento, tipo_evento, origem_evento, valor_novo,
    id_usuario_responsavel, observacao
  )
  VALUES (
    v_id_atendimento, 'editado_pos_finalizacao', 'sistema',
    'm019-second-' || v_token, NULL, 'm019-second-' || v_token
  )
  RETURNING id_historico, sync_seq INTO v_id_2, v_sync_2;

  IF v_id_1 = v_id_2 THEN
    RAISE EXCEPTION 'Os INSERTs de teste não produziram linhas distintas.';
  END IF;
  IF v_sync_1 <= 0 OR v_sync_2 <= 0 THEN
    RAISE EXCEPTION 'Os INSERTs devem receber sync_seq maior que zero.';
  END IF;
  IF v_sync_2 <= v_sync_1 THEN
    RAISE EXCEPTION 'O segundo INSERT deve receber sync_seq maior que o primeiro.';
  END IF;

  INSERT INTO public.historico_atendimento (
    id_atendimento, tipo_evento, origem_evento, valor_novo,
    id_usuario_responsavel, observacao, sync_seq
  )
  VALUES (
    v_id_atendimento, 'editado_pos_finalizacao', 'sistema',
    'm019-manual-' || v_token, NULL, 'm019-manual-' || v_token, 999999
  )
  RETURNING id_historico, sync_seq INTO v_id_manual, v_sync_manual;

  IF v_id_manual IN (v_id_1, v_id_2) THEN
    RAISE EXCEPTION 'O INSERT manual não produziu uma linha distinta.';
  END IF;
  IF v_sync_manual = 999999
     OR v_sync_manual <= v_sync_2
     OR v_sync_manual IS DISTINCT FROM currval('public.seq_sync') THEN
    RAISE EXCEPTION
      'A trigger não substituiu sync_seq = 999999 por um novo valor da sequência.';
  END IF;
  IF v_sync_manual IN (v_sync_1, v_sync_2) THEN
    RAISE EXCEPTION 'Os três INSERTs devem receber sync_seq diferentes.';
  END IF;

  SELECT EXISTS (
    SELECT 1
      FROM pg_catalog.pg_index AS i
      JOIN pg_catalog.pg_class AS idx ON idx.oid = i.indexrelid
      JOIN pg_catalog.pg_namespace AS ns ON ns.oid = idx.relnamespace
      JOIN pg_catalog.pg_attribute AS a
        ON a.attrelid = i.indrelid
       AND a.attname = 'sync_seq'
       AND NOT a.attisdropped
     WHERE ns.nspname = 'public'
       AND idx.relname = 'ix_hist_sync_seq'
       AND i.indrelid = 'public.historico_atendimento'::regclass
       AND i.indisvalid
       AND NOT i.indisunique
       AND i.indpred IS NULL
       AND i.indnatts = 1
       AND i.indnkeyatts = 1
       AND i.indkey[0] = a.attnum
  )
  INTO v_index_ok;

  IF NOT v_index_ok THEN
    RAISE EXCEPTION
      'ix_hist_sync_seq deve ser um índice válido, comum e somente sobre sync_seq.';
  END IF;

  IF has_table_privilege(
       'app_django', 'public.historico_atendimento', 'SELECT'
     ) IS NOT TRUE THEN
    RAISE EXCEPTION 'A permissão SELECT de app_django no histórico não foi preservada.';
  END IF;

  IF has_sequence_privilege('app_django', 'public.seq_sync', 'USAGE')
     OR has_sequence_privilege('app_django', 'public.seq_sync', 'SELECT')
     OR has_sequence_privilege('app_django', 'public.seq_sync', 'UPDATE') THEN
    RAISE EXCEPTION 'app_django não deve ter acesso direto a public.seq_sync.';
  END IF;
END;
$test_migration_019$;

ROLLBACK;
