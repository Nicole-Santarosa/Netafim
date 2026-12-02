-- =============================================================================
-- Teste transacional da migration 014. Execute o arquivo inteiro no SQL Editor.
-- O script termina em ROLLBACK; nenhum dado de teste permanece.
--
-- Os triggers BEFORE/AFTER de atendimento são desabilitados temporariamente apenas
-- para montar estados de teste sem criar todo o relatório finalizado exigido pelo
-- fluxo normal. O trigger trg_atendimento_depois permanece habilitado durante o
-- teste da transição em_atendimento -> resolvido. Para o cenário de backfill, ele
-- é desabilitado somente enquanto se cria o estado histórico sem pesquisa. O script
-- pressupõe execução como proprietário/superusuário (por exemplo, postgres) para
-- poder desabilitar e reabilitar esses triggers. Todas as mudanças de trigger são
-- transacionais e também são revertidas pelo ROLLBACK.
--
-- ATENÇÃO: ROLLBACK não restaura valores de sequences. Podem avançar seq_protocolo,
-- seq_sync, a identity de historico_atendimento e a identity de pesquisa_satisfacao.
-- Não há setval nem tentativa de restaurá-las.
-- =============================================================================

BEGIN;

SET LOCAL app.acao_sistema = 'on';

CREATE TEMP TABLE _teste_migration_014 (
  id_trigger uuid NOT NULL,
  id_backfill uuid NOT NULL,
  id_backfill_nulo uuid NOT NULL,
  id_usuario integer NOT NULL
) ON COMMIT DROP;

DO $$
DECLARE
  v_id_usuario integer;
  v_id_trigger uuid := gen_random_uuid();
  v_id_backfill uuid := gen_random_uuid();
  v_id_backfill_nulo uuid := gen_random_uuid();
BEGIN
  SELECT u.id_usuario
    INTO v_id_usuario
    FROM public.usuario AS u
   WHERE u.situacao = 'ativo'
     AND u.deletado_em IS NULL
   ORDER BY u.id_usuario
   LIMIT 1;

  IF v_id_usuario IS NULL THEN
    RAISE EXCEPTION 'O teste exige pelo menos um usuário ativo e não excluído.';
  END IF;

  INSERT INTO pg_temp._teste_migration_014
    (id_trigger, id_backfill, id_backfill_nulo, id_usuario)
  VALUES (v_id_trigger, v_id_backfill, v_id_backfill_nulo, v_id_usuario);

  INSERT INTO public.atendimento (
    id_atendimento,
    numero_protocolo,
    origem,
    motivo,
    id_solicitante,
    area_setor,
    contato_solicitante
  )
  VALUES
    (v_id_trigger, 'OS-0000', 'netafim', 'duvidas', v_id_usuario,
     'pos_venda', '11999999999'),
    (v_id_backfill, 'OS-0000', 'netafim', 'duvidas', v_id_usuario,
     'pos_venda', '11999999999'),
    (v_id_backfill_nulo, 'OS-0000', 'netafim', 'duvidas', v_id_usuario,
     'pos_venda', '11999999999');
END;
$$;

-- Prepara o primeiro atendimento em_atendimento; o AFTER trigger segue habilitado.
ALTER TABLE public.atendimento DISABLE TRIGGER trg_atendimento_antes;
UPDATE public.atendimento AS a
   SET status = 'em_atendimento',
       destinado_a = 'netafim'
  FROM pg_temp._teste_migration_014 AS t
 WHERE a.id_atendimento = t.id_trigger;
ALTER TABLE public.atendimento ENABLE TRIGGER trg_atendimento_antes;

-- A validação do relatório finalizado pertence ao fluxo de negócio e não é o alvo
-- deste teste. Desabilita-se somente o BEFORE trigger durante a transição; o AFTER
-- trigger sob teste continua ativo e deve inserir a pesquisa.
ALTER TABLE public.atendimento DISABLE TRIGGER trg_atendimento_antes;
UPDATE public.atendimento AS a
   SET status = 'resolvido',
       data_conclusao = now()
  FROM pg_temp._teste_migration_014 AS t
 WHERE a.id_atendimento = t.id_trigger;
ALTER TABLE public.atendimento ENABLE TRIGGER trg_atendimento_antes;

DO $$
DECLARE
  v_id_atendimento uuid;
  v_id_usuario integer;
  v_total integer;
BEGIN
  SELECT id_trigger, id_usuario
    INTO v_id_atendimento, v_id_usuario
    FROM pg_temp._teste_migration_014;

  SELECT count(*)
    INTO v_total
    FROM public.pesquisa_satisfacao AS p
   WHERE p.id_atendimento = v_id_atendimento;
  IF v_total <> 1 THEN
    RAISE EXCEPTION 'A transição para resolvido deveria criar uma pesquisa; encontradas: %', v_total;
  END IF;

  IF NOT EXISTS (
    SELECT 1
      FROM public.pesquisa_satisfacao AS p
     WHERE p.id_atendimento = v_id_atendimento
       AND p.data_resposta IS NULL
  ) THEN
    RAISE EXCEPTION 'A pesquisa não está vinculada ao solicitante ou não está em branco.';
  END IF;
END;
$$;

-- Atualização posterior do mesmo atendimento: não deve criar uma segunda pesquisa.
UPDATE public.atendimento AS a
   SET prioridade = 'alta'
  FROM pg_temp._teste_migration_014 AS t
 WHERE a.id_atendimento = t.id_trigger;

DO $$
DECLARE
  v_id_atendimento uuid;
  v_total integer;
BEGIN
  SELECT id_trigger INTO v_id_atendimento FROM pg_temp._teste_migration_014;
  SELECT count(*) INTO v_total
    FROM public.pesquisa_satisfacao AS p
   WHERE p.id_atendimento = v_id_atendimento;
  IF v_total <> 1 THEN
    RAISE EXCEPTION 'Uma atualização posterior criou pesquisa duplicada; encontradas: %', v_total;
  END IF;
END;
$$;

-- Cria um segundo atendimento resolvido sem pesquisa para simular dado legado.
-- O trigger AFTER é suspenso somente durante esta preparação.
ALTER TABLE public.atendimento DISABLE TRIGGER trg_atendimento_antes;
ALTER TABLE public.atendimento DISABLE TRIGGER trg_atendimento_depois;
UPDATE public.atendimento AS a
   SET status = 'resolvido',
       destinado_a = 'netafim',
       data_conclusao = now()
  FROM pg_temp._teste_migration_014 AS t
 WHERE a.id_atendimento IN (t.id_backfill, t.id_backfill_nulo);
ALTER TABLE public.atendimento ENABLE TRIGGER trg_atendimento_depois;
ALTER TABLE public.atendimento ENABLE TRIGGER trg_atendimento_antes;

-- O INSERT a seguir prepara uma pesquisa preexistente já respondida, com respondente preenchido.
-- O backfill executado depois deve preserva-la sem duplicar nem sobrescrever o respondente.
-- Ajuste de 02/12/2026 (Rodrigo): a 022 criou o CHECK ck_pesquisa_respondente (sem data_resposta
-- não há respondente), então a pesquisa preexistente com respondente passa a ter data_resposta (e
-- nota_geral, pelo CHECK ck_pesquisa_resposta da base).

-- Cria a fixture de pesquisa preexistente com o solicitante como respondente.
INSERT INTO public.pesquisa_satisfacao (
  id_atendimento,
  id_usuario_respondente,
  nota_geral,
  data_resposta
)
SELECT a.id_atendimento,
       a.id_solicitante,
       9,
       now()
  FROM public.atendimento AS a
  JOIN pg_temp._teste_migration_014 AS t
    ON t.id_backfill = a.id_atendimento
 WHERE a.status = 'resolvido'
   AND a.deletado_em IS NULL
ON CONFLICT (id_atendimento) DO NOTHING;

DO $$
DECLARE
  v_id_atendimento uuid;
  v_id_usuario integer;
  v_total integer;
BEGIN
  SELECT id_backfill, id_usuario
    INTO v_id_atendimento, v_id_usuario
    FROM pg_temp._teste_migration_014;

  SELECT count(*) INTO v_total
    FROM public.pesquisa_satisfacao AS p
   WHERE p.id_atendimento = v_id_atendimento;
  IF v_total <> 1 OR NOT EXISTS (
    SELECT 1
      FROM public.pesquisa_satisfacao AS p
     WHERE p.id_atendimento = v_id_atendimento
       AND p.data_resposta IS NOT NULL
  ) THEN
    RAISE EXCEPTION 'A fixture preexistente deveria conter uma pesquisa respondida.';
  END IF;
END;
$$;

-- Não restaure sequences: seus valores podem ser consumidos mesmo com ROLLBACK.
-- Confirma que a fixture preexistente tem respondente preenchido antes do backfill.
DO $assert_preexisting_survey$
DECLARE
  v_id_atendimento uuid;
  v_id_usuario integer;
  v_id_respondente integer;
  v_total integer;
BEGIN
  SELECT id_backfill, id_usuario
    INTO v_id_atendimento, v_id_usuario
    FROM pg_temp._teste_migration_014;

  SELECT count(*), max(p.id_usuario_respondente)
    INTO v_total, v_id_respondente
    FROM public.pesquisa_satisfacao AS p
   WHERE p.id_atendimento = v_id_atendimento;
  IF v_total <> 1 OR v_id_respondente IS DISTINCT FROM v_id_usuario THEN
    RAISE EXCEPTION 'A pesquisa preexistente deve existir uma vez e manter o respondente preenchido.';
  END IF;
END;
$assert_preexisting_survey$;

-- Executa o backfill da migration, limitado aos atendimentos de teste.
-- A pesquisa existente deve permanecer intacta; a pesquisa ausente deve ser criada em branco.
INSERT INTO public.pesquisa_satisfacao (
  id_atendimento
)
SELECT a.id_atendimento
  FROM public.atendimento AS a
  JOIN pg_temp._teste_migration_014 AS t
    ON a.id_atendimento IN (t.id_backfill, t.id_backfill_nulo)
 WHERE a.status = 'resolvido'
   AND a.deletado_em IS NULL
ON CONFLICT (id_atendimento) DO NOTHING;

DO $assert_backfill_scenarios$
DECLARE
  v_id_preexistente uuid;
  v_id_novo uuid;
  v_id_usuario integer;
  v_total_preexistente integer;
  v_total_novo integer;
BEGIN
  SELECT id_backfill, id_backfill_nulo, id_usuario
    INTO v_id_preexistente, v_id_novo, v_id_usuario
    FROM pg_temp._teste_migration_014;

  SELECT count(*) INTO v_total_preexistente
    FROM public.pesquisa_satisfacao AS p
   WHERE p.id_atendimento = v_id_preexistente;
  IF v_total_preexistente <> 1 OR NOT EXISTS (
    SELECT 1
      FROM public.pesquisa_satisfacao AS p
     WHERE p.id_atendimento = v_id_preexistente
       AND p.id_usuario_respondente = v_id_usuario
       AND p.data_resposta IS NOT NULL
  ) THEN
    RAISE EXCEPTION 'O backfill duplicou ou sobrescreveu a pesquisa preexistente.';
  END IF;

  SELECT count(*) INTO v_total_novo
    FROM public.pesquisa_satisfacao AS p
   WHERE p.id_atendimento = v_id_novo;
  IF v_total_novo <> 1 OR NOT EXISTS (
    SELECT 1
      FROM public.pesquisa_satisfacao AS p
     WHERE p.id_atendimento = v_id_novo
       AND p.data_resposta IS NULL
       AND p.id_usuario_respondente IS NULL
  ) THEN
    RAISE EXCEPTION
      'O backfill deve criar exatamente uma pesquisa pendente sem preencher o respondente.';
  END IF;
END;
$assert_backfill_scenarios$;

ROLLBACK;
