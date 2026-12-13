# Documentação: Projeto Netafim

Este diretório reúne a documentação técnica do **Aplicativo de Pós-venda Netafim**: aplicativo Android com operação offline, API em Django REST Framework, banco central PostgreSQL e armazenamento de arquivos separado do banco.

> **Este índice lista só o que está no repositório.** Documentos ainda em revisão, que vieram do PR #38 (sincronização, Room, relatórios, design e outros ADRs), entram aqui quando forem mesclados na `main`. Quem mesclar um documento novo em `docs/` acrescenta a linha dele neste arquivo, no mesmo PR.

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
| [ADR-005: Autenticação JWT](arquitetura/decisoes-arquiteturais/ADR-005-autenticacao-jwt.md) | Tokens Bearer: access JWT e refresh opaco. |

## 5. Banco de dados central

| Documento | Conteúdo |
|---|---|
| [Dicionário de dados](banco-de-dados/dicionario-de-dados.md) | As 44 tabelas do PostgreSQL: campos, tipos, obrigatoriedade e regras. |
| [Relacionamentos](banco-de-dados/relacionamentos.md) | Chaves estrangeiras e vínculos condicionais entre as tabelas. |
| [Política de integridade e acesso](banco-de-dados/politica-integridade-e-acesso.md) | Estados do atendimento, visibilidade por perfil, proteção de relatórios e auditoria. |

Os scripts do banco ficam fora de `docs/`: a base em `infra/db/base/` e as migrações em `infra/db/migracoes/` (veja [`infra/db/README.md`](../infra/db/README.md)).

## 6. Fora deste diretório

| Documento | Conteúdo |
|---|---|
| [`README.md`](../README.md) | Visão geral do repositório. |
| [`backend/README.md`](../backend/README.md) | Como rodar e testar a API. |
| [`android/README.md`](../android/README.md) | Como compilar e testar o aplicativo. |
| [`infra/db/README.md`](../infra/db/README.md) | Como aplicar a base e as migrações do banco. |

## 7. Como ler a situação de cada documento

- Cada documento diz no topo de onde vem e quando foi conferido. Quando um texto e o código divergirem, vale o código, e o documento deve ser corrigido.
- O que está na `main` não está, necessariamente, aplicado no banco do grupo (Supabase). As migrações só entram lá com o de acordo do grupo.
- Uma decisão marcada como pendente num documento ou num ADR precisa de aprovação antes de ser tratada como definitiva.

## 8. Manutenção

Quando uma mudança alterar o comportamento documentado:

1. atualize os documentos afetados no mesmo PR da mudança;
2. registre em um ADR as decisões de arquitetura;
3. acrescente ou corrija a linha deste índice quando um arquivo for criado, renomeado ou removido.
