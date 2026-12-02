-- =============================================================================
-- Teste transacional da migration 020. Execute como postgres/proprietário do
-- schema depois do baseline 001, dos dados locais de teste e da migration 020.
-- Exige ao menos dois usuários ativos para testar o isolamento RLS.
-- O script termina em ROLLBACK; valores de sequences acionadas pelos triggers
-- de atendimento podem avançar e não são restaurados.
-- =============================================================================

BEGIN;
SET LOCAL app.acao_sistema = 'on';

DO $test_setup$
DECLARE
  v_usuario_1 integer;
  v_usuario_2 integer;
  v_id_atendimento uuid := gen_random_uuid();
  v_id_operacao uuid := gen_random_uuid();
BEGIN
  SELECT u.id_usuario
    INTO v_usuario_1
    FROM public.usuario AS u
   WHERE u.situacao = 'ativo'
     AND u.deletado_em IS NULL
   ORDER BY u.id_usuario
   LIMIT 1;

  SELECT u.id_usuario
    INTO v_usuario_2
    FROM public.usuario AS u
   WHERE u.situacao = 'ativo'
     AND u.deletado_em IS NULL
     AND u.id_usuario <> v_usuario_1
   ORDER BY u.id_usuario
   LIMIT 1;

  IF v_usuario_1 IS NULL OR v_usuario_2 IS NULL THEN
    RAISE EXCEPTION
      'O teste exige pelo menos dois usuários ativos e não excluídos; carregue os dados locais de teste.';
  END IF;

  PERFORM set_config('test.sync_operacao.usuario_1', v_usuario_1::text, true);
  PERFORM set_config('test.sync_operacao.usuario_2', v_usuario_2::text, true);
  PERFORM set_config('app.current_user_id', v_usuario_1::text, true);

  INSERT INTO public.atendimento (
    id_atendimento,
    numero_protocolo,
    origem,
    motivo,
    id_solicitante,
    area_setor,
    contato_solicitante
  )
  VALUES (
    v_id_atendimento,
    'OS-0000',
    'netafim',
    'duvidas',
    v_usuario_1,
    'pos_venda',
    '11999999999'
  );
  PERFORM set_config('test.sync_operacao.atendimento', v_id_atendimento::text, true);

  INSERT INTO public.sync_operacao (
    id_operacao, id_usuario, id_atendimento, hash_conteudo, resultado, resposta
  )
  VALUES (
    v_id_operacao, v_usuario_1, v_id_atendimento, repeat('a', 64), 'atualizado',
    jsonb_build_object('status', 'ok')
  );
  PERFORM set_config('test.sync_operacao.operacao', v_id_operacao::text, true);
END;
$test_setup$;

-- Duplicidade da chave primária: o chamador recebe 23505; o banco não trata o push.
DO $test_primary_key$
DECLARE
  v_sqlstate text;
BEGIN
  BEGIN
    INSERT INTO public.sync_operacao (
      id_operacao, id_usuario, id_atendimento, hash_conteudo, resultado, resposta
    )
    VALUES (
      current_setting('test.sync_operacao.operacao')::uuid,
      current_setting('test.sync_operacao.usuario_1')::integer,
      current_setting('test.sync_operacao.atendimento')::uuid,
      repeat('b', 64), 'atualizado', '{}'::jsonb
    );
  EXCEPTION WHEN unique_violation THEN
    GET STACKED DIAGNOSTICS v_sqlstate = RETURNED_SQLSTATE;
  END;
  IF v_sqlstate IS DISTINCT FROM '23505' THEN
    RAISE EXCEPTION 'Esperado SQLSTATE 23505 para id_operacao duplicado; recebido: %', v_sqlstate;
  END IF;
END;
$test_primary_key$;

-- CHECK de hash: rejeita conteúdo com comprimento diferente de 64.
DO $test_hash_length$
DECLARE
  v_sqlstate text;
BEGIN
  BEGIN
    INSERT INTO public.sync_operacao (
      id_operacao, id_usuario, id_atendimento, hash_conteudo, resultado, resposta
    )
    VALUES (
      gen_random_uuid(), current_setting('test.sync_operacao.usuario_1')::integer,
      current_setting('test.sync_operacao.atendimento')::uuid,
      repeat('a', 63), 'atualizado', '{}'::jsonb
    );
  EXCEPTION WHEN check_violation THEN
    GET STACKED DIAGNOSTICS v_sqlstate = RETURNED_SQLSTATE;
  END;
  IF v_sqlstate IS DISTINCT FROM '23514' THEN
    RAISE EXCEPTION 'Esperado SQLSTATE 23514 para hash com comprimento inválido; recebido: %', v_sqlstate;
  END IF;
END;
$test_hash_length$;

-- CHECK de hash: rejeita caracteres fora de hexadecimal minúsculo.
DO $test_hash_format$
DECLARE
  v_sqlstate text;
BEGIN
  BEGIN
    INSERT INTO public.sync_operacao (
      id_operacao, id_usuario, id_atendimento, hash_conteudo, resultado, resposta
    )
    VALUES (
      gen_random_uuid(), current_setting('test.sync_operacao.usuario_1')::integer,
      current_setting('test.sync_operacao.atendimento')::uuid,
      repeat('A', 64), 'atualizado', '{}'::jsonb
    );
  EXCEPTION WHEN check_violation THEN
    GET STACKED DIAGNOSTICS v_sqlstate = RETURNED_SQLSTATE;
  END;
  IF v_sqlstate IS DISTINCT FROM '23514' THEN
    RAISE EXCEPTION 'Esperado SQLSTATE 23514 para hash fora do formato; recebido: %', v_sqlstate;
  END IF;
END;
$test_hash_format$;

-- CHECK de resultado: a versão 1 aceita somente 'atualizado'.
DO $test_resultado$
DECLARE
  v_sqlstate text;
BEGIN
  BEGIN
    INSERT INTO public.sync_operacao (
      id_operacao, id_usuario, id_atendimento, hash_conteudo, resultado, resposta
    )
    VALUES (
      gen_random_uuid(), current_setting('test.sync_operacao.usuario_1')::integer,
      current_setting('test.sync_operacao.atendimento')::uuid,
      repeat('c', 64), 'conflito', '{}'::jsonb
    );
  EXCEPTION WHEN check_violation THEN
    GET STACKED DIAGNOSTICS v_sqlstate = RETURNED_SQLSTATE;
  END;
  IF v_sqlstate IS DISTINCT FROM '23514' THEN
    RAISE EXCEPTION 'Esperado SQLSTATE 23514 para resultado inválido; recebido: %', v_sqlstate;
  END IF;
END;
$test_resultado$;

-- FK de usuário.
DO $test_fk_usuario$
DECLARE
  v_sqlstate text;
  v_usuario_inexistente integer;
BEGIN
  SELECT coalesce(max(u.id_usuario), 0) + 1
    INTO v_usuario_inexistente
    FROM public.usuario AS u;
  BEGIN
    INSERT INTO public.sync_operacao (
      id_operacao, id_usuario, id_atendimento, hash_conteudo, resultado, resposta
    )
    VALUES (
      gen_random_uuid(), v_usuario_inexistente,
      current_setting('test.sync_operacao.atendimento')::uuid,
      repeat('d', 64), 'atualizado', '{}'::jsonb
    );
  EXCEPTION WHEN foreign_key_violation THEN
    GET STACKED DIAGNOSTICS v_sqlstate = RETURNED_SQLSTATE;
  END;
  IF v_sqlstate IS DISTINCT FROM '23503' THEN
    RAISE EXCEPTION 'Esperado SQLSTATE 23503 para id_usuario inexistente; recebido: %', v_sqlstate;
  END IF;
END;
$test_fk_usuario$;

-- FK opcional de dispositivo: NULL é aceito; UUID inexistente é recusado.
DO $test_fk_dispositivo$
DECLARE
  v_sqlstate text;
BEGIN
  BEGIN
    INSERT INTO public.sync_operacao (
      id_operacao, id_usuario, id_dispositivo, id_atendimento,
      hash_conteudo, resultado, resposta
    )
    VALUES (
      gen_random_uuid(), current_setting('test.sync_operacao.usuario_1')::integer,
      gen_random_uuid(), current_setting('test.sync_operacao.atendimento')::uuid,
      repeat('e', 64), 'atualizado', '{}'::jsonb
    );
  EXCEPTION WHEN foreign_key_violation THEN
    GET STACKED DIAGNOSTICS v_sqlstate = RETURNED_SQLSTATE;
  END;
  IF v_sqlstate IS DISTINCT FROM '23503' THEN
    RAISE EXCEPTION 'Esperado SQLSTATE 23503 para id_dispositivo inexistente; recebido: %', v_sqlstate;
  END IF;
END;
$test_fk_dispositivo$;

-- FK obrigatória de atendimento.
DO $test_fk_atendimento$
DECLARE
  v_sqlstate text;
BEGIN
  BEGIN
    INSERT INTO public.sync_operacao (
      id_operacao, id_usuario, id_atendimento, hash_conteudo, resultado, resposta
    )
    VALUES (
      gen_random_uuid(), current_setting('test.sync_operacao.usuario_1')::integer,
      gen_random_uuid(), repeat('f', 64), 'atualizado', '{}'::jsonb
    );
  EXCEPTION WHEN foreign_key_violation THEN
    GET STACKED DIAGNOSTICS v_sqlstate = RETURNED_SQLSTATE;
  END;
  IF v_sqlstate IS DISTINCT FROM '23503' THEN
    RAISE EXCEPTION 'Esperado SQLSTATE 23503 para id_atendimento inexistente; recebido: %', v_sqlstate;
  END IF;
END;
$test_fk_atendimento$;

-- SELECT/INSERT devem funcionar para o dono da linha; outro usuário não deve vê-la.
SET LOCAL ROLE app_django;
DO $test_rls_privileges$
DECLARE
  v_usuario_1 integer := current_setting('test.sync_operacao.usuario_1')::integer;
  v_usuario_2 integer := current_setting('test.sync_operacao.usuario_2')::integer;
  v_id_atendimento uuid := current_setting('test.sync_operacao.atendimento')::uuid;
  v_id_operacao uuid := gen_random_uuid();
  v_id_lida uuid;
  v_total integer;
BEGIN
  PERFORM set_config('app.current_user_id', v_usuario_1::text, true);
  INSERT INTO public.sync_operacao (
    id_operacao, id_usuario, id_atendimento, hash_conteudo, resultado, resposta
  )
  VALUES (
    v_id_operacao, v_usuario_1, v_id_atendimento,
    repeat('1', 64), 'atualizado', jsonb_build_object('rls', 'owner')
  )
  RETURNING id_operacao INTO v_id_lida;
  IF v_id_lida IS DISTINCT FROM v_id_operacao THEN
    RAISE EXCEPTION 'INSERT permitido não retornou o id_operacao esperado.';
  END IF;

  SELECT count(*) INTO v_total
    FROM public.sync_operacao
   WHERE id_operacao = v_id_operacao;
  IF v_total <> 1 THEN
    RAISE EXCEPTION 'O usuário dono não conseguiu ler sua operação.';
  END IF;

  PERFORM set_config('app.current_user_id', v_usuario_2::text, true);
  SELECT count(*) INTO v_total
    FROM public.sync_operacao
   WHERE id_operacao = v_id_operacao;
  IF v_total <> 0 THEN
    RAISE EXCEPTION 'RLS expôs uma operação de outro usuário.';
  END IF;
END;
$test_rls_privileges$;
RESET ROLE;

DO $test_table_privileges$
BEGIN
  IF has_table_privilege('app_django', 'public.sync_operacao', 'SELECT') IS NOT TRUE
     OR has_table_privilege('app_django', 'public.sync_operacao', 'INSERT') IS NOT TRUE THEN
    RAISE EXCEPTION 'app_django deve possuir SELECT e INSERT em sync_operacao.';
  END IF;
  IF has_table_privilege('app_django', 'public.sync_operacao', 'UPDATE') IS TRUE
     OR has_table_privilege('app_django', 'public.sync_operacao', 'DELETE') IS TRUE THEN
    RAISE EXCEPTION 'app_django não deve possuir UPDATE nem DELETE em sync_operacao.';
  END IF;
END;
$test_table_privileges$;

ROLLBACK;
