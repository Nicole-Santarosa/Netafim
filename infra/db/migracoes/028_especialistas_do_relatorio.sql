-- =====================================================================
-- MIGRAÇÃO 028: nomes dos especialistas do relatório para quem enxerga o atendimento
--
-- Autor: Rodrigo Aparecido de Almeida
-- Número: 028, reservado pelo Rodrigo para o Rafael no grupo (revisão da Nicole no PR #96).
-- Aplicado em: pendente
-- Depende só da base. Quem aplica: o responsável pelo banco, como postgres, depois do
-- "de acordo" do grupo. Só cria uma função nova, então pode entrar no Supabase antes do merge
-- do #96, e o ideal é que entre antes: sem a função, a geração do PDF falha.
--
-- Motivo (PR #96, revisão da Nicole): o PDF lista os especialistas com um join de
-- relatorio_especialista com usuario. O RLS de usuario só mostra a cada perfil alguns usuários,
-- então o técnico que gera o PDF via só a própria linha e os especialistas de apoio sumiam do
-- documento.
--
-- O que muda (só objetos novos; nenhuma função ou policy existente é substituída):
--   fn_especialistas_do_relatorio(p_id_relatorio uuid) devolve (nome, papel) dos especialistas
--   ativos do relatório (deletado_em nulo), na ordem do PDF: papel desc (responsável antes de
--   apoio), nome e, para desempate, id_usuario.
--
-- Regra de visibilidade: a função é security definer e lê relatorio_especialista e usuario sem
-- RLS. Por isso ela mesma aplica a regra da policy relatorio_especialista_select, com o mesmo
-- helper: app_atendimento_visivel(app_atendimento_do_relatorio(p_id_relatorio)). Quem enxerga
-- as linhas de relatorio_especialista daquele relatório recebe também o nome de cada
-- especialista. Quem não enxerga o atendimento (outra organização, conexão sem ator, conta
-- inativa) recebe zero linhas, sem erro, e não descobre se o relatório existe. Não há exceção
-- para quem é só apoio. A função devolve só nome e papel: nada de e-mail ou id.
--
-- EXECUTE só para app_django (revoke explícito de PUBLIC).
--
-- Pode ser executada mais de uma vez. Como desfazer: bloco comentado no fim.
-- =====================================================================
begin;
set local lock_timeout = '5s';

create or replace function public.fn_especialistas_do_relatorio(p_id_relatorio uuid)
returns table (nome varchar, papel varchar)
language sql stable security definer
set search_path = public, pg_temp
as $$
  select u.nome, e.papel
    from public.relatorio_especialista e
    join public.usuario u on u.id_usuario = e.id_usuario
   where e.id_relatorio = p_id_relatorio
     and e.deletado_em is null
     and public.app_atendimento_visivel(public.app_atendimento_do_relatorio(p_id_relatorio))
   order by e.papel desc, u.nome, e.id_usuario
$$;

revoke all on function public.fn_especialistas_do_relatorio(uuid) from public;
grant execute on function public.fn_especialistas_do_relatorio(uuid) to app_django;

commit;

-- =====================================================================
-- COMO DESFAZER (remove só a função criada aqui):
-- begin;
-- drop function if exists public.fn_especialistas_do_relatorio(uuid);
-- commit;
