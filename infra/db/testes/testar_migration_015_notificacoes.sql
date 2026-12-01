-- =============================================================================
-- Teste transacional da migration 015. Execute como proprietário do schema
-- (por exemplo, postgres) somente depois de aplicar 014, 015 e 017, nessa ordem,
-- no banco local. A aprovação é testada pelo fn_usuario_depois real da 017.
-- O teste termina em ROLLBACK e não restaura sequences: identities e seq_sync
-- podem avançar, mesmo que as linhas de teste sejam desfeitas.
--
-- Pré-requisitos: um Netafim Admin ativo com vincular_tecnico e aprovar_cadastro,
-- um solicitante cliente ativo sem vincular_tecnico e um técnico ativo distinto,
-- um cliente existente e perfil
-- de usuário cliente. O teste cria um cadastro pendente temporário e aprova-o.
-- Não use o banco compartilhado.
-- =============================================================================

BEGIN;
SET LOCAL app.acao_sistema = 'on';

CREATE TEMP TABLE _teste_015_ids (
  solicitante integer NOT NULL,
  admin integer NOT NULL,
  tecnico integer NOT NULL,
  sem_permissao integer NOT NULL,
  id_cliente integer NOT NULL,
  perfil_cliente integer NOT NULL,
  atendimento_novo uuid NOT NULL,
  atendimento_atribuido uuid NOT NULL,
  atendimento_agendado uuid NOT NULL,
  atendimento_sem_historico uuid NOT NULL,
  usuario_aprovado integer
) ON COMMIT DROP;

CREATE TEMP TABLE _teste_015_aprovacao_retorno (
  id_primeira integer NOT NULL,
  id_repetida integer NOT NULL
) ON COMMIT DROP;

-- Complementa o teste do gatilho real da 017: depois da chamada feita por
-- fn_usuario_depois, chama de novo no mesmo evento para verificar deduplicação.
CREATE FUNCTION pg_temp.teste_m015_notificar_aprovacao()
RETURNS trigger
LANGUAGE plpgsql
AS $test_trigger$
DECLARE
  v_id integer;
  v_id_repetido integer;
  v_chave text;
BEGIN
  IF old.situacao = 'pendente' AND new.situacao = 'ativo' THEN
    v_chave := to_char(
      new.data_aprovacao AT TIME ZONE 'UTC',
      'YYYY-MM-DD"T"HH24:MI:SS.US"Z"'
    );
    SELECT n.id_notificacao INTO v_id
      FROM public.notificacao n
     WHERE n.id_usuario = new.id_usuario
       AND n.tipo = 'cadastro_aprovado'
       AND n.chave_origem = v_chave;
    IF NOT FOUND THEN
      RAISE EXCEPTION 'fn_usuario_depois real não criou a notificação de aprovação';
    END IF;
    v_id_repetido := public.app_criar_notificacao(new.id_usuario, 'cadastro_aprovado', NULL);
    INSERT INTO pg_temp._teste_015_aprovacao_retorno (id_primeira, id_repetida)
    VALUES (v_id, v_id_repetido);
  END IF;
  RETURN NULL;
END;
$test_trigger$;

CREATE TRIGGER zz_test_m015_cadastro_aprovado
AFTER UPDATE OF situacao ON public.usuario
FOR EACH ROW EXECUTE FUNCTION pg_temp.teste_m015_notificar_aprovacao();

DO $test_privileges$
DECLARE
  v_func regprocedure;
  v_public_exec boolean;
BEGIN
  FOREACH v_func IN ARRAY ARRAY[
    'public.app_criar_notificacao(integer,text,uuid)'::regprocedure,
    'public.app_admins_netafim_ativos()'::regprocedure
  ] LOOP
    IF has_function_privilege('app_django', v_func, 'EXECUTE') IS NOT TRUE THEN
      RAISE EXCEPTION 'app_django não possui EXECUTE em %', v_func;
    END IF;

    -- PUBLIC é o grantee OID 0, não uma role nomeada para has_function_privilege.
    SELECT EXISTS (
      SELECT 1
        FROM pg_catalog.pg_proc p
        CROSS JOIN LATERAL pg_catalog.aclexplode(
          coalesce(p.proacl, pg_catalog.acldefault('f', p.proowner))
        ) acl
       WHERE p.oid = v_func
         AND acl.grantee = 0
         AND acl.privilege_type = 'EXECUTE'
    ) INTO v_public_exec;
    IF v_public_exec THEN
      RAISE EXCEPTION 'PUBLIC possui EXECUTE em %', v_func;
    END IF;
  END LOOP;
END;
$test_privileges$;

DO $test_setup$
DECLARE
  v_solicitante integer;
  v_admin integer;
  v_tecnico integer;
  v_sem_permissao integer;
  v_cliente integer;
  v_perfil_cliente integer;
  v_novo uuid := gen_random_uuid();
  v_atribuido uuid := gen_random_uuid();
  v_agendado uuid := gen_random_uuid();
  v_sem_historico uuid := gen_random_uuid();
  v_aprovado integer;
  v_definicao_fn_usuario_depois text;
BEGIN
  SELECT u.id_usuario INTO v_admin
    FROM public.usuario u
    JOIN public.perfil p ON p.id_perfil = u.id_perfil
    JOIN public.perfil_permissao pp ON pp.id_perfil = p.id_perfil
    JOIN public.permissao pe ON pe.id_permissao = pp.id_permissao
   WHERE u.situacao = 'ativo' AND u.deletado_em IS NULL
     AND p.tipo_organizacao = 'netafim' AND p.nivel = 'admin'
     AND pe.codigo = 'vincular_tecnico'
     AND EXISTS (
       SELECT 1
         FROM public.perfil_permissao pp2
         JOIN public.permissao pe2 ON pe2.id_permissao = pp2.id_permissao
        WHERE pp2.id_perfil = p.id_perfil
          AND pe2.codigo = 'aprovar_cadastro'
     )
   ORDER BY u.id_usuario LIMIT 1;
  SELECT u.id_usuario INTO v_solicitante
    FROM public.usuario u
    JOIN public.perfil p ON p.id_perfil = u.id_perfil
   WHERE u.situacao = 'ativo' AND u.deletado_em IS NULL
     AND u.id_usuario IS DISTINCT FROM v_admin
     AND p.tipo_organizacao = 'cliente'
     AND p.nivel = 'usuario'
     AND NOT EXISTS (
       SELECT 1
         FROM public.perfil_permissao pp
         JOIN public.permissao pe ON pe.id_permissao = pp.id_permissao
        WHERE pp.id_perfil = u.id_perfil
          AND pe.codigo = 'vincular_tecnico'
     )
   ORDER BY u.id_usuario LIMIT 1;
  SELECT u.id_usuario INTO v_tecnico
    FROM public.usuario u
   WHERE u.situacao = 'ativo' AND u.deletado_em IS NULL
     AND u.id_usuario NOT IN (v_admin, v_solicitante)
   ORDER BY u.id_usuario LIMIT 1;
  -- O solicitante é também o ator negativo: pode operar o próprio
  -- atendimento, mas seu perfil não possui vincular_tecnico.
  v_sem_permissao := v_solicitante;
  SELECT c.id_cliente INTO v_cliente FROM public.cliente c ORDER BY c.id_cliente LIMIT 1;
  SELECT p.id_perfil INTO v_perfil_cliente
    FROM public.perfil p
   WHERE p.tipo_organizacao = 'cliente' AND p.nivel = 'usuario'
   ORDER BY p.id_perfil LIMIT 1;

  IF v_admin IS NULL OR v_solicitante IS NULL OR v_tecnico IS NULL
     OR v_sem_permissao IS NULL OR v_cliente IS NULL OR v_perfil_cliente IS NULL THEN
    RAISE EXCEPTION 'Fixtures ausentes: admin com vincular_tecnico/aprovar_cadastro, solicitante cliente ativo sem vincular_tecnico, técnico ativo, cliente e perfil cliente/usuario.';
  END IF;

  INSERT INTO pg_temp._teste_015_ids VALUES
    (v_solicitante, v_admin, v_tecnico, v_sem_permissao,
     v_cliente, v_perfil_cliente, v_novo, v_atribuido, v_agendado,
     v_sem_historico, NULL);

  PERFORM set_config('app.current_user_id', v_admin::text, true);

  INSERT INTO public.atendimento (
    id_atendimento, numero_protocolo, origem, motivo, id_solicitante,
    area_setor, contato_solicitante
  ) VALUES
    (v_novo, 'OS-0000', 'netafim', 'duvidas', v_solicitante, 'pos_venda', '11999999999'),
    (v_atribuido, 'OS-0000', 'netafim', 'duvidas', v_solicitante, 'pos_venda', '11999999999'),
    (v_agendado, 'OS-0000', 'netafim', 'duvidas', v_solicitante, 'pos_venda', '11999999999');

  UPDATE public.atendimento
     SET id_tecnico_responsavel = v_tecnico
   WHERE id_atendimento = v_atribuido;

  UPDATE public.atendimento
     SET destinado_a = 'netafim', status = 'destinado'
   WHERE id_atendimento = v_agendado;
  INSERT INTO public.agendamento (id_atendimento, data_hora_agendada, id_criado_por)
  VALUES (v_agendado, now() + interval '1 day', v_admin);
  UPDATE public.atendimento SET status = 'agendado' WHERE id_atendimento = v_agendado;

  -- Usuário temporário de cliente: a aprovação é registrada pelos gatilhos
  -- reais de usuario e log_auditoria sob o ator admin deste teste.
  INSERT INTO public.usuario (nome, email, password, situacao)
  VALUES ('Teste migration 015',
          'migration-015-' || gen_random_uuid()::text || '@example.invalid',
          '!migration-015-test', 'pendente')
  RETURNING id_usuario INTO v_aprovado;
  SELECT pg_get_functiondef('public.fn_usuario_depois()'::regprocedure)
    INTO v_definicao_fn_usuario_depois;
  IF position('app_criar_notificacao' IN lower(v_definicao_fn_usuario_depois)) = 0 THEN
    RAISE EXCEPTION 'Pré-condição ausente: aplique a migration 017 antes deste cenário de aprovação real.';
  END IF;
  PERFORM set_config('app.acao_sistema', 'off', true);
  UPDATE public.usuario
     SET situacao = 'ativo', tipo_organizacao = 'cliente',
         id_perfil = v_perfil_cliente, id_cliente = v_cliente,
         id_aprovado_por = v_admin, data_aprovacao = now()
   WHERE id_usuario = v_aprovado;
  PERFORM set_config('app.acao_sistema', 'on', true);
  UPDATE pg_temp._teste_015_ids SET usuario_aprovado = v_aprovado;

  -- Atendimento inconsistente apenas para provar falha fechada quando não há
  -- evento de atribuição. O AFTER trigger é restaurado antes de chamar a função.
  EXECUTE 'ALTER TABLE public.atendimento DISABLE TRIGGER trg_atendimento_depois';
  INSERT INTO public.atendimento (
    id_atendimento, numero_protocolo, origem, motivo, id_solicitante,
    area_setor, contato_solicitante, id_tecnico_responsavel
  ) VALUES
    (v_sem_historico, 'OS-0000', 'netafim', 'duvidas', v_solicitante,
     'pos_venda', '11999999999', v_tecnico);
  EXECUTE 'ALTER TABLE public.atendimento ENABLE TRIGGER trg_atendimento_depois';
END;
$test_setup$;

DO $test_cases$
DECLARE
  t record;
  v_id integer;
  v_id_repetido integer;
  v_chave text;
  v_total integer;
  v_id_agendamento integer;
  v_id_novo_agendamento integer;
  v_id_pesquisa integer;
  v_id_evento_origem bigint;
  v_mensagem text;
  v_sync_seq_antes bigint;
  v_sync_seq_depois bigint;
BEGIN
  SELECT * INTO t FROM pg_temp._teste_015_ids;

  -- A função auxiliar só retorna IDs de administradores ativos.
  PERFORM set_config('app.current_user_id', t.admin::text, true);
  IF EXISTS (
    SELECT 1
      FROM public.app_admins_netafim_ativos() admins
      JOIN public.usuario u ON u.id_usuario = admins.id_usuario
     WHERE u.situacao <> 'ativo' OR u.deletado_em IS NOT NULL
        OR public.fn_usuario_e_admin_netafim(u.id_usuario) IS NOT TRUE
  ) THEN
    RAISE EXCEPTION 'app_admins_netafim_ativos retornou usuário fora do critério';
  END IF;

  -- Ator nulo deve ser recusado mesmo com destinatário e evento válidos.
  PERFORM set_config('app.current_user_id', '', true);
  BEGIN
    PERFORM public.app_criar_notificacao(
      (SELECT id_usuario FROM public.usuario u
        WHERE public.fn_usuario_e_admin_netafim(u.id_usuario)
        ORDER BY u.id_usuario LIMIT 1), 'novo_atendimento', t.atendimento_novo);
    RAISE EXCEPTION 'ator nulo deveria ser recusado';
  EXCEPTION WHEN SQLSTATE '42501' THEN NULL;
  END;

  -- novo_atendimento, chave UUID, texto exato, deduplicação e retorno original.
  PERFORM set_config('app.current_user_id', t.solicitante::text, true);
  SELECT a.sync_seq INTO v_sync_seq_antes FROM public.atendimento a
   WHERE a.id_atendimento = t.atendimento_novo;
  v_id := public.app_criar_notificacao(
    (SELECT id_usuario FROM public.usuario u
      WHERE public.fn_usuario_e_admin_netafim(u.id_usuario)
      ORDER BY u.id_usuario LIMIT 1), 'novo_atendimento', t.atendimento_novo);
  v_id_repetido := public.app_criar_notificacao(
    (SELECT id_usuario FROM public.usuario u
      WHERE public.fn_usuario_e_admin_netafim(u.id_usuario)
      ORDER BY u.id_usuario LIMIT 1), 'novo_atendimento', t.atendimento_novo);
  IF v_id IS DISTINCT FROM v_id_repetido THEN
    RAISE EXCEPTION 'novo_atendimento repetido não retornou o ID original';
  END IF;
  SELECT a.sync_seq INTO v_sync_seq_depois FROM public.atendimento a
   WHERE a.id_atendimento = t.atendimento_novo;
  IF v_sync_seq_depois IS DISTINCT FROM v_sync_seq_antes THEN
    RAISE EXCEPTION 'a criação da notificação alterou sync_seq do atendimento';
  END IF;
  SELECT chave_origem, mensagem INTO v_chave, v_mensagem
    FROM public.notificacao WHERE id_notificacao = v_id;
  IF v_chave <> t.atendimento_novo::text
     OR v_mensagem <> 'Novo atendimento disponível para análise.' THEN
    RAISE EXCEPTION 'chave ou mensagem incorreta para novo_atendimento';
  END IF;

  -- O solicitante não recebe a própria notificação.
  BEGIN
    PERFORM public.app_criar_notificacao(t.solicitante, 'novo_atendimento', t.atendimento_novo);
    RAISE EXCEPTION 'novo_atendimento deveria recusar notificar o solicitante';
  EXCEPTION WHEN SQLSTATE '42501' THEN NULL;
  END;

  -- atribuido usa o ID do evento mais recente e confirma destinatário vigente.
  PERFORM set_config('app.current_user_id', t.admin::text, true);
  SELECT h.id_historico INTO v_id_evento_origem
    FROM public.historico_atendimento h
   WHERE h.id_atendimento = t.atendimento_atribuido
     AND h.tipo_evento = 'atribuido'
   ORDER BY h.id_historico DESC LIMIT 1;
  v_id := public.app_criar_notificacao(t.tecnico, 'atribuido', t.atendimento_atribuido);
  SELECT chave_origem, mensagem INTO v_chave, v_mensagem
    FROM public.notificacao WHERE id_notificacao = v_id;
  IF v_chave <> v_id_evento_origem::text
     OR v_mensagem <> 'Um atendimento foi atribuído a você.' THEN
    RAISE EXCEPTION 'chave ou mensagem incorreta para atribuido';
  END IF;
  v_id_repetido := public.app_criar_notificacao(t.tecnico, 'atribuido', t.atendimento_atribuido);
  IF v_id_repetido <> v_id THEN RAISE EXCEPTION 'atribuição duplicada'; END IF;

  -- Perfil sem permissão é recusado mesmo quando o destinatário é o técnico atual.
  PERFORM set_config('app.current_user_id', t.sem_permissao::text, true);
  BEGIN
    PERFORM public.app_criar_notificacao(t.tecnico, 'atribuido', t.atendimento_atribuido);
    RAISE EXCEPTION 'ator sem vincular_tecnico deveria ser recusado';
  EXCEPTION WHEN SQLSTATE '42501' THEN NULL;
  END;
  PERFORM set_config('app.current_user_id', t.admin::text, true);

  -- Sem histórico atribuível, a função falha e não cria linha.
  BEGIN
    PERFORM public.app_criar_notificacao(t.tecnico, 'atribuido', t.atendimento_sem_historico);
    RAISE EXCEPTION 'atribuição sem evento de histórico deveria falhar';
  EXCEPTION WHEN SQLSTATE '23514' THEN NULL;
  END;
  SELECT count(*) INTO v_total FROM public.notificacao n
   WHERE n.id_usuario = t.tecnico AND n.tipo = 'atribuido'
     AND n.id_atendimento = t.atendimento_sem_historico;
  IF v_total <> 0 THEN RAISE EXCEPTION 'evento sem chave criou notificação'; END IF;

  -- agendado usa a identidade do agendamento ativo.
  v_id := public.app_criar_notificacao(t.solicitante, 'agendado', t.atendimento_agendado);
  SELECT g.id_agendamento INTO v_id_agendamento FROM public.agendamento g
   WHERE g.id_atendimento = t.atendimento_agendado
     AND g.status = 'ativo' AND g.deletado_em IS NULL;
  SELECT chave_origem, mensagem INTO v_chave, v_mensagem
    FROM public.notificacao WHERE id_notificacao = v_id;
  IF v_chave <> v_id_agendamento::text OR v_mensagem <> 'Atendimento agendado.' THEN
    RAISE EXCEPTION 'chave ou mensagem incorreta para agendado';
  END IF;
  IF public.app_criar_notificacao(t.solicitante, 'agendado', t.atendimento_agendado) <> v_id THEN
    RAISE EXCEPTION 'repetição do agendamento não retornou o ID original';
  END IF;

  -- O solicitante pode operar o próprio atendimento, mas não criou este
  -- agendamento; a função deve rejeitar esse ator para o evento agendado.
  PERFORM set_config('app.current_user_id', t.solicitante::text, true);
  BEGIN
    PERFORM public.app_criar_notificacao(
      t.solicitante, 'agendado', t.atendimento_agendado);
    RAISE EXCEPTION 'ator diferente do criador do agendamento deveria ser recusado';
  EXCEPTION WHEN SQLSTATE '42501' THEN NULL;
  END;
  PERFORM set_config('app.current_user_id', t.admin::text, true);

  -- Um novo agendamento ativo é outro evento e deve receber outra notificação.
  INSERT INTO public.agendamento (id_atendimento, data_hora_agendada, id_criado_por)
  VALUES (t.atendimento_agendado, now() + interval '2 days', t.admin)
  RETURNING id_agendamento INTO v_id_novo_agendamento;
  v_id_repetido := public.app_criar_notificacao(
    t.solicitante, 'agendado', t.atendimento_agendado);
  IF v_id_repetido = v_id THEN RAISE EXCEPTION 'novo agendamento foi deduplicado com evento anterior'; END IF;
  SELECT chave_origem FROM public.notificacao WHERE id_notificacao = v_id_repetido INTO v_chave;
  IF v_chave <> v_id_novo_agendamento::text THEN
    RAISE EXCEPTION 'a chave não corresponde ao novo agendamento ativo';
  END IF;

  -- A migration 014 cria a pesquisa na transição para resolvido.
  UPDATE public.atendimento SET status = 'em_atendimento'
   WHERE id_atendimento = t.atendimento_agendado;
  EXECUTE 'ALTER TABLE public.atendimento DISABLE TRIGGER trg_atendimento_antes';
  UPDATE public.atendimento
     SET status = 'resolvido',
         data_conclusao = now(),
         id_atualizado_por = t.admin
   WHERE id_atendimento = t.atendimento_agendado;
  EXECUTE 'ALTER TABLE public.atendimento ENABLE TRIGGER trg_atendimento_antes';
  SELECT p.id_pesquisa INTO v_id_pesquisa FROM public.pesquisa_satisfacao p
   WHERE p.id_atendimento = t.atendimento_agendado
     AND p.data_resposta IS NULL;
  IF v_id_pesquisa IS NULL THEN RAISE EXCEPTION 'migration 014 não criou pesquisa pendente'; END IF;

  -- A migration 014 pode deixar o respondente NULL. A relação com o solicitante
  -- é validada pela função contra atendimento.id_solicitante.
  UPDATE public.pesquisa_satisfacao
     SET id_usuario_respondente = NULL
   WHERE id_pesquisa = v_id_pesquisa;

  PERFORM set_config('app.current_user_id', t.solicitante::text, true);
  BEGIN
    PERFORM public.app_criar_notificacao(
      t.solicitante, 'avaliacao_pendente', t.atendimento_agendado);
    RAISE EXCEPTION 'ator diferente de quem resolveu deveria ser recusado';
  EXCEPTION WHEN SQLSTATE '42501' THEN NULL;
  END;
  PERFORM set_config('app.current_user_id', t.admin::text, true);

  v_id := public.app_criar_notificacao(t.solicitante, 'avaliacao_pendente', t.atendimento_agendado);
  SELECT chave_origem, mensagem INTO v_chave, v_mensagem
    FROM public.notificacao WHERE id_notificacao = v_id;
  IF v_chave <> v_id_pesquisa::text
     OR v_mensagem <> 'Há uma avaliação de atendimento pendente.' THEN
    RAISE EXCEPTION 'chave ou mensagem incorreta para avaliacao_pendente';
  END IF;
  IF public.app_criar_notificacao(t.solicitante, 'avaliacao_pendente', t.atendimento_agendado) <> v_id THEN
    RAISE EXCEPTION 'avaliação repetida não retornou o ID original';
  END IF;

  -- Agendamento não deve aceitar um atendimento que já foi finalizado.
  BEGIN
    PERFORM public.app_criar_notificacao(
      t.solicitante, 'agendado', t.atendimento_agendado);
    RAISE EXCEPTION 'agendamento em atendimento resolvido deveria ser recusado';
  EXCEPTION WHEN SQLSTATE '42501' THEN NULL;
  END;

  -- cadastro_aprovado usa data_aprovacao como chave e só é aceito dentro do
  -- trigger de teste que simula a chamada futura de fn_usuario_depois (017).
  PERFORM set_config('app.current_user_id', t.admin::text, true);
  SELECT id_primeira, id_repetida
    INTO v_id, v_id_repetido
    FROM pg_temp._teste_015_aprovacao_retorno;
  IF v_id IS NULL OR v_id_repetido IS NULL OR v_id <> v_id_repetido THEN
    RAISE EXCEPTION 'gatilho de aprovação não criou uma notificação idempotente';
  END IF;
  SELECT chave_origem, mensagem INTO v_chave, v_mensagem
    FROM public.notificacao WHERE id_notificacao = v_id;
  IF v_chave <> (
       SELECT to_char(u.data_aprovacao AT TIME ZONE 'UTC',
                      'YYYY-MM-DD"T"HH24:MI:SS.US"Z"')
         FROM public.usuario u
        WHERE u.id_usuario = (SELECT usuario_aprovado FROM pg_temp._teste_015_ids)
     ) OR v_mensagem <> 'Seu cadastro foi aprovado.' THEN
    RAISE EXCEPTION 'chave ou mensagem incorreta para cadastro_aprovado';
  END IF;
  SELECT count(*) INTO v_total FROM public.notificacao n
   WHERE n.id_notificacao = v_id
     AND n.id_usuario = (SELECT usuario_aprovado FROM pg_temp._teste_015_ids)
     AND n.tipo = 'cadastro_aprovado';
  IF v_total <> 1 THEN
    RAISE EXCEPTION 'gatilho não persistiu exatamente uma notificação de aprovação';
  END IF;

  -- Uma chamada direta não pode recriar espontaneamente a aprovação.
  BEGIN
    PERFORM public.app_criar_notificacao(
      (SELECT usuario_aprovado FROM pg_temp._teste_015_ids), 'cadastro_aprovado', NULL);
    RAISE EXCEPTION 'cadastro_aprovado deveria exigir contexto de trigger';
  EXCEPTION WHEN SQLSTATE '42501' THEN NULL;
  END;
  SELECT count(*) INTO v_total FROM public.notificacao n
   WHERE n.id_usuario = (SELECT usuario_aprovado FROM pg_temp._teste_015_ids)
     AND n.tipo = 'cadastro_aprovado';
  IF v_total <> 1 THEN
    RAISE EXCEPTION 'chamada direta alterou notificações de aprovação';
  END IF;

  -- Tipo recusado com mensagem específica; validações de destinatário ausente
  -- e inativo; tipo sem chave não pode persistir notificação.
  BEGIN
    PERFORM public.app_criar_notificacao(t.solicitante, 'sincronizado', t.atendimento_novo);
    RAISE EXCEPTION 'sincronizado deveria ser recusado';
  EXCEPTION WHEN SQLSTATE '0A000' THEN
    IF SQLERRM NOT LIKE '%sincronizado%015%' THEN RAISE; END IF;
  END;
  BEGIN
    PERFORM public.app_criar_notificacao(2147483647, 'agendado', t.atendimento_agendado);
    RAISE EXCEPTION 'destinatário inexistente deveria ser recusado';
  EXCEPTION WHEN SQLSTATE '23514' THEN NULL;
  END;
  UPDATE public.usuario SET situacao = 'inativo' WHERE id_usuario = t.tecnico;
  BEGIN
    PERFORM public.app_criar_notificacao(t.tecnico, 'atribuido', t.atendimento_atribuido);
    RAISE EXCEPTION 'destinatário inativo deveria ser recusado';
  EXCEPTION WHEN SQLSTATE '23514' THEN NULL;
  END;

  -- Ator inativo deve ser recusado antes de validar o evento.
  PERFORM set_config('app.current_user_id', t.tecnico::text, true);
  BEGIN
    PERFORM public.app_criar_notificacao(
      t.admin, 'novo_atendimento', t.atendimento_novo);
    RAISE EXCEPTION 'ator inativo deveria ser recusado';
  EXCEPTION WHEN SQLSTATE '42501' THEN NULL;
  END;

  SELECT count(*) INTO v_total FROM public.notificacao n
   WHERE n.id_usuario = t.solicitante AND n.tipo = 'sincronizado'
     AND n.id_atendimento = t.atendimento_novo;
  IF v_total <> 0 THEN RAISE EXCEPTION 'sincronizado inseriu notificação'; END IF;
END;
$test_cases$;

-- Nenhuma fixture ou notificação permanece. Sequences/identities podem avançar.
ROLLBACK;

-- Concorrência real não pode ser testada neste bloco de uma sessão transacional.
-- Validação manual local com duas sessões PostgreSQL:
--  1. Prepare e COMMIT um evento legítimo, sem executar o script inteiro acima.
--  2. Nas duas sessões, defina app.current_user_id para o mesmo ator autorizado.
--  3. Chame simultaneamente app_criar_notificacao com o mesmo destinatário,
--     tipo e atendimento. Ambas devem retornar o mesmo id_notificacao; deve
--     existir exatamente uma linha para (id_usuario,tipo,chave_origem).
--  4. Repita sob REPEATABLE READ/SERIALIZABLE; a chamada perdedora pode receber
--     SQLSTATE 40001 e deve repetir a transação inteira.
