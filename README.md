# Netafim Pós-venda

Aplicativo Android offline-first de pós-venda para a Netafim, com API Django REST Framework e banco PostgreSQL no Supabase. Projeto do Centro Universitário Barão de Mauá.

## Back-end

API Django REST Framework que conversa com o PostgreSQL do Supabase. Fica em `backend/`.

### Requisitos

- Python 3.12 ou mais novo
- [uv](https://docs.astral.sh/uv/)

### Como rodar

Dentro da pasta `backend/`:

1. Instalar as dependências:

   ```
   uv sync
   ```

2. Criar o arquivo `backend/.env` com as variáveis da seção abaixo. Esse arquivo é ignorado pelo Git e não deve ser enviado ao repositório.

3. Conferir a configuração:

   ```
   uv run python manage.py check
   ```

### Variáveis do .env

O arquivo é lido em `backend/config/settings.py`. Variáveis já definidas no ambiente têm prioridade sobre o arquivo.

Obrigatórias (sem elas o projeto não sobe):

| Variável | Para que serve |
|---|---|
| `SECRET_KEY` | Chave secreta do Django. Use um valor longo e aleatório, diferente em cada ambiente. |
| `DB_HOST` | Host do Session pooler do Supabase. Exemplo: `<host-do-pooler>`. |
| `DB_PASSWORD` | Senha da role `app_django`. Exemplo: `<senha-do-app_django>`. |

Opcionais:

| Variável | Padrão | Para que serve |
|---|---|---|
| `DB_USER` | `app_django` | Usuário do banco. No pooler tem o formato `app_django.<ref-do-projeto>`. |
| `DB_NAME` | `postgres` | Nome do banco. |
| `DB_PORT` | `5432` | Porta do Session pooler. |
| `DEBUG` | `false` | `true` liga o modo de depuração. Nunca ligar fora do desenvolvimento. |
| `ALLOWED_HOSTS` | vazio | Hosts aceitos pela API, separados por vírgula. |

Exemplo:

```
SECRET_KEY=<chave-secreta-longa-e-aleatoria>
DEBUG=true
ALLOWED_HOSTS=localhost,127.0.0.1
DB_HOST=<host-do-pooler>
DB_PORT=5432
DB_NAME=postgres
DB_USER=app_django.<ref-do-projeto>
DB_PASSWORD=<senha-do-app_django>
```

### Conexão com o banco

- A conexão usa o Session pooler do Supabase.
- O usuário tem o formato `app_django.<ref-do-projeto>`.
- A API conecta sempre como `app_django`, uma role que não ignora o RLS. Nunca como `postgres`.
- O IP de quem estiver testando precisa estar liberado em Network Restrictions no Supabase.
- O pooler não aceita cursor no servidor nem prepared statements, por isso o `settings.py` desliga os dois (`DISABLE_SERVER_SIDE_CURSORS` e `prepare_threshold = None`).

### Regras do projeto

- O Django nunca cria tabelas. Os models usam `managed = False`, não existe pasta `migrations` e o `migrate` não é usado.
- As tabelas, funções, gatilhos e políticas de RLS vêm dos scripts SQL do banco. O SQL é a fonte da verdade. Os scripts ficam em `infra/db`: o retrato inicial em `infra/db/base` e as mudanças numeradas em `infra/db/migracoes` (regras no `infra/db/README.md`). Quem aplica no banco compartilhado é a Pessoa 1.
- Cada requisição roda dentro de uma transação (`ATOMIC_REQUESTS = True`).

### Estrutura de pastas do back-end

```
backend/
├── apps/
│   ├── __init__.py
│   ├── atendimentos/
│   │   ├── __init__.py
│   │   ├── apps.py
│   │   ├── excecoes.py      conflito de versão e falta de permissão na alteração
│   │   ├── exportacao.py    exportar_atendimentos, a parte dos atendimentos na exportação do titular
│   │   ├── models.py        models do atendimento (espelho das tabelas, sem migrations)
│   │   ├── serializers.py   entrada da abertura e da alteração, saída da lista, do detalhe e do histórico
│   │   ├── push.py          lógica do POST /sync/push: lote, operações em savepoint e comparação do duplicado
│   │   ├── servicos.py      abrir_atendimento e atualizar_atendimento
│   │   ├── sincronizacao.py pull_atendimentos, a descida dos atendimentos para o aplicativo
│   │   ├── urls.py          rotas de /api/v1/atendimentos
│   │   ├── views.py         listagem, abertura, detalhe, alteração e catálogos de culturas e problemas
│   │   ├── views_sync.py    GET /sync/pull e POST /sync/push
│   │   └── tests/
│   │       ├── __init__.py
│   │       ├── test_abertura_model.py
│   │       ├── test_abertura_obrigatorios.py
│   │       ├── test_abertura_problemas.py
│   │       ├── test_distribuidor_origem.py
│   │       ├── test_exportacao.py
│   │       ├── test_historico_origem.py
│   │       ├── test_integridade_propriedade.py
│   │       ├── test_rls_perfis.py
│   │       ├── test_serializer_abertura.py
│   │       ├── test_sincronizacao_pull.py
│   │       ├── test_servico_abertura.py
│   │       ├── test_sync_pull_view.py
│   │       ├── test_sync_push.py
│   │       ├── test_view_abertura.py
│   │       ├── test_view_alteracao.py
│   │       ├── test_view_alteracao_situacao.py
│   │       ├── test_view_alteracao_tipo_venda.py
│   │       ├── test_view_culturas.py
│   │       ├── test_view_detalhe.py
│   │       ├── test_view_listagem.py
│   │       ├── test_view_listagem_tecnico.py
│   │       └── test_view_problemas.py
│   ├── contas/            módulo de acesso (contas, autenticação, LGPD), da Pessoa 1
│   └── core/
│       ├── __init__.py
│       ├── erros.py    traduz erros do banco em respostas HTTP (EXCEPTION_HANDLER do DRF)
│       └── tests/
│           ├── __init__.py
│           └── test_erros.py
├── config/
│   ├── __init__.py
│   ├── settings.py        configurações lidas das variáveis de ambiente
│   ├── settings_teste.py  configurações dos testes (banco local, com trava de segurança)
│   ├── urls.py            rotas (api/v1/ inclui as do atendimento)
│   └── wsgi.py
├── tests/
│   ├── test_conexao.py
│   └── test_trava_seguranca.py
├── conftest.py            monta o banco de teste a partir de infra/db e traz as fixtures dos testes de atendimentos
├── manage.py
├── pyproject.toml         dependências e versão do Python
└── uv.lock
```

### Testes

Os testes rodam sempre em um PostgreSQL local, nunca no Supabase. O SQLite não serve, porque não executa gatilhos nem RLS.

O banco de teste não é montado à mão. A suíte cria um banco novo a cada execução, aplica o retrato `infra/db/base/001_schema_inicial.sql` e depois cada arquivo de `infra/db/migracoes`, em ordem numérica, e apaga o banco no fim. É o mesmo conjunto de scripts que vale para o banco do grupo, então o teste confere o que será aplicado.

Para rodar, é preciso um PostgreSQL local com um superusuário. Ele só cria e derruba o banco de teste; os testes em si conectam como `app_django`, o papel da API, com RLS, gatilhos e funções reais.

1. Subir um PostgreSQL local (Docker, na porta 5432 do próprio computador):

   ```
   docker run -d --name netafim-pg-teste \
     -e POSTGRES_USER=netafim -e POSTGRES_PASSWORD=netafim \
     -p 127.0.0.1:5432:5432 postgres:16
   ```

2. Rodar os testes, dentro de `backend/`, apontando o `DATABASE_URL` para esse superusuário:

   ```
   export DATABASE_URL=postgres://netafim:netafim@localhost:5432/netafim
   uv run pytest
   ```

   O banco indicado no `DATABASE_URL` não precisa ter nada dentro; ele só serve de ponto de entrada. A CI faz o mesmo com o serviço PostgreSQL do workflow.

   Se o seu `backend/.env` aponta para o Supabase, o `settings.py` exige SSL (`sslmode=require`) e o PostgreSQL local de teste não tem SSL, então as conexões são recusadas e quase todos os testes falham. Nesse caso rode com `DB_SSLMODE=disable`, que vale só para o comando:

   ```
   DB_SSLMODE=disable uv run pytest
   ```

O `conftest.py` da raiz do `backend/` faz a montagem para os testes de `apps/atendimentos` e `apps/core`. Os testes de `apps/contas` usam o `conftest.py` da própria pasta, que monta o modelo de banco deles do mesmo jeito (retrato mais migrações). O `conftest.py` da raiz recusa um `DATABASE_URL` cujo host não seja `127.0.0.1` nem `localhost`, então o banco do Supabase nunca é usado nos testes.

Senhas dos papéis nos testes: `app_django` usa `app_django_teste` e `app_auth` usa `app_auth_teste`. Dá para trocar com `TEST_APP_DJANGO_PASSWORD` e `TEST_APP_AUTH_PASSWORD`.

O `config/settings_teste.py` continua existindo para quem usar `--ds=config.settings_teste`: ele aponta para um banco local pelas variáveis `TESTE_DB_HOST`, `TESTE_DB_PORT`, `TESTE_DB_NAME`, `TESTE_DB_USER` e `TESTE_DB_PASSWORD`, e levanta `ImproperlyConfigured` se o host não for `127.0.0.1` nem `localhost`. O `test_trava_seguranca.py` confere essa trava.

O que cada arquivo de teste cobre (446 testes nas pastas `tests`, `apps/core` e `apps/atendimentos`; com os 452 de `apps/contas` e os 40 de `apps/agendamentos`, `apps/notificacoes` e `apps/satisfacao` a suíte inteira tem 938, conferidos com `uv run pytest --collect-only -q`):

- `tests/test_conexao.py` (1): a conexão de teste é local e não ignora o RLS.
- `tests/test_trava_seguranca.py` (1): o `settings_teste.py` recusa host que não seja local.
- `apps/core/tests/test_erros.py` (8): o tradutor de erros do banco (23514, 23505, 23503, 23502, 42501 e 22xxx) e dois erros reais do PostgreSQL.
- `apps/atendimentos/tests/test_abertura_model.py` (2): a abertura pelo model preenche protocolo, status, prioridade, versão, sync_seq e histórico; `save()` e `delete()` do histórico são recusados.
- `apps/atendimentos/tests/test_abertura_obrigatorios.py` (81): obrigatórios da abertura conforme o formulário de solicitação da Netafim. Para cada origem, cada campo obrigatório ausente, nulo, vazio ou só com espaços é erro no campo; o corpo completo de cada origem passa; os campos que faltam vêm juntos; `culturas` ausente ou vazia é erro no campo; os cinco motivos da abertura passam e `programacao_feiras` é erro no campo `motivo`. O `tipo_venda` é obrigatório nas três origens (ausente, nulo, vazio ou fora da lista é erro no campo), o nome da fazenda só no cliente final e o cliente final abre sem distribuidor de origem (201, atendimento sem distribuidor, e o reenvio do mesmo UUID segue como 409 duplicado). Os casos pelo `POST` real conferem o 400, o formato do corpo de erro e o 201 sem distribuidor.
- `apps/atendimentos/tests/test_abertura_problemas.py` (81): a lista `problemas` na abertura, pelo `POST /api/v1/atendimentos` e pela operação criar do push: uma linha gravada em `atendimento_problema` por item, obrigatória com ao menos um item em `pos_venda` e `digital_farming` e recusada nos outros motivos, categoria de outro motivo, inexistente, inativa ou excluída recusada, subitem de outra categoria, inativo ou excluído recusado, subitem obrigatório quando a categoria tem subitens e nulo aceito quando não tem, par repetido e mais de 30 itens recusados; `descricao_problema` obrigatória em `pos_venda`, `digital_farming` e `duvidas` e `necessidade` em `entrega_tecnica` e `treinamento`; o Nº do projeto (BR) recusado com `venda_regular` e aceito com `projeto`; o duplicado do push comparando os problemas como conjunto (mesma lista em outra ordem é igual, outra lista é diferente); e a volta dos problemas no detalhe (ordem do catálogo, sem linha excluída) e no pull. Cobre também a abertura com problemas por perfil (cliente e Netafim Admin; o distribuidor abre com problemas em `test_distribuidor_origem.py`).
- `apps/atendimentos/tests/test_servico_abertura.py` (6): `abrir_atendimento`, incluindo a falha num vínculo de cultura, que desfaz o atendimento.
- `apps/atendimentos/tests/test_sincronizacao_pull.py` (29): `pull_atendimentos` com ordem crescente de `sync_seq` (o alterado vai para o fim), `desde` exclusivo, páginas com `limite` até o fim sem repetir nem pular, `tem_mais` falso no limite exato, cursor igual ao `desde` quando não há novidade, excluído como tombstone só com `id_atendimento`, `versao` e `sync_seq`, o que cada perfil recebe pelo RLS (Cliente Usuário, Cliente Admin, Distribuidor Admin, Netafim Admin e a outra organização), registro igual chave a chave ao JSON do `GET` do detalhe (sem cultura excluída), `historico` igual ao do `GET` (mesma ordem e formato) e lista vazia sem eventos, tombstone sem `historico`, perfil sem visibilidade sem o atendimento nem o histórico, culturas separadas por atendimento, saída serializável em JSON, número fixo de consultas (4 com 1 ou 20 itens: atendimentos, culturas, problemas e histórico; 1 com página só de tombstones ou vazia) e validação de `desde` e `limite`.
- `apps/atendimentos/tests/test_distribuidor_origem.py` (39): o `id_distribuidor_origem` e o `id_cliente` do usuário de distribuidor (Admin e Usuário). O primeiro é obrigatório e igual ao distribuidor do cadastro, com 400 no campo quando falta, vem nulo ou é de outro distribuidor (nada é gravado), 201 com o próprio id; Netafim e cliente seguem com o campo opcional e o servidor não o preenche. O `id_cliente`, quando vem, precisa ser de cliente da carteira dele em qualquer origem (inclusive cliente final): 201 com cliente da própria carteira, 400 no campo `id_cliente` com cliente de outro distribuidor ou inexistente, nulo e omitido seguem aceitos, e os dois erros saem juntos numa resposta só; Netafim e cliente não têm essa regra; serializer sem `context` ou com ator nulo pula a regra; no push, a operação rejeitada não derruba o lote e o reenvio igual volta como duplicado igual.
- `apps/atendimentos/tests/test_serializer_abertura.py` (28): validação do corpo da abertura, incluindo os cinco campos de lista fechada (`situacao_projeto`, `estado_projeto`, `tipo_venda`, `tipo_atendimento` e `area_setor`): texto vazio é erro no campo e o valor válido passa; nulo e ausente seguem aceitos, exceto no `tipo_venda`, que é obrigatório.
- `apps/atendimentos/tests/test_view_abertura.py` (16): `POST /api/v1/atendimentos`, incluindo o 400 no campo para texto vazio nos cinco campos de lista (e não o 422 genérico do banco), a lista `culturas` (gravada e visível no detalhe; id repetido, inexistente ou excluído responde 400 no campo; resposta de sempre com uma cultura só).
- `apps/atendimentos/tests/test_view_listagem.py` (11): `GET /api/v1/atendimentos`, com ordem, filtros por status e por origem (sozinhos e juntos), paginação e isolamento por empresa.
- `apps/atendimentos/tests/test_view_listagem_tecnico.py` (1): a lista traz `id_tecnico_responsavel`, com o id do técnico no atendimento atribuído e nulo no que não tem técnico.
- `apps/atendimentos/tests/test_view_detalhe.py` (11): `GET /api/v1/atendimentos/<uuid>`, incluindo as culturas (lista vazia, ordem por nome, isolamento entre atendimentos e o mesmo campo na resposta do `PATCH`) e o `sync_seq` (o do banco no detalhe e um maior na resposta do `PATCH`).
- `apps/atendimentos/tests/test_sync_push.py` (31): `POST /api/v1/sync/push`: criar (registro completo com histórico, ordem e `id_operacao` dos resultados, `tipo_venda` ausente rejeitado sem tocar no banco, id do payload diferente do da operação, entidade desconhecida, `versao_esperada` ignorada em criar); duplicado (reenvio do mesmo lote é idempotente, conteúdo diferente é conflito com `registro_servidor`, id de outra empresa rejeitado 409 sem registro, chave ausente contra nulo gravado, ordem das culturas, `data_abertura` pelo instante em UTC e fora da comparação quando não enviada); atualizar (aplicada, conflito de versão com `versao_atual` e `registro_servidor`, 404 `nao_encontrado` para inexistente e de outra empresa, 403, 400 sem `versao_esperada` ou sem mudança); savepoint (erro 422 do banco e operação inválida não derrubam as outras); lote (acima de 50, exatamente 50, malformado, `id_operacao` ausente, inválido ou repetido, sem autenticação).
- `apps/atendimentos/tests/test_sync_pull_view.py` (15): `GET /api/v1/sync/pull` pela rota: páginas com cursor até o fim sem repetir, padrões de `desde` e `limite`, `historico` aninhado, tombstone, RLS por perfil, 400 apontando o campo para `desde` e `limite` inválidos e sem autenticação.
- `apps/atendimentos/tests/test_view_alteracao.py` (9): `PATCH /api/v1/atendimentos/<uuid>`, com controle de versão e permissões.
- `apps/atendimentos/tests/test_view_alteracao_tipo_venda.py` (11): o tipo de venda obrigatório da abertura não vazou para o `PATCH` (alteração só de `situacao_projeto`, só de `status` ou só do técnico é aceita sem `tipo_venda`); a chave `tipo_venda` mandada no `PATCH` é ignorada de propósito (200 e o valor no banco não muda, mesmo com valor vazio, inválido ou nulo); um `PATCH` só com `tipo_venda` responde 400 de nenhuma alteração.
- `apps/atendimentos/tests/test_view_alteracao_situacao.py` (8): `PATCH` com `situacao_projeto` (Netafim Admin altera e limpa com nulo, valor fora da lista dá 400, versão velha dá 409, `PATCH` sem o campo não mexe nele).
- `apps/atendimentos/tests/test_view_culturas.py` (3): `GET /api/v1/culturas`, com as culturas dos dados iniciais em ordem de nome, sem a cultura excluída e fechado para quem não está autenticado. A cultura excluída vem da fixture `cultura_excluida` do `conftest.py`, que a apaga no fim do teste.
- `apps/atendimentos/tests/test_view_problemas.py` (10): `GET /api/v1/problemas`, com o formato de cada categoria e subitem, a carga inicial do banco, a categoria sem subitem com lista vazia, categorias e subitens inativos ou excluídos fora da resposta, a ordem por motivo, ordem e nome (e dos subitens dentro da categoria), duas leituras no banco qualquer que seja o catálogo e fechado para quem não está autenticado. Os casos de inativo e excluído usam a fixture `catalogo_de_teste`, que grava as linhas pela conexão de administrador e as apaga no fim do teste.
- `apps/atendimentos/tests/test_integridade_propriedade.py` (4): propriedade do mesmo cliente abre; propriedade de outro cliente é recusada pela FK composta (422); o CHECK `ck_atend_propriedade_cliente` é conferido por INSERT direto pela conexão de administrador; e o Cliente Usuário que envia `id_propriedade` sem `id_cliente` recebe 403 do RLS, que recusa antes de o CHECK ser avaliado. As propriedades são criadas por SQL, pela conexão de administrador, porque ainda não há model.
- `apps/atendimentos/tests/test_historico_origem.py` (5): o CHECK de origem do histórico (usuário exige responsável, sistema não pode ter responsável) e o evento "criado" da abertura pela API, que sai como usuário.
- `apps/atendimentos/tests/test_exportacao.py` (16): `exportar_atendimentos` com titular sem atendimento, titular que abriu (com o que ele digitou e os eventos em que é responsável), técnico responsável (sem o que o cliente digitou), atendimento de outra pessoa fora, Netafim Admin exportando outro usuário (só o do titular, mesmo enxergando os dois), objeto ou id do usuário, saída serializável em JSON, ordem estável, duas consultas qualquer que seja o volume e atendimento excluído logicamente (entra com `excluido_em`). Também: quem só alterou o atendimento recebe o registro com o papel `ultimo_a_alterar` e só os campos do serviço (nada do que o cliente digitou), e no histórico o id de outra pessoa nos eventos `atribuido` vira nulo (o do próprio titular e o marcador `nenhum` ficam, e o id de distribuidor do evento `destinado` também).
- `apps/atendimentos/tests/test_rls_perfis.py` (19): o RLS do atendimento nos seis perfis, com 8 usuários (um de cada perfil, mais o Distribuidor Admin e o Cliente Usuário de uma segunda organização) e 8 atendimentos montados pela conexão de administrador. Confere, por perfil, o que ele enxerga e o que consegue alterar (UPDATE com rowcount); o caso do Cliente Admin que vê o atendimento de outro usuário da empresa mas não o altera; o isolamento entre distribuidores e entre empresas.

### Estado atual do back-end

Pronto:
- Base do projeto Django (config, manage.py, dependências com uv).
- Conexão com o banco no Supabase testada.
- DRF configurado para aceitar e devolver só JSON.
- App atendimentos com os models do atendimento (espelho das tabelas, sem migrations).
- Base de testes (pytest contra um PostgreSQL local, com o banco montado a partir de `infra/db/base` e `infra/db/migracoes` e trava contra banco remoto).
- Tradutor de erros do banco para a API (`apps/core/erros.py`): erro de regra de negócio, duplicado, referência inválida, campo obrigatório, sem permissão e valor inválido viram respostas HTTP com `codigo` e `detail`. Erro de CHECK de tabela não mostra a mensagem do banco; erro de gatilho mostra a própria mensagem.
- Serviço de abertura de atendimento (`apps/atendimentos/servicos.py`): `abrir_atendimento(id_solicitante, dados)` aceita só as colunas que o solicitante pode informar (o próprio solicitante entra como argumento, não nos dados), grava com `Atendimento.objects.create` e, na mesma transação, um `AtendimentoCultura` por id da chave opcional `culturas` (se um vínculo falhar, o atendimento também é desfeito), e relê a linha para trazer protocolo, versão, sync_seq e status gerados pelo banco. Erros do banco passam direto para o tradutor. Reenvio do mesmo id ainda não é tratado (o banco recusa o duplicado).
- Serializer de entrada da abertura (`apps/atendimentos/serializers.py`): `AberturaAtendimentoSerializer` valida os campos que o aplicativo pode enviar (obrigatórios: `id_atendimento`, `origem`, `motivo`, `contato_solicitante`, `tipo_venda` e `culturas`), as listas fixas pelos `TextChoices` do model e as regras entre campos (`qtd_participantes_prevista` maior que zero e os obrigatórios por origem do formulário de solicitação da Netafim: `cliente_final` exige `id_cliente`, `cidade` e `nome_fazenda_informado`; `distribuidor` exige `nome_produtor` e `cidade`; `netafim` exige `area_setor`, `nome_produtor` e `cidade`; nulo, vazio ou só com espaços contam como ausente, e todos os que faltam vêm juntos, cada um no seu campo). Na abertura só valem cinco motivos: `programacao_feiras`, que só existe no relatório de resolução, responde 400 no campo `motivo`. Essas regras do formulário são da API: os CHECKs do banco não mudaram e não há migração. Os snapshots ficam de fora (o servidor monta), `id_distribuidor_origem` vem do corpo e é opcional para Netafim e cliente (o cliente final sem distribuidor padrão abre o atendimento sem ele, que fica na fila do Netafim Admin; o banco barra id inexistente), mas obrigatório e igual ao distribuidor do cadastro para o usuário de distribuidor, Admin ou Usuário (400 no campo; o servidor nunca preenche o valor); para esse mesmo perfil, o `id_cliente` informado precisa ser de cliente da carteira dele, conferido pela função `app_cliente_visivel` do banco (400 no campo `id_cliente`, em qualquer origem; cliente inexistente também dá 400), `tipo_venda` é obrigatório em todas as origens (ausente, nulo, vazio ou fora da lista responde 400 no campo), os outros quatro campos de lista fechada (`situacao_projeto`, `estado_projeto`, `tipo_atendimento` e `area_setor`) aceitam nulo ou ausente mas recusam texto vazio com 400 no campo, `culturas` é uma lista de ids com ao menos um item, que recusa repetição e cultura inexistente ou excluída (erro no campo `culturas`) e o `validated_data` pode ir direto para `abrir_atendimento`. O banco continua sendo a fonte da verdade. Só entrada.
- View de abertura (`apps/atendimentos/views.py`): `POST /api/v1/atendimentos` (`AtendimentosView`) valida com `AberturaAtendimentoSerializer`, chama `abrir_atendimento(request.user.pk, validated_data)` e responde 201 com `AtendimentoCriadoSerializer` (`id_atendimento`, `numero_protocolo`, `status`, `prioridade`, `versao`, `sync_seq`, `data_abertura`). Exige usuário autenticado; erros do banco passam pelo tradutor. Testada com `force_authenticate`; a autenticação real (JWT) vem do módulo de contas, que já está na main; os testes de atendimento ainda usam `force_authenticate`, sem teste com JWT real. Ainda não preenche os snapshots.
- Listagem de atendimentos (`GET /api/v1/atendimentos`, mesma `AtendimentosView`): devolve `count`, `next`, `previous` e `results` (25 por página, do mais novo para o mais antigo por `data_abertura`), com `AtendimentoListaSerializer` (`id_atendimento`, `numero_protocolo`, `status`, `motivo`, `origem`, `nome_produtor`, `nome_fazenda_informado`, `cidade`, `id_tecnico_responsavel`, `data_abertura`, `data_atualizacao`, `versao`, `sync_seq`). Filtros opcionais `?status=` e `?origem=` (`netafim`, `distribuidor` ou `cliente_final`), com os valores do model (inválido devolve 400); juntos, valem como E. A view não filtra por usuário: o RLS do banco decide o que cada um vê. O nome do cliente na lista virá do snapshot, em outra peça.
- Detalhe do atendimento (`GET /api/v1/atendimentos/<uuid:id_atendimento>`, `DetalheAtendimentoView`): devolve os dados completos (`AtendimentoDetalheSerializer`, lista explícita de campos, sem `deletado_em`, com `versao` e `sync_seq`) mais a chave `historico` com a linha do tempo (`HistoricoAtendimentoSerializer`: `id_historico`, `tipo_evento`, `origem_evento`, `valor_anterior`, `valor_novo`, `data_evento`; sem `observacao`, que pode ter dado pessoal). Traz também a chave `culturas`, lista de `{id_cultura, nome}` em ordem de nome (vazia quando não há cultura), lida dos models `Cultura` e `AtendimentoCultura` em uma consulta só, sem vínculos nem culturas excluídos logicamente. Responde 404 para atendimento inexistente, excluído ou que o RLS esconde do usuário.
- Alteração do atendimento (`PATCH /api/v1/atendimentos/<uuid:id_atendimento>`, na mesma `DetalheAtendimentoView`): o corpo traz `versao` (a que o aplicativo conhece, obrigatória) e ao menos um entre `status`, `destinado_a`, `id_distribuidor`, `id_tecnico_responsavel` (aceita nulo para desvincular) e `situacao_projeto` (mesma lista do `POST`, aceita nulo; depois da abertura só o Netafim Admin altera, regra do gatilho do banco, os outros perfis recebem 422). `atualizar_atendimento` faz `UPDATE ... WHERE versao = esperada`; sem linha alterada, responde 404 (invisível, inexistente ou excluído), 409 `conflito_de_versao` com `versao_atual` (versão velha) ou 403 `sem_permissao` (RLS de UPDATE). A máquina de estados e quem pode cada mudança são do gatilho do banco (erro vira 422). Transições que dependem de agendamento, relatório ou pesquisa seguem 422 até os outros módulos existirem. Responde 200 com o mesmo formato do detalhe.
- Catálogo de culturas (`GET /api/v1/culturas`, `CulturasView`): lista simples, sem paginação, de `{id_cultura, nome}` (`CulturaSerializer`), só culturas sem `deletado_em`, em ordem de nome e depois de `id_cultura`. Exige usuário autenticado. É de onde o aplicativo tira os ids da lista `culturas` da abertura.
- Problemas na abertura: `GET /api/v1/problemas` (`ProblemasView`) devolve as categorias em uso com os subitens em uso, em duas consultas; a abertura (`POST /atendimentos` e a operação criar do push) aceita a lista `problemas` (`{id_categoria, id_subcategoria}`, até 30), obrigatória em `pos_venda` e `digital_farming` e recusada nos outros motivos, conferida contra o catálogo e gravada em `atendimento_problema` na mesma transação; exige `descricao_problema` em `pos_venda`, `digital_farming` e `duvidas` e `necessidade` em `entrega_tecnica` e `treinamento`, e recusa `numero_projeto_br` com `venda_regular`; o detalhe e o registro do pull trazem `problemas` com os nomes da categoria e do subitem.
- Exportação dos atendimentos do titular (LGPD, acesso e portabilidade) em `apps/atendimentos/exportacao.py`: `exportar_atendimentos(usuario)` recebe o usuário ou o id inteiro e devolve um dicionário pronto para JSON com os atendimentos em que ele é solicitante, técnico responsável ou o último a alterar (em ordem de abertura e protocolo, excluídos logicamente incluídos com `excluido_em`) e os eventos do histórico em que ele é o responsável. O que foi digitado no pedido só vai para o solicitante; snapshots, ids de outras pessoas e `observacao` do histórico ficam fora, e nos eventos `atribuido` do histórico o id de outra pessoa (o técnico) vira nulo, mantendo o do próprio titular. Filtra pelo titular na consulta (o RLS segue valendo para quem está na sessão), não grava auditoria e não tem rota: quem a chama é a exportação do módulo de contas.
- Descida dos atendimentos para a sincronização do aplicativo em `apps/atendimentos/sincronizacao.py`: `pull_atendimentos(desde=0, limite=200)` devolve `{itens, cursor, tem_mais}` com os atendimentos de `sync_seq` maior que `desde`, em ordem crescente, no máximo `limite` (de 1 a 500). Cada item é `{entidade: "atendimento", removido, registro}`: o registro normal tem o formato do detalhe, inclusive a chave `historico` (a tabela de histórico não tem `sync_seq` próprio, então a linha do tempo vai dentro do atendimento), e o excluído logicamente desce como tombstone só com `id_atendimento`, `versao` e `sync_seq`, sem histórico. Não filtra por usuário (o RLS decide), faz no máximo quatro consultas por página (atendimentos, culturas, problemas e histórico) e é servida por `GET /api/v1/sync/pull` (`PullView`, em `views_sync.py`), que valida `desde` e `limite` da URL (400 apontando o campo) e devolve o dicionário como está. Limitação do histórico no pull: reagendado, reclassificado e editado pós-finalização são gravados pelo banco sem alterar o atendimento, então só chegam no pull quando o atendimento mudar por outro motivo (o `GET` do detalhe sempre os traz).
- Envio da sincronização (`POST /api/v1/sync/push`, `PushView`, lógica em `apps/atendimentos/push.py`): recebe um lote de 1 a 50 operações (`criar` ou `atualizar` de atendimento) e responde 200 com um resultado por operação, na mesma ordem: `criado`, `atualizado`, `duplicado` (conteúdo igual é sucesso, diferente é conflito), `conflito_de_versao` (com `versao_atual` e `registro_servidor`) ou `rejeitado` (400, 403, 404 com `nao_encontrado`, 409 ou 422). Cada operação roda em um savepoint e reaproveita `abrir_atendimento`, `atualizar_atendimento` e os mesmos serializers do `POST` e do `PATCH`; regras de estado e permissão seguem no gatilho do banco. Criar é idempotente pelo UUID. Não há tabela de operações processadas em uso (o arquivo da migração 020 já está na main, não aplicado; reenviar uma atualização cuja resposta se perdeu volta como conflito de versão), conflitos não são gravados em `sync_conflito`, notificações (migração 015) não foram implementadas e evidências ficam fora do push. A orquestração entre push e pull está implementada no app, no coordenador de `android/core/sincronizacao`. O ciclo é disparado ao entrar no app ou trocar de conta, pelo botão da tela Sincronizar e quando a conexão com a internet volta. A resincronização completa ainda não tem gatilho no app. As duas rotas de sincronização estão na main, ainda sem teste com JWT real (os testes usam `force_authenticate`).
- PDF do relatório (`apps/relatorios`, contrato em `docs/api/relatorios-openapi.yaml`): o link temporário só baixa PDF de relatório, e o PDF não é gerado enquanto faltar no armazenamento uma foto ou o desenho de uma assinatura; até o arquivo voltar, a leitura responde 409 `pdf_em_geracao`. Com o PDF já registrado, se o arquivo some ou não bate com o SHA-256 gravado (o token do link leva o hash esperado), a leitura (antes de devolver o link) e o download respondem 503 `pdf_indisponivel` sem entregar byte algum: um PDF registrado não é refeito. A versão do relatório só sobe quando muda um campo de texto. Mudança nos especialistas, nas assinaturas ou nos tipos de treinamento gera um PDF novo da mesma versão, sem apagar o anterior, inclusive quando a assinatura é registrada depois da finalização ou quando o conteúdo volta a um estado que já teve PDF, para o mais recente ser sempre o atual. Salvar, finalizar, assinar e gerar o PDF do mesmo atendimento seguem uma ordem única de travas, para requisições simultâneas não se bloquearem. Os nomes do cliente e da fazenda não entram na impressão que identifica o PDF, e o nome mostrado depende de quem o gera, o que já era assim na primeira geração. O Cliente Admin recebe 409 `pdf_em_geracao` se o PDF atual ainda não foi gerado, até um operador pedir. Se uma edição administrativa exige nova assinatura segue em aberto (pendência 8 do MER/DER). Os quatro fluxos de edição administrativa estão em `docs/banco-de-dados/politica-integridade-e-acesso.md`, seção 7. Os nomes dos especialistas no PDF vêm da função `fn_especialistas_do_relatorio` (migração 028): sem ela o técnico, que só enxerga a própria linha de `usuario`, veria os apoios sumirem. Depois da anonimização do cliente, de um especialista ou de um assinante, o PDF gerado antes dela não é mais entregue por nenhum caminho (link, `pdf_mais_recente`, `ler_pdf`) e sai um novo com "Cliente anonimizado", "Fazenda anonimizada" ou "Usuário anonimizado" no lugar dos nomes e sem o desenho da assinatura do titular; o arquivo e o registro antigos ficam guardados. Isso é pseudonimização, não anonimização completa: textos livres, cidade e fotos continuam no PDF. Quem informa as anonimizações é a função `fn_anonimizacoes_do_atendimento` (migração 031), e cada PDF leva na chave a marca das que ele já respeita: se ela muda, até no meio de uma geração, o PDF deixa de valer. O link de download vale para quem o pediu: o servidor confere de novo, a cada download, se essa pessoa ainda vê o atendimento. As migrações 028 e 031 foram aplicadas no Supabase pelo Rodrigo em 23/12/2026; num banco sem elas o PDF não é gerado (a rota responde 409 `pdf_em_geracao`). Os limites estão na mesma seção 7.
- Contrato dos endpoints de atendimento (abertura, listagem, detalhe, alteração, catálogo de culturas e sincronização) em `docs/api/atendimentos-openapi.yaml`, e o contrato de sincronização em `docs/api/sync.md`.

Ainda não existe:
- Demais apps do Django.
- Demais models.

## App Android

O aplicativo fica em `android/`, em Kotlin com Jetpack Compose. Tem oito módulos, registrados em `android/settings.gradle.kts`: `:app`, `:feature:acesso`, `:feature:atendimento`, `:feature:notificacoes`, `:feature:relatorio`, `:core:modelo`, `:core:sincronizacao` e `:core:ui`.

A navegação tem uma barra inferior com quatro abas: Início, Atendimentos (Fila para o técnico), Sincronizar e Avisos. A aba Atendimentos abre a lista do perfil. Abrir atendimento não é aba: é o botão +, que aparece nas listas do técnico, do distribuidor e do Netafim Admin para quem tem a permissão `abrir_atendimento` (o cliente tem o botão na própria lista). A tela Sincronizar mostra o estado do último ciclo e tem o botão para sincronizar agora.

A sincronização roda sozinha ao entrar no app ou trocar de conta e quando a conexão com a internet volta, além do botão da tela Sincronizar. Detalhes em [`docs/api/sync.md`](docs/api/sync.md), seção 4.3.

O formulário de abertura começa pelo tipo de venda (com o Nº do projeto, opcional, quando é Projeto), segue pelos campos da origem, cidade, nome da fazenda (só no cliente final), cultura e motivo. Depois do motivo vêm os problemas (em Pós-venda e Digital Farming), a descrição e, por último, o contato, este só quando o cadastro não tem telefone que sirva. Em Pós-venda e Digital Farming os problemas são escolhidos em dois níveis, categoria e subitem, a partir do catálogo guardado no aparelho. Enquanto não há problema para escolher, a seção diz o porquê (carregando, sem problemas cadastrados ou catálogo indisponível) e o envio desses dois motivos fica barrado. Se o catálogo mudar enquanto a pessoa preenche e a seleção deixar de bater com ele, a tela avisa e pede para atualizar a seleção antes de enviar, e a tela de correção da abertura faz o mesmo antes de salvar. Detalhes em [`docs/formulario-solicitacao-atendimento.md`](docs/formulario-solicitacao-atendimento.md), seção 5.

Divergência do Figma, combinada no grupo:

- Figma (página Protótipo): Atendimentos, Sincronização, Notificações e Perfil.
- App: Início, Atendimentos (Fila para o técnico), Sincronizar e Avisos.
- Início fica no lugar de Perfil, porque o perfil abre pelo avatar do Início, onde também ficam os atalhos de administração.
- Abrir atendimento fica no botão +.

Diferenças da tela de abertura registradas neste PR, ainda não combinadas no grupo:

- Altura dos campos: os de uma linha têm 56dp no app e 44 no Figma.
- Alvo de toque dos chips: 48dp, o que deixa um vão visível de 24dp entre linhas (10 no Figma).
- Nº do projeto (BR): opcional no app, mas marcado como obrigatório em Entrega Técnica e Pós-venda no formulário original da Netafim.

Todos os módulos usam Java 21, e o CI também.

O CI roda, dentro de `android/`, `./gradlew testDebugUnitTest`, `./gradlew lintDebug` e `./gradlew assembleDebug`.

Como rodar o app, os módulos e os testes: [`android/README.md`](android/README.md). Contrato e comportamento da sincronização: [`docs/api/sync.md`](docs/api/sync.md).
