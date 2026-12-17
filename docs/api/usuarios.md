# Usuários: endpoints, perfis e permissões

> **Para quem é:** quem constrói telas de gestão de usuários e quem precisa saber "quem pode o quê".
> **Fonte:** código do módulo de acesso na `main` (`backend/apps/contas`), `docs/api/acesso-openapi.yaml` e a matriz inicial do banco (`infra/db/base/001_schema_inicial.sql`, Anexo B). O contrato completo é o OpenAPI. Visão geral do módulo: [`docs/modulos/acesso.md`](../modulos/acesso.md).
> **Base:** `/api/v1/` · **Autenticação:** `Authorization: Bearer <access>` (veja [`autenticacao.md`](autenticacao.md)) · **Erros:** [`erros-http.md`](erros-http.md)

---

## 1. Em 30 segundos

- Usuários nascem de duas formas: **autocadastro** (fica `pendente` até o Netafim Admin aprovar) ou **convite** feito por um administrador.
- Cada administrador vê e gerencia **só a própria organização**. O Netafim Admin vê todos.
- A situação da conta é uma de: `pendente`, `ativo`, `recusado`, `inativo`, `bloqueado`.
- Regras de segurança importantes moram também no **banco** (RLS e gatilhos). A API devolve mensagens claras, e o banco garante mesmo se a API falhar.

---

## 2. Endpoints

### 2.1 O próprio usuário

| Método e rota | O que faz | Resposta |
|---|---|---|
| `GET me` | Dados, perfil, organização e `permissoes` | 200 |
| `PATCH me` | Atualiza nome e telefone | 200 |
| `POST me/senha` | Troca a senha (`senha_atual`, `nova_senha`) | 204 |
| `GET me/mfa` · `POST me/mfa/iniciar` · `confirmar` · `desativar` | Verificação em duas etapas | veja [`autenticacao.md`](autenticacao.md#6-verificação-em-duas-etapas-mfatotp) |
| `GET me/dados` | Cópia dos próprios dados pessoais (LGPD) | 200 |
| `GET me/solicitacoes-lgpd` · `POST me/solicitacoes-lgpd` | Lista e abre pedidos do titular (`{ "tipo", "observacao"? }`) | 200 · 201 |

Direitos do titular e a fila do Netafim Admin (`solicitacoes-lgpd`): veja [`docs/modulos/acesso.md`](../modulos/acesso.md#direitos-do-titular-lgpd-art-18).

### 2.2 Gestão de usuários

Todas as rotas de `usuarios` exigem uma das permissões `editar_usuarios`, `criar_usuarios` ou `aprovar_cadastro`. Sem nenhuma delas: **403**.

| Método e rota | Quem usa | O que faz |
|---|---|---|
| `GET usuarios` | admins, no próprio escopo | Lista paginada (filtros na seção 3) |
| `POST usuarios` | admins (`criar_usuarios`) | Cria por **convite**; resposta 201 |
| `GET usuarios/{id}` | admins, no escopo | Detalhe |
| `PATCH usuarios/{id}` | admins, no escopo | Edita nome e telefone |
| `DELETE usuarios/{id}` | admins, no escopo | Exclusão **lógica**; resposta 204 |
| `POST usuarios/{id}/aprovar` | **Netafim Admin** | Aprova cadastro pendente. No autocadastro (sem organização nem perfil), informe `tipo_organizacao`, o id da organização (`id_distribuidor` ou `id_cliente`) **e** `id_perfil`; sem eles: 400 (`organizacao_obrigatoria`, `perfil_invalido`). Para quem foi convidado por admin de empresa, campos omitidos mantêm o que o convite definiu |
| `POST usuarios/{id}/recusar` | **Netafim Admin** | Recusa cadastro pendente |
| `POST usuarios/{id}/situacao` | admins (`editar_usuarios`); bloquear e desbloquear: Netafim Admin | Muda para `ativo`, `inativo` ou `bloqueado` |
| `POST usuarios/{id}/perfil` | **Netafim Admin** (`definir_perfil`) | Define o perfil (`{ "id_perfil" }`) |
| `POST usuarios/{id}/reenviar-convite` | admins (`criar_usuarios`), no escopo | **Só enquanto a pessoa ainda não definiu a senha.** Pendente: novo convite (14 dias). Ativo sem senha definida: link de redefinição (2 horas). Resposta 204. Quem já definiu a senha recebe `400 convite_ja_aceito` (nesse caso use "esqueci a senha") |
| `POST usuarios/{id}/mfa/resetar` | **Netafim Admin** | Remove o MFA de quem perdeu o aparelho e encerra as sessões. Resposta 204; `409 mfa_inativo` se a pessoa não tem MFA |
| `GET usuarios/{id}/dispositivos` | **Netafim Admin** | Aparelhos da pessoa. **Lista simples** (`[ {...}, ... ]`), sem paginação. Outros perfis recebem `403 sem_permissao` |
| `POST dispositivos/{id_dispositivo}/revogar` | **Netafim Admin** | Revoga o aparelho e encerra os tokens dele. Resposta **200** com o aparelho; repetir a chamada não muda nada |

Nas ações só do Netafim Admin (`aprovar`, `recusar`, `perfil`, `mfa/resetar`), outro admin recebe **403** se enxerga o usuário e **404** se não enxerga (por exemplo, um autocadastro pendente, que ainda não tem organização).

### 2.3 Apoio

| Método e rota | Quem usa | O que faz |
|---|---|---|
| `GET perfis` · `GET perfis/{id}` | qualquer usuário logado | Perfis e suas permissões (sem paginação) |
| `PUT perfis/{id}/permissoes` | **Netafim Admin** | Troca as permissões de um perfil (`{ "permissoes": ["codigo", ...] }`) |
| `GET permissoes` · `GET permissoes/{codigo}` | qualquer usuário logado | Catálogo de permissões (sem paginação) |
| `GET/POST/PATCH/DELETE distribuidores`, `clientes` | leitura no escopo; escrita só **Netafim Admin** | Organizações (`DELETE` é exclusão lógica) |
| `GET distribuidores/opcoes` | Netafim e cliente (distribuidor recebe 403) | Distribuidores **ativos** só com `id_distribuidor`, `nome` e `regiao`, sem paginação |
| `GET/POST/PATCH dominios` | **Netafim Admin** | Domínios de e-mail corporativo autorizados. **Sem `DELETE`:** desative com `PATCH` `{ "ativo": false }` |

---

## 3. Listar usuários

`GET /api/v1/usuarios?situacao=pendente&busca=ana&page=1`

| Parâmetro | Valores | Observação |
|---|---|---|
| `situacao` | `pendente`, `ativo`, `recusado`, `inativo`, `bloqueado` | |
| `tipo_organizacao` | `netafim`, `distribuidor`, `cliente` | |
| `id_distribuidor` / `id_cliente` | inteiro | |
| `busca` | texto | Procura em nome e e-mail |
| `page` | a partir de 1 | 25 por página. Resposta paginada: `count`, `next`, `previous`, `results` |

Ordem: nome, depois id.

---

## 4. Permissões por perfil

Códigos exatamente como estão na tabela `permissao` do banco. A tabela abaixo é a **matriz inicial** do esquema. O Netafim Admin pode mudá-la com `PUT perfis/{id}/permissoes`, então a fonte da verdade é sempre o banco (`GET perfis`). Se a carga inicial mudar, atualize aqui e em `apps/contas/constantes.py`.

| Permissão | Netafim Admin | Distrib. Admin | Cliente Admin | Netafim Usuário | Distrib. Usuário | Cliente Usuário |
|---|:-:|:-:|:-:|:-:|:-:|:-:|
| `aprovar_cadastro` | ✔ | | | | | |
| `criar_usuarios` | ✔ | ✔ | ✔ | | | |
| `editar_usuarios` | ✔ | ✔ | ✔ | | | |
| `excluir_usuarios` | ✔ | ✔ | ✔ | | | |
| `definir_perfil` | ✔ | | | | | |
| `abrir_atendimento` | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| `responder_atendimento` | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| `consultar_proprios` | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| `consultar_empresa` | ✔ | ✔ | ✔ | | | |
| `consultar_clientes_vinculados` | ✔ | ✔ | | | | |
| `consultar_todos` | ✔ | | | | | |
| `vincular_tecnico` | ✔ | ✔ | | | | |
| `destinar_atendimento` | ✔ | | | | | |
| `reclassificar_atendimento` | ✔ | | | | | |
| `encerrar_atendimento` | ✔ | | | | | |
| `editar_atendimento_finalizado` | ✔ | | | | | |
| `dashboard_gerencial` | ✔ | ✔ | ✔ | | | |

O perfil Netafim Admin não pode perder `aprovar_cadastro` nem `definir_perfil` (`400 permissao_essencial`).

---

## 5. Quem gerencia quem

| Ator | Vê | Gerencia |
|---|---|---|
| Netafim Admin | todos | todos; **único** que aprova, define perfil e bloqueia |
| Distribuidor Admin | usuários do próprio distribuidor | usuários de nível Usuário do próprio distribuidor |
| Cliente Admin | usuários da própria empresa | usuários de nível Usuário da própria empresa |
| Perfis Usuário | só a si mesmo (`GET me`) | ninguém |

**Proteções automáticas:**

- Ninguém gerencia a si mesmo pela lista (editar, mudar situação, excluir, reenviar convite): `403 sem_permissao`.
- O **último Netafim Admin ativo** não pode ser desativado, excluído nem rebaixado (`400 ultimo_admin`).
- Na criação pelo Netafim Admin e na aprovação, o domínio do e-mail precisa estar autorizado para a organização (`dominio_nao_autorizado`). Cliente final não usa a lista de domínios.

---

## 6. Fluxos

### 6.1 Autocadastro e aprovação

```
App: POST auth/cadastro           -> 202, conta "pendente"
Admin Netafim: GET usuarios?situacao=pendente
Admin Netafim: POST usuarios/{id}/aprovar
     { "tipo_organizacao": "distribuidor", "id_distribuidor": 1, "id_perfil": 3 }
Pessoa recebe e-mail e passa a entrar
   (ou: POST usuarios/{id}/recusar -> "recusado")
```

`aprovar` aceita `tipo_organizacao`, `id_distribuidor`, `id_cliente` e `id_perfil`. A combinação precisa fazer sentido (`organizacao_incoerente`, `organizacao_obrigatoria`, `organizacao_invalida`, `perfil_invalido`, `perfil_incompativel`). Organização inativa conta como inválida.

### 6.2 Convite por administrador

`POST usuarios`:

```json
{ "nome": "Carlos Lima", "email": "carlos@distribuidora.example", "telefone": "16999998888",
  "tipo_organizacao": "distribuidor", "id_distribuidor": 1, "id_perfil": 4 }
```

- Só `nome` e `email` são obrigatórios no contrato. Para o Netafim Admin, `tipo_organizacao` e `id_perfil` são necessários na prática (sem eles: `400 organizacao_obrigatoria` ou `perfil_invalido`).
- **Netafim Admin** cria qualquer usuário, que já nasce **`ativo`** com `convite_pendente: true` (a pessoa ainda precisa definir a senha pelo link).
- **Admin de distribuidor ou de cliente**: a API **ignora** o perfil e a organização enviados e cria sempre um usuário de nível **Usuário da própria organização**, em situação **`pendente`** até o Netafim Admin validar. A resposta de sucesso (201) não avisa que os campos foram ignorados, então o app não deve oferecer essas escolhas a esses perfis.
- E-mail já cadastrado: `400 email_em_uso`.
- O convidado recebe um e-mail com link para definir a senha e aceitar o aviso de privacidade (veja [`autenticacao.md`](autenticacao.md#35-senha)).

### 6.3 Desativar, bloquear e excluir

- `situacao: "inativo"` suspende o acesso sem apagar. `"bloqueado"` (e o desbloqueio) é do Netafim Admin.
- Transições permitidas: `ativo → inativo`, `ativo → bloqueado`, `inativo → ativo`, `bloqueado → ativo`. Qualquer outra responde `400 transicao_invalida`. Quem está `pendente` ou `recusado` não passa por aqui (use aprovar/recusar).
- Inativar ou bloquear encerra as sessões da pessoa (o banco revoga os tokens).
- O último Netafim Admin ativo é protegido (`ultimo_admin`). Pela API, o caso que aparece é o último Netafim Admin tentar trocar o próprio perfil por um de nível Usuário (`POST usuarios/{id}/perfil` não passa pela regra "ninguém gerencia a si mesmo"). A mesma proteção no banco depende da migração `024`, que ainda não foi aplicada no banco do grupo (veja `infra/db/README.md`).
- `DELETE` é **exclusão lógica** (`deletado_em`): a pessoa some das listas (quem tentar abri-la recebe 404), a conta ativa passa a `inativo` e as sessões são encerradas.
- Organização com usuários não excluídos não pode ser excluída (`409 organizacao_com_usuarios`); distribuidor com clientes não excluídos, `409 distribuidor_com_clientes`.

### 6.4 Aparelho perdido

`POST dispositivos/{id}/revogar` (Netafim Admin). Encerra os tokens do aparelho, e o access dele passa a ser recusado na próxima requisição. Se a pessoa também perdeu o MFA: `POST usuarios/{id}/mfa/resetar`.

---

## 7. Formato do usuário (resumo)

```json
{
  "id_usuario": 7, "nome": "Ana Souza", "email": "ana@distribuidora.example", "telefone": "16999998888",
  "situacao": "ativo", "tipo_organizacao": "distribuidor",
  "organizacao": { "tipo": "distribuidor", "id": 1, "nome": "Distribuidora Exemplo Ltda" },
  "perfil": { "id_perfil": 3, "nome_perfil": "Distribuidor Admin", "tipo_organizacao": "distribuidor", "nivel": "admin" },
  "convite_pendente": false, "data_aprovacao": "...", "ultimo_acesso": "...", "data_criacao": "..."
}
```

`GET me` (e o `usuario` do login) acrescenta `permissoes`, `exige_troca_senha`, `mfa_ativo` e `versao_termo_consentimento`. Para usuário da Netafim, `organizacao` vem com `id: null`. Autocadastro pendente ainda não tem organização nem perfil (`null`).

---

## 8. Boas práticas para quem integra

- **Escopo:** nunca filtre por perfil no app para "proteger" dados; o servidor já filtra. Use o resultado como veio.
- **404 em vez de 403** para o que a pessoa não enxerga: a API não revela que o registro existe (ex.: usuário de outra organização, usuário excluído). Já um perfil **Usuário** que chama `GET usuarios` ou `GET usuarios/{id}` recebe **403**, porque a rota inteira exige permissão de gestão.
- **404 e 403 trazem `codigo`** (`nao_encontrado`, `sem_permissao`). Decida pelo `codigo` ou pelo status e não mostre o `detail` do 404 (veja [`erros-http.md`](erros-http.md)).
- **Senha nunca trafega de volta.** O campo é só de escrita; a API não devolve hash.
- **Outros módulos** que precisem do usuário (por exemplo `atendimento.solicitante`) devem usar o modelo `Usuario` do módulo de acesso. Nunca chame `usuario.check_password()`; use `credenciais.conferir()`.

---

## 9. Pendências

- A proteção do último Netafim Admin no banco (migração `024`) ainda não foi aplicada; até lá ela vale só na API.
- Estado das demais migrações no banco do grupo: veja [`docs/modulos/acesso.md`](../modulos/acesso.md#estado-das-migrações-no-banco-do-grupo-supabase) e `infra/db/README.md`.
