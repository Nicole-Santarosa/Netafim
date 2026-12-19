# Erros HTTP: padrão de respostas e tratamento

> **Para quem é:** quem consome a API (Android e outros módulos) e quem cria endpoints novos.
> **Regra de ouro:** o app decide o que fazer pelo **`codigo`** (estável), nunca pelo texto de `detail`.
> **Fontes:** `backend/apps/core/erros.py` (tratador configurado em `EXCEPTION_HANDLER`), `backend/apps/contas/erros_drf.py`, `backend/apps/contas/excecoes.py`, `backend/apps/contas/servicos/banco.py`, `backend/apps/atendimentos/excecoes.py` e os contratos OpenAPI em `docs/api/`.

---

## 1. Os três formatos de resposta de erro

| # | Quando | Formato |
|---|---|---|
| **A** | Regra de negócio, erro vindo do banco e os erros 401, 403, 404, 405 e 415 | `{ "detail": "mensagem", "codigo": "snake_case" }`, às vezes com campos extras (ex.: `versao_vigente`, `versao_atual`) |
| **B** | Validação de campo (400) | `{ "campo": ["mensagem"], "outro_campo": ["mensagem"] }`, **sem** `codigo` |
| **C** | Limite de tentativas (429) e demais status que o tratador não altera | `{ "detail": "mensagem" }`, **sem** `codigo` |

Há **um só tratador** para a API inteira: `apps.core.erros.tratar_excecao`. Ele chama `padronizar_erro` (módulo de acesso), que acrescenta `codigo` nos 401, 403, 404, 405 e 415 do DRF e do JWT, e depois traduz os erros do PostgreSQL. O 400 de validação fica no formato do DRF de propósito.

O app deve tratar os três. **Quando não houver `codigo`, use o status HTTP.**

**Erros do DRF e do JWT, já com `codigo`:**

| Situação | Status | `codigo` |
|---|---|---|
| Chamada sem token | 401 | `nao_autenticado` |
| Access inválido, vencido ou cortado (troca de senha, MFA redefinido) | 401 | `token_invalido` |
| Conta sem acesso numa chamada autenticada | 401 | `conta_inativa` |
| Aparelho revogado numa chamada autenticada | 401 | `dispositivo_revogado` |
| Sem permissão para a rota inteira (ex.: perfil Usuário em `GET usuarios`, não Netafim Admin em `dominios`) | 403 | `sem_permissao` |
| Registro inexistente ou invisível | 404 | `nao_encontrado` (não exiba o `detail` ao usuário) |
| Método não aceito na rota | 405 | `metodo_nao_permitido` |
| Tipo de conteúdo não aceito | 415 | `tipo_de_midia_nao_suportado` |
| Limite de tentativas | 429 | sem `codigo` (formato C) |

O 401 do JWT não traz mais `code` nem `messages`: o `code` do simplejwt vira o `codigo` acima e `messages` é removido.

---

## 2. Status HTTP: o que significa e o que o app faz

| Status | Significado | O que o app faz |
|---|---|---|
| **200 / 201 / 202** | Sucesso (202: aceito, ex.: cadastro, esqueci a senha) | Seguir o fluxo |
| **204** | Sucesso sem corpo (logout, trocar senha, excluir) | Não tentar ler JSON |
| **400** | Campo ausente, formato inválido ou regra simples (ex.: `senha_atual_incorreta`) | Mostrar no campo (formato B) ou a mensagem (formato A) |
| **401** | Sem token, token vencido, conta ou aparelho sem acesso, credenciais inválidas, código MFA errado | `nao_autenticado` ou `token_invalido` numa chamada autenticada: **renovar uma vez** com o refresh; se falhar, voltar ao login. `conta_inativa` ou `dispositivo_revogado`: encerrar a sessão local. `credenciais_invalidas`, `codigo_mfa_invalido`, `desafio_mfa_invalido`: mostrar a mensagem |
| **403** | Sem permissão, ou conta/aparelho sem acesso liberado no login | Mostrar a mensagem do `codigo`. **Não** repetir a chamada |
| **404** | Não existe **ou a pessoa não pode ver** (a API não revela qual) | Tratar como "não encontrado" |
| **409** | Conflito: duplicado, versão velha, estado incompatível | Veja a seção 4 |
| **422** | O banco recusou por regra de negócio (gatilho, CHECK, referência) | Mostrar o `detail` (já é legível) |
| **429** | Muitas tentativas por IP | Esperar e tentar depois |
| **503** | Recurso indisponível no servidor (ex.: `mfa_indisponivel`) | Avisar e tentar mais tarde |
| **5xx** | Falha do servidor | Mensagem genérica, tentar de novo |

---

## 3. Códigos de erro (`codigo`)

### 3.1 Autenticação e sessão

| `codigo` | Status | Quando acontece |
|---|---|---|
| `credenciais_invalidas` | 401 | E-mail/senha errados **ou** conta temporariamente bloqueada (mesma mensagem, de propósito) |
| `token_invalido` | 401 | **Refresh** inválido, vencido, revogado ou já trocado (`auth/refresh`); link de convite ou redefinição usado, vencido ou inventado; **access** inválido ou cortado. Reuso de um refresh já trocado traz "Sessão encerrada por segurança. Entre novamente." e derruba também o refresh novo daquele aparelho |
| `nao_autenticado` | 401 | Chamada autenticada sem token |
| `conta_pendente` | 403 | Login de cadastro aguardando aprovação |
| `conta_recusada` | 403 | Login de cadastro recusado |
| `conta_inativa` | 403 no login · 401 numa chamada autenticada | Conta desativada |
| `conta_bloqueada` | 403 | Login de conta bloqueada |
| `dispositivo_revogado` | 403 no login · 401 numa chamada autenticada | Aparelho revogado pelo Netafim Admin |
| `dispositivo_de_outro_usuario` | 409 | O UUID do aparelho já é de outra pessoa (vale para todos os perfis): **gerar novo UUID e repetir o login** |
| `termo_desatualizado` | 400 | Aviso de privacidade em versão antiga; a resposta traz `versao_vigente` |

Login sem `dispositivo` volta no **formato B**: `{"dispositivo": [...]}`. O código `dispositivo_obrigatorio` existe no serviço, mas o serializer do login barra antes.

### 3.2 MFA

| `codigo` | Status | Quando acontece |
|---|---|---|
| `codigo_mfa_invalido` | 401 no `auth/mfa/verificar` · 400 ao confirmar ou desativar | Código errado, vencido ou já usado |
| `desafio_mfa_invalido` | 401 | Desafio vencido (mais de 5 minutos), já usado ou invalidado: voltar à senha |
| `mfa_ja_ativo` | 409 | Tentou iniciar ou confirmar com o MFA já ativo |
| `mfa_nao_iniciado` | 409 | Confirmou sem iniciar a configuração |
| `mfa_inativo` | 409 | Tentou desativar ou redefinir sem MFA ativo |
| `mfa_indisponivel` | 503 | Servidor sem a conexão `auth` ou banco sem a migração `007` |
| `revogacao_indisponivel` | 503 | Redefinição do MFA pelo admin sem `fn_revogar_tokens_usuario` no banco; nada muda |
| `senha_incorreta` | 400 | Senha errada ao desativar o MFA |

### 3.3 Usuários e organizações

| `codigo` | Status | Quando acontece |
|---|---|---|
| `sem_permissao` | 403 | O perfil não pode fazer esta ação, não pode gerenciar este usuário, ou o banco recusou por permissão (RLS) |
| `email_em_uso` | 400 | Já existe usuário com este e-mail (criação por admin) |
| `dominio_nao_autorizado` | 400 | Domínio do e-mail não autorizado para a organização |
| `senha_atual_incorreta` | 400 | Troca de senha com a atual errada |
| `senha_repetida` | 400 | Nova senha igual à atual |
| `nao_pendente` | 400 | Aprovar ou recusar quem não está pendente |
| `organizacao_obrigatoria` · `organizacao_invalida` · `organizacao_incoerente` | 400 | Organização ausente, inexistente ou inativa, ou incompatível com o tipo |
| `perfil_invalido` | 400 | Perfil ausente ou não encontrado |
| `perfil_incompativel` | 400 | O perfil é de outro tipo de organização que o do usuário |
| `transicao_invalida` | 400 | Mudança de situação não permitida (só: ativo↔inativo, ativo↔bloqueado) |
| `ultimo_admin` | 400 | Não se pode desativar, excluir, rebaixar nem anonimizar o último Netafim Admin ativo. Pela API, aparece quando ele tenta trocar o próprio perfil por um de nível Usuário |
| `convite_ja_aceito` | 400 | Reenviar convite para quem já definiu a senha (use "esqueci a senha") |
| `convite_indisponivel` | 400 | Convite não cabe para este usuário (situação que não permite) |
| `reset_indisponivel` | 400 | Redefinição de senha indisponível para a conta (recusa do banco) |
| `permissao_essencial` | 400 | Tentou tirar do Netafim Admin `aprovar_cadastro` ou `definir_perfil` |
| `organizacao_com_usuarios` · `distribuidor_com_clientes` | 409 | Exclusão de organização bloqueada por vínculos |
| `regra_do_banco` | 400 | Regra do banco (23514) sem tradução específica |

### 3.4 Direitos do titular (LGPD)

| `codigo` | Status | Quando acontece |
|---|---|---|
| `tipo_invalido` | 400 | Tipo de pedido desconhecido |
| `status_invalido` | 400 | Filtro `status` inválido na fila do admin |
| `solicitacao_em_aberto` | 409 | Já existe pedido do mesmo tipo em andamento |
| `solicitacao_nao_encontrada` | 404 | Pedido inexistente |
| `solicitacao_encerrada` | 409 | Pedido já concluído |
| `justificativa_obrigatoria` | 400 | Negar sem justificativa |
| `proprio_pedido` | 403 | Admin tentou atender o próprio pedido de anonimização |
| `titular_inexistente` · `titular_sem_conta` | 400 | O titular do pedido não existe mais ou não tem conta |
| `tipo_sem_exportacao` · `pedido_negado` | 400 | Cópia de dados pedida para tipo sem exportação ou pedido negado |
| `lgpd_indisponivel` | 503 | Banco sem as funções da migração `010` |

### 3.5 Atendimentos e erros genéricos do banco

| `codigo` | Status | Quando acontece |
|---|---|---|
| `duplicado` | 409 | `id_atendimento` já existe (POST) |
| `conflito_de_versao` | 409 | `versao` enviada não é a atual (PATCH); a resposta traz `versao_atual` |
| `regra_de_negocio` | 422 | Gatilho ou CHECK do banco recusou; `detail` traz a mensagem do gatilho |
| `referencia_invalida` | 422 | Referência que não existe (cliente, propriedade, distribuidor, técnico) |
| `campo_obrigatorio` | 422 | Campo obrigatório ficou sem valor |
| `valor_invalido` | 400 | Valor com formato ou tamanho inválido |
| `sem_permissao` | 403 | O banco recusou por permissão, ou o atendimento é visível mas não pode ser alterado |

> **Tradução automática de erros do banco** (`apps/core/erros.py`): `23505` → 409 `duplicado` · `23503` → 422 `referencia_invalida` · `23514` → 422 `regra_de_negocio` (mensagem do gatilho segue como está; violação de CHECK usa mensagem fixa) · `23502` → 422 `campo_obrigatorio` · `42501` → 403 `sem_permissao` · classe `22` → 400 `valor_invalido`. No módulo de acesso, as recusas do banco já são traduzidas antes pelo próprio serviço (seção 3.3), por isso lá aparecem `400 regra_do_banco`, `email_em_uso` etc., e não `422`.

### 3.6 Relatórios, evidências e assinaturas

Além dos códigos gerais acima (`sem_permissao`, `duplicado`, `conflito_de_versao`, `regra_de_negocio` etc.), o módulo de relatórios usa estes no envio do arquivo da evidência (`PUT /evidencias/{id_evidencia}/arquivo`). Detalhes em [`relatorios.md`](relatorios.md) e no contrato [`relatorios-openapi.yaml`](relatorios-openapi.yaml).

| `codigo` | Status | Quando acontece |
|---|---|---|
| `arquivo_grande_demais` | 413 | Os bytes recebidos passam do limite do tipo (foto e PDF 20 MB, vídeo 500 MB). Nada é gravado; erro definitivo daquele arquivo |
| `tipo_de_midia_nao_suportado` | 415 | `Content-Type` diferente do `mime_type` registrado na evidência |
| `arquivo_divergente` | 422 | Tamanho ou SHA-256 recebido não confere com os metadados |

---

## 4. O 409 tem mais de um significado

Nunca trate "409" sozinho. Leia o `codigo`:

| `codigo` | O que significa | O que fazer |
|---|---|---|
| `duplicado` (POST) | Já existe um registro com este id | **Só** trate como sucesso depois de um `GET` do mesmo id devolver 200. Se o GET der 404, o id pertence a algo que a pessoa não vê: gere novo UUID e reenvie o mesmo conteúdo |
| `conflito_de_versao` (PATCH) | Outra pessoa alterou antes | Recarregar (`GET`), mostrar o estado novo e só então tentar de novo com a versão atual |
| `dispositivo_de_outro_usuario` | UUID do aparelho já em uso | Gerar novo UUID e repetir o login |
| `mfa_*` | Estado do MFA incompatível | Atualizar a tela com `GET me/mfa` |
| `solicitacao_em_aberto` · `solicitacao_encerrada` | Pedido LGPD já existe ou já foi concluído | Recarregar a lista de pedidos |
| `organizacao_com_usuarios` / `distribuidor_com_clientes` | Exclusão bloqueada | Orientar a mover ou excluir os vínculos |

---

## 5. Como mostrar o erro ao usuário

1. Procure o `codigo` na tabela de mensagens do app (`MensagensErro`). Se existir, use a mensagem do app.
2. Se não existir, use o `detail`. No 404, prefira uma mensagem do app ("não encontrado").
3. Se não houver nenhum dos dois, mostre: "Não foi possível concluir agora. Tente novamente em instantes."
4. **Erro de campo (formato B):** mostre sob o campo certo.
5. **Sem internet:** mensagem própria do app ("Sem conexão com a internet..."), nunca um erro técnico.
6. Nunca exiba nomes de tabela, coluna ou trecho de SQL. A API não os envia, com uma exceção: `campo_obrigatorio` pode citar o nome da coluna.

---

## 6. Para quem cria endpoints novos

- Levante `ErroNegocio(mensagem, codigo, status_code=...)` (`apps/contas/excecoes.py`) para devolver o formato A com `codigo` estável. Campos extras entram como argumentos nomeados.
- Escolha o **status certo**: validação 400, permissão 403, inexistente/invisível 404, conflito 409, regra do banco 422.
- Use `codigo` em `snake_case`, em português, sem acento, e **não renomeie depois de publicado** (o app depende dele).
- **Não** devolva texto do banco ao cliente. Deixe o tratador traduzir (`apps/core/erros.py`) ou traduza no serviço.
- Documente cada status novo no OpenAPI e **neste arquivo**.
- Com `ATOMIC_REQUESTS`, o erro do banco aborta a transação da requisição; o tratador global marca o rollback.

---

## 7. Pendências

- O 429 não traz `codigo` (formato C): `erros_drf.py` só acrescenta `codigo` nos 401, 403, 404, 405 e 415.
- Os códigos de notificações, agendamentos e satisfação não estão listados aqui; veja os contratos de cada módulo.
