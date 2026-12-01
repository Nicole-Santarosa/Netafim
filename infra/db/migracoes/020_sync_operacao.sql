-- =============================================================================
-- Migration 020: registro das operações enviadas pelo cliente durante a sync.
--
-- Cada operação pertence a um usuário e atendimento. O cliente pode ler e criar
-- somente suas próprias operações; atualização e exclusão são negadas a app_django.
-- A resolução de colisões (23505) e qualquer serialização do push ficam na API.
-- =============================================================================

BEGIN;

CREATE TABLE public.sync_operacao (
  id_operacao      uuid        NOT NULL,
  id_usuario       integer     NOT NULL,
  id_dispositivo   uuid,
  id_atendimento   uuid        NOT NULL,
  hash_conteudo    text        NOT NULL,
  resultado        text        NOT NULL,
  resposta         jsonb       NOT NULL,
  criado_em        timestamptz NOT NULL DEFAULT now(),

  CONSTRAINT pk_sync_operacao
    PRIMARY KEY (id_operacao),
  CONSTRAINT fk_sync_operacao_usuario
    FOREIGN KEY (id_usuario) REFERENCES public.usuario (id_usuario),
  CONSTRAINT fk_sync_operacao_dispositivo
    FOREIGN KEY (id_dispositivo) REFERENCES public.dispositivo (id_dispositivo),
  CONSTRAINT fk_sync_operacao_atendimento
    FOREIGN KEY (id_atendimento) REFERENCES public.atendimento (id_atendimento),
  CONSTRAINT ck_sync_operacao_hash_conteudo
    CHECK (hash_conteudo ~ '^[0-9a-f]{64}$'),
  CONSTRAINT ck_sync_operacao_resultado
    CHECK (resultado = 'atualizado')
);

CREATE INDEX ix_sync_operacao_criado_em
  ON public.sync_operacao (criado_em);

ALTER TABLE public.sync_operacao ENABLE ROW LEVEL SECURITY;

CREATE POLICY sync_operacao_select
  ON public.sync_operacao
  FOR SELECT TO app_django
  USING (
    id_usuario = public.app_usuario_id()
    AND public.app_usuario_ativo()
  );

CREATE POLICY sync_operacao_insert
  ON public.sync_operacao
  FOR INSERT TO app_django
  WITH CHECK (
    id_usuario = public.app_usuario_id()
    AND public.app_usuario_ativo()
  );

REVOKE ALL ON TABLE public.sync_operacao FROM PUBLIC;
REVOKE ALL ON TABLE public.sync_operacao FROM app_django;
GRANT SELECT, INSERT ON TABLE public.sync_operacao TO app_django;

COMMIT;

-- =============================================================================
-- ROLLBACK (manual): remove somente a tabela criada por esta migration. O índice
-- e as policies pertencem à tabela e são removidos junto com ela.
--
-- BEGIN;
-- DROP TABLE IF EXISTS public.sync_operacao;
-- COMMIT;
-- =============================================================================
