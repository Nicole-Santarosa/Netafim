# Scripts de banco (PostgreSQL / Supabase)

Estrutura combinada pelo grupo (DT-011). O banco compartilhado é mantido por **scripts SQL**; ninguém
roda `migrate` do Django nele.

```
infra/db/
  base/                      retrato inicial do banco do grupo (já aplicado no Supabase)
    001_schema_inicial.sql
  migracoes/                 mudanças depois da base, numeradas, UMA sequência para todos
    001_..., 002_...
  verificar_migracoes.py     confere a numeração e calcula checksums
backend/db/testes/
  dados_teste.sql            usuários de teste (senha conhecida): só para banco local
```

## Regras

1. **Nome:** `NNN_descricao_em_minusculas.sql`. O número é único em cada pasta e compartilhado por todos
   os integrantes. A CI falha se dois arquivos da mesma pasta tiverem o mesmo número.
2. **Reservar o número antes de escrever:** anote no registro de decisões (ou avise o grupo) qual número
   vai usar. A CI só enxerga uma branch por vez: duas pessoas que pegam o mesmo número em branches
   diferentes só são pegas quando a segunda atualiza com a `main`, por isso reserve antes.
3. **Não editar uma migração depois de aplicada:** crie outra com o próximo número. O checksum registrado
   detecta alteração.
4. **Idempotência:** prefira scripts que repetem sem erro (`IF NOT EXISTS`, `CREATE OR REPLACE`).
5. **Quem aplica:** somente a Pessoa 1 (responsável pelo banco central), depois do "de acordo" do grupo.
   Quem escreve a migração entrega o arquivo.
6. **Os números não precisam ser contínuos:** PRs empilhados e paralelos entram na `main` em ordem
   diferente da numeração.

## 012: avaliação em 30 dias, sem encerramento automático

`012_prazo_avaliacao_30_dias.sql` muda o prazo padrão da avaliação de 7 para 30 dias e remove o job
`encerrar_atendimentos_vencidos`, se ele existir. Não cria job e não exige `pg_cron`. Ela substitui a
proposta anterior, que agendava o encerramento automático e nunca foi aplicada. O mesmo prazo vale para a
passagem manual para `encerrado_sem_avaliacao`. Não há verificação diária: o job foi dispensado pelo grupo
(PR #13, 30/11 e 01/12/2026) e a elegibilidade da avaliação é verificada no registro da resposta, em
`fn_registrar_resposta_pesquisa` (migração 022), com o prazo de `fn_prazo_avaliacao_dias()`. A retirada do
`EXECUTE` de `fn_encerrar_atendimentos_vencidos()` de `app_django` está na migração 025
(`025_revoga_encerrar_atendimentos_vencidos.sql`, aplicada em 23/12/2026).

## 023: o banco autoriza a anonimização (aplicada em 29/11/2026)

`023_anonimizacao_exige_netafim_admin.sql` foi aplicada no Supabase pela Pessoa 1, depois do "de acordo" do
grupo. Como `migracao_aplicada` não existe no banco, o registro é este:

| Item | Valor |
|---|---|
| Commit de referência | `efd62645821d767fbca0d0a647ce70e96552561e` (última alteração do arquivo em `bdc7d80`) |
| MD5 do arquivo (conteúdo do Git, LF) | `d3ca814bf0179a084f9f0e024faf8f62` |
| SHA-256 do arquivo (conteúdo do Git, LF) | `f81ca80e1b7db4fd916279aeb800c7eeebf834a4839311e0adbac99fc61274e0` |
| Conferido em | 29/11/2026 23:27 (Brasília) |
| MD5 do corpo da função (sem CR) | antes `0eb73dc323a9a808f3391f71c8eb7ca6`, depois `b147cb6cd2708635c0d2d6acac18573d` |

Foi executado o bloco de `begin` a `commit`. Depois da aplicação, dono (`postgres`), `security definer`,
`search_path` e permissões (`postgres` e `app_django`) continuam iguais. No banco real, uma chamada sem
usuário identificado, com `rollback`, foi recusada com `42501`. A anonimização feita por um Netafim Admin
não foi executada no banco real (alteraria uma conta); está coberta pelos testes no banco local. O
cabeçalho do arquivo continua "Aplicado em: pendente", porque migração aplicada não se edita (regra 3). O bloco "como desfazer" foi testado em banco local em 30/11/2026: a função volta ao corpo da 011 e a reaplicação restaura a 023, sem mudar permissões.

A proteção do último Netafim Admin ativo está na `024`, abaixo.

## 024: o banco protege o último Netafim Admin ativo (não aplicada)

`024_protege_ultimo_netafim_admin.sql` cria um gatilho em `usuario` que recusa (`23514`) tirar do último
Netafim Admin ativo a situação, o perfil ou a organização, ou excluí-lo. Vale para todas as sessões,
inclusive o SQL Editor. **Ainda não foi aplicada no banco compartilhado**: até lá a regra vale só na API.
Limites no cabeçalho do arquivo (não cobre edição de `perfil` nem `TRUNCATE`; a garantia contra duas
operações simultâneas vale em `READ COMMITTED`).

O que o gatilho alcança: desativar, bloquear, excluir logicamente (`deletado_em`), trocar o perfil e `DELETE`. A anonimização (`fn_anonimizar_usuario`) também, porque marca a conta como inativa e excluída. Mas, pela 023, quem anonimiza precisa ser outro Netafim Admin ativo, então o último nunca é alcançado em sequência: o gatilho age como rede de segurança na corrida entre dois administradores que se anonimizam ao mesmo tempo (coberta por teste).

## 027: tipos de treinamento travados depois da finalização (aplicada em 23/12/2026)

`027_protege_tipos_treinamento_finalizado.sql` cria um gatilho em `atendimento_tipo_treinamento` que recusa
(`23514`), com o relatório do atendimento finalizado, tipo novo, desmarcar ou remarcar e mover a linha de
atendimento ou de tipo. Passam só o Netafim Admin e a ação do sistema, o mesmo critério da 026 (RN15 e RF24).
Na abertura e com o relatório em rascunho os tipos continuam livres. **Depende da 026**: usa
`fn_atendimento_com_relatorio_finalizado` e `fn_pode_alterar_documento_final`. Aplicada no Supabase em
23/12/2026 (registro no PR #91). Testes: `backend/apps/contas/tests/test_tipos_treinamento_banco.py`.

## 022: quem responde a pesquisa é conferido pelo banco

`022_resposta_pesquisa_validada.sql` depende da 012. `fn_registrar_resposta_pesquisa` passa a aceitar só
usuário logado que seja o solicitante, com `responder_atendimento`, em atendimento resolvido, não excluído
e dentro do prazo; e `app_django` deixa de escrever direto em `pesquisa_satisfacao`. A resposta por link,
sem login, fica para uma migração própria. A 022 também protege `atendimento.data_conclusao`, de onde o
prazo é contado: o banco grava o relógio do servidor quando o atendimento passa a resolvido (o valor
informado é ignorado) e depois recusa qualquer mudança, para todos os papéis. Pendência: a versão final
da 014 precisa continuar criando a pesquisa em função `SECURITY DEFINER`; o teste com ela ainda não foi
feito. O cenário está em `backend/db/testes/testar_022_com_014.sql`: com a 014 final (de 01/12) e a 022, resolver um atendimento como `app_django` ainda cria a pesquisa.

## Ordem de 008 e 013

`013_trava_situacao_projeto.sql` redefine `fn_atendimento_antes` **incluindo** o bloco da `008`. Aplique a `008` e depois a `013`, ou só a `013`; **nunca a `008` depois da `013`**, porque ela apaga a trava da situação do projeto. No Supabase as duas entraram juntas em 14/11/2026. Os arquivos são cópias exatas das propostas do Rafael (mesmo SHA-256 do que foi aplicado); não edite o texto, crie uma migração nova.

## 021 (pendente de aplicação)

`021_atendimento_insert_origem_distribuidor.sql`: na policy de `INSERT` de `atendimento`, usuário de distribuidor
só abre atendimento com `id_distribuidor_origem` igual ao próprio distribuidor e `id_cliente` nulo ou visível por
`app_cliente_visivel` (a mesma regra que a API já aplica). Não depende da 014, 015, 017 nem 018. Teste isolado:
`backend/db/testes/testar_migration_021.sql` (7 testes, termina em `rollback`, mas avança sequências: rode só em
ambiente isolado). Não está aplicada no Supabase.

## 014, 015, 019 e 020 (Pessoa 5, pendentes de aplicação)

| Script | O que faz | Teste | Desfazer |
|---|---|---|---|
| `014_criar_pesquisa_ao_resolver_atendimento.sql` | cria a pesquisa de satisfação quando o atendimento passa a resolvido, em função `SECURITY DEFINER` (funciona com a 022, que tira o `INSERT` do `app_django`) | `backend/db/testes/testar_migration_014_pesquisa_satisfacao.sql` e `testar_022_com_014.sql` | comentário no próprio arquivo |
| `015_funcoes_notificacoes.sql` | funções `app_admins_netafim_ativos` e `app_criar_notificacao` (seção 44 da documentação) | `backend/db/testes/testar_migration_015_notificacoes.sql` (exige a 017 aplicada antes) | `backend/db/testes/rollback_015_funcoes_notificacoes.sql` (ordem 018, 017, 015) |
| `019_historico_sync_seq.sql` | `sync_seq` em `historico_atendimento` | `backend/db/testes/testar_migration_019_historico_sync_seq.sql` (exige um atendimento no banco) | `backend/db/testes/rollback_019_historico_sync_seq.sql` |
| `020_sync_operacao.sql` | tabela `sync_operacao` (só estrutura, seção 9.7) | `backend/db/testes/testar_migration_020_sync_operacao.sql` | comentário no fim do arquivo |

Ordem: 014 antes da 015; a 017 e a 018 (#44) depois da 015. Os testes terminam em `rollback`, mas avançam
sequências: rode só em ambiente isolado. Nenhuma das quatro está aplicada no Supabase. A 014 e a 015 estão no #65; a 019 e a 020 (sincronização)
esperam a validação do Rafael neste PR.

## 017 e 018 (pendentes de aplicação)

| Script | O que faz | Depende de | Teste |
|---|---|---|---|
| `017_notificacao_cadastro_aprovado.sql` | o gatilho de aprovação de cadastro cria a notificação | 015 | `backend/db/testes/testar_migrations_017_018.sql` |
| `018_revoga_insert_notificacao.sql` | tira o `INSERT` do `app_django` em `notificacao` | 015 e 017 | o mesmo da 017 |

Ordem: 015, 017, 018; para desfazer: 018, 017, 015. A 014 e a 015 são do Douglas e entram pelo #65. Nenhuma das quatro está aplicada no Supabase. **Este PR entra
depois do #65**: o `conftest` monta o banco de teste com todas as migrações desta pasta, e a 017 exige a 015. A 021
saiu deste PR e está no #60. Os testes terminam em `rollback`, mas avançam
sequências: rode só em ambiente isolado.

Teste executado em 02/12/2026 com a 014 e a 015 finais do #62, na ordem 014, 015, 017 e 018: RESUMO = OK,
7 de 7 (`backend/db/testes/resultado_testar_migrations_017_018_2026-12-02.txt`).

## Registro das migrações aplicadas

A migração `006_registro_de_migracoes.sql` (em PR próprio, junto das propostas 002 e 003) cria a tabela `migracao_aplicada` e a função
`fn_registrar_migracao`. Depois de aplicar qualquer script no Supabase, registre-o:

```bash
python infra/db/verificar_migracoes.py --checksums     # arquivo  sha256
```

```sql
select fn_registrar_migracao('migracoes/004_login_sem_leitura_de_hash.sql', '<sha256>');
```

A função recusa o mesmo arquivo duas vezes (execução duplicada) e recusa o mesmo arquivo com checksum
diferente (arquivo alterado depois de aplicado). Dados registrados: arquivo, checksum, data e quem aplicou.
Os scripts que **já estão** aplicados no Supabase (a base) precisam ser registrados à mão uma vez, por quem
tem acesso ao banco e sabe o estado real.

## Migração 016: aplicada antes do acordo do grupo

A `016_auditoria_dominio_email_corporativo.sql` foi aplicada no Supabase em 21/11/2026, por decisão da Pessoa 1, **antes** de o número e o "de acordo" do grupo estarem registrados, fora do que dizem as regras 2 e 5. A confirmação veio depois, em novembro, e está registrada no PR #33.

Para desfazer, quem administra o banco executa os comandos abaixo. Com isso, as alterações em domínios corporativos deixam de gerar evento de auditoria; os eventos já gravados em `log_auditoria` permanecem, porque a trilha é imutável:

```sql
drop trigger if exists trg_dominio_depois on dominio_email_corporativo;
drop function if exists fn_dominio_depois();
```

## Banco de teste

Os testes de integração do backend montam o banco a partir de `base/001_schema_inicial.sql` e das
migrações, na ordem. Não existe mais um retrato separado em `backend/db/testes/`: o que os testes usam é o
mesmo que será aplicado.
