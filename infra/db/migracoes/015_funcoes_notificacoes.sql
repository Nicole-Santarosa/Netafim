-- =============================================================================
-- Migration 015: chaves de origem e criação segura de notificações.
--
-- Não faz backfill: notificações existentes mantêm chave_origem = NULL e não
-- participam do índice de idempotência. A função sincronizado será adicionada
-- em outra migration e é recusada explicitamente aqui.
-- Aplicar como proprietário controlado do esquema. A migration 016 já foi
-- aplicada. Até a aplicação da migration 018, app_django ainda pode fazer
-- INSERT diretamente em public.notificacao. A migration 018 fará o REVOKE
-- INSERT; essa revogação ainda não foi aplicada e não deve ser feita aqui.
-- cadastro_aprovado é solicitado pelo trigger fn_usuario_depois da migration
-- 017; sua chave é a data_aprovacao UTC do próprio usuário aprovado.
-- =============================================================================

BEGIN;

ALTER TABLE public.notificacao
  ADD COLUMN chave_origem text;

COMMENT ON COLUMN public.notificacao.chave_origem IS
  'Identificador persistente do evento de origem, usado para deduplicar notificações; legado permanece NULL.';

CREATE UNIQUE INDEX ux_notificacao_usuario_tipo_chave_origem
  ON public.notificacao (id_usuario, tipo, chave_origem)
  WHERE chave_origem IS NOT NULL;

CREATE OR REPLACE FUNCTION public.app_admins_netafim_ativos()
RETURNS TABLE (id_usuario integer)
LANGUAGE plpgsql
STABLE
SECURITY DEFINER
SET search_path = public, pg_temp
AS $function$
BEGIN
  IF public.app_usuario_ativo() IS NOT TRUE THEN
    RAISE EXCEPTION 'ator ausente ou inativo' USING ERRCODE = '42501';
  END IF;

  -- A função canônica também verifica situação ativa e exclusão lógica.
  RETURN QUERY
    SELECT u.id_usuario
      FROM public.usuario AS u
     WHERE public.fn_usuario_e_admin_netafim(u.id_usuario)
     ORDER BY u.id_usuario;
END;
$function$;

CREATE OR REPLACE FUNCTION public.app_criar_notificacao(
  p_id_usuario integer,
  p_tipo text,
  p_id_atendimento uuid
)
RETURNS integer
LANGUAGE plpgsql
SECURITY DEFINER
SET search_path = public, pg_temp
AS $function$
DECLARE
  v_ator integer := public.app_usuario_id();
  v_mensagem text;
  v_chave_origem text;
  v_id_solicitante integer;
  v_id_tecnico integer;
  v_id_atualizado_por integer;
  v_status text;
  v_id_notificacao integer;
  v_id_pesquisa integer;
  v_id_evento bigint;
  v_id_agendamento integer;
  v_id_criado_por integer;
  v_id_aprovado_por integer;
  v_data_aprovacao timestamptz;
BEGIN
  IF v_ator IS NULL OR public.app_usuario_ativo() IS NOT TRUE THEN
    RAISE EXCEPTION 'ator ausente ou inativo' USING ERRCODE = '42501';
  END IF;

  IF p_tipo = 'sincronizado' THEN
    RAISE EXCEPTION 'o tipo sincronizado ainda não é suportado pela migration 015'
      USING ERRCODE = '0A000';
  END IF;

  IF p_tipo IS NULL OR p_tipo NOT IN (
    'novo_atendimento', 'atribuido', 'agendado',
    'cadastro_aprovado', 'avaliacao_pendente'
  ) THEN
    RAISE EXCEPTION 'tipo de notificação inválido' USING ERRCODE = '23514';
  END IF;

  PERFORM 1
    FROM public.usuario AS u
   WHERE u.id_usuario = p_id_usuario
     AND u.situacao = 'ativo'
     AND u.deletado_em IS NULL
   FOR SHARE;
  IF p_id_usuario IS NULL OR NOT FOUND THEN
    RAISE EXCEPTION 'destinatário inexistente ou inativo' USING ERRCODE = '23514';
  END IF;

  CASE p_tipo
    WHEN 'cadastro_aprovado' THEN
      IF p_id_atendimento IS NOT NULL THEN
        RAISE EXCEPTION 'cadastro_aprovado não aceita atendimento' USING ERRCODE = '23514';
      END IF;
      -- A aprovação é notificada pelo gatilho fn_usuario_depois (migration 017).
      -- Não permita que uma chamada direta de app_django gere notificações de
      -- aprovações antigas; a chamada legítima ocorre dentro do contexto de trigger.
      IF pg_catalog.pg_trigger_depth() = 0 THEN
        RAISE EXCEPTION 'cadastro_aprovado só pode ser solicitado por um gatilho de aprovação'
          USING ERRCODE = '42501';
      END IF;
      IF public.app_eh_admin_netafim() IS NOT TRUE
         OR public.app_tem_permissao('aprovar_cadastro') IS NOT TRUE THEN
        RAISE EXCEPTION 'somente um Netafim Admin autorizado pode notificar aprovação'
          USING ERRCODE = '42501';
      END IF;

      -- A migration 017 chamará esta função na transição pendente -> ativo.
      -- Usa a data da própria aprovação, não uma busca de eventos de auditoria.
      SELECT u.id_aprovado_por, u.data_aprovacao
        INTO v_id_aprovado_por, v_data_aprovacao
        FROM public.usuario AS u
       WHERE u.id_usuario = p_id_usuario
         AND u.situacao = 'ativo'
         AND u.deletado_em IS NULL
       FOR SHARE;
      IF NOT FOUND
         OR v_id_aprovado_por IS DISTINCT FROM v_ator
         OR v_data_aprovacao IS NULL THEN
        RAISE EXCEPTION 'destinatário não foi aprovado pelo ator atual'
          USING ERRCODE = '42501';
      END IF;
      v_chave_origem := to_char(
        v_data_aprovacao AT TIME ZONE 'UTC',
        'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'
      );
      v_mensagem := 'Seu cadastro foi aprovado.';

    WHEN 'novo_atendimento' THEN
      IF p_id_atendimento IS NULL THEN
        RAISE EXCEPTION 'novo_atendimento exige um atendimento' USING ERRCODE = '23514';
      END IF;
      SELECT a.id_solicitante, a.id_tecnico_responsavel, a.status,
             a.id_atualizado_por
        INTO v_id_solicitante, v_id_tecnico, v_status, v_id_atualizado_por
        FROM public.atendimento AS a
       WHERE a.id_atendimento = p_id_atendimento
         AND a.deletado_em IS NULL
       FOR SHARE;
      IF NOT FOUND THEN
        RAISE EXCEPTION 'atendimento inexistente ou excluído' USING ERRCODE = '23514';
      END IF;
      IF v_status <> 'aberto'
         OR p_id_usuario = v_id_solicitante
         OR public.fn_usuario_e_admin_netafim(p_id_usuario) IS NOT TRUE
         OR v_ator IS DISTINCT FROM v_id_solicitante THEN
        RAISE EXCEPTION 'destinatário ou ator não autorizado para novo_atendimento'
          USING ERRCODE = '42501';
      END IF;
      v_chave_origem := p_id_atendimento::text;
      v_mensagem := 'Novo atendimento disponível para análise.';

    WHEN 'atribuido' THEN
      IF p_id_atendimento IS NULL THEN
        RAISE EXCEPTION 'atribuido exige um atendimento' USING ERRCODE = '23514';
      END IF;
      SELECT a.id_solicitante, a.id_tecnico_responsavel, a.status,
             a.id_atualizado_por
        INTO v_id_solicitante, v_id_tecnico, v_status, v_id_atualizado_por
        FROM public.atendimento AS a
       WHERE a.id_atendimento = p_id_atendimento
         AND a.deletado_em IS NULL
       FOR SHARE;
      IF NOT FOUND THEN
        RAISE EXCEPTION 'atendimento inexistente ou excluído' USING ERRCODE = '23514';
      END IF;
      IF p_id_usuario IS DISTINCT FROM v_id_tecnico
         OR v_id_tecnico IS NULL
         OR public.app_atendimento_operavel(p_id_atendimento) IS NOT TRUE
         OR public.app_tem_permissao('vincular_tecnico') IS NOT TRUE THEN
        RAISE EXCEPTION 'destinatário ou ator não autorizado para atribuido'
          USING ERRCODE = '42501';
      END IF;

      -- O evento mais recente precisa ser uma atribuição ao responsável atual.
      -- Não se busca apenas a última linha que coincida, pois isso aceitaria
      -- eventos antigos após uma desatribuição ou troca de técnico.
      SELECT h.id_historico
        INTO v_id_evento
        FROM public.historico_atendimento AS h
       WHERE h.id_atendimento = p_id_atendimento
         AND h.tipo_evento = 'atribuido'
       ORDER BY h.id_historico DESC
       LIMIT 1;
      IF NOT FOUND OR NOT EXISTS (
        SELECT 1
          FROM public.historico_atendimento AS h
         WHERE h.id_historico = v_id_evento
           AND h.valor_novo = p_id_usuario::text
      ) THEN
        RAISE EXCEPTION 'não foi encontrada atribuição vigente para o destinatário'
          USING ERRCODE = '23514';
      END IF;
      v_chave_origem := v_id_evento::text;
      v_mensagem := 'Um atendimento foi atribuído a você.';

    WHEN 'agendado' THEN
      IF p_id_atendimento IS NULL THEN
        RAISE EXCEPTION 'agendado exige um atendimento' USING ERRCODE = '23514';
      END IF;
      SELECT a.id_solicitante, a.id_tecnico_responsavel, a.status,
             a.id_atualizado_por
        INTO v_id_solicitante, v_id_tecnico, v_status, v_id_atualizado_por
        FROM public.atendimento AS a
       WHERE a.id_atendimento = p_id_atendimento
         AND a.deletado_em IS NULL
       FOR SHARE;
      IF NOT FOUND THEN
        RAISE EXCEPTION 'atendimento inexistente ou excluído' USING ERRCODE = '23514';
      END IF;
      IF p_id_usuario IS DISTINCT FROM v_id_solicitante
         OR v_status <> 'agendado'
         OR public.app_atendimento_operavel(p_id_atendimento) IS NOT TRUE THEN
        RAISE EXCEPTION 'destinatário ou atendimento não autorizado para agendado'
          USING ERRCODE = '42501';
      END IF;
      SELECT g.id_agendamento, g.id_criado_por
        INTO v_id_agendamento, v_id_criado_por
        FROM public.agendamento AS g
       WHERE g.id_atendimento = p_id_atendimento
         AND g.status = 'ativo'
         AND g.deletado_em IS NULL
       FOR SHARE;
      IF NOT FOUND THEN
        RAISE EXCEPTION 'agendamento ativo não encontrado' USING ERRCODE = '23514';
      END IF;
      IF v_id_criado_por IS DISTINCT FROM v_ator THEN
        RAISE EXCEPTION 'ator não corresponde a quem criou o agendamento ativo'
          USING ERRCODE = '42501';
      END IF;
      v_chave_origem := v_id_agendamento::text;
      v_mensagem := 'Atendimento agendado.';

    WHEN 'avaliacao_pendente' THEN
      IF p_id_atendimento IS NULL THEN
        RAISE EXCEPTION 'avaliacao_pendente exige um atendimento' USING ERRCODE = '23514';
      END IF;
      -- A resposta bloqueia primeiro a pesquisa e depois o atendimento. Manter
      -- essa ordem reduz risco de deadlock com fn_registrar_resposta_pesquisa.
      SELECT ps.id_pesquisa
        INTO v_id_pesquisa
        FROM public.pesquisa_satisfacao AS ps
       WHERE ps.id_atendimento = p_id_atendimento
         AND (ps.id_usuario_respondente IS NULL
              OR ps.id_usuario_respondente = p_id_usuario)
         AND ps.data_resposta IS NULL
       FOR SHARE;
      IF NOT FOUND THEN
        RAISE EXCEPTION 'pesquisa pendente não encontrada para destinatário e atendimento'
          USING ERRCODE = '23514';
      END IF;
      SELECT a.id_solicitante, a.id_tecnico_responsavel, a.status,
             a.id_atualizado_por
        INTO v_id_solicitante, v_id_tecnico, v_status, v_id_atualizado_por
        FROM public.atendimento AS a
       WHERE a.id_atendimento = p_id_atendimento
         AND a.deletado_em IS NULL
       FOR SHARE;
      IF NOT FOUND THEN
        RAISE EXCEPTION 'atendimento inexistente ou excluído' USING ERRCODE = '23514';
      END IF;
      IF p_id_usuario IS DISTINCT FROM v_id_solicitante
         OR v_status <> 'resolvido'
         OR v_id_atualizado_por IS DISTINCT FROM v_ator
         OR public.app_tem_permissao('responder_atendimento') IS NOT TRUE
         OR public.app_atendimento_operavel(p_id_atendimento) IS NOT TRUE THEN
        RAISE EXCEPTION 'destinatário ou atendimento não autorizado para avaliacao_pendente'
          USING ERRCODE = '42501';
      END IF;
      v_chave_origem := v_id_pesquisa::text;
      v_mensagem := 'Há uma avaliação de atendimento pendente.';
  END CASE;

  IF v_chave_origem IS NULL THEN
    RAISE EXCEPTION 'não foi possível determinar chave de origem para %', p_tipo
      USING ERRCODE = '23514';
  END IF;

  INSERT INTO public.notificacao (
    id_usuario, id_atendimento, tipo, mensagem, chave_origem
  )
  VALUES (
    p_id_usuario, p_id_atendimento, p_tipo, v_mensagem, v_chave_origem
  )
  ON CONFLICT (id_usuario, tipo, chave_origem)
    WHERE chave_origem IS NOT NULL
  DO NOTHING
  RETURNING id_notificacao INTO v_id_notificacao;

  IF v_id_notificacao IS NOT NULL THEN
    RETURN v_id_notificacao;
  END IF;

  -- Under READ COMMITTED this statement sees a committed winner after the
  -- unique-index conflict wait. Under a fixed snapshot, or if the row vanishes,
  -- raise retryable serialization failure instead of returning NULL.
  SELECT n.id_notificacao
    INTO v_id_notificacao
    FROM public.notificacao AS n
   WHERE n.id_usuario = p_id_usuario
     AND n.tipo = p_tipo
     AND n.chave_origem = v_chave_origem;
  IF NOT FOUND THEN
    RAISE EXCEPTION 'conflito de notificação sem linha visível; repita a transação'
      USING ERRCODE = '40001';
  END IF;
  RETURN v_id_notificacao;
END;
$function$;

REVOKE ALL ON FUNCTION public.app_admins_netafim_ativos() FROM PUBLIC;
REVOKE ALL ON FUNCTION public.app_criar_notificacao(integer, text, uuid) FROM PUBLIC;
GRANT EXECUTE ON FUNCTION public.app_admins_netafim_ativos() TO app_django;
GRANT EXECUTE ON FUNCTION public.app_criar_notificacao(integer, text, uuid) TO app_django;

COMMIT;
