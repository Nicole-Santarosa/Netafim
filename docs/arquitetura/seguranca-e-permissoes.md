# Segurança e permissões: App Netafim

> Escrito em 21/11/2026 (PR #38) e revisado em 11/12/2026 contra a `main` (estado da migração 026 atualizado em 16/12/2026): base `infra/db/base/001_schema_inicial.sql`, migrações em `infra/db/migracoes/`, `backend/apps/contas/` e `backend/config/settings.py`.
>
> Estados usados neste texto:
> - **na base**: está em `001_schema_inicial.sql`, que já está aplicada no Supabase (`infra/db/README.md`).
> - **aplicada** ou **não aplicada**: migração com arquivo na `main`. O estado no Supabase segue `infra/db/README.md` e a tabela "Estado das migrações" de `docs/modulos/acesso.md`. Ter o arquivo na `main` não quer dizer que está no banco.
> - **previsto**: está no MER/DER ou na documentação técnica, mas não há código conferido aqui.
>
> Rotas, MFA, fluxo de cadastro e direitos do titular estão em [`docs/modulos/acesso.md`](../modulos/acesso.md). Este arquivo não os repete.

## 1. Princípios

1. Autenticação e regras de negócio ficam na API Django REST Framework. O banco repete as regras críticas em RLS, gatilhos e CHECK.
2. A API conecta como `app_django`, papel sem `BYPASSRLS` e que não é dono do esquema.
3. Sem ator informado, as funções de contexto não reconhecem ninguém e o RLS nega (falha fechada).
4. A visibilidade depende do tipo de organização, do nível do perfil, do vínculo e da autoria ou atribuição.
5. Conta pendente não recebe sessão: o banco só emite refresh token para usuário ativo.
6. Senhas só como hash. Tokens guardados só como hash SHA-256 e revogáveis.
7. Arquivos em Object Storage privado: **previsto**. O backend ainda não tem código de armazenamento de arquivos.
8. Operações sensíveis vão para `log_auditoria`, gravada só pelo banco.

## 2. Conexão da API com o banco

- **Papel `app_django`** (na base): `login nosuperuser nocreatedb nocreaterole noinherit nobypassrls`. Nenhuma tabela recebe `DELETE`, exceto `perfil_permissao`. Em `token_acesso` não há privilégio nenhum.
- **Acesso público fechado** (na base): tudo é revogado de `public`, `anon` e `authenticated`.
- **Ator da requisição:** cada requisição roda numa transação (`ATOMIC_REQUESTS = True`). A autenticação chama `set_config('app.current_user_id', <id>, true)` (`apps/contas/contexto.py`, `apps/contas/autenticacao.py`). No login e no cadastro, antes de existir ator, a API informa `app.login_email`; a policy `usuario_select_login` libera só a linha desse e-mail.
- **Funções de contexto** (na base): `app_usuario_id`, `app_usuario_ativo`, `app_tipo_org`, `app_nivel`, `app_id_distribuidor`, `app_id_cliente`, `app_eh_admin_netafim` e `app_tem_permissao`. Todas, menos `app_usuario_id`, só consideram conta `ativo` e não excluída.
- **Conexão `auth`** (papel `app_auth`, migração 004, aplicada em 08/11/2026): só executa `fn_credencial_por_email` e `fn_credencial_por_id`, e as `fn_mfa_*` da 007 (aplicada em 08/11/2026). Com a 005 (aplicada em 08/11/2026), `app_django` deixa de ler `usuario.password` e `log_auditoria`. A conexão é opcional no código; detalhes em `docs/modulos/acesso.md`.
- **SSL:** com `DB_HOST` fora da máquina local, o padrão é `sslmode=require` (`config/settings.py`).

## 3. Autenticação

- **Access token:** JWT HS256 pela biblioteca `rest_framework_simplejwt`, 15 minutos por padrão (`JWT_ACCESS_MINUTOS`), no cabeçalho `Authorization: Bearer <access>`. O id do usuário vai no claim `sub` (`SIMPLE_JWT` em `config/settings.py`).
- A cada requisição, `AutenticacaoJWT` confere no banco se a conta continua ativa e se o aparelho do token (claim `did`) não foi revogado. Também recusa o access emitido antes de um corte de sessão (troca de senha, redefinição de MFA).
- **Refresh token:** opaco, guardado em `token_acesso` só como hash SHA-256. Validade máxima definida pelo banco em `fn_emitir_token`: refresh 90 dias, convite 14 dias, redefinição de senha 2 horas.
- Emissão, rotação e revogação passam só por `fn_emitir_token`, `fn_rotacionar_token` e `fn_revogar_token` (na base). `token_acesso` tem RLS ligado e nenhuma policy.
- Reuso de refresh já trocado revoga os refresh do mesmo aparelho e grava `acesso_negado` na auditoria (`fn_rotacionar_token`).
- `fn_revogar_tokens_usuario` (migração 001, aplicada em 18/11/2026) encerra todas as sessões de um usuário. Só o próprio titular ou o Netafim Admin a executam.
- **JWT e a ADR-005:** o código usa JWT (HS256, 15 minutos). A [ADR-005](decisoes-arquiteturais/ADR-005-autenticacao-jwt.md) registra a decisão como implementada na main, ainda sem aprovação formal do grupo.

### Senhas, bloqueio e revogação

- Senha guardada como hash do Django: Argon2, com PBKDF2 como alternativa (`PASSWORD_HASHERS`). O CHECK `ck_usuario_password_formato` só aceita hash do Django ou senha inutilizada.
- 5 falhas seguidas bloqueiam o login por 15 minutos. Quem conta é o banco, em `fn_registrar_login`. O gatilho `fn_usuario_protege` impede a API de mexer nesses contadores.
- Conta inativa, bloqueada, recusada ou excluída tem os tokens revogados pelo gatilho `fn_usuario_depois`.
- Aparelho revogado tem os tokens revogados pelo gatilho `fn_dispositivo_depois`. A revogação não volta atrás. A solicitação de limpeza remota fica registrada e auditada; a limpeza no aparelho não foi conferida aqui.
- Limite por IP (DRF): login 10/min, cadastro 5/hora, MFA 10/min e titular 20/hora, por padrão.

## 4. Cadastro e aprovação

- Autocadastro nasce `pendente`, sem perfil, sem organização e sem aprovação gravada. A policy `usuario_insert_cadastro` exige isso e só vale sem ator logado.
- Só o Netafim Admin aprova e define perfil e organização. Para o papel da API, o gatilho `fn_usuario_protege` recusa mudança de perfil, organização e aprovação feita por outro perfil.
- Usuário de Netafim ou de distribuidor só fica ativo com domínio de e-mail ativo em `dominio_email_corporativo` (gatilho `fn_usuario_antes`).
- Conta ativa exige perfil e organização (CHECK `ck_usuario_ativo_completo`), e o perfil precisa ser do mesmo tipo de organização (FK composta `fk_usuario_perfil`).
- Admin de distribuidor ou de cliente cria usuário só na própria organização. A versão da policy `usuario_insert_admin` que também exige usuário pendente e de nível Usuário (migração 002) foi aplicada em 18/11/2026, mas o arquivo não está na `main`: a base ainda traz a versão antiga (ver `docs/modulos/acesso.md`).
- A API não confia em perfil ou organização enviados no autocadastro. Fluxo completo em `docs/modulos/acesso.md`.

## 5. Perfis e visibilidade dos atendimentos

A regra está em `app_atendimento_visivel_linha` (na base), usada pela policy `atendimento_select`. As tabelas filhas (histórico, agendamento, evidência, assinatura, relatório e outras) usam `app_atendimento_visivel` sobre o atendimento ao qual pertencem.

| Perfil | Atendimentos visíveis (banco) |
|---|---|
| Netafim Admin | Todos |
| Netafim Usuário | Os que abriu e aqueles em que é o técnico responsável |
| Distribuidor Admin | Os destinados ao seu distribuidor, os que têm o seu distribuidor como origem e os de clientes da sua carteira (`cliente.id_distribuidor`) |
| Distribuidor Usuário | Os que abriu e aqueles em que é o técnico responsável |
| Cliente Admin | Todos da própria empresa |
| Cliente Usuário | Somente os que abriu |

- A visibilidade usa tipo de organização e nível do perfil. Ela não lê os códigos de permissão `consultar_*`: mudar esses códigos na matriz não muda o que o banco mostra.
- **Alterar** (`app_atendimento_operavel`): perfis de Netafim e de distribuidor alteram o que enxergam. Perfis de cliente só alteram o que abriram.
- **Abrir** (policy `atendimento_insert`): exige `abrir_atendimento`, o solicitante é sempre o usuário logado e o usuário de cliente só abre para a própria empresa. A migração 021 (**não aplicada**) prende o usuário de distribuidor ao próprio distribuidor em `id_distribuidor_origem` e a um cliente da sua carteira. Até lá essa regra vale só na API.
- A política detalhada está em [`../banco-de-dados/politica-integridade-e-acesso.md`](../banco-de-dados/politica-integridade-e-acesso.md).

## 6. Regras de quem pode fazer o quê

Conferidas nos gatilhos da base, salvo indicação:

- Só o Netafim Admin destina o atendimento e muda a destinação (`fn_atendimento_antes`).
- Vincular técnico exige `vincular_tecnico`. O Distribuidor Admin só vincula técnico do próprio distribuidor.
- Iniciar o atendimento (`agendado` para `em_atendimento`): só o técnico responsável, o Netafim Admin ou o Distribuidor Admin do distribuidor de destino (migração 008, aplicada em 14/11/2026 junto com a 013).
- Situação do projeto: depois da abertura, só o Netafim Admin ou o processo do sistema altera (migração 013, aplicada em 14/11/2026).
- Cancelar e encerrar: só o Netafim Admin ou o processo do sistema. Estados finais não aceitam alteração de outros perfis.
- Relatório finalizado: só o Netafim Admin edita o conteúdo e os especialistas (`fn_relatorio_antes`, `fn_rel_esp_antes`).
- Último Netafim Admin ativo: a API recusa desativar, rebaixar, excluir ou anonimizar (`servicos/usuarios.py`, `servicos/titular.py`). No banco, a proteção é a migração 024 (**não aplicada**).
- Anonimização: a própria `fn_anonimizar_usuario` recusa quem não é Netafim Admin e a anonimização da própria conta (migração 023, aplicada em 29/11/2026).
- Alcance de "Responder atendimento" para perfis de cliente: pendente de confirmação com a Netafim (pendência 7 do MER/DER, citada na migração 026).

## 7. Relatórios, assinaturas e evidências

### Relatórios (na base)
- A finalização confere especialista responsável, campos e evidências exigidos pelo motivo (`motivo_campo_relatorio`) e assinaturas do conteúdo atual (`fn_valida_finalizacao`).
- Relatório finalizado não volta a rascunho.
- Edição de conteúdo após a finalização: só Netafim Admin. A versão anterior vai para `relatorio_versao`, que é somente inserção, e o evento entra no histórico e na auditoria. A versão só sobe quando muda um campo de texto. Mudança nos especialistas, nas assinaturas ou nos tipos de treinamento gera um PDF novo da mesma versão, sem apagar o anterior. Se uma edição administrativa exige nova assinatura segue em aberto (pendência 8 do MER/DER). Os fluxos de edição e do PDF estão em `docs/banco-de-dados/politica-integridade-e-acesso.md`, seção 7.

### Assinaturas (na base)
- O banco calcula a versão e o hash do conteúdo assinado; o valor enviado é ignorado.
- O especialista que assina precisa ser o responsável em `relatorio_especialista`.
- Assinatura gravada não muda, só pode ser excluída logicamente.
- A assinatura do cliente não exige conta (`id_usuario` só é obrigatório para especialista).

### Proteções da migração 026 (aplicada em 13/12/2026)

Aplicada no Supabase igual ao arquivo da `main` (`b1653c9`), sem relatório, evidência ou assinatura no banco antes; registro no PR #86. Em 16/12/2026, conferido só com leitura: `trg_relatorio_final_exclusao`, `trg_evidencia_final` e `trg_assinatura_final` existem e estão ativos.

- Exclusão lógica de relatório finalizado só pelo Netafim Admin ou pelo sistema.
- Com o relatório finalizado, evidência nova ou mudança de conteúdo da evidência, e assinatura nova ou excluída, só pelo Netafim Admin ou pelo sistema.
- A assinatura do especialista só pode ser gravada por ele mesmo.

### Evidências
- Na base: foto e vídeo só com origem `camera_app`; documento só como anexo, em PDF e na etapa `anexo_extra`; tamanho de 1 byte a 1 GiB; lista fechada de MIME; `storage_key` sem `..` nem barra inicial.
- A origem de captura é declarada pelo aplicativo. O servidor não consegue prová-la.
- Liberar download só com `varredura_status = limpo`: **previsto**. O banco guarda o status, mas não há código que sirva arquivos hoje.

## 8. Auditoria

- `log_auditoria` é encadeada por SHA-256 (`fn_audit_antes`) e somente inserção: gatilhos recusam `UPDATE`, `DELETE` e `TRUNCATE`.
- O único caminho de escrita é `fn_audit`. O banco grava por gatilhos e funções; a API chama `fn_audit` para o que o banco não percebe (`apps/contas/servicos/auditoria.py`).
- `detalhes` não aceita e-mail nem chaves com nome de senha, token ou segredo.
- `fn_verifica_cadeia_auditoria` confere a cadeia e `fn_ancora_auditoria` devolve o último elo. Exportar a âncora para fora do banco, de tempos em tempos, é necessário para detectar a remoção dos eventos mais recentes. Essa exportação não está implementada.
- Eventos possíveis: lista do CHECK `ck_audit_acao`. Quem grava cada um está em `docs/modulos/acesso.md`.

## 9. LGPD e privacidade

Implementado no banco e na API: consentimento com versão e data (CHECK `ck_usuario_consentimento`), pedidos do titular (migração 010, aplicada), anonimização (`fn_anonimizar_usuario`, com as migrações 011 e 023 aplicadas) e expurgo de tokens, conflitos e notificações (`fn_expurgo_manutencao`). Não foi conferido se o expurgo está agendado. Detalhes e limites em `docs/modulos/acesso.md`.

Dependem de decisão da Netafim, do jurídico ou do DPO:
- base legal por finalidade;
- retenção e descarte definitivos;
- identificação do DPO;
- política corporativa de segurança;
- região de hospedagem e eventual transferência internacional;
- uso de GPS.

Prazos do MER/DER são propostas de trabalho, não prazos jurídicos aprovados.

## 10. Limites conhecidos

- O ator é informado pela própria conexão da API. Quem executar SQL com a credencial do `app_django` pode informar outro ator ou ligar `app.acao_sistema`, que desliga as travas de `fn_usuario_protege`. A mitigação é a credencial ter só o necessário e as consultas serem sempre parametrizadas (`docs/modulos/acesso.md`).
- `fn_usuario_protege` só age em sessões do `app_django`. O SQL Editor e as migrações não passam por ela.
- Os testes do backend montam o banco com a base e **todas** as migrações da pasta, inclusive as não aplicadas (`infra/db/README.md`). Teste verde não prova o estado do Supabase.

## 11. Android e infraestrutura

Conferido em `config/settings.py`: com `DEBUG` desligado, a API força HTTPS, liga HSTS e marca cookies como seguros. A senha do banco e a chave do JWT vêm de variáveis de ambiente.

A detalhar e validar: criptografia local no Android, armazenamento seguro de tokens no aparelho, gestão de segredos na implantação, timeouts por papel no banco, backup e resposta a incidentes.

## 12. Checklist

- [x] Senhas somente como hash (CHECK e `PASSWORD_HASHERS`).
- [x] Tokens guardados como hash no servidor, só por funções do banco.
- [ ] Expiração, rotação e revogação testadas de ponta a ponta no Supabase.
- [x] Autocadastro não define vínculo nem perfil (policy e gatilho na base).
- [x] RLS ligado nas 41 tabelas da base, com policies só para `app_django`.
- [ ] Isolamento entre clientes e distribuidores testado no Supabase (há testes no banco local, como `apps/atendimentos/tests/test_rls_perfis.py`).
- [x] Migração 026 aplicada (13/12/2026).
- [ ] Migrações 021 e 024 aplicadas.
- [x] Relatório finalizado protegido no conteúdo (base) e na exclusão, evidências e assinaturas (026).
- [x] Assinatura com versão e hash calculados pelo banco.
- [ ] Arquivos privados e download condicionado à varredura.
- [x] Auditoria somente inserção e encadeada.
- [ ] Âncora da auditoria exportada para fora do banco.
- [ ] Dados fictícios em desenvolvimento e homologação.
- [ ] Segurança do Android e da infraestrutura validada.

## 13. Fontes

Código: `infra/db/base/001_schema_inicial.sql`, `infra/db/migracoes/`, `infra/db/README.md`, `backend/apps/contas/`, `backend/config/settings.py`, `docs/modulos/acesso.md`. Documentos: MER e DER (seções 5 e 6), Regras de Negócio, Documentação Técnica e Documento de Requisitos.
