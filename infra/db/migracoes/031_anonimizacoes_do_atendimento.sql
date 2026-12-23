-- =====================================================================
-- MIGRAÇÃO 031: quem do atendimento foi anonimizado, e quando
--
-- Autor: Rodrigo Aparecido de Almeida
-- Número: 031 (a 028 está no PR #96, a 029 no #101 e a 030 foi indicada ao Douglas no #100).
-- Aplicado em: pendente
-- Depende só da base (lê log_auditoria, gravada por fn_anonimizar_cliente e
-- fn_anonimizar_usuario). Quem aplica: o responsável pelo banco, como postgres, depois do
-- "de acordo" do grupo.
--
-- Motivo (PR #96, regra de LGPD de 23/12/2026): PDF gerado antes de uma anonimização não pode
-- mais ser entregue. Para isso a API precisa saber se o cliente do atendimento, um especialista
-- ou um assinante foi anonimizado, e quando. Não existe coluna que marque a anonimização, o
-- nome_assinante não muda e app_django não lê log_auditoria (policy só para o Netafim Admin).
--
-- O que muda (só objetos novos; nenhuma função ou policy existente é substituída):
--   fn_anonimizacoes_do_atendimento(p_id_atendimento uuid)
--     returns table (entidade text, id_entidade integer, data_anonimizacao timestamptz)
--   - entidade 'cliente': o cliente do atendimento, se anonimizado;
--   - entidade 'usuario': cada usuário anonimizado entre os especialistas do relatório e os
--     assinantes do atendimento, incluindo linhas excluídas logicamente (PDFs antigos podem
--     trazer o nome deles);
--   - data_anonimizacao: o evento 'dados_anonimizados' (resultado 'sucesso') mais recente
--     daquela entidade em log_auditoria.
--   Ordem: entidade, id_entidade.
--
-- Regra de visibilidade (o mesmo padrão da 028): a função é security definer e lê as tabelas
-- sem RLS, então ela mesma exige app_atendimento_visivel(p_id_atendimento). Quem não enxerga o
-- atendimento (outra organização, conexão sem ator, conta inativa) recebe zero linhas, sem erro.
-- Devolve só o tipo, o id e a data: nada do conteúdo da auditoria.
--
-- EXECUTE só para app_django (revoke explícito de PUBLIC).
--
-- Pode ser executada mais de uma vez. Como desfazer: bloco comentado no fim.
-- =====================================================================
begin;
set local lock_timeout = '5s';

create or replace function public.fn_anonimizacoes_do_atendimento(p_id_atendimento uuid)
returns table (entidade text, id_entidade integer, data_anonimizacao timestamptz)
language sql stable security definer
set search_path = public, pg_temp
as $$
  with alvo (entidade, id_entidade) as (
    select 'cliente'::text, a.id_cliente
      from public.atendimento a
     where a.id_atendimento = p_id_atendimento and a.id_cliente is not null
    union
    select 'usuario'::text, e.id_usuario
      from public.relatorio_atendimento r
      join public.relatorio_especialista e on e.id_relatorio = r.id_relatorio
     where r.id_atendimento = p_id_atendimento
    union
    select 'usuario'::text, s.id_usuario
      from public.assinatura s
     where s.id_atendimento = p_id_atendimento and s.id_usuario is not null
  )
  select alvo.entidade, alvo.id_entidade, max(l.data_evento)
    from alvo
    join public.log_auditoria l
      on l.acao = 'dados_anonimizados' and l.resultado = 'sucesso'
     and l.entidade_tipo = alvo.entidade and l.entidade_id = alvo.id_entidade::text
   where public.app_atendimento_visivel(p_id_atendimento)
   group by alvo.entidade, alvo.id_entidade
   order by alvo.entidade, alvo.id_entidade
$$;

revoke all on function public.fn_anonimizacoes_do_atendimento(uuid) from public;
grant execute on function public.fn_anonimizacoes_do_atendimento(uuid) to app_django;

commit;

-- =====================================================================
-- COMO DESFAZER (remove só a função criada aqui):
-- begin;
-- drop function if exists public.fn_anonimizacoes_do_atendimento(uuid);
-- commit;
