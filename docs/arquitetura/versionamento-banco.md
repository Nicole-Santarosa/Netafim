# Versionamento do banco de dados — App Netafim

> **Regra central:** migrations PostgreSQL são numeradas de forma única e sequencial. A numeração deve ser conferida contra o histórico do repositório; scripts em elaboração não reservam números futuros. A aplicação no banco compartilhado é responsabilidade de quem detém o acesso autorizado ao schema (Pessoa 1/responsável pelo banco). A CI verifica a unicidade da numeração; Django/DRF não aplica esses scripts.

## 1. Objetivo

Manter histórico rastreável das alterações do PostgreSQL, evitar colisões quando integrantes trabalham em paralelo e distinguir claramente scripts propostos, revisados, validados localmente e efetivamente aplicados no banco compartilhado.

Este documento trata do versionamento do **PostgreSQL central**. O Room/SQLite do Android tem controle de versão independente e é descrito na seção 8.

## 2. Organização no repositório

Árvore real na `main` (conferida em 13/12/2026, commit `b1653c9`), conforme a DT-011 e `infra/db/README.md`:

```text
infra/
└── db/
    ├── README.md                 regras, estado e registro das aplicações
    ├── base/
    │   └── 001_schema_inicial.sql
    ├── migracoes/
    │   ├── 001_fn_revogar_tokens_usuario.sql
    │   ├── 004_ ... 024_ ...
    │   └── 026_protege_documento_finalizado_e_assinatura.sql
    └── verificar_migracoes.py
backend/db/testes/                scripts de teste das migrações e dados de teste (só banco local)
```

- `base/` é o retrato inicial do banco do grupo, já aplicado no Supabase. Os testes do back-end montam o banco a partir dele.
- `migracoes/` tem os scripts numerados depois da base: **uma sequência só para todos os integrantes**, no formato `NNN_descricao_em_minusculas.sql`.
- `verificar_migracoes.py` roda na CI do back-end (`.github/workflows/backend.yml`). Ele falha se dois arquivos da mesma pasta tiverem o mesmo número e, com `--checksums`, mostra o SHA-256 de cada arquivo (quebras de linha normalizadas para LF).
- Os números não precisam ser contínuos. Hoje não existem na `main` 002, 003, 006, 009 e 030: são propostas citadas em `infra/db/README.md` ou em PRs (por exemplo, a 006 criaria a tabela `migracao_aplicada`, e a 030 foi indicada no PR #100 para os envios). A falta do arquivo na `main` não diz se o número está livre nem se o script foi aplicado: a 002 e a 003, por exemplo, foram aplicadas em 18/11/2026 (veja `docs/modulos/acesso.md`), e a 028 e a 031 foram aplicadas antes de o PR #96 levar os arquivos para a `main`. Confira a tabela da seção 7 e combine o número com a Pessoa 1.
- Não existe pasta `scripts-pendentes/`. Script em elaboração fica na branch de quem escreve, com o número combinado antes com a Pessoa 1 (regra 2 de `infra/db/README.md`).

## 3. Nomenclatura e numeração

### 3.1 Scripts ainda em elaboração

Enquanto a alteração estiver sendo escrita ou revisada, use um nome descritivo sem número, quando ela ainda não tiver sido incorporada ao histórico numerado:

```text
adicionar_indice_atendimento.sql
ajustar_regra_transicao_status.sql
criar_tabela_sync_operacao.sql
```

O nome sem número evita reservar uma posição que pode ser ocupada por outra migration antes da aplicação. Combine com o responsável pelo banco onde manter o arquivo temporário e como submetê-lo à revisão.

### 3.2 Migrations incorporadas ao histórico

Quando a migration for aceita para integrar o histórico, confira o próximo número disponível no repositório e atribua a numeração única conforme a convenção existente:

```text
001_schema_inicial.sql
004_<descricao>.sql
005_<descricao>.sql
...
```

Os exemplos não significam que números intermediários estejam livres nem autorizam reutilizar lacunas. A sequência real deve ser conferida no diretório de migrations e na verificação da CI. Nunca renumere uma migration já publicada/aplicada sem um procedimento explícito de correção do histórico.

### 3.3 Não confundir número com estado

Um número atribuído identifica o script no histórico; não prova, por si só, que ele foi aplicado no Supabase ou em outro ambiente. Registre separadamente:
- **proposta/em elaboração:** SQL ainda em construção;
- **em revisão:** aguardando análise;
- **validada localmente:** testada em ambiente local, sem implicar aplicação compartilhada;
- **aplicada:** execução confirmada no ambiente identificado, com evidência compatível (por exemplo, registro de aplicação e conferência do objeto/hash);
- **adiada/não aplicada:** não executada no ambiente.

## 4. Fluxo de alteração do PostgreSQL

1. O responsável pelo módulo descreve a mudança, dependências, impacto e plano de validação.
2. O script é revisado pelo responsável pelo banco, considerando o schema e as migrations já existentes.
3. A numeração é conferida contra o histórico real e a regra de unicidade da CI.
4. O responsável autorizado define/confirmar o número e a ordem de integração ao histórico.
5. A migration é validada em ambiente local apropriado, sem confundir esse resultado com aplicação compartilhada.
6. O responsável pelo banco coordena e executa a aplicação no ambiente compartilhado.
7. O resultado é registrado com ambiente, data, migration, commit/hash e evidências de validação.
8. Documentação, testes e contratos afetados são atualizados.

**Segurança:** não execute `manage.py migrate` contra o banco Supabase do projeto. O schema central é administrado por scripts SQL; os modelos Django correspondentes são documentados como `managed = False`. Não aplique scripts diretamente no banco compartilhado sem alinhamento e autorização do responsável.

## 5. Requisitos para scripts SQL

Cada migration deve ter objetivo claro e considerar, quando aplicável:

- dependências e ordem de execução;
- tabelas, colunas, constraints e índices;
- triggers, funções, permissões, políticas RLS e respectivos proprietários;
- compatibilidade com versões do Android/API que ainda possam estar em uso;
- preservação dos dados e plano de reversão quando aplicável;
- validação local e forma de verificar o resultado no ambiente de destino.

Cabeçalho sugerido (convenção editorial; não é exigência de formato confirmada):

```sql
-- Projeto: App Netafim
-- Objetivo: <descrever a alteração>
-- Responsável pelo módulo: <pessoa/equipe>
-- Estado: proposta | em revisão | validada localmente | aplicada
-- Dependências: <migrations ou objetos necessários>
-- Ambiente/data de aplicação: <preencher quando aplicável>
-- Plano de validação: <consultas/testes>
```

Não inclua credenciais, tokens ou dados pessoais reais em scripts, comentários ou evidências versionadas.

## 6. Aplicação e rastreabilidade

O registro de aplicação deve permitir responder, no mínimo:

| Informação | O que registrar |
|---|---|
| Identificação | Número e nome exato da migration |
| Origem | Branch/commit que contém o SQL |
| Ambiente | PostgreSQL local, Supabase compartilhado ou outro ambiente identificado |
| Execução | Responsável e data |
| Integridade | Hash do arquivo e, quando pertinente, conferência do objeto resultante |
| Resultado | Sucesso, falha ou aplicação adiada |
| Reversão | Script/procedimento de rollback, quando existir |
| Validação | Consultas e testes executados, com seus resultados |

Uma validação isolada em PostgreSQL local não deve ser descrita como aplicação no Supabase. Da mesma forma, um PR draft, script existente ou número citado em documento não demonstra que a migration foi executada.

## 7. Estado das migrations centrais no Supabase

**Conferido em 13/12/2026 pela Pessoa 1, objeto a objeto, só com leitura.** O banco não tem tabela de controle de migrações (a 006, que criaria `migracao_aplicada`, não existe). Por isso a conferência foi assim:

1. Num PostgreSQL vazio, a base e as migrações da `main` (`b1653c9`) foram aplicadas uma por vez. Depois de cada uma, ficou registrado o que ela cria, altera ou remove: funções (corpo sem comentários e sem espaços), gatilhos, colunas, constraints, policies, índices e permissões.
2. O Supabase foi comparado com esse registro.

| Migration | No Supabase | Evidência |
|---|---|---|
| base 001 | ✅ aplicada | É o retrato do banco do grupo. |
| 001 | ✅ aplicada | `fn_revogar_tokens_usuario` igual à do arquivo. |
| 004 | ✅ aplicada | `fn_credencial_por_email` e `fn_credencial_por_id` iguais. |
| 005 | ✅ aplicada | `app_django` sem SELECT direto em `usuario` e `log_auditoria`. |
| 007 | ✅ aplicada | `usuario_mfa`, `usuario_mfa_recuperacao` e as funções `fn_mfa_*` iguais. |
| 008 | ✅ efeito presente | `fn_atendimento_antes` é a da 013, que inclui a regra da 008. |
| 010 | ✅ aplicada | Funções do titular e índice `ux_solic_aberta` iguais. |
| 011 | ✅ efeito presente | `fn_anonimizar_usuario` é a da 023, que substitui a da 011. |
| 012 | ❌ não aplicada | `fn_prazo_avaliacao_dias` continua com 7 dias, como na base. Só o `search_path` dela foi fixado fora das migrações. |
| 013 | ✅ aplicada | `fn_atendimento_antes` igual. |
| 014 | ❌ não aplicada | `fn_atendimento_depois` é a da base. |
| 015 | ❌ não aplicada | Não existem `notificacao.chave_origem` nem `app_criar_notificacao`. |
| 016 | ✅ aplicada | Gatilho `trg_dominio_depois` e função iguais. |
| 017 | ❌ não aplicada | `fn_usuario_depois` é a da base. |
| 018 | ❌ não aplicada | `app_django` ainda tem INSERT em `notificacao`. |
| 019 | ❌ não aplicada | Não existe `historico_atendimento.sync_seq`. |
| 020 | ❌ não aplicada | Não existe a tabela `sync_operacao`. |
| 021 | ❌ não aplicada | A policy `atendimento_insert` é a da base. |
| 022 | ❌ não aplicada | Não existem `ck_pesquisa_respondente` nem `trg_atendimento_conclusao`. |
| 023 | ✅ aplicada | Aplicada em 29/11/2026 (registro em `infra/db/README.md`); `fn_anonimizar_usuario` igual. |
| 024 | ❌ não aplicada | Não existe `trg_usuario_ultimo_admin`. |
| 025 | ✅ aplicada em 23/12/2026 | Aplicada pela Pessoa 1 do arquivo da `main` (SHA-256 `4734196c3dc86c4c0edc928bc0fc521233c6927c6d5edab6ad4ae0eec4d0fe28`). `app_django` sem EXECUTE em `fn_encerrar_atendimentos_vencidos()`. Registro no PR #101. |
| 026 | ✅ aplicada em 13/12/2026 | Aplicada pela Pessoa 1, a pedido da Nicole, do arquivo da `main` (SHA-256 `6d1b1fba16ed2f698653663dbd1dd5162e63e9af6d73d74698ee46f52213711f`). Gatilhos `trg_relatorio_final_exclusao`, `trg_evidencia_final` e `trg_assinatura_final` ativos. Registro no PR #86. |
| 027 | ✅ aplicada em 23/12/2026 | Aplicada pela Pessoa 1 do arquivo da `main` (SHA-256 `4767b0c967b3548612995fc8f79852957b0e5f94f3152259f28246712fa6406c`). Gatilho `trg_atend_tipo_trein_final` ativo e função igual. Registro no PR #91. |
| 028 | ✅ aplicada em 23/12/2026 | Aplicada pela Pessoa 1, com o de acordo do grupo, do arquivo do PR #96 (SHA-256 `623e75d40388d54878e4ca85f649abe40c42ecbb9e3faa95e395cb94111b36ca`), antes do merge dele. `fn_especialistas_do_relatorio` igual, EXECUTE só para `app_django`. Registro no PR #96. |
| 029 | ✅ aplicada em 23/12/2026 | Aplicada pela Pessoa 1 do arquivo da `main` (SHA-256 `1ab24313d0c33dc376eef6d29c04e174c7090d4307c30ca2f760b132452b09c7`). `fn_evidencia_final_protege` igual. Registro no PR #101. |
| 031 | ✅ aplicada em 23/12/2026 | Aplicada pela Pessoa 1, com o de acordo do grupo, do arquivo da branch `db/031-anonimizacoes-do-atendimento` (SHA-256 `c10789f82a64fc5feb229148260c119b564d9436777f56431025fd28553b575e`), para o PR #96. `fn_anonimizacoes_do_atendimento` igual, EXECUTE só para `app_django`. Registro no PR #96. |

Não existem na `main` arquivos 002, 003, 006, 009 e 030 (veja a seção 2).

Cada migration que falta só entra com o de acordo do grupo, aplicada pela Pessoa 1. O Rafael pediu 012, 021, 022 e 024 depois da demonstração. A 015, a 017 e a 018 vão juntas, nessa ordem. Antes de aplicar qualquer uma, confira de novo o Supabase: a conferência completa desta tabela é de 13/12/2026, e só as linhas 025, 027, 028, 029 e 031 foram atualizadas depois, com a aplicação de 23/12/2026.

Para registrar uma aplicação, use o SHA-256 de `python infra/db/verificar_migracoes.py --checksums` e anote ambiente, data, quem aplicou e a conferência feita (seção 6).

## 8. Room / SQLite no Android

O Room tem versionamento próprio, independente da numeração das migrations PostgreSQL. Não use os números SQL para nomear ou ordenar migrations Room.

Conforme a implementação da Pessoa 4:

- A `main` contém o Room **8** com o #87. O PR #98 acrescenta o Room **9**.
- A migração **7 → 8** cria os catálogos de problemas, seus índices e a chave estrangeira e classifica aberturas incompatíveis.
- A migração **8 → 9** cria `RELATORIO_LOCAL`, `RELATORIO_ESPECIALISTA_LOCAL`, `ASSINATURA_LOCAL` e `ATENDIMENTO_TIPO_TREINAMENTO_LOCAL`. O `ALTER TABLE` acrescenta `caminhoLocal` opcional a `EVIDENCIA_SYNC`.
- A atualização preserva as tabelas e os registros existentes. Aberturas incompatíveis mantêm UUID, proprietário, payload, tentativas e vínculo com o atendimento e recebem estado `erro` e diagnóstico.
- O [schema 9](../../android/app/schemas/com.example.netafim.data.local.NetafimDatabase/9.json) acompanha a migração. `RelatorioMigrationTest` verifica as linhas anteriores, a inserção nas tabelas novas e as restrições.

Em 17/12/2026, `:app:connectedDebugAndroidTest` foi concluído no dispositivo Moto G60, Android 12: **134 testes executados, 0 falhas, 0 erros e 0 testes ignorados**. A execução de 16/12/2026, com 130 testes, permanece como histórico daquela revisão.

O catálogo local de problemas mantém categorias e subcategorias, com associação e ordenação. A consulta filtra categorias pelo motivo e subcategorias pela categoria selecionada. Uma atualização válida substitui o catálogo em transação; respostas vazias ou incompatíveis não apagam os dados locais. A consulta e validação de categorias/subcategorias da abertura também ocorre na transação que salva atendimento e operação.

Na migração 7 → 8, payloads de abertura pendentes ou em processamento são conferidos quanto ao JSON, identificador do atendimento, motivo, descrições condicionais e lista de problemas. Payloads incompatíveis, inclusive JSON malformado, passam para `erro` com `codigoErro = abertura_incompativel`; o callback não os recoloca na fila. Operações compatíveis interrompidas continuam sujeitas à recuperação normal para `pendente`.

Toda mudança futura no schema Room requer incrementar a versão, implementar uma migration compatível e testar a atualização a partir das versões suportadas. A versão corrente deve ser confirmada no código da branch antes de abrir uma nova migration.

## 9. Relação com a sincronização

O contrato vigente de sincronização é `docs/api/sync.md`, que descreve as rotas `GET /api/v1/sync/pull` e `POST /api/v1/sync/push`, e informa que ambas estão implementadas e testadas contra PostgreSQL local. A documentação técnica registra que as rotas estão na `main` desde 05/12/2026.

O arquivo histórico `docs/sincronizacao/contrato-sincronizacao-proposta.md` não existe mais na árvore atual. Para implementação e comportamento HTTP, consulte `docs/api/sync.md`, o contrato vigente; não use nomes ou regras da proposta antiga quando divergirem dele.

Pontos de versionamento relacionados à sincronização (conferidos em 13/12/2026):
- As migrations 019 (`sync_seq` em `historico_atendimento`) e 020 (tabela `sync_operacao`) **estão na `main`**: os testes do back-end montam o banco com elas. **No Supabase, nenhuma das duas está aplicada** (seção 7).
- O código da `main` não depende delas: as rotas `sync/pull` e `sync/push` não usam `sync_operacao` nem `historico_atendimento.sync_seq`. O histórico vai junto com o atendimento no PULL (`backend/apps/atendimentos/sincronizacao.py`). Aplicar a 019 e a 020 só passa a ser necessário quando o código passar a usar esses objetos, e nesse caso a aplicação entra antes da publicação do back-end.
- As outras tabelas sincronizadas já têm `sync_seq` desde a base, preenchido por gatilho.
- A 026 (aplicada em 13/12/2026) afeta a sincronização: com o relatório finalizado, o banco recusa evidência nova, mudança no conteúdo da evidência e assinatura nova ou excluída, vindas de quem não é Netafim Admin. O aparelho precisa enviar todas as evidências **antes** de finalizar o relatório.
- A sobreposição do cursor PULL e a resincronização completa são regras do cliente e da API, e não dependem do estado das migrations.

Antes de alterar schema usado pelo PUSH/PULL, alinhe o contrato `docs/api/sync.md`, o OpenAPI correspondente, os serviços e testes do backend e os modelos/aplicação local Android. A documentação técnica distingue explicitamente decisão, implementação, validação, integração e implantação.

## 10. Checklist de revisão e aplicação

- [ ] Conferir a branch e o estado atual do repositório.
- [ ] Verificar se a alteração já existe em outra migration ou no snapshot base.
- [ ] Escrever o SQL com objetivo, dependências e plano de validação.
- [ ] Revisar impacto em dados, constraints, índices, triggers, funções, permissões e RLS.
- [ ] Conferir a numeração única e a ordem de execução com o responsável pelo banco/CI.
- [ ] Validar em PostgreSQL local, registrando que isso não prova aplicação compartilhada.
- [ ] Confirmar compatibilidade com API, Android e versões antigas ainda suportadas.
- [ ] Obter autorização e coordenar a aplicação no ambiente correto.
- [ ] Registrar data, ambiente, commit/hash, responsável, resultado e rollback.
- [ ] Atualizar documentação, contratos e testes.
- [ ] Para mudanças Room, incrementar a versão Room, atualizar schema exportado e testar a migration separadamente.

## 11. Fontes e precedência

Fontes consultadas para esta revisão:

1. **Documentação Técnica do App Netafim**, referência 11/12/2026: seções 17 (PULL, histórico, tombstones e cursor), 19 (migrations centrais e implantação), 22 (testes e evidências), 23 (fidelidade técnica), 24 (caminhos conhecidos) e 25 (referências e precedência).
2. **Plano da Pessoa 4 — auditoria e execução por etapas** registra a etapa 7 → 8. O [modelo Room](../banco-de-dados/modelo-banco-local-room.md) registra também a evolução 8 → 9 do PR #98.
3. **`docs/api/sync.md`**: contrato e estado documentado das rotas PUSH/PULL e migrations relacionadas.
4. **Documentação do Módulo de Acesso**, versão 1.0, 14/11/2026: estrutura `infra/db/migracoes/`, verificação de numeração pela CI e administração do schema.
5. **MER e DER**, versão 29/09/2026: modelo conceitual e estruturas centrais/local.

Em caso de divergência sobre o que está implementado, prevalecem o código e o contrato vigente efetivamente confirmados, seguidos de evidências de teste e ambiente. Para decisões recentes, considerar a documentação técnica mais atual, sem transformar proposta ou validação local em aplicação confirmada.
