# Versionamento do banco de dados — App Netafim

> **Regra central:** migrations PostgreSQL são numeradas de forma única e sequencial. A numeração deve ser conferida contra o histórico do repositório; scripts em elaboração não reservam números futuros. A aplicação no banco compartilhado é responsabilidade de quem detém o acesso autorizado ao schema (Pessoa 1/responsável pelo banco). A CI verifica a unicidade da numeração; Django/DRF não aplica esses scripts.

## 1. Objetivo

Manter histórico rastreável das alterações do PostgreSQL, evitar colisões quando integrantes trabalham em paralelo e distinguir claramente scripts propostos, revisados, validados localmente e efetivamente aplicados no banco compartilhado.

Este documento trata do versionamento do **PostgreSQL central**. O Room/SQLite do Android tem controle de versão independente e é descrito na seção 8.

## 2. Organização no repositório

A documentação do projeto identifica a seguinte organização:

```text
infra/
└── db/
    ├── base/
    │   └── 001_schema_inicial.sql
    ├── migracoes/
    │   ├── <numero>_<descricao>.sql
    │   └── ...
    └── verificar_migracoes.py
```

- `base/` contém o snapshot do schema usado como referência pelos testes.
- `migracoes/` contém os scripts SQL numerados, com numeração única.
- `verificar_migracoes.py` é citado pela documentação do módulo de acesso como verificação de unicidade pela CI.

A estrutura acima registra os caminhos descritos nas fontes do projeto. Antes de criar ou mover arquivos, confira a árvore real da branch e não duplique scripts existentes. Não presuma a existência de uma pasta `scripts-pendentes/`: scripts ainda sem número podem permanecer em elaboração fora do diretório de migrations numeradas, conforme organização acordada com o responsável pelo banco.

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

## 7. Estado conhecido das migrations centrais

A tabela abaixo reproduz o **último estado documentado** na Documentação Técnica com referência em 11/12/2026, seção 19.3. Ela não substitui a conferência do repositório e do ambiente antes de qualquer aplicação.

| Migration | Descrição/estado registrado | Como tratar |
|---|---|---|
| 012 | Adiada até depois da demonstração. | Não declarar aplicada. |
| 013 | Regra de ciclo de vida/`situacao_projeto`; hash e ambiente precisam de confirmação para afirmar aplicação. | Confirmar evidência antes de reaplicar ou alterar. |
| 014 | Adiada até depois da demonstração; reteste conjunto. | Não declarar aplicada. |
| 015 | Função controlada de notificação validada isoladamente; aplicação compartilhada e integração ao PUSH não confirmadas. | Validação local não equivale a aplicação. |
| 016 | Auditoria de domínio de e-mail registrada como aplicada em 21/11, PR #33; conferir ambiente se necessário. | Manter a ressalva documental. |
| 017–018 | Registro/revogação de notificações; aplicação compartilhada não confirmada. | Confirmar antes de qualquer ação. |
| 019 | `sync_seq` em histórico validado localmente em PostgreSQL 16 em 26/11; branch Douglas, sem PR e não aplicado no banco real segundo a fonte. | Não tratar como migration central aplicada. |
| 020 | Idempotência central `sync_operacao` em desenvolvimento na branch Douglas, sem PR/validação/aplicação comprovada no estado conhecido. | Continua sem comprovação de aplicação. |
| 021 | Policy WITH CHECK de INSERT no PR #44 draft/review, não aplicada no estado registrado. | Não declarar aplicada. |
| 022 | `data_conclusao` no PR #50 draft, não aplicada no estado registrado. | Não declarar aplicada. |
| 023 | Pseudonimização registrada como aplicada no Supabase em 29/11; hash/rollback precisam de confirmação. | Preservar a ressalva de hash/rollback. |
| 024 | Integridade adicional no PR #52 draft, não aplicada. | Não declarar aplicada. |
| 025–026 | Referenciadas em documentos anteriores; sem evidência suficiente para declarar aplicadas. A 026 aparece como rascunho de ciclo de vida de evidência. | Confirmar artefatos e estado antes de usar. |

**Importante:** a documentação de 11/12 informa que a tabela reproduz o último estado verificável nas fontes de sincronização e documentação técnica de 07/12; não há evidência posterior suficiente para promover outros estados. Portanto, esta lista é um retrato documental datado, não uma consulta em tempo real ao Supabase.

Não crie nem aplique uma migration apenas porque seu número aparece nesta tabela. Confira o SQL, a branch, os PRs, a CI e o estado do ambiente com o responsável pelo banco.

## 8. Room / SQLite no Android

O Room tem versionamento próprio, independente da numeração das migrations PostgreSQL. Não use os números SQL para nomear ou ordenar migrations Room.

Conforme a implementação da Pessoa 4:

- A versão atual do Room é **8**;
- A migração **7 → 8** foi implementada;
- A migração contempla a evolução da persistência local do aplicativo, incluindo as estruturas do catálogo local de problemas;
- A atualização preserva os dados existentes, sem apagar e recriar o banco;
- A migração foi validada por testes instrumentados no Android.

Na validação registrada em 13/12/2026, a execução de `:app:connectedDebugAndroidTest` foi concluída com sucesso no dispositivo Moto G60, Android 12: **118 testes executados, 0 falhas e 0 testes ignorados**.

O catálogo local de problemas mantém categorias e subcategorias, com associação entre elas e ordenação preservada. A consulta das categorias considera o motivo do atendimento, enquanto a consulta das subcategorias considera a categoria selecionada. A atualização do catálogo é transacional e uma resposta vazia não deve apagar o catálogo anteriormente armazenado.

Toda mudança futura no schema Room requer incrementar a versão, implementar uma migration compatível e testar a atualização a partir das versões suportadas. A versão corrente deve ser confirmada no código da branch antes de abrir uma nova migration.

## 9. Relação com a sincronização

O contrato vigente de sincronização é `docs/api/sync.md`, que descreve as rotas `GET /api/v1/sync/pull` e `POST /api/v1/sync/push`, e informa que ambas estão implementadas e testadas contra PostgreSQL local. A documentação técnica registra que as rotas estão na `main` desde 05/12/2026.

Não use a proposta histórica `contrato-sincronizacao-proposta.md` como contrato de implementação quando divergir de `sync.md`. A própria Documentação Técnica de 11/12 classifica essa proposta como referência histórica, substituída nas partes divergentes pelo contrato vigente.

Pontos de versionamento relacionados à sincronização:
- A migration 019 (`sync_seq` em `historico_atendimento`) está documentada como validada localmente, mas não aplicada no banco real no estado conhecido.
- A migration 020 (`sync_operacao`) está documentada como em desenvolvimento, sem PR/validação/aplicação comprovada no estado conhecido.
- As migrations 021–026 têm os estados e ressalvas listados na seção 7.
- A sobreposição do cursor PULL e a resincronização completa são regras do cliente/API; não devem ser confundidas com a confirmação de aplicação das migrations que possam apoiar a sincronização.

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
2. **Plano da Pessoa 4 — auditoria e execução por etapas**: estado de Room 7 e planejamento da migration 7 → 8; limites e dependências da persistência local.
3. **`docs/api/sync.md`**: contrato e estado documentado das rotas PUSH/PULL e migrations relacionadas.
4. **Documentação do Módulo de Acesso**, versão 1.0, 14/11/2026: estrutura `infra/db/migracoes/`, verificação de numeração pela CI e administração do schema.
5. **MER e DER**, versão 29/09/2026: modelo conceitual e estruturas centrais/local.

Em caso de divergência sobre o que está implementado, prevalecem o código e o contrato vigente efetivamente confirmados, seguidos de evidências de teste e ambiente. Para decisões recentes, considerar a documentação técnica mais atual, sem transformar proposta ou validação local em aplicação confirmada.
