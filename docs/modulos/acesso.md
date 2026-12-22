# Módulo de acesso: usuários e permissões

**Responsável:** Rodrigo Aparecido de Almeida
**Entrega:** módulo de acesso funcionando (back-end, Android, banco e testes)
**Base:** Documento de Requisitos, Regras de Negócio e MER/DER (Anexos A.1, A.5 e B)

## O que este módulo faz

Numeração dos RF conforme o Documento de Requisitos atual (RF01 a RF25), versão de 16/11: RF04 é a gestão de usuários e RF05 a hierarquia de perfis e as permissões. Os RNF seguem a mesma versão (RNF01 a RNF12): RNF07 é segurança, RNF08 proteção de dados e RNF11 acessibilidade visual. O e-mail corporativo não tem RNF próprio: pelo MER (seção 4), `dominio_email_corporativo` atende RF02, RF03 e RN02.

| Requisito | Onde está |
|---|---|
| RF01 / RNF07 – login | `POST /api/v1/auth/login`, tela de login |
| RF03 / RF05 / RN01 / RNF07 – hierarquia dos seis perfis e níveis de acesso | 6 perfis e a matriz do Anexo B, que **moram no banco** (tabelas `perfil`, `permissao`, `perfil_permissao`) |
| RF02 / RF03 / RN02 – e-mail corporativo na validação do cadastro | `dominio_email_corporativo`, conferido pela API e por gatilho do banco |
| RF02 / RN02 – validação do cliente final (autocadastro) | autocadastro nasce `pendente`; só o Netafim Admin aprova |
| RF04 – gerenciar usuários | `/api/v1/usuarios` (criar, editar, ativar/desativar, excluir) |
| RF05 – gerenciar permissões | `PUT /api/v1/perfis/{id}/permissoes` |
| LGPD – consentimento | aceite do aviso com versão e data no cadastro e no convite |

## O banco é a fonte da verdade

O esquema (tabelas, constraints, gatilhos, funções e RLS) é do **banco do grupo** (Supabase). O Django **não cria nem altera** nada nele: os modelos são `managed = False` e nunca se roda `migrate` contra esse banco. Quando uma regra de segurança vive no banco (RLS, gatilho, função), a API a respeita e não a duplica às cegas.

### Contrato com o banco

- A API conecta como **`app_django`** (sem `BYPASSRLS`), nunca como dono do esquema nem como `postgres`. No Supabase, use o **Session pooler** (IPv4, porta 5432), com o usuário `app_django.<ref-do-projeto>` e `sslmode=require`.
- Cada requisição roda numa **transação** (`ATOMIC_REQUESTS`) e informa o ator ao banco: `set_config('app.current_user_id', '<id>', true)`. Sem ator o RLS nega tudo (falha fechada). No login e no cadastro, antes de existir ator, informa-se `app.login_email`.
- **Tokens:** `app_django` não tem privilégio em `token_acesso`. Emitir, rotacionar e revogar passam só por `fn_emitir_token`, `fn_rotacionar_token` e `fn_revogar_token`.
- **Falhas de login e bloqueio** (5 erros, 15 minutos) são contadas pelo banco em `fn_registrar_login`; a API não consegue alterar esses campos.
- **Hash da senha (DT-002):** a conexão comum (`app_django`) **não lê** `usuario.password` nem `log_auditoria`. O hash chega pela conexão separada **`auth`** (papel `app_auth`, sem privilégio em nenhuma tabela), que só executa `fn_credencial_por_email` e `fn_credencial_por_id`. No código isso fica em [`servicos/credenciais.py`](../../backend/apps/contas/servicos/credenciais.py). O Django ainda precisa do hash para conferir a senha, então ele chega ao processo de login; o ganho é que uma falha na API comum (injeção de SQL, credencial vazada) não lista os hashes de todos os usuários.
  - Conferido no banco do grupo em 26/11/2026: `fn_credencial_por_email` e `fn_credencial_por_id` são do `postgres`, têm `search_path` fixo e `EXECUTE` só para `app_auth` (além do dono). `app_auth` não tem privilégio em nenhuma tabela ou visão do esquema `public` e não é membro de outro papel; o único membro de `app_auth` é o `postgres`.
  - A conexão `auth` é **opcional**. Sem `DB_AUTH_PASSWORD` nada falha na subida e o login usa o **modo legado** (lê a senha pela conexão comum, como antes), e o `manage.py check` avisa (`contas.W001`). Isso só funciona enquanto o banco ainda não aplicou o script `005`; depois dele o modo legado falha com uma mensagem pedindo `DB_AUTH_PASSWORD`. Com a conexão configurada mas a 004 ainda não aplicada, o login também cai no modo legado e registra um aviso no log.
  - O campo `Usuario.password` é **só de escrita** ([`campos.HashSenhaField`](../../backend/apps/contas/campos.py)): o `SELECT` troca a coluna por `NULL`, inclusive em `select_related` feito por outro módulo (por exemplo `atendimento.solicitante`). Depois de carregar um usuário, `usuario.password` vale `None`. **Nunca use `usuario.check_password()` nem `has_usable_password()`** (levantam erro de propósito): use `credenciais.conferir()` e `credenciais.senha_utilizavel()`.
  - `convite_pendente` vem de `senha_alterada_em IS NULL` (o usuário convidado nasce com senha inutilizada e sem essa data; o gatilho do banco a preenche quando o hash muda). Quem criar usuário por `INSERT` direto no SQL com um hash real deve preencher `senha_alterada_em`, senão ele aparece como convite pendente.
  - Ao criar coluna nova em `usuario`, conceda o `SELECT` dela ao `app_django` (concessão por coluna não é automática): `GRANT SELECT (nova_coluna) ON public.usuario TO app_django;`.
- **Auditoria:** a trilha oficial é a `log_auditoria` (cadeia de hash calculada pelo banco). O banco grava por gatilhos e funções: login com sucesso, senha errada e bloqueio (`fn_registrar_login`), cadastro, situação, perfil, senha e MFA (`fn_usuario_depois`), aparelhos, permissões, pedidos de titular e anonimização. A API grava com `fn_audit` o que o banco não percebe: **logout**, **login de e-mail inexistente ou de conta não ativa** e **exportação de dados**. O sinal `evento_auditoria` é só log complementar. Limites conhecidos: em `senha_alterada` e `mfa_alterado` o ator gravado é o dono da conta, mesmo quando um administrador redefine o MFA; e alterações de organizações não geram evento (domínios são cobertos pela migração `016`). A `016_auditoria_dominio_email_corporativo.sql` acrescenta o gatilho `trg_dominio_depois`; foi **aplicada em 21/11/2026** no Supabase real e testada antes e depois em transação desfeita (8 casos, 0 falhas). Em 28/11/2026, desativar e reativar um domínio pelo aplicativo gerou os eventos `configuracao_alterada` 154 e 155 em `log_auditoria`.
- Os testes usam o banco completo do grupo (scripts 01 a 04, com a correção de visibilidade do atendimento) em [`infra/db/base/001_schema_inicial.sql`](../../infra/db/base/001_schema_inicial.sql). Se os scripts do grupo mudarem, regere o arquivo e rode a suíte.

### Aviso para quem usa o banco compartilhado

Não rode `migrate` contra o Supabase. O `Dockerfile` não executa `migrate` na subida (o esquema é do banco do grupo).

## Autenticação

- **Access token:** JWT de 15 minutos no cabeçalho `Authorization: Bearer ...`. A cada requisição a API confere no banco se a conta continua ativa e se o aparelho não foi revogado.
- **Refresh token:** opaco, **90 dias** (regra do banco), guardado só como hash. Cada uso gera um novo (rotação). Reusar um refresh já trocado encerra as sessões daquele aparelho, porque indica roubo. **Não há janela de tolerância:** se a resposta da rotação se perder na rede, o app precisa entrar de novo.
- **Aparelho obrigatório:** o login exige o UUID do aparelho (o banco só emite refresh para um aparelho do usuário). O Netafim Admin pode revogar um aparelho perdido; isso encerra os tokens dele e invalida o access na hora.
- **Bloqueio:** 5 senhas erradas seguidas bloqueiam o login por 15 minutos, contadas pelo banco. Só o Netafim Admin desbloqueia antes.
- **Sem enumeração:** login, cadastro e "esqueci a senha" respondem igual exista ou não o e-mail.
- **Logout:** revoga o refresh informado.

### Autenticação em dois fatores (MFA, TOTP)

Opcional por usuário (`usuario.mfa_ativo`), compatível com Google Authenticator, Microsoft Authenticator, Authy e 1Password (RFC 6238, SHA-1, 6 dígitos, 30 s). Implementado só com a biblioteca padrão.

- **Ativar** (logado): `POST me/mfa/iniciar` devolve o segredo e o link `otpauth://`; o titular cadastra no app autenticador e confirma com `POST me/mfa/confirmar` `{codigo}`. A confirmação liga o MFA e devolve **10 códigos de recuperação, uma única vez** (o banco guarda só o hash). `GET me/mfa` mostra o estado e quantos códigos restam.
- **Login em dois passos:** com MFA ativo, `POST auth/login` (e-mail e senha corretos) responde `200 {"mfa_necessario": true, "desafio": "...", "desafio_expira_em": ...}` **sem abrir sessão**. O app envia `POST auth/mfa/verificar` `{desafio, codigo}` (código do app ou de recuperação) e só então recebe os tokens. O desafio é um identificador aleatório, sem dado nenhum dentro (e-mail e aparelho ficam só no servidor), vale 5 minutos e **uma única vez**. Código errado não o gasta. Ele deixa de valer quando a conta é bloqueada ou muda de situação, quando o MFA é desligado ou redefinido e quando a senha muda.
- **Aparelho no login com MFA:** o aparelho de outro usuário (`409 dispositivo_de_outro_usuario`) e o revogado (`403 dispositivo_revogado`) são recusados já no `auth/login`, sem emitir desafio; no `409`, o app gera outro identificador e repete o login. O `auth/mfa/verificar` confere o aparelho de novo **antes** do código: se recusar ali, nem o código nem o desafio são gastos. A conferência e a abertura da sessão são passos separados: uma troca de dono ou revogação exatamente entre os dois ainda recusa a sessão com o código já gasto.
- **Força bruta:** cada código errado conta como falha de login (5 seguidas bloqueiam por 15 minutos, como na senha); `THROTTLE_MFA` limita as tentativas por IP (o cache do limite é em arquivo, compartilhado entre os workers; ver `CACHE_DIR` em `.env.example`). Um código TOTP vale **uma vez** (anti-replay pelo último passo aceito); um código de recuperação também.
- **Desativar:** `POST me/mfa/desativar` `{senha, codigo}` exige a senha **e** um código. Apaga segredo e códigos (um gatilho do banco também faz isso ao desligar por qualquer caminho, inclusive anonimização LGPD).
- **Perdeu o aparelho e os códigos:** o Netafim Admin remove o MFA com `POST usuarios/{id}/mfa/resetar` (encerra as sessões da pessoa; fica na auditoria como `mfa_alterado`). Os refresh tokens são revogados pelo banco e os **access tokens já emitidos passam a ser recusados na hora**. Sem `fn_revogar_tokens_usuario` no banco a redefinição é recusada (`503 revogacao_indisponivel`) e nada muda.
- **Concorrência:** ativar, confirmar, desativar e redefinir rodam um de cada vez por usuário (`pg_advisory_xact_lock`). Sem isso, um segundo `iniciar` entre a conferência do código e a confirmação poderia ligar o MFA com um segredo que o autenticador da pessoa não tem.
- **Onde fica o estado:** desafios e corte de access tokens ficam no cache `seguranca` (em arquivo, pasta própria dentro de `CACHE_DIR`), compartilhado entre os workers de **um** contêiner. Com mais de um contêiner, use um cache de rede. Sem pasta gravável o cache cai na memória de cada processo e o segundo passo do login pode falhar com vários workers. Nesse caso `manage.py check --deploy` acusa o erro `contas.E001`; a imagem (`Dockerfile`) não roda esse comando ao subir, então ele precisa ser um passo da implantação, executado com as mesmas variáveis e permissões da API. Limite conhecido: apagar essa pasta invalida os desafios pendentes e esquece os cortes de access token (que duram no máximo o tempo de vida do access, 15 minutos).
- **Isolamento (mesmo desenho da DT-002):** segredo e hashes ficam em tabelas sem privilégio para `app_django`; só a conexão `auth` (`app_auth`) executa as funções `fn_mfa_*` (migração `007_mfa_totp.sql`). Sem a conexão `auth` ou sem a 007, as rotas de MFA respondem `503 mfa_indisponivel` e o login segue só com senha (nenhum usuário tem MFA antes da 007).
- **Limite conhecido:** o segredo TOTP precisa ser reversível (o servidor calcula o código), então fica legível por quem administra o banco ou tem a senha do `app_auth`. A proteção em repouso é a do provedor do banco; criptografia em nível de aplicação é evolução futura. Obrigar MFA para administradores é decisão do grupo (hoje é opcional).
- **Troca de senha:** a troca e a redefinição pelo link também recusam o access token já emitido (mesmo corte do cache `seguranca`, com os limites descritos em **Onde fica o estado**). Como o access antigo é recusado antes de chegar ao `auth/logout`, um logout feito depois da troca **não gera evento de logout** na auditoria; o app encerra a sessão local mesmo que essa chamada falhe.

### Direitos do titular (LGPD, art. 18)

A pessoa pode pedir, pelo app, acesso, correção, anonimização, eliminação, portabilidade, confirmação de tratamento, informação de compartilhamento e revogação do consentimento. O prazo padrão de resposta é de **15 dias** (art. 19, II; o banco grava `data_prazo` e a fila marca `atrasada`; prazo a confirmar com o jurídico).

- **Titular:** `POST me/solicitacoes-lgpd` `{tipo, observacao?}` registra o pedido **sempre em nome de quem está logado**; `GET me/solicitacoes-lgpd` acompanha (inclusive a justificativa de uma negativa); `GET me/dados` devolve uma cópia dos dados pessoais que este módulo guarda (conta, consentimento, aparelhos e pedidos). Não inclui hash de senha, segredo de MFA nem tokens. Os dados de **atendimentos** são do módulo de atendimentos: quando o app `apps.atendimentos` está instalado, a chave `atendimentos` traz o resultado de `exportar_atendimentos` (`{id_usuario, atendimentos, historico}`), chamado antes do registro da auditoria e na mesma transação; sem o app instalado a chave não existe. A leitura passa pelo RLS da sessão: quem exporta pelo próprio login recebe só os atendimentos que o banco deixa ele ver (por exemplo, um Netafim Usuário que apenas alterou um atendimento, sem ser solicitante nem técnico, não o recebe). O **Netafim Admin** exporta os dados de outro titular por `GET solicitacoes-lgpd/{id}/dados`, só para pedidos de `acesso` e `portabilidade` que não foram negados (`400 tipo_sem_exportacao` / `pedido_negado`; `404` se o pedido não existe). A rota só lê: depois de entregar a cópia, o administrador usa `atender`. A seção de atendimentos é a do titular do pedido, não a do administrador, e a auditoria `exportacao_dados` registra o administrador como autor e o titular como alvo. Quem já está anonimizado ou inativo não consegue exportar pelo próprio login (não tem login), mas o administrador ainda exporta o que restou. Só um pedido em aberto por tipo (`409 solicitacao_em_aberto`).
- **Netafim Admin:** `GET solicitacoes-lgpd?status=` (ordenada pelo prazo), `POST solicitacoes-lgpd/{id}/analisar`, `/atender` e `/negar` `{justificativa}`. Atender um pedido de **anonimização ou eliminação** executa `fn_anonimizar_usuario`: nome, e-mail e telefone são descaracterizados, a conta fica inativa e excluída, aparelhos e sessões são revogados, e segredo e códigos de MFA são apagados. O `id` e o histórico legal dos atendimentos ficam. O registro do pedido permanece, sem nome nem e-mail.
- **Trava de função:** um administrador **não atende o próprio** pedido de anonimização (`403 proprio_pedido`); outro administrador precisa fazê-lo. O último Netafim Admin ativo não é anonimizado.
- **Autorização no banco (migração `023`, aplicada no Supabase em 29/11/2026; registro no [README de `infra/db`](../../infra/db/README.md)):** a `fn_anonimizar_usuario` é `SECURITY DEFINER` e liga `app.acao_sistema`; a `023` faz a própria função recusar (`42501`) quem não é Netafim Admin e a anonimização da própria conta. A proteção do último Netafim Admin está na migração `024` (**ainda não aplicada no banco**: até lá vale só na API). Dono `postgres`, `search_path` fixo, `EXECUTE` só para `app_django` (conferido no banco em 26/11/2026).
- **O que o endereço `anonimizado-<id>@anonimizado.invalid` preserva:** o `id_usuario` é mantido de propósito, para o histórico legal dos atendimentos continuar íntegro, e o endereço o repete só para respeitar o e-mail único. Portanto o registro continua **correlacionável** pelo id: trate-o como pseudonimizado, não como anônimo no sentido estrito (LGPD, arts. 12 e 13). Nome e telefone da conta e o contato informado nos atendimentos são limpos; nome do produtor, cidade e textos livres ficam (`011`). **Retenção: pendente, não aprovada.** O tratamento como pseudonimização não pode ser descrito como anonimização estrita em documento nem tela. Falta avaliar a necessidade e a finalidade de nome do produtor, cidade e textos livres (podem identificar o titular ou terceiros); remover ou descaracterizar o que não for necessário; documentar a justificativa e os critérios de retenção do que permanecer; e validar a estratégia com a Netafim, com orientação do Jurídico ou do encarregado de proteção de dados. Os 15 dias da LGPD são prazo de resposta, não de retenção.
- **Cópia pelo administrador:** pode ser gerada de novo para um pedido já atendido, e vale para titular inativo ou anonimizado (sai o que restou). Cada leitura gera **um** registro `exportacao_dados` na trilha; se a gravação falhar, a cópia não é entregue.
- **Por que há funções no banco (migração `010`):** as policies de `solicitacao_titular` só deixam o Netafim Admin ler e gravar, então o titular não conseguiria registrar o próprio pedido. As funções `fn_titular_registrar_solicitacao` e `fn_titular_minhas_solicitacoes` fazem isso só para o usuário logado, sem afrouxar nenhuma policy. Sem a `010` aplicada, as rotas do titular falham (a função não existe).
- **Auditoria:** o banco registra `solicitacao_titular`, `exportacao_dados` e `dados_anonimizados` na trilha encadeada. A trilha não aceita e-mail nem segredo em `detalhes`.
- **Edição de usuário:** quando um administrador muda o nome ou o telefone de alguém (`PATCH usuarios/{id}`), a API grava `configuracao_alterada` com quem fez, quem foi editado e os **nomes** dos campos alterados, nunca os valores. Sem mudança, não há evento.
- **Limite:** não há notificação por e-mail ao titular quando o pedido é concluído (depende do SMTP).

## Fluxo de cadastro (Regras de Negócio)

1. A pessoa solicita acesso pelo app → usuário `pendente`, sem perfil nem organização.
2. O Netafim Admin lista os pendentes (`GET /usuarios?situacao=pendente`).
3. Ele aprova definindo organização e perfil (`POST /usuarios/{id}/aprovar`) ou recusa.
4. A pessoa recebe e-mail e passa a entrar no app.

Admins também cadastram pessoas por **convite** (`POST /usuarios`). O convidado recebe um link para definir a senha e aceitar o aviso de privacidade.

- **Netafim Admin** cria qualquer usuário, que já nasce aprovado. Como o banco só emite convite para usuário *pendente*, a API cria pendente, emite o convite e aprova em seguida.
- **Admin de distribuidor ou de cliente** cria usuários de nível Usuário da própria organização, que ficam pendentes até o Netafim Admin validar.
- **Reenviar convite:** pendente recebe novo convite (14 dias); quem já foi aprovado recebe o link de redefinição (2 horas).

### Links do e-mail (convite e redefinição de senha)

Os e-mails levam um link `netafim://convite?acao=<convite|redefinir-senha>&token=<token>`. O app o abre sozinho, numa tela do módulo de acesso (**Definir senha de acesso** ou **Redefinir senha**), onde a pessoa cria a senha (no convite, também aceita o aviso de privacidade) e segue para o login.

- O link é registrado por um `activity-alias` no manifesto do **próprio módulo** (`feature/acesso`), apontando para a `MainActivity`, e o Navigation Compose o leva até a tela. O `:app` não precisa conhecer o link.
- O token é de uso único, só é validado pela API e é descartado do estado do app assim que usado. Link inválido ou expirado mostra uma mensagem e leva ao login.
- Testado num celular real (Samsung SM-S938B): redefinição de senha, convite com aceite do aviso, e login com a senha criada.

## Quem gerencia quem

| Ator | Vê | Gerencia |
|---|---|---|
| Netafim Admin | todos | todos; único que aprova, define perfil e bloqueia |
| Distribuidor Admin | usuários do próprio distribuidor | usuários de nível Usuário do próprio distribuidor |
| Cliente Admin | usuários da própria empresa | usuários de nível Usuário da própria empresa |
| Perfis Usuário | só a si mesmo (`/me`) | ninguém |

Proteções extras: ninguém gerencia a si mesmo pela lista, e o último Netafim Admin ativo não pode ser desativado, excluído ou rebaixado. Quem garante isso, em duas camadas, é a API (mensagem clara) e o banco (RLS e gatilhos).

## Endpoints

O contrato completo, gerado pelo código, está em [`docs/api/acesso-openapi.yaml`](../api/acesso-openapi.yaml). Com a API rodando, a documentação navegável fica em `/api/docs/` (Swagger).

| Método e rota | Quem usa |
|---|---|
| `POST auth/login` · `auth/mfa/verificar` · `auth/refresh` · `auth/logout` | todos |
| `GET me/mfa` · `POST me/mfa/iniciar` · `confirmar` · `desativar` | usuário logado |
| `POST usuarios/{id}/mfa/resetar` | Netafim Admin |
| `POST auth/cadastro` · `GET auth/termo` | público (app) |
| `POST auth/convite/aceitar` · `auth/senha/esqueci` · `auth/senha/redefinir` | público (link do e-mail) |
| `GET/PATCH me` · `POST me/senha` | usuário logado |
| `GET me/dados` · `GET/POST me/solicitacoes-lgpd` | titular (usuário logado) |
| `GET solicitacoes-lgpd` · `GET solicitacoes-lgpd/{id}/dados` · `POST solicitacoes-lgpd/{id}/analisar\|atender\|negar` | Netafim Admin |
| `GET/POST usuarios` · `GET/PATCH/DELETE usuarios/{id}` | admins, no escopo |
| `POST usuarios/{id}/aprovar` · `recusar` · `situacao` · `perfil` · `reenviar-convite` | admins, conforme a permissão |
| `GET usuarios/{id}/dispositivos` · `POST dispositivos/{id}/revogar` | Netafim Admin |
| `distribuidores` · `clientes` | leitura no escopo; escrita só Netafim Admin |
| `GET/POST propriedades` (filtro `?id_cliente=`) · `GET/PATCH/DELETE propriedades/{id}` | fazendas dos clientes: leitura para quem enxerga o cliente; cadastro, alteração e exclusão para quem também tem `abrir_atendimento` (as mesmas regras do RLS de `propriedade`). O cliente da fazenda não muda depois de criada (o atendimento aponta para ela com o cliente junto). `DELETE` é exclusão lógica (`deletado_em`), porque o `app_django` não tem `DELETE` na tabela |
| `GET distribuidores/opcoes` | distribuidores **ativos** (`id_distribuidor`, `nome`, `regiao`), sem paginação, para o cliente final escolher o da sua região; Netafim e cliente (distribuidor recebe 403) |
| `GET perfis` · `GET permissoes` · `PUT perfis/{id}/permissoes` | leitura para todos; edição só Netafim Admin |
| `dominios` (`GET`, `POST`, `PATCH`; **sem `DELETE`**: domínio se desativa com `PATCH ativo=false`, porque o `app_django` só tem `select`, `insert` e `update` na tabela) | Netafim Admin |

Erros de regra de negócio seguem o formato do DRF com um código estável:
`{"detail": "mensagem em português", "codigo": "conta_pendente"}`.

## Como testar com Swagger ou Insomnia

1. Suba a API (veja [`backend/README.md`](../../backend/README.md)).
2. **Swagger:** abra `http://localhost:8000/api/docs/`. Faça `POST /auth/login` (informe `dispositivo.id_dispositivo` com um UUID qualquer), copie o `access` e clique em **Authorize** (esquema `jwtAuth`).
3. **Insomnia:** *Import → From URL* `http://localhost:8000/api/schema/` (ou o arquivo `docs/api/acesso-openapi.yaml`). Crie uma variável de ambiente `token` e use `Bearer {{ token }}`.
4. **Primeiro administrador:** a API não cria o primeiro Netafim Admin (o RLS exige um administrador como ator). Rode `uv run python manage.py gerar_hash_senha` e aplique o hash no SQL Editor: `update usuario set password = '<hash>' where lower(email) = lower('<e-mail do admin>');`.

   **Situação atual:** o Netafim Admin (`id_usuario` 1, perfil "Netafim Admin") está configurado no banco do grupo. A senha foi definida em 28/10/2026 por esse procedimento e o login foi verificado na API contra o Supabase (HTTP 200). **Pendente:** em 09/11/2026 o login dele falhou com a senha testada (2 falhas registradas; o bloqueio vem na 5ª), então a senha precisa ser **redefinida** pelo mesmo procedimento antes de novos testes. O cadastro mantém `exige_troca_senha = true`, então o primeiro acesso pede a troca da senha.

5. **Teste de fumaça contra o banco de verdade** (só leitura, não cria nada): com a API ligada ao Supabase, rode `API_URL=... SMOKE_EMAIL=... SMOKE_SENHA=... uv run python scripts/smoke_api.py`. Confere login, `/me`, listas, renovação de sessão e logout.

## Como os outros módulos usam o acesso

**Back-end:**

```python
from apps.contas.constantes import Permissao
from apps.contas.escopo import RequerPermissao

class AtendimentoViewSet(...):
    permission_classes = [RequerPermissao.de(Permissao.ABRIR_ATENDIMENTO)]

# Em regras de negócio:
if request.user.tem_permissao(Permissao.VINCULAR_TECNICO): ...
```

`request.user` traz `tipo_organizacao`, `distribuidor_id`, `cliente_id` e `perfil`. Como o ator já foi informado ao banco na autenticação, **as consultas dos outros módulos na mesma requisição já passam pelo RLS** (as políticas de visibilidade do atendimento são do banco).

Os códigos de `Permissao` são os mesmos da tabela `permissao`. Há um teste que acusa se código e banco se separarem.

**Android:**

```kotlin
// Retrofit já com token e renovação automática:
val api = AcessoGrafo.retrofitAutenticado.create(AtendimentoApi::class.java)

// Usuário logado e permissões (funciona offline):
val usuario = AcessoGrafo.repositorio.sessao.value?.usuario
if (usuario?.temPermissao(Permissoes.ABRIR_ATENDIMENTO) == true) { ... }
```

## Estado das migrações no banco do grupo (Supabase)

Conferido em 18/11/2026 contra o banco real (consulta só de leitura; as datas de aplicação vêm do registro de aplicação).

| Nº | Script | Situação |
|---|---|---|
| 001 | [`001`](../../infra/db/migracoes/001_fn_revogar_tokens_usuario.sql), `fn_revogar_tokens_usuario`: encerra as sessões do usuário | Aplicada em 18/11/2026. Verificada: a função existe, é `SECURITY DEFINER` e só `postgres` e `app_django` têm EXECUTE. O corpo no banco tem quebras de linha CRLF (sem diferença de conteúdo), então o MD5 não bate com o do arquivo |
| 002 | `002` (arquivo na branch `db/propostas-002-003`), política `usuario_insert_admin`: admin de empresa só cria usuário pendente e de nível Usuário | Aplicada em 18/11/2026 (verificada no banco) |
| 003 | `003` (arquivo na branch `db/propostas-002-003`), `search_path` fixo nas 10 funções que não tinham | Aplicada em 18/11/2026. Verificada: nenhuma função de `public` ficou sem `search_path` |
| 004 | `app_auth` e `fn_credencial_*` | Aplicada em 08/11/2026 |
| 005 | Revoga a leitura do hash e da auditoria | Aplicada em 08/11/2026 |
| 006 | Tabela de controle das migrações | **Não aplicada** |
| 007 | MFA por TOTP | Aplicada em 08/11/2026 |
| 008 + 013 | [`008`](../../infra/db/migracoes/008_agendado_para_em_atendimento.sql) e [`013`](../../infra/db/migracoes/013_trava_situacao_projeto.sql), `fn_atendimento_antes`: quem inicia o atendimento (008) e trava da situação do projeto (013) | Aplicadas em 14/11/2026, em uma única migração (a 013 contém a 008). **Nunca reaplicar a 008 depois da 013** |
| 010 | Funções do titular LGPD | Aplicada em 08/11/2026 |
| 011 | [`011`](../../infra/db/migracoes/011_anonimizar_contato_solicitante.sql), `fn_anonimizar_usuario` limpa o contato do solicitante | Aplicada em 14/11/2026 |
| 012 | [`012`](../../infra/db/migracoes/012_prazo_avaliacao_30_dias.sql): prazo da avaliação de 30 dias, sem encerramento automático | **Não aplicada**. Sem job diário (dispensado pelo grupo no PR #13): a elegibilidade da avaliação é verificada no registro da resposta (022). A retirada do `EXECUTE` de `fn_encerrar_atendimentos_vencidos()` de `app_django` está na [`025`](../../infra/db/migracoes/025_revoga_encerrar_atendimentos_vencidos.sql), **não aplicada** |

As propostas 002 e 003 (DT-003 e DT-004) foram aplicadas em 18/11/2026; os arquivos estão na branch `db/propostas-002-003`, ainda sem PR. Como a 006 (tabela de controle) não está aplicada, a aplicação da 001, da 002 e da 003 não está registrada em tabela. O corpo de `fn_atendimento_antes` e de `fn_anonimizar_usuario` foi conferido por MD5 antes e depois da aplicação; o rollback e o registro estão em `01_Gestao_do_Projeto/Aplicacao_Supabase/`.

## Telas do aplicativo (Android)

As telas de acesso seguem o protótipo do Figma (arquivo "Netafim", seção Acesso): Login (quadro "HD 01"), Recuperar senha, Cadastro, Aguardando validação, Aprovação de cadastro e Gestão de usuários. As demais usam a mesma base visual (barra azul de 64 dp com o título, campos e botões do Cadastro) e **não têm quadro no Figma**. O Android vive em branches empilhadas, ainda não mescladas na `main`:

| Branch | O que traz |
|---|---|
| `feat/acesso-layout-figma` | Telas refeitas fiéis ao Figma (substitui o visual de wallpaper com vidro) |
| `feat/acesso-trocar-senha` | Trocar a própria senha (`POST me/senha`), em Meu perfil |
| `feat/acesso-detalhe-usuario` | Detalhe do usuário: ativar, desativar, definir perfil, reenviar convite e excluir |
| `feat/acesso-editar-usuario` | Editar nome e telefone (`PATCH usuarios/{id}`) |
| `feat/acesso-permissoes-perfil` | Permissões por perfil (RF05), só para o Netafim Admin |

Os botões do detalhe seguem `acoesPermitidas(ator, alvo)`: ninguém gerencia a si mesmo, o Netafim Admin gerencia todos, e admin de distribuidor ou de cliente só gerencia usuários de nível Usuário da própria organização. A API continua decidindo e qualquer recusa vira mensagem. As telas novas têm testes automatizados (161 no módulo `:feature:acesso`), mas ainda **não foram conferidas no aparelho**.
## Pontos para alinhar com o grupo

Arquivos **provisórios** criados só para o módulo rodar e ser testado: `backend/config/` (settings, urls), `backend/Dockerfile`, `infra/docker-compose.yml`, `.env.example`, `android/` raiz e `android/app/`, `.github/workflows/`. A branch do Rafael também mexe em `config/settings.py`, `pyproject.toml` e `uv.lock`, então haverá conflito de merge a resolver.

### Sobre o banco (itens que dependem de quem mantém o SQL)

1. **Encerrar sessões na troca de senha: aplicado em 18/11/2026 (migração `001`).** A função `fn_revogar_tokens_usuario` existe no banco, e a API a chama ao trocar a senha, ao definir a senha por convite ou redefinição e quando o Netafim Admin redefine o MFA de alguém (`tokens.revogar_todos`). Antes da aplicação a API registrava um aviso no log e as sessões antigas valiam até expirar. **Ainda não foi testado de ponta a ponta no banco real** (trocar a senha de uma conta e conferir que as outras sessões caem): só se verificou que a função existe, tem as permissões certas e nega a chamada sem ator.
2. **A API lê o hash da senha e a trilha de auditoria (DT-002).** `app_django` tem `SELECT` na tabela `usuario` inteira e em `log_auditoria`. **Lado Django: feito** (campo só de escrita e conexão `auth`, ver "Contrato com o banco"). **Lado banco: aplicado no Supabase em 08/11/2026** (`004` e `005`), em dois scripts: [`004_login_sem_leitura_de_hash.sql`](../../infra/db/migracoes/004_login_sem_leitura_de_hash.sql), **aditivo** (papel `app_auth` e as funções `fn_credencial_*`; compatível com o código antigo e o novo), e [`005_revoga_leitura_de_hash_e_auditoria.sql`](../../infra/db/migracoes/005_revoga_leitura_de_hash_e_auditoria.sql) (os `REVOKE` e o `GRANT` por coluna, com o comando para desfazer). Como a conexão `auth` é opcional e o código cai no modo legado quando ela ainda não existe, **a ordem não quebra ninguém**: (1) o código novo pode entrar a qualquer momento; (2) aplicar o `004`; (3) definir a senha do `app_auth` fora do repositório; (4) configurar `DB_AUTH_USER` e `DB_AUTH_PASSWORD`, reiniciar a API e conferir o login pela conexão `auth` (o `manage.py check` deixa de avisar); (5) só então aplicar o `005`, quando todos já estiverem no código novo. Se o `005` entrar antes do passo 4, o login falha com uma mensagem pedindo `DB_AUTH_PASSWORD`.
3. **Gatilho `fn_usuario_protege` não protege senha, e-mail nem consentimento de terceiros.** Um admin de empresa com `editar_usuarios` poderia alterá-los direto no banco (a API não oferece isso).
4. **Política `usuario_insert_admin`: corrigida em 18/11/2026 (migração `002`).** Antes, o banco deixava um admin de empresa inserir usuário já ativo e com perfil admin (só a API restringia). Agora o banco também exige usuário pendente, sem aprovação gravada, de nível Usuário e da própria organização; o Netafim Admin continua criando qualquer um. Verificado no banco; uma inserção real não foi testada.
5. **Funções com `search_path` mutável: corrigido em 18/11/2026 (migração `003`).** As 10 funções apontadas pelo Supabase passaram a ter `search_path = public, pg_temp`, e nenhuma função de `public` ficou sem. **Sem timeouts por papel** continua pendente (não conferido em 18/11).
6. **`fn_rotacionar_token`:** sem tolerância para resposta perdida em rede móvel, não devolve o tipo do token consumido e `fn_emitir_token` não devolve a validade.
7. **Último Netafim Admin:** a proteção está só na API; sob concorrência dois admins poderiam se inativar ao mesmo tempo.
8. **Configuração `app.acao_sistema`:** quem executa SQL com a credencial da API consegue ligá-la com `set_config`, e ela desliga as proteções do gatilho `fn_usuario_protege`, assim como o ator (`app.current_user_id`) é informado pela própria conexão. O código da API nunca a usa; a mitigação é a credencial só ter o necessário e consultas sempre parametrizadas.

### Decisões que afetam outros módulos

1. **Formato de erro** `{"detail", "codigo"}` nos endpoints do acesso. Vale adotar o mesmo padrão nos demais?
2. **Códigos de permissão:** a fonte é a tabela `permissao`. Quem usar o código por texto solto precisa conferir os nomes (por exemplo, `criar_usuarios`, no plural).
3. **Organização informada no autocadastro:** o MER/DER não tem coluna para a pessoa dizer de qual empresa é. Hoje o admin deduz pelo e-mail ou pelo contato.
4. **Identidade visual:** o tema Android usa cores aproximadas até termos o manual da Netafim.

## Rodando localmente

Veja [`backend/README.md`](../../backend/README.md) e [`android/README.md`](../../android/README.md).
