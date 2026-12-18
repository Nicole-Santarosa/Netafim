-- =====================================================================
-- MIGRAÇÃO 027: tipos de treinamento ficam protegidos depois que o relatório é finalizado
--
-- Autor: Rafael Avelar
-- Número: 027, reservado para o Rafael pelo Rodrigo no grupo em 17/12/2026.
-- Aplicado em: pendente
-- Depende de: base e 026 (usa fn_atendimento_com_relatorio_finalizado e
-- fn_pode_alterar_documento_final, criadas na 026). Quem aplica: o responsável pelo banco, como
-- postgres, depois do "de acordo" do grupo.
--
-- Motivo (RN15, "Edição após finalização", e RF24, "Alterar atendimento finalizado", do Documento de Requisitos): o grupo decidiu que
-- atendimento_tipo_treinamento é um conjunto único de tipos por atendimento. O que está gravado
-- quando o relatório é finalizado vale como o treinamento ministrado, e a finalização confere que
-- existe ao menos um tipo (fn_valida_finalizacao). Só que a tabela não tinha proteção nenhuma: com o
-- relatório já finalizado, quem opera o atendimento ainda acrescentava, desmarcava ou remarcava
-- tipos, mudando o que o documento finalizado diz que foi ministrado.
--
-- O que muda (só objetos novos; nenhuma função existente é substituída):
--   1. função fn_atend_tipo_trein_final_protege: com o relatório do atendimento finalizado, tipo
--      novo, desmarcar ou remarcar (deletado_em) e mover a linha de atendimento ou de tipo só
--      passam pelo Netafim Admin ou pela ação do sistema (app.acao_sistema), o mesmo critério
--      da 026.
--   2. gatilho trg_atend_tipo_trein_final, BEFORE INSERT OR UPDATE na tabela.
--   Na abertura do atendimento ainda não existe relatório, e com o relatório em rascunho os tipos
--   continuam livres: a trava só vale depois da finalização.
--
-- Aviso para a sincronização: com o relatório finalizado, o servidor recusa mudança de tipo de
-- treinamento vinda de quem não é Netafim Admin. O aparelho precisa gravar os tipos ANTES de
-- finalizar o relatório, como já acontece com as evidências (026).
--
-- Fora desta migração: tipo_atendimento, problemas (atendimento_problema) e culturas
-- (atendimento_cultura) continuam alteráveis depois da finalização. A única forma de "reabrir" é o
-- Netafim Admin excluir o relatório finalizado (026); sem relatório finalizado os tipos voltam a
-- ser editáveis.
--
-- Limite: o ator continua sendo informado pela própria conexão, como em todo o RLS deste banco.
--
-- Se a 026 também for desfeita, desfaça esta antes: sem as funções da 026 o gatilho falha em toda gravação de tipo.
-- Pode ser executada mais de uma vez. Como desfazer: bloco comentado no fim.
-- =====================================================================
begin;
set local lock_timeout = '5s';

-- Tipos de treinamento de atendimento com relatório finalizado.
create or replace function public.fn_atend_tipo_trein_final_protege() returns trigger
language plpgsql security definer
set search_path = public, pg_temp
as $$
declare
  v_protegido boolean;
begin
  -- No UPDATE em que atendimento, tipo e exclusão lógica ficaram iguais, só mudaram os
  -- metadados que o trg_sync preenche (data_atualizacao e sync_seq). Isso não altera o que foi
  -- ministrado, então passa sem consultar nada.
  if tg_op = 'UPDATE'
     and (old.id_atendimento, old.id_tipo_treinamento, old.deletado_em)
         is not distinct from
         (new.id_atendimento, new.id_tipo_treinamento, new.deletado_em) then
    return new;
  end if;

  -- Quem não alcança o atendimento fica com a recusa do RLS, que roda depois deste gatilho:
  -- a mensagem daqui não pode revelar o estado do relatório de outra organização. Por isso o
  -- atendimento só conta como protegido quando o usuário consegue operá-lo.
  -- Conferimos o atendimento da linha nova e, no UPDATE, também o da linha antiga: mover um tipo
  -- de um atendimento finalizado para outro tiraria o tipo do documento finalizado, e mover para
  -- um finalizado acrescentaria um tipo nele.
  v_protegido := app_atendimento_operavel(new.id_atendimento)
                 and fn_atendimento_com_relatorio_finalizado(new.id_atendimento);
  if tg_op = 'UPDATE' and not v_protegido then
    v_protegido := app_atendimento_operavel(old.id_atendimento)
                   and fn_atendimento_com_relatorio_finalizado(old.id_atendimento);
  end if;

  -- Nada finalizado em jogo (abertura, rascunho) ou quem altera é o Netafim Admin ou o sistema.
  if not v_protegido or fn_pode_alterar_documento_final() then
    return new;
  end if;

  if tg_op = 'INSERT' then
    raise exception 'relatório finalizado: somente o Administrador Netafim acrescenta tipo de treinamento'
      using errcode = '23514';
  end if;
  raise exception 'relatório finalizado: somente o Administrador Netafim altera os tipos de treinamento'
    using errcode = '23514';
end
$$;

-- O PostgreSQL dispara os gatilhos do mesmo momento em ordem alfabética do nome. Este nome vem
-- antes de trg_sync, então a recusa acontece antes de o trg_sync consumir um nextval da seq_sync
-- (sequência não volta com o rollback).
drop trigger if exists trg_atend_tipo_trein_final on public.atendimento_tipo_treinamento;
create trigger trg_atend_tipo_trein_final before insert or update on public.atendimento_tipo_treinamento
  for each row execute function public.fn_atend_tipo_trein_final_protege();

commit;

-- =====================================================================
-- COMO DESFAZER (remove só o que esta migração criou; as funções da 026 continuam):
-- begin;
-- drop trigger if exists trg_atend_tipo_trein_final on public.atendimento_tipo_treinamento;
-- drop function if exists public.fn_atend_tipo_trein_final_protege();
-- commit;
