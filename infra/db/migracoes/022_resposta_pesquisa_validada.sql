-- =====================================================================
-- Migração 022: o banco valida quem responde a pesquisa de satisfação
--
-- Autor: Rodrigo Almeida (Pessoa 1)
--
-- Número da migração: 022. Escopo combinado com a Pessoa 2 (Rafael) em 28/11/2026.
--
-- Motivo: fn_registrar_resposta_pesquisa() não conferia quem chamava, o status do atendimento
-- nem o prazo, e app_django podia inserir direto em pesquisa_satisfacao (inclusive uma pesquisa
-- já "respondida", que encerra o atendimento).
--
-- O que muda:
--   * fn_registrar_resposta_pesquisa() passa a atender SÓ resposta de usuário logado e recusa:
--     sem usuário logado; sem a permissão responder_atendimento (ou conta que não está ativa);
--     quem não é o solicitante do atendimento; atendimento excluído; pesquisa já respondida;
--     atendimento que não está "resolvido"; prazo vencido (data_conclusao mais
--     fn_prazo_avaliacao_dias()). O respondente gravado é sempre app_usuario_id().
--   * CHECK ck_pesquisa_respondente: sem data_resposta não há respondente. Respondida pode ficar
--     sem respondente (resposta por link).
--   * app_django perde INSERT, UPDATE, DELETE e TRUNCATE em pesquisa_satisfacao; fica a leitura.
--     A criação automática da pesquisa (migração 014) roda em função SECURITY DEFINER e não
--     depende desse privilégio. Conferir isso na versão final da 014.
--   * novo gatilho trg_atendimento_conclusao: data_conclusao passa a ser sempre o relógio do
--     servidor no momento em que o atendimento passa a "resolvido" (valor informado é ignorado,
--     também na abertura, em que fica nula) e depois não muda (erro 23514). Vale para todos os
--     papéis; uma correção administrativa exige desligar o gatilho. Quem resolve sem conexão
--     fica com a data em que o servidor recebeu a mudança.
--
-- Fora desta migração:
--   * resposta por link, sem login (MER/DER, anexo A.4): terá função e migração próprias quando o
--     fluxo do token estiver definido. Até lá, uma resposta sem usuário logado é recusada.
--
-- Depende da 012 (prazo de 30 dias). A guarda recusa rodar se fn_prazo_avaliacao_dias() não for
-- a da 012 ou se o corpo de fn_registrar_resposta_pesquisa() não for o da base nem o desta
-- migração. Pode ser executado mais de uma vez.
--
-- Quem aplica: a Pessoa 1, como dono do esquema, depois do "de acordo" do grupo.
--
-- Aplicado em: pendente
--
-- Como desfazer: reaplicar a função "fn_registrar_resposta_pesquisa" da base
-- (infra/db/base/001_schema_inicial.sql), trocando "create function" por
-- "create or replace function", e executar:
--   alter table public.pesquisa_satisfacao drop constraint if exists ck_pesquisa_respondente;
--   grant insert on public.pesquisa_satisfacao to app_django;
--   drop trigger if exists trg_atendimento_conclusao on public.atendimento;
--   drop function if exists public.fn_atendimento_protege_conclusao();
-- Respostas já registradas permanecem.
-- =====================================================================
begin;
set local lock_timeout = '5s';

do $guarda$
declare
  v_prazo     text;
  v_registrar text;
begin
  select md5(replace(prosrc, chr(13), '')) into v_prazo
    from pg_proc where oid = 'public.fn_prazo_avaliacao_dias()'::regprocedure;
  if v_prazo <> '18864b6a95189b48cf796aa9f1caa521' then
    raise exception 'aplique a 012 antes da 022: fn_prazo_avaliacao_dias não é a da 012 (md5 %). Nada foi alterado.', v_prazo;
  end if;

  select md5(replace(prosrc, chr(13), '')) into v_registrar
    from pg_proc
   where oid = 'public.fn_registrar_resposta_pesquisa(integer,text,smallint,jsonb)'::regprocedure;
  if v_registrar not in ('2da7c4ee3b6c7d2cfa79f4b49d4f2460', '375004d258c62062b84f38aeb80b7b59') then
    raise exception 'fn_registrar_resposta_pesquisa no banco é diferente da esperada (md5 %). Nada foi alterado.', v_registrar;
  end if;
end
$guarda$;

create or replace function public.fn_registrar_resposta_pesquisa(
  p_id_pesquisa      integer,
  p_nome_respondente text,
  p_nota_geral       smallint,
  p_notas            jsonb default '[]'::jsonb
) returns void
language plpgsql security definer
set search_path = public, pg_temp
as $$
declare
  v_uid   integer := app_usuario_id();
  v_pesq  pesquisa_satisfacao%rowtype;
  v_atend atendimento%rowtype;
  v_item  jsonb;
begin
  -- Só resposta com usuário logado. A resposta por link terá função própria.
  if v_uid is null then
    raise exception 'responder a pesquisa exige um usuário logado' using errcode = '42501';
  end if;
  -- app_tem_permissao já exige conta ativa e não excluída
  if not app_tem_permissao('responder_atendimento') then
    raise exception 'seu perfil não pode responder a pesquisa' using errcode = '42501';
  end if;

  -- Trava a pesquisa e depois o atendimento: a mesma ordem do gatilho fn_pesquisa_depois.
  select * into v_pesq from pesquisa_satisfacao where id_pesquisa = p_id_pesquisa for update;
  if not found then
    raise exception 'pesquisa % não existe', p_id_pesquisa using errcode = '23514';
  end if;
  select * into v_atend from atendimento where id_atendimento = v_pesq.id_atendimento for update;

  if v_atend.id_solicitante is distinct from v_uid then
    raise exception 'somente quem abriu o atendimento responde a pesquisa' using errcode = '42501';
  end if;
  if v_atend.deletado_em is not null then
    raise exception 'o atendimento foi excluído' using errcode = '23514';
  end if;
  if v_pesq.data_resposta is not null then
    raise exception 'esta pesquisa já foi respondida' using errcode = '23514';
  end if;
  if v_atend.status <> 'resolvido' then
    raise exception 'a pesquisa só pode ser respondida com o atendimento resolvido (status atual: %)', v_atend.status
      using errcode = '23514';
  end if;
  if v_atend.data_conclusao is null
     or now() >= v_atend.data_conclusao + make_interval(days => fn_prazo_avaliacao_dias()) then
    raise exception 'o prazo de % dias para avaliar este atendimento terminou', fn_prazo_avaliacao_dias()
      using errcode = '23514';
  end if;

  if jsonb_typeof(p_notas) is distinct from 'array' then
    raise exception 'p_notas deve ser uma lista' using errcode = '23514';
  end if;
  for v_item in select * from jsonb_array_elements(p_notas) loop
    insert into resposta_satisfacao (id_pesquisa, id_pergunta, nota)
    values (p_id_pesquisa, (v_item->>'id_pergunta')::integer, (v_item->>'nota')::smallint);
  end loop;

  update pesquisa_satisfacao
     set nota_geral = p_nota_geral,
         nome_respondente = coalesce(p_nome_respondente, nome_respondente),
         id_usuario_respondente = v_uid,
         data_resposta = now()
   where id_pesquisa = p_id_pesquisa;
end
$$;

alter table public.pesquisa_satisfacao drop constraint if exists ck_pesquisa_respondente;
alter table public.pesquisa_satisfacao
  add constraint ck_pesquisa_respondente
  check (data_resposta is not null or id_usuario_respondente is null);

revoke insert, update, delete, truncate on public.pesquisa_satisfacao from public, app_django;

-- data_conclusao é a referência do prazo: quem define é o banco, uma única vez.
create or replace function public.fn_atendimento_protege_conclusao() returns trigger
language plpgsql
set search_path = public, pg_temp
as $$
begin
  if tg_op = 'INSERT' then
    new.data_conclusao := null;       -- atendimento nasce aberto; o valor informado é ignorado
  elsif new.status = 'resolvido' and old.status is distinct from 'resolvido' then
    new.data_conclusao := now();      -- relógio do servidor; o valor informado é ignorado
  elsif new.data_conclusao is distinct from old.data_conclusao then
    raise exception 'data_conclusao é definida pelo banco quando o atendimento é resolvido e não pode mudar'
      using errcode = '23514';
  end if;
  return new;
end
$$;

-- Os gatilhos BEFORE rodam em ordem alfabética: este vem depois de trg_atendimento_antes.
drop trigger if exists trg_atendimento_conclusao on public.atendimento;
create trigger trg_atendimento_conclusao before insert or update on public.atendimento
  for each row execute function public.fn_atendimento_protege_conclusao();

commit;
