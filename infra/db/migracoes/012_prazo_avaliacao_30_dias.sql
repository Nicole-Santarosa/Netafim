-- =====================================================================
-- Migração 012: prazo da avaliação passa a 30 dias, sem encerramento automático
--
-- Autor: Rodrigo Almeida (Pessoa 1). Substitui a proposta anterior de Rafael Avelar
-- (012_agendamento_encerramento_vencidos.sql), que nunca foi aplicada.
--
-- Número da migração: 012.
--
-- Motivo: pela Documentação Técnica de 28/11/2026, seção 9.3 (decisão de 18/11/2026), não há
-- encerramento automático e a avaliação fica disponível por 30 dias após a conclusão.
--
-- O que muda:
--   * fn_prazo_avaliacao_dias() passa a devolver 30 (antes 7). O parâmetro
--     app.prazo_avaliacao_dias, se estiver definido no banco, continua valendo no lugar do padrão.
--     Na consulta ao banco real em 27/11/2026 não havia definição por papel nem por banco.
--   * se existir o job pg_cron "encerrar_atendimentos_vencidos", ele é removido. Nenhum job é
--     criado e a extensão pg_cron não é exigida.
--
-- Efeito colateral: o mesmo prazo é usado por fn_atendimento_antes, então a passagem manual para
-- encerrado_sem_avaliacao também só é aceita depois de 30 dias.
--
-- Fora desta migração:
--   * não há verificação diária: o job foi dispensado pelo grupo (PR #13, 30/11 e 01/12/2026).
--     A elegibilidade da avaliação é verificada no registro da resposta, em
--     fn_registrar_resposta_pesquisa (migração 022), com o prazo de fn_prazo_avaliacao_dias();
--   * os privilégios de fn_encerrar_atendimentos_vencidos(), que não mudam aqui: a função continua
--     existindo, e a retirada do EXECUTE de app_django fica para a migração 025, em PR próprio.
--
-- Pode ser executado mais de uma vez. A guarda recusa rodar se o corpo de
-- fn_prazo_avaliacao_dias() não for o de 7 dias nem o desta migração.
--
-- Quem aplica: a Pessoa 1, como dono do esquema, depois do "de acordo" do grupo.
--
-- Aplicado em: pendente
--
-- Como desfazer (volta o prazo a 7, com o corpo igual ao da base; não recria o job). Retire o "-- "
-- do começo de cada linha abaixo, mantendo o restante do espaçamento:
-- create or replace function public.fn_prazo_avaliacao_dias() returns integer
-- language sql stable
-- as $$
--   select coalesce(nullif(current_setting('app.prazo_avaliacao_dias', true), '')::integer, 7)
-- $$;
-- =====================================================================
begin;
set local lock_timeout = '5s';

do $guarda$
declare v_md5 text;
begin
  select md5(replace(prosrc, chr(13), '')) into v_md5
    from pg_proc where oid = 'public.fn_prazo_avaliacao_dias()'::regprocedure;
  if v_md5 not in ('e3c4fdc6f642be203ac319a36bb6c6f4', '18864b6a95189b48cf796aa9f1caa521') then
    raise exception 'fn_prazo_avaliacao_dias no banco e diferente da esperada (md5 %). Nada foi alterado.', v_md5;
  end if;
end
$guarda$;

create or replace function public.fn_prazo_avaliacao_dias() returns integer
language sql stable
set search_path = public, pg_temp
as $$
  select coalesce(nullif(current_setting('app.prazo_avaliacao_dias', true), '')::integer, 30)
$$;

-- Remove o job do encerramento automático, se alguém o tiver criado (sem pg_cron, não faz nada).
do $cron$
begin
  if to_regclass('cron.job') is not null then
    execute $q$select cron.unschedule(jobid) from cron.job where jobname = 'encerrar_atendimentos_vencidos'$q$;
  end if;
end
$cron$;

commit;
