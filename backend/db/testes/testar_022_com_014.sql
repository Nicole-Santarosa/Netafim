-- =====================================================================
-- Teste da 022 junto com a 014 final: depois de a 022 tirar o INSERT de app_django em
-- pesquisa_satisfacao, resolver um atendimento como app_django ainda cria a pesquisa.
-- Execute o arquivo inteiro, como superusuário, em ambiente ISOLADO e com ON_ERROR_STOP=1, depois de
-- aplicar na ordem: base, 004, 005, 007, 008, 010, 011, 013, 012 (prazo de 30 dias), 014, 015, 017,
-- 018 e 022, e de carregar backend/db/testes/dados_teste.sql. Termina em ROLLBACK. Não rode no banco real.
--   T1  app_django sem INSERT em pesquisa_satisfacao (022).
--   T2  resolver o atendimento como app_django cria a pesquisa pelo gatilho da 014 (SECURITY DEFINER).
--   T3  data_conclusao é a do servidor, e não a enviada pelo cliente (022).
--   T4  o solicitante responde pela função da 022 e o atendimento encerra.
-- O aceite exige RESUMO = OK (4 testes).
-- =====================================================================
begin;
create temp table _r (n serial, teste text, resultado text, detalhe text) on commit drop;
grant all on _r to app_django;
grant usage on sequence _r_n_seq to app_django;

do $$
declare
  v_admin   integer;
  v_atend   uuid := gen_random_uuid();
  v_pesq    integer;
  v_status  text;
  v_conc    timestamptz;
  v_erro    text;
begin
  select u.id_usuario into v_admin
    from usuario u join perfil p using (id_perfil)
   where p.tipo_organizacao = 'netafim' and p.nivel = 'admin' and u.situacao = 'ativo' limit 1;

  -- T1: app_django nao tem INSERT direto
  insert into _r (teste, resultado, detalhe) values
    ('T1 app_django sem INSERT em pesquisa_satisfacao',
     case when has_table_privilege('app_django', 'public.pesquisa_satisfacao', 'INSERT') then 'FALHA' else 'OK' end, null);

  -- atendimento ja em atendimento e relatorio finalizado (montagem como dono, sem gatilhos)
  set local session_replication_role = replica;
  insert into atendimento (id_atendimento, numero_protocolo, origem, motivo, status, area_setor,
                           destinado_a, id_solicitante, contato_solicitante, sync_seq)
  values (v_atend, 'OS-9001', 'netafim', 'duvidas', 'em_atendimento', 'pos_venda', 'netafim',
          v_admin, '11999990000', 9001);
  insert into relatorio_atendimento (id_relatorio, id_atendimento, id_preenchido_por, status,
                                     data_finalizacao, sync_seq)
  values (gen_random_uuid(), v_atend, v_admin, 'finalizado', now(), 9002);
  set local session_replication_role = origin;

  -- T2: resolver como app_django (Netafim Admin) cria a pesquisa
  set local role app_django;
  perform set_config('app.current_user_id', v_admin::text, true);
  begin
    update atendimento set status = 'resolvido', data_conclusao = '2099-01-01' where id_atendimento = v_atend;
    reset role;
    select a.status, a.data_conclusao into v_status, v_conc from atendimento a where a.id_atendimento = v_atend;
    select id_pesquisa into v_pesq from pesquisa_satisfacao where id_atendimento = v_atend;
    insert into _r (teste, resultado, detalhe) values
      ('T2 resolver como app_django cria a pesquisa (014, SECURITY DEFINER)',
       case when v_status = 'resolvido' and v_pesq is not null then 'OK' else 'FALHA' end,
       'status=' || v_status || ' pesquisa=' || coalesce(v_pesq::text, 'nenhuma'));
    insert into _r (teste, resultado, detalhe) values
      ('T3 data_conclusao e a do servidor (022), nao a enviada',
       case when v_conc < now() + interval '1 minute' and v_conc > now() - interval '1 minute' then 'OK' else 'FALHA' end,
       v_conc::text);
  exception when others then
    reset role;
    get stacked diagnostics v_erro = message_text;
    insert into _r (teste, resultado, detalhe) values ('T2 resolver como app_django cria a pesquisa (014, SECURITY DEFINER)', 'FALHA', sqlstate || ' ' || v_erro);
  end;

  -- T4: depois de resolvido, o solicitante responde pela funcao (022)
  if v_pesq is not null then
    begin
      set local role app_django;
      perform set_config('app.current_user_id', v_admin::text, true);
      perform fn_registrar_resposta_pesquisa(v_pesq, null, 9::smallint, '[]'::jsonb);
      reset role;
      insert into _r (teste, resultado, detalhe) values
        ('T4 solicitante responde e o atendimento encerra',
         case when (select status from atendimento where id_atendimento = v_atend) = 'encerrado' then 'OK' else 'FALHA' end, null);
    exception when others then
      reset role;
      get stacked diagnostics v_erro = message_text;
      insert into _r (teste, resultado, detalhe) values ('T4 solicitante responde e o atendimento encerra', 'FALHA', sqlstate || ' ' || v_erro);
    end;
  end if;
end
$$;

select n, teste, resultado, detalhe from _r order by n;
select 999 as n, 'RESUMO' as teste,
       case when count(*) = 4 and count(*) filter (where resultado <> 'OK') = 0 then 'OK' else 'FALHA' end as resultado,
       count(*) || ' teste(s); ' || count(*) filter (where resultado <> 'OK') || ' fora de OK (esperado: 4 testes)' as detalhe
  from _r;
rollback;
