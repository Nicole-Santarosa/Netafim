-- =============================================================================
-- Migration 014: criar pesquisa de satisfação ao resolver um atendimento.
-- Status: preparada para revisão; ainda não aplicada.
--
-- Substitui fn_atendimento_depois preservando seu comportamento atual de histórico
-- e acrescenta a criação de uma pesquisa em branco somente na transição para
-- 'resolvido'. id_usuario_respondente permanece NULL até o registro da resposta.
--
-- CREATE OR REPLACE mantém o proprietário e os privilégios existentes da função.
-- No estado confirmado para esta migration, o proprietário é postgres,
-- SECURITY DEFINER permanece habilitado e search_path continua public, pg_temp.
-- A constraint uq_pesquisa_atendimento e ON CONFLICT tornam trigger e backfill
-- seguros contra duplicidade, inclusive quando concorrem.
-- =============================================================================

BEGIN;

-- Evita substituir uma definição inesperada de fn_atendimento_depois. O hash é
-- calculado sobre prosrc sem CR para ser estável entre finais de linha Windows/Unix.
DO $guard_fn_atendimento_depois$
DECLARE
  v_hash text;
BEGIN
  SELECT md5(replace(p.prosrc, chr(13), ''))
    INTO v_hash
    FROM pg_catalog.pg_proc AS p
    JOIN pg_catalog.pg_namespace AS n ON n.oid = p.pronamespace
   WHERE n.nspname = 'public'
     AND p.proname = 'fn_atendimento_depois'
     AND p.pronargs = 0;

  IF NOT FOUND THEN
    RAISE EXCEPTION 'Migration 014 cancelada: public.fn_atendimento_depois() não foi encontrada.';
  END IF;

  IF v_hash NOT IN (
    '04faf9ace9677d2484fb57c5c1072ef3',
    '046ddc0bbae6b4388fc68157713d1466'
  ) THEN
    RAISE EXCEPTION
      'Migration 014 cancelada: hash inesperado para public.fn_atendimento_depois(): %',
      v_hash;
  END IF;
END;
$guard_fn_atendimento_depois$;

CREATE OR REPLACE FUNCTION public.fn_atendimento_depois()
RETURNS trigger
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $$
BEGIN
  IF tg_op = 'INSERT' THEN
    PERFORM fn_hist_registrar(new.id_atendimento, 'criado', NULL, new.status);
    PERFORM fn_hist_registrar(new.id_atendimento, 'protocolo_gerado', NULL, new.numero_protocolo,
                              NULL, TRUE);
    RETURN NULL;
  END IF;

  IF new.status IS DISTINCT FROM old.status THEN
    PERFORM fn_hist_registrar(new.id_atendimento, 'status_alterado', old.status, new.status);

    -- A condição impede criação em atualizações posteriores do atendimento.
    IF new.status = 'resolvido' THEN
      INSERT INTO public.pesquisa_satisfacao (
        id_atendimento
      )
      VALUES (
        new.id_atendimento
      )
      ON CONFLICT (id_atendimento) DO NOTHING;
    END IF;
  END IF;

  IF new.destinado_a IS DISTINCT FROM old.destinado_a
     OR new.id_distribuidor IS DISTINCT FROM old.id_distribuidor THEN
    PERFORM fn_hist_registrar(new.id_atendimento, 'destinado',
      concat_ws(':', old.destinado_a, old.id_distribuidor::text),
      concat_ws(':', new.destinado_a, new.id_distribuidor::text));
  END IF;
  IF new.id_tecnico_responsavel IS DISTINCT FROM old.id_tecnico_responsavel THEN
    PERFORM fn_hist_registrar(new.id_atendimento, 'atribuido',
      old.id_tecnico_responsavel::text, coalesce(new.id_tecnico_responsavel::text, 'nenhum'));
  END IF;
  IF new.deletado_em IS NOT NULL AND old.deletado_em IS NULL THEN
    PERFORM fn_hist_registrar(new.id_atendimento, 'excluido', NULL, 'exclusao_logica');
  END IF;
  RETURN NULL;
END;
$$;

-- Corrige dados anteriores à instalação da função. Linhas excluídas logicamente
-- não recebem pesquisa. A constraint única também protege contra concorrência
-- com uma transição para resolvido ocorrida durante este backfill.
INSERT INTO public.pesquisa_satisfacao (
  id_atendimento
)
SELECT a.id_atendimento
  FROM public.atendimento AS a
 WHERE a.status = 'resolvido'
   AND a.deletado_em IS NULL
ON CONFLICT (id_atendimento) DO NOTHING;

COMMIT;

-- =============================================================================
-- ROLLBACK DOCUMENTADO (manual; não executar automaticamente)
--
-- Para remover somente o comportamento novo, reaplique a definição original abaixo
-- em uma transação. CREATE OR REPLACE conserva o proprietário postgres e os ACLs
-- existentes; a definição mantém SECURITY DEFINER e o search_path original.
--
-- Este rollback NÃO apaga pesquisas. Pesquisas criadas pela migration e pesquisas
-- legítimas ficam indistinguíveis; removê-las por data ou status poderia apagar
-- respostas/dados válidos. As pesquisas em branco podem permanecer para uso futuro.
--
-- BEGIN;
-- CREATE OR REPLACE FUNCTION public.fn_atendimento_depois()
-- RETURNS trigger
-- LANGUAGE plpgsql
-- SECURITY DEFINER
-- SET search_path = public, pg_temp
-- AS $$
-- begin
--   if tg_op = 'INSERT' then
--     perform fn_hist_registrar(new.id_atendimento, 'criado', null, new.status);
--     perform fn_hist_registrar(new.id_atendimento, 'protocolo_gerado', null, new.numero_protocolo,
--                               null, true);
--     return null;
--   end if;
--
--   if new.status is distinct from old.status then
--     perform fn_hist_registrar(new.id_atendimento, 'status_alterado', old.status, new.status);
--   end if;
--   if new.destinado_a is distinct from old.destinado_a
--      or new.id_distribuidor is distinct from old.id_distribuidor then
--     perform fn_hist_registrar(new.id_atendimento, 'destinado',
--       concat_ws(':', old.destinado_a, old.id_distribuidor::text),
--       concat_ws(':', new.destinado_a, new.id_distribuidor::text));
--   end if;
--   if new.id_tecnico_responsavel is distinct from old.id_tecnico_responsavel then
--     perform fn_hist_registrar(new.id_atendimento, 'atribuido',
--       old.id_tecnico_responsavel::text, coalesce(new.id_tecnico_responsavel::text, 'nenhum'));
--   end if;
--   if new.deletado_em is not null and old.deletado_em is null then
--     perform fn_hist_registrar(new.id_atendimento, 'excluido', null, 'exclusao_logica');
--   end if;
--   return null;
-- end
-- $$;
-- COMMIT;
