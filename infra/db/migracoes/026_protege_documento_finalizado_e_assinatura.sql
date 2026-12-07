-- =====================================================================
-- MIGRAÇÃO 026: relatório finalizado fica protegido e a assinatura do especialista
--               só é gravada por ele mesmo
--
-- Autor: Rodrigo Aparecido de Almeida
-- Aplicado em: pendente
-- Número reservado pelo Rafael no PR #54. Depende só da base (a 004 em diante não é
-- necessária). Quem aplica: o responsável pelo banco, como postgres, depois do "de acordo"
-- do grupo.
--
-- Motivo (PR #54): depois de finalizado, o gatilho do relatório só protegia o TEXTO. Quem
-- tinha acesso ao atendimento ainda conseguia excluir logicamente o relatório, mexer nas
-- evidências e excluir uma assinatura, e o banco não conferia QUEM gravava a assinatura do
-- especialista.
--
-- Regra (RF24 / RN15 do MER, "Editar atendimento finalizado"): depois da finalização, só o
-- Netafim Admin (ou a ação do sistema, app.acao_sistema) altera o documento.
--
-- O que muda (só gatilhos novos; nenhuma função existente é substituída):
--   1. relatorio_atendimento: a exclusão lógica (deletado_em) de um relatório finalizado
--      só passa pelo Netafim Admin ou pelo sistema.
--   2. evidencia: com o relatório do atendimento finalizado, evidência NOVA e mudança de
--      conteúdo (arquivo, hash, etapa, tipo, origem, captura, exclusão lógica) só passam pelo
--      Netafim Admin ou pelo sistema. O acompanhamento do upload (status_upload, data_upload,
--      tentativas_upload e varredura_status) continua liberado.
--   3. assinatura: com o relatório finalizado, assinatura nova e exclusão lógica só passam
--      pelo Netafim Admin ou pelo sistema.
--   4. assinatura do especialista: só o próprio especialista grava (id_usuario igual ao
--      usuário da conexão), inclusive pela sincronização. Não há exceção para o sistema.
--
-- Fora desta migração (aguardam a Netafim, pendências 7 e 8 do MER): o alcance de "Responder
-- atendimento" para os perfis de cliente e a assinatura do cliente.
--
-- Ponto para a sincronização: com o relatório finalizado, o servidor recusa evidência nova
-- vinda de quem não é Netafim Admin. O aparelho precisa enviar todas as evidências ANTES de
-- finalizar o relatório (a finalização já confere a existência das obrigatórias).
--
-- Limite: o ator continua sendo informado pela própria conexão, como em todo o RLS deste
-- banco.
--
-- Pode ser executada mais de uma vez. Como desfazer: bloco comentado no fim.
-- =====================================================================
begin;
set local lock_timeout = '5s';

-- Quem pode alterar um documento finalizado.
create or replace function public.fn_pode_alterar_documento_final() returns boolean
language sql stable security definer
set search_path = public, pg_temp
as $$
  select app_acao_sistema()
      or (app_usuario_id() is not null and fn_usuario_e_admin_netafim(app_usuario_id()))
$$;

-- O atendimento tem relatório finalizado (e não excluído)?
create or replace function public.fn_atendimento_com_relatorio_finalizado(p_id_atendimento uuid)
returns boolean
language sql stable security definer
set search_path = public, pg_temp
as $$
  select exists (select 1 from relatorio_atendimento r
                  where r.id_atendimento = p_id_atendimento
                    and r.status = 'finalizado' and r.deletado_em is null)
$$;

-- 1. Relatório finalizado não é excluído por quem não é Netafim Admin.
create or replace function public.fn_relatorio_final_protege_exclusao() returns trigger
language plpgsql security definer
set search_path = public, pg_temp
as $$
begin
  if old.status = 'finalizado'
     and new.deletado_em is distinct from old.deletado_em
     and not fn_pode_alterar_documento_final() then
    raise exception 'relatório finalizado: somente o Administrador Netafim pode excluí-lo'
      using errcode = '23514';
  end if;
  return new;
end
$$;

drop trigger if exists trg_relatorio_final_exclusao on public.relatorio_atendimento;
create trigger trg_relatorio_final_exclusao before update on public.relatorio_atendimento
  for each row execute function public.fn_relatorio_final_protege_exclusao();

-- 2. Evidência de relatório finalizado.
create or replace function public.fn_evidencia_final_protege() returns trigger
language plpgsql security definer
set search_path = public, pg_temp
as $$
begin
  -- Quem não alcança o atendimento fica com a recusa do RLS, que roda depois deste gatilho:
  -- a mensagem daqui não pode revelar o estado do relatório de outra organização.
  if not app_atendimento_operavel(new.id_atendimento)
     or not fn_atendimento_com_relatorio_finalizado(new.id_atendimento)
     or fn_pode_alterar_documento_final() then
    return new;
  end if;

  if tg_op = 'INSERT' then
    raise exception 'relatório finalizado: somente o Administrador Netafim acrescenta evidência'
      using errcode = '23514';
  end if;

  -- UPDATE: só o acompanhamento do upload e da varredura pode mudar
  if (old.id_evidencia, old.id_atendimento, old.etapa, old.tipo_arquivo, old.storage_key,
      old.mime_type, old.tamanho_bytes, old.hash_arquivo, old.origem_captura, old.data_captura,
      old.latitude, old.longitude, old.data_criacao, old.deletado_em)
     is distinct from
     (new.id_evidencia, new.id_atendimento, new.etapa, new.tipo_arquivo, new.storage_key,
      new.mime_type, new.tamanho_bytes, new.hash_arquivo, new.origem_captura, new.data_captura,
      new.latitude, new.longitude, new.data_criacao, new.deletado_em) then
    raise exception 'relatório finalizado: somente o Administrador Netafim altera a evidência'
      using errcode = '23514';
  end if;
  return new;
end
$$;

drop trigger if exists trg_evidencia_final on public.evidencia;
create trigger trg_evidencia_final before insert or update on public.evidencia
  for each row execute function public.fn_evidencia_final_protege();

-- 3. e 4. Assinatura.
create or replace function public.fn_assinatura_final_protege() returns trigger
language plpgsql security definer
set search_path = public, pg_temp
as $$
begin
  -- 4. a assinatura do especialista é gravada por ele mesmo
  if tg_op = 'INSERT' and new.tipo_assinante = 'especialista'
     and new.id_usuario is distinct from app_usuario_id() then
    raise exception 'a assinatura do especialista só pode ser gravada por ele mesmo'
      using errcode = '23514';
  end if;

  -- 3. com o relatório finalizado: assinatura nova e exclusão lógica só do Netafim Admin
  if app_atendimento_operavel(new.id_atendimento)
     and fn_atendimento_com_relatorio_finalizado(new.id_atendimento)
     and not fn_pode_alterar_documento_final()
     and (tg_op = 'INSERT' or new.deletado_em is distinct from old.deletado_em) then
    raise exception 'relatório finalizado: somente o Administrador Netafim altera as assinaturas'
      using errcode = '23514';
  end if;
  return new;
end
$$;

drop trigger if exists trg_assinatura_final on public.assinatura;
create trigger trg_assinatura_final before insert or update on public.assinatura
  for each row execute function public.fn_assinatura_final_protege();

commit;

-- =====================================================================
-- COMO DESFAZER (remove só o que esta migração criou; o resto do banco não muda):
-- begin;
-- drop trigger if exists trg_assinatura_final on public.assinatura;
-- drop trigger if exists trg_evidencia_final on public.evidencia;
-- drop trigger if exists trg_relatorio_final_exclusao on public.relatorio_atendimento;
-- drop function if exists public.fn_assinatura_final_protege();
-- drop function if exists public.fn_evidencia_final_protege();
-- drop function if exists public.fn_relatorio_final_protege_exclusao();
-- drop function if exists public.fn_atendimento_com_relatorio_finalizado(uuid);
-- drop function if exists public.fn_pode_alterar_documento_final();
-- commit;
