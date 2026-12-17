# ADR-005: autenticação por tokens Bearer (access JWT e refresh opaco)

- **Status:** Implementado na `main`. A aprovação formal do grupo não está registrada neste documento.
- **Data deste registro:** 2026-11-08. **Revisado em:** 2026-12-11, contra o código da `main`.

## Contexto
O Android precisa autenticar requisições à API. A Documentação Técnica determina o cabeçalho `Authorization: Bearer <access>`. O MER/DER prevê tokens com validade, rotação e revogação e uma tabela `TOKEN_ACESSO` que armazena hashes SHA-256 de refresh, convite e redefinição de senha.

## Decisão implementada
O código adotou a alternativa 1 abaixo: **access JWT assinado, curto, e refresh opaco, rotacionável e guardado só como hash.**

**Access token (JWT)**
- Biblioteca `djangorestframework-simplejwt`, com a classe `AutenticacaoJWT` (`backend/apps/contas/autenticacao.py`).
- Algoritmo `HS256`. Chave: `JWT_SIGNING_KEY` ou, se vazia, a `SECRET_KEY` do Django (`backend/config/settings.py`, `SIMPLE_JWT`).
- Validade padrão de 15 minutos (`JWT_ACCESS_MINUTOS`).
- Claims próprias: `sub` (id do usuário), `emi` (instante exato da emissão) e `did` (id do aparelho). As demais são as padrão do simplejwt. Não há `iss` nem `aud` configurados.
- A cada requisição a API confere no banco se a conta está ativa e não excluída e se o aparelho não foi revogado. Também recusa access emitido antes de um corte (troca ou redefinição de senha, MFA redefinido pelo admin). O corte fica no cache `seguranca` da API pelo tempo de vida de um access.

**Refresh token (opaco)**
- Valor aleatório gerado pela API; ao banco vai só o SHA-256 (`backend/apps/contas/servicos/tokens.py`).
- Emissão, rotação e revogação só pelas funções do banco `fn_emitir_token`, `fn_rotacionar_token` e `fn_revogar_token`. A conexão da API não tem privilégio na tabela `token_acesso`.
- Validade de 90 dias, definida no banco. Convite vale 14 dias e redefinição de senha, 2 horas.
- Só é emitido para usuário ativo e para um aparelho dele, não revogado.
- Cada uso devolve um refresh novo. Reusar um refresh já trocado encerra as sessões daquele aparelho. Não há janela de tolerância.
- Inativar, bloquear, recusar ou excluir a conta, e revogar o aparelho, revogam os tokens (gatilhos do banco).

**Android**
- O cabeçalho Bearer é aplicado por interceptor, e a renovação após um 401 é única e serializada por `Mutex` (`RepositorioAcessoRemoto`).
- Tokens guardados em `ArmazenamentoSessaoSeguro`: DataStore com cifra AES-256-GCM e chave no Android Keystore.

Detalhes de uso para quem integra: [`docs/api/autenticacao.md`](../../api/autenticacao.md). Visão do módulo: [`docs/modulos/acesso.md`](../../modulos/acesso.md).

## Consequências
- Access curto e sem consulta de token no banco, mas com conferência de conta e aparelho a cada requisição.
- O corte imediato de access depende do cache `seguranca`, compartilhado só entre os processos de um contêiner. Com mais de um contêiner é preciso um cache de rede.
- Sem tolerância na rotação: se a resposta se perder na rede móvel, o usuário precisa entrar de novo.

## Alternativas consideradas
1. JWT assinado como access token, com refresh token opaco e rotacionável. **(adotada no código)**
2. Tokens opacos para access e refresh, com validação centralizada no servidor.

Os documentos do grupo não registram uma comparação formal entre as duas.

## Pendências
- [x] Confirmar se o access token é JWT ou opaco: JWT.
- [x] Definir algoritmo e parâmetros: HS256, chave `JWT_SIGNING_KEY` ou `SECRET_KEY`.
- [x] Definir claims e validações: `sub`, `emi`, `did`; conta ativa e aparelho não revogado a cada requisição.
- [x] Definir expiração: access 15 minutos (configurável); refresh 90 dias (banco).
- [x] Definir armazenamento seguro no Android: `ArmazenamentoSessaoSeguro`.
- [x] Definir rotação, revogação e resposta a reutilização: funções do banco; reuso encerra as sessões do aparelho.
- [x] Revogação por bloqueio, inativação e por aparelho: gatilhos do banco e conferência a cada requisição.
- [ ] Registrar a aprovação formal do grupo e mudar o status para `Aceito`.
- [ ] Decidir se haverá tolerância na rotação do refresh para rede móvel (hoje não há).

## Referências
MER e DER (TOKEN_ACESSO e seção 6); Documentação Técnica (38); Contrato de Sincronização v0.1 (seção 2); `backend/config/settings.py` (`SIMPLE_JWT`); `backend/apps/contas/autenticacao.py`; `backend/apps/contas/servicos/tokens.py`; `infra/db/base/001_schema_inicial.sql` (`fn_emitir_token`, `fn_rotacionar_token`, `fn_revogar_token`).
