-- =====================================================================
-- MIGRAÇÃO 024: o BANCO protege o último Netafim Admin ativo
--
-- Autor: Rodrigo Aparecido de Almeida
-- Aplicado em: pendente
-- Depende de: base 001. Quem aplica: o responsável pelo banco, como
-- postgres, depois do "de acordo" do grupo.
--
-- Motivo: a regra só existia na API. Quem gravasse direto no banco (ou duas
-- requisições ao mesmo tempo) podia deixar o sistema sem administrador.
--
-- O que muda: gatilho em usuario que recusa (23514) o UPDATE ou DELETE que
-- tire a condição de "Netafim Admin ativo" (situação, exclusão lógica, perfil
-- ou organização) quando não sobra outro. Vale para TODAS as sessões, também
-- o SQL Editor e as ações do sistema, como a fn_anonimizar_usuario.
--
-- Concorrência: um advisory lock de transação faz duas retiradas simultâneas
-- esperarem uma pela outra; a segunda já enxerga o que a primeira gravou. Isso
-- vale em READ COMMITTED (o padrão, usado pela API). Em REPEATABLE READ ou
-- SERIALIZABLE a leitura é a do início da transação e a garantia não vale.
--
-- Limites: não cobre a edição da tabela perfil (o nível do perfil Netafim
-- Admin) nem TRUNCATE. Para uma manutenção que precise ficar sem
-- administrador, é preciso desabilitar o gatilho, como dono da tabela.
--
-- Pode ser executada mais de uma vez. Como desfazer: bloco comentado no fim.
-- =====================================================================
begin;
set local lock_timeout = '5s';

create or replace function public.fn_usuario_ultimo_admin() returns trigger
language plpgsql security definer
set search_path = public, pg_temp
as $$
begin
  -- só interessa quando a linha ANTES da mudança é um Netafim Admin ativo
  if old.situacao = 'ativo' and old.deletado_em is null and exists (
       select 1 from perfil p
        where p.id_perfil = old.id_perfil
          and p.tipo_organizacao = 'netafim' and p.nivel = 'admin') then

    -- no UPDATE, nada a fazer se a linha continua sendo
    if tg_op = 'UPDATE' then
      if new.situacao = 'ativo' and new.deletado_em is null and exists (
           select 1 from perfil p
            where p.id_perfil = new.id_perfil
              and p.tipo_organizacao = 'netafim' and p.nivel = 'admin') then
        return new;
      end if;
    end if;

    perform pg_advisory_xact_lock(hashtext('netafim.ultimo_netafim_admin'));

    if not exists (
         select 1 from usuario u join perfil p on p.id_perfil = u.id_perfil
          where u.id_usuario <> old.id_usuario
            and u.situacao = 'ativo' and u.deletado_em is null
            and p.tipo_organizacao = 'netafim' and p.nivel = 'admin') then
      raise exception 'não é possível deixar o sistema sem um Netafim Admin ativo'
        using errcode = '23514';
    end if;
  end if;

  if tg_op = 'DELETE' then
    return old;
  end if;
  return new;
end
$$;

revoke all on function public.fn_usuario_ultimo_admin() from public;

drop trigger if exists trg_usuario_ultimo_admin on public.usuario;
create trigger trg_usuario_ultimo_admin before update or delete on public.usuario
  for each row execute function public.fn_usuario_ultimo_admin();

commit;

-- =====================================================================
-- COMO DESFAZER. Copie, tire os "-- " e execute.
-- =====================================================================
-- begin;
-- drop trigger if exists trg_usuario_ultimo_admin on public.usuario;
-- drop function if exists public.fn_usuario_ultimo_admin();
-- commit;
