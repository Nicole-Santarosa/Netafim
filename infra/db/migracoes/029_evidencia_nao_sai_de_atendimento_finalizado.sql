-- =====================================================================
-- MIGRAÇÃO 029: evidência não sai de um atendimento com relatório finalizado
--
-- Autor: Rodrigo Aparecido de Almeida
-- Número: 029 (a 028 foi indicada ao Douglas no PR #100, para o processamento dos envios).
-- Aplicado em: pendente
-- Depende de: base e 026 (substitui só a função fn_evidencia_final_protege, criada na 026; o
-- gatilho trg_evidencia_final continua o mesmo). Quem aplica: o responsável pelo banco, como
-- postgres, depois do "de acordo" do grupo.
--
-- Motivo (RF24 / RN15, a mesma regra da 026): a 026 conferia só o atendimento NOVO da
-- evidência. Um UPDATE que trocava o id_atendimento de uma evidência de um atendimento com
-- relatório finalizado para outro atendimento em rascunho passava, e a evidência sumia do
-- documento finalizado. A policy evidencia_update deixa a troca quando quem grava opera os dois
-- atendimentos.
--
-- O que muda: a função ganha uma conferência no começo. Com o relatório do atendimento de
-- ORIGEM finalizado, trocar o id_atendimento só passa pelo Netafim Admin ou pela ação do sistema
-- (fn_pode_alterar_documento_final, da 026). O resto da função é igual ao da 026.
-- A assinatura não precisa disso: fn_assinatura_antes (base) já recusa qualquer UPDATE de
-- conteúdo, inclusive do id_atendimento.
--
-- Pode ser executada mais de uma vez. Como desfazer: bloco comentado no fim (volta a versão da
-- 026).
-- =====================================================================
begin;
set local lock_timeout = '5s';

create or replace function public.fn_evidencia_final_protege() returns trigger
language plpgsql security definer
set search_path = public, pg_temp
as $$
begin
  -- 029: tirar a evidência de um atendimento com relatório finalizado (trocando o
  -- id_atendimento) também é mudança de conteúdo. A 026 só olhava o atendimento NOVO.
  -- Quem não alcança o atendimento de origem já fica de fora pelo RLS do UPDATE.
  if tg_op = 'UPDATE'
     and new.id_atendimento is distinct from old.id_atendimento
     and app_atendimento_operavel(old.id_atendimento)
     and fn_atendimento_com_relatorio_finalizado(old.id_atendimento)
     and not fn_pode_alterar_documento_final() then
    raise exception 'relatório finalizado: somente o Administrador Netafim altera a evidência'
      using errcode = '23514';
  end if;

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

commit;

-- =====================================================================
-- COMO DESFAZER (volta a função à versão da 026; o gatilho não muda):
-- begin;
-- create or replace function public.fn_evidencia_final_protege() returns trigger
-- language plpgsql security definer
-- set search_path = public, pg_temp
-- as $$
-- begin
--   -- Quem não alcança o atendimento fica com a recusa do RLS, que roda depois deste gatilho:
--   -- a mensagem daqui não pode revelar o estado do relatório de outra organização.
--   if not app_atendimento_operavel(new.id_atendimento)
--      or not fn_atendimento_com_relatorio_finalizado(new.id_atendimento)
--      or fn_pode_alterar_documento_final() then
--     return new;
--   end if;
--
--   if tg_op = 'INSERT' then
--     raise exception 'relatório finalizado: somente o Administrador Netafim acrescenta evidência'
--       using errcode = '23514';
--   end if;
--
--   -- UPDATE: só o acompanhamento do upload e da varredura pode mudar
--   if (old.id_evidencia, old.id_atendimento, old.etapa, old.tipo_arquivo, old.storage_key,
--       old.mime_type, old.tamanho_bytes, old.hash_arquivo, old.origem_captura, old.data_captura,
--       old.latitude, old.longitude, old.data_criacao, old.deletado_em)
--      is distinct from
--      (new.id_evidencia, new.id_atendimento, new.etapa, new.tipo_arquivo, new.storage_key,
--       new.mime_type, new.tamanho_bytes, new.hash_arquivo, new.origem_captura, new.data_captura,
--       new.latitude, new.longitude, new.data_criacao, new.deletado_em) then
--     raise exception 'relatório finalizado: somente o Administrador Netafim altera a evidência'
--       using errcode = '23514';
--   end if;
--   return new;
-- end
-- $$;
-- commit;
