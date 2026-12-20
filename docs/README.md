# Documentação: Projeto Netafim

Este diretório reúne a documentação técnica do **Aplicativo de Pós-venda Netafim**: aplicativo Android com operação offline, API em Django REST Framework, banco central PostgreSQL e armazenamento de arquivos separado do banco.

> **Este índice lista os documentos presentes nesta branch.** Atualize-o no mesmo PR quando um documento em `docs/` for criado, renomeado ou removido.

A documentação deve ser lida junto com o Documento de Requisitos, as Regras de Negócio, o MER/DER e a Documentação Técnica do projeto, que ficam fora do repositório.

## 1. Contratos da API (OpenAPI)

O contrato é a referência das rotas. Quando um texto divergir do OpenAPI, vale o OpenAPI.

| Documento | Conteúdo |
|---|---|
| [`api/acesso-openapi.yaml`](api/acesso-openapi.yaml) | Contrato do acesso (login, tokens, MFA, cadastro, usuários, perfis, aparelhos, domínios e LGPD) e das rotas de clientes, distribuidores, agendamentos, notificações e pesquisas de satisfação. |
| [`api/atendimentos-openapi.yaml`](api/atendimentos-openapi.yaml) | Contrato dos atendimentos (abertura, consulta e alteração), dos catálogos de culturas e problemas e das rotas de sincronização (`sync/pull` e `sync/push`). |
| [`api/relatorios-openapi.yaml`](api/relatorios-openapi.yaml) | Contrato do relatório, das evidências e das assinaturas (v0.2.0). |

## 2. API: guias de uso

| Documento | Conteúdo |
|---|---|
| [Autenticação](api/autenticacao.md) | Login, access JWT, refresh, MFA e como autorizar as chamadas. |
| [Usuários](api/usuarios.md) | Rotas de usuários, perfis e permissões: quem pode o quê. |
| [Erros HTTP](api/erros-http.md) | Formato das respostas de erro e os `codigo` estáveis que o app usa. |
| [Sincronização](api/sync.md) | Rotas de pull e push entre o aplicativo e a API. |
| [Relatórios, evidências e assinaturas](api/relatorios.md) | Resumo do contrato de relatórios: rotas, formato das requisições, ordem de envio, especialista responsável, erros e pendências. |

## 3. Módulos

| Documento | Conteúdo |
|---|---|
| [Módulo de acesso](modulos/acesso.md) | Usuários, permissões, autenticação, MFA e LGPD no back-end e no banco. |
| [Acesso no aplicativo Android](modulos/acesso-app-android.md) | Telas e ligação do módulo de acesso no app. |
| [Formulário de solicitação de atendimento](formulario-solicitacao-atendimento.md) | Campos da abertura e o que é obrigatório por origem e motivo. |

## 4. Arquitetura e segurança

| Documento | Conteúdo |
|---|---|
| [Segurança e permissões](arquitetura/seguranca-e-permissoes.md) | Autenticação, autorização, perfis e proteção dos dados, com o que está na base e em cada migração. |
| [ADR-001: PostgreSQL](arquitetura/decisoes-arquiteturais/ADR-001-postgresql.md) | PostgreSQL como banco central. |
| [ADR-003: Room offline](arquitetura/decisoes-arquiteturais/ADR-003-room-offline.md) | Decisões e estado da persistência local da abertura e da sincronização. |
| [ADR-004: Object Storage](arquitetura/decisoes-arquiteturais/ADR-004-object-storage.md) | Object Storage privado para fotos, vídeos, assinaturas e PDFs, fora do banco: envio pela API, `storage_key` gerada pelo servidor e a pasta local usada até a escolha do provedor. |
| [ADR-005: Autenticação JWT](arquitetura/decisoes-arquiteturais/ADR-005-autenticacao-jwt.md) | Tokens Bearer: access JWT e refresh opaco. |

## 5. Sincronização e operação offline

| Documento | Conteúdo |
|---|---|
| [Estados da sincronização](sincronizacao/estados-sincronizacao.md) | Estados locais das operações e dos atendimentos durante PUSH/PULL. |
| [Estratégia de idempotência](sincronizacao/estrategia-idempotencia.md) | UUIDs de operação, reenvios e preservação das operações pendentes. |
| [Tratamento de conflitos](sincronizacao/tratamento-conflitos.md) | Persistência e recuperação de conflitos e erros de sincronização. |
| [Envio das evidências](sincronizacao/upload-evidencias.md) | Metadados e arquivos das evidências fora do `/sync`: respostas, idempotência, novas tentativas e regra para finalizar. |

## 6. Banco de dados central e versionamento

| Documento | Conteúdo |
|---|---|
| [Dicionário de dados](banco-de-dados/dicionario-de-dados.md) | As 44 tabelas do PostgreSQL: campos, tipos, obrigatoriedade e regras. |
| [Relacionamentos](banco-de-dados/relacionamentos.md) | Chaves estrangeiras e vínculos condicionais entre as tabelas. |
| [Política de integridade e acesso](banco-de-dados/politica-integridade-e-acesso.md) | Estados do atendimento, visibilidade por perfil, proteção de relatórios e auditoria. |
| [Versionamento do banco](arquitetura/versionamento-banco.md) | Estado documentado das migrations PostgreSQL e versão/migrações do Room. |

Os scripts do banco ficam fora de `docs/`: a base em `infra/db/base/` e as migrações em `infra/db/migracoes/` (veja [`infra/db/README.md`](../infra/db/README.md)).

## 7. Banco local Android (Room)

| Documento | Conteúdo |
|---|---|
| [Modelo do banco local Room](banco-de-dados/modelo-banco-local-room.md) | Entidades locais, relacionamentos, catálogo de problemas, snapshots e fila de operações. |

## 8. Design e fluxos

| Documento | Conteúdo |
|---|---|
| [Protótipo](design/prototipo.md) | Link do protótipo do aplicativo no Figma. |
| [Wireframe](design/wireframe.md) | Link do wireframe do aplicativo no Figma. |
| [Fluxo do formulário do relatório](<fluxos/Fluxo formulário do relatório.pdf>) | Fluxo das etapas do formulário do relatório do atendimento (PDF). |

## 9. Fora deste diretório

| Documento | Conteúdo |
|---|---|
| [`README.md`](../README.md) | Visão geral do repositório. |
| [`backend/README.md`](../backend/README.md) | Como rodar e testar a API. |
| [`android/README.md`](../android/README.md) | Como compilar e testar o aplicativo. |
| [`infra/db/README.md`](../infra/db/README.md) | Como aplicar a base e as migrações do banco. |

## 10. Como ler a situação de cada documento

- Cada documento diz no topo de onde vem e quando foi conferido. Quando um texto e o código divergirem, vale o código, e o documento deve ser corrigido.
- O que está na `main` não está, necessariamente, aplicado no banco do grupo (Supabase). As migrações só entram lá com o de acordo do grupo.
- Uma decisão marcada como pendente num documento ou num ADR precisa de aprovação antes de ser tratada como definitiva.

## 11. Manutenção

Quando uma mudança alterar o comportamento documentado:

1. atualize os documentos afetados no mesmo PR da mudança;
2. registre em um ADR as decisões de arquitetura;
3. acrescente ou corrija a linha deste índice quando um arquivo for criado, renomeado ou removido.
