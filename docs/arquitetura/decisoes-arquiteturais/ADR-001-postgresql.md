# ADR-001: PostgreSQL como banco central

- **Status:** Aceito no Documento de Requisitos; Supabase gerenciado registrado no MER/DER. Em uso: o esquema base está aplicado no Supabase (`infra/db/README.md`).
- **Referência temporal:** Documento de Requisitos (setembro/2026) e MER/DER (29/09/2026). Escrito em 21/11/2026 (PR #38) e revisado em 11/12/2026 contra a `main`.

## Contexto
O sistema precisa persistir dados estruturados de usuários, organizações, atendimentos, relatórios, assinaturas, pesquisas, auditoria e demais entidades. O modelo prevê relacionamentos, constraints, gatilhos, controle de versão e RLS.

A entrevista inicial ainda considerava Oracle e VPS como possibilidades. O Documento de Requisitos posterior definiu PostgreSQL; o MER/DER especificou PostgreSQL gerenciado no Supabase.

## Decisão
Utilizar PostgreSQL como banco relacional central, hospedado no Supabase como PostgreSQL gerenciado.

Autenticação e regras de negócio ficam na API Django REST Framework. O projeto não usa o serviço de autenticação do Supabase e nenhuma tabela depende dele. A base revoga todos os privilégios de `anon` e `authenticated`, os papéis da API do Supabase.

## Como a decisão está implementada
- **Esquema por scripts SQL:** a base `infra/db/base/001_schema_inicial.sql` e as migrações numeradas em `infra/db/migracoes/`. O Django não cria nem altera o esquema: os modelos são `managed = False` e ninguém roda `migrate` no banco do grupo (`infra/db/README.md`, `docs/modulos/acesso.md`).
- **Quem aplica:** só a Pessoa 1, depois do "de acordo" do grupo. Ter o arquivo na `main` não quer dizer que a migração está aplicada; o estado de cada uma está em `infra/db/README.md` e em `docs/modulos/acesso.md`.
- **Papel da API:** `app_django`, sem `BYPASSRLS`, sem ser dono do esquema e com privilégios mínimos por tabela. No Supabase a conexão usa o Session pooler, com SSL obrigatório. O papel `app_auth` (migração 004, aplicada) é uma segunda conexão só para conferir senha e MFA.
- **RLS:** ligado nas 41 tabelas da base, com policies só para `app_django`. A API informa o usuário logado em `app.current_user_id` a cada transação. Detalhes em [`../seguranca-e-permissoes.md`](../seguranca-e-permissoes.md) e em [`../../banco-de-dados/politica-integridade-e-acesso.md`](../../banco-de-dados/politica-integridade-e-acesso.md).
- **Testes:** os testes de integração do backend montam um PostgreSQL local com a base e todas as migrações da pasta, inclusive as ainda não aplicadas no Supabase.

## Consequências
- Suporte relacional, constraints, índices, gatilhos e transações.
- RLS como camada adicional de isolamento, além da API.
- As regras críticas ficam no banco: mudar uma delas exige migração SQL, aplicada pelo responsável pelo banco.
- O código e o Supabase podem ficar em estados diferentes enquanto uma migração não é aplicada. É preciso conferir o estado antes de contar com uma regra.
- Recursos do pooler limitam o Django: sem cursor no servidor e sem prepared statements (`config/settings.py`).
- Necessidade de definir região, plano, backup, recuperação e monitoramento.

## Alternativas consideradas
- **Oracle:** mencionado na entrevista inicial, mas não adotado no Documento de Requisitos posterior.
- **PostgreSQL instalado na VPS:** não é a topologia indicada pelo MER/DER, que registra Supabase gerenciado.

## Pendências
- Confirmar região e plano do Supabase.
- Definir backup e recuperação.
- Validar RLS e isolamento entre organizações no Supabase. Os testes atuais rodam em banco local.
- Criar no banco o registro das migrações aplicadas (a tabela `migracao_aplicada` da proposta 006 não está aplicada).
- Executar testes de carga, desempenho e concorrência.

## Referências
Documento de Requisitos (5.2 e apêndice 10.2); MER e DER (página 3 e seção 5); `infra/db/README.md`; `backend/config/settings.py`; `docs/modulos/acesso.md`.
