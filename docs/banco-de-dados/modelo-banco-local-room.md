# Banco local do aplicativo Android — Room / SQLite

> **Escopo:** documentação do modelo local de persistência do App Netafim, distinguindo o modelo conceitual apresentado no MER/DER da estrutura efetivamente encontrada no código Android.
>
> **Referência da implementação:** a `main` contém a versão 8 do Room (#87). O PR #98 acrescenta a versão 9 em `NetafimDatabase.kt` e no [schema exportado](../../android/app/schemas/com.example.netafim.data.local.NetafimDatabase/9.json).
>
> **Importante:** este documento não substitui o esquema Room exportado nem os contratos da API. Quando houver divergência, o código e o JSON de schema representam a estrutura Room; `docs/api/sync.md` representa o contrato de sincronização vigente.

## 1. Finalidade e princípios

O banco local permite que o aplicativo Android mantenha os dados necessários ao trabalho sem conexão e preserve operações para sincronização posterior. A persistência local é uma cópia operacional por usuário/aparelho, não uma réplica integral do PostgreSQL.

Princípios adotados:

- **Offline-first:** alterações feitas no aparelho são persistidas localmente antes de depender da rede.
- **Identificadores locais:** atendimentos e operações usam UUIDs gerados no aplicativo quando precisam existir antes de chegar ao servidor.
- **Isolamento por usuário:** as tabelas que guardam dados operacionais incluem `usuarioDonoId`; consultas e alterações devem sempre respeitar o proprietário autenticado.
- **Separação de estados:** `statusLocal` representa o estado de sincronização local e não o estado de negócio do atendimento no servidor.
- **Fila durável:** a operação enfileirada conserva seu identificador e payload durante novas tentativas.
- **Aplicação atômica:** o atendimento e sua operação de sincronização são gravados juntos; páginas/resultados recebidos também devem ser aplicados em transações conforme o fluxo de sincronização.
- **Arquivos fora do SQLite:** binários devem permanecer no armazenamento privado do aplicativo; o banco guarda metadados/referências, não o conteúdo binário.

## 2. Estado implementado do Room

O PR #98 declara `NetafimDatabase` na **versão 9**, com `exportSchema = true` e as migrações sequenciais `MIGRATION_1_2` até `MIGRATION_8_9`.

O banco registra estas 14 entidades Room.

| Tabela | Entidade Kotlin | Finalidade |
|---|---|---|
| `ATENDIMENTO_LOCAL` | `AtendimentoEntity` | Cópia local do atendimento, isolada por proprietário. |
| `OPERACAO_SYNC` | `SyncOperationEntity` | Fila de operações destinadas ao PUSH. |
| `CONFLITO_SYNC` | `SyncConflictEntity` | Preserva as cópias local e do servidor quando há conflito. |
| `HISTORICO_LOCAL` | `HistoricoEntity` | Eventos do histórico recebidos do servidor. |
| `EVIDENCIA_SYNC` | `EvidenciaSyncEntity` | Metadados de evidências e estado do upload separado. |
| `RELATORIO_LOCAL` | `RelatorioLocalEntity` | Rascunho, vínculo com o atendimento e controle local. |
| `RELATORIO_ESPECIALISTA_LOCAL` | `RelatorioEspecialistaLocalEntity` | Responsável e profissionais de apoio. |
| `ASSINATURA_LOCAL` | `AssinaturaLocalEntity` | Assinatura vigente por tipo de assinante. |
| `ATENDIMENTO_TIPO_TREINAMENTO_LOCAL` | `AtendimentoTipoTreinamentoLocalEntity` | Seleção única de tipos por atendimento. |
| `RESULTADO_PUSH_APLICADO` | `ResultadoPushAplicadoEntity` | Registro durável dos resultados PUSH já aplicados. |
| `CULTURA_LOCAL` | `CulturaLocalEntity` | Catálogo local de culturas. |
| `DISTRIBUIDOR_LOCAL` | `DistribuidorLocalEntity` | Catálogo local de distribuidores. |
| `CATEGORIA_PROBLEMA_LOCAL` | `CategoriaProblemaLocalEntity` | Catálogo local de categorias de problemas. |
| `SUBCATEGORIA_PROBLEMA_LOCAL` | `SubcategoriaProblemaLocalEntity` | Catálogo local de subcategorias vinculadas a uma categoria. |

A lista acima é a estrutura efetivamente declarada em `@Database(entities = [...])` e no schema Room versão 9. Não corresponde literalmente às nove tabelas conceituais do Anexo A.6 do MER/DER.

### 2.1 ATENDIMENTO_LOCAL

Entidade `AtendimentoEntity`, com chave primária composta por `usuarioDonoId` e `idAtendimento`.

| Campo | Tipo SQLite | Chave / nulabilidade | Significado |
|---|---|---|---|
| `usuarioDonoId` | INTEGER | PK, NOT NULL | Proprietário da cópia local. |
| `idAtendimento` | TEXT | PK, NOT NULL | UUID do atendimento. |
| `numeroProtocolo` | TEXT | NULL | Protocolo atribuído pelo servidor; pode estar ausente antes da sincronização. |
| `dadosJson` | TEXT | NOT NULL | Dados serializados do atendimento. |
| `origemRegistro` | TEXT | NOT NULL | Indica se o registro foi criado localmente ou recebido do servidor. |
| `statusLocal` | TEXT | NOT NULL | Estado da sincronização local. |
| `versaoBase` | INTEGER | NOT NULL | Última versão conhecida; atendimento novo inicia em zero. |
| `syncSeqServidor` | INTEGER | NULL | `sync_seq` do atendimento recebido do servidor. |
| `dataCriacaoLocal` | INTEGER | NOT NULL | Timestamp em milissegundos da criação no dispositivo. |

`dadosJson` mantém os dados do atendimento serializados. O contrato de PULL especifica que o conteúdo recebido corresponde ao detalhe de atendimento, incluindo culturas, problemas e histórico quando presentes. `syncSeqServidor` é a sequência do registro; não é o cursor global persistido pelo coordenador.

Na abertura local, o snapshot inclui os campos do payload e os dados locais do registro, como estado de negócio inicial, protocolo nulo, solicitante e histórico vazio. `id_solicitante` recebe o mesmo `usuarioDonoId` usado para a chave do atendimento. O payload mantém `origem`, `motivo`, contato, tipo de venda, culturas, dados condicionais da origem, `data_abertura`, descrição e problemas. `numero_projeto_br` só é enviado para venda do tipo projeto; `descricao_problema` ou `necessidade` depende do motivo. Cada problema contém `id_categoria` e, quando aplicável, `id_subcategoria`. A abertura e sua operação são gravadas na mesma transação Room.

### 2.2 OPERACAO_SYNC

Entidade `SyncOperationEntity`. A chave primária é `idOperacao` (UUID); a tabela possui índices para `(usuarioDonoId, estado)` e `(usuarioDonoId, id)`.

| Campo | Tipo SQLite | Chave / nulabilidade | Significado |
|---|---|---|---|
| `idOperacao` | TEXT | PK, NOT NULL | Identificador estável da operação. Deve ser reutilizado em retries. |
| `usuarioDonoId` | INTEGER | NOT NULL | Proprietário da operação. |
| `entidade` | TEXT | NOT NULL | Entidade relacionada, por exemplo atendimento. |
| `id` | TEXT | NOT NULL | UUID do registro relacionado. |
| `tipo` | TEXT | NOT NULL | Tipo da operação, como criar ou atualizar. |
| `versaoBase` | INTEGER | NULL | Versão conhecida ao preparar a alteração; nula em criação. |
| `campos` | TEXT | NOT NULL | Payload serializado da operação. |
| `feitoEm` | TEXT | NOT NULL | Data/hora ISO 8601 da ação. |
| `tentativas` | INTEGER | NOT NULL | Contador de tentativas. |
| `estado` | TEXT | NOT NULL | Estado atual na fila. |
| `idAtendimento` | TEXT | NULL | Atendimento relacionado, usado para dependências. |
| `codigoErro` | TEXT | NULL | Código do último erro. |
| `mensagemErro` | TEXT | NULL | Mensagem do último erro. |
| `detalhesErroJson` | TEXT | NULL | Detalhes adicionais do erro em JSON. |
| `httpStatus` | INTEGER | NULL | Status HTTP associado ao último erro. |
| `dataUltimoErro` | INTEGER | NULL | Momento do último erro, em timestamp. |

O campo `idOperacao` já existe na implementação Room. Portanto, ele não deve ser descrito como mera possibilidade futura do modelo local. Isso não significa, entretanto, que o servidor já faça deduplicação durável por esse identificador: `docs/api/sync.md` registra que a migração 020/tabela `sync_operacao` ainda não foi aplicada e que a resposta `operacao_reutilizada` não está implementada no estado ali documentado.

### 2.3 CONFLITO_SYNC

Entidade `SyncConflictEntity`, com chave primária `idConflito` e índices por proprietário/atendimento e proprietário/data.

| Campo | Tipo SQLite | Chave / nulabilidade | Significado |
|---|---|---|---|
| `idConflito` | TEXT | PK, NOT NULL | Identificador do conflito. |
| `usuarioDonoId` | INTEGER | NOT NULL | Proprietário do conflito. |
| `idAtendimento` | TEXT | NOT NULL | Atendimento envolvido. |
| `registroLocalJson` | TEXT | NOT NULL | Cópia local preservada. |
| `registroServidorJson` | TEXT | NOT NULL | Cópia recebida do servidor. |
| `versaoLocal` | INTEGER | NOT NULL | Versão local no momento do conflito. |
| `versaoServidor` | INTEGER | NOT NULL | Versão recebida do servidor. |
| `dataIdentificacao` | INTEGER | NOT NULL | Momento em que o conflito foi identificado. |

A estrutura preserva os dois lados para permitir tratamento sem perda silenciosa da alteração local. O modelo não deve presumir resolução administrativa automática: seguir a política descrita no contrato e no código vigente.

### 2.4 HISTORICO_LOCAL

Entidade `HistoricoEntity`, com chave primária composta por `usuarioDonoId` e `idHistorico`, e índices para proprietário/atendimento e proprietário/data.

| Campo | Tipo SQLite | Chave / nulabilidade | Significado |
|---|---|---|---|
| `usuarioDonoId` | INTEGER | PK, NOT NULL | Proprietário local. |
| `idHistorico` | INTEGER | PK, NOT NULL | Identificador estável do evento no servidor. |
| `idAtendimento` | TEXT | NOT NULL | Atendimento ao qual o evento pertence. |
| `tipoEvento` | TEXT | NOT NULL | Tipo do evento. |
| `origemEvento` | TEXT | NOT NULL | Origem do evento. |
| `valorAnterior` | TEXT | NULL | Valor anterior, quando aplicável. |
| `valorNovo` | TEXT | NOT NULL | Novo valor registrado. |
| `dataEvento` | TEXT | NOT NULL | Data/hora ISO 8601. |

O identificador estável permite deduplicar os eventos quando o servidor devolve novamente o histórico completo do atendimento.

### 2.5 EVIDENCIA_SYNC

Entidade `EvidenciaSyncEntity`, com chave primária composta por `usuarioDonoId` e `idEvidencia`. Possui índice para proprietário/atendimento e índice único para proprietário/`idOperacaoRegistro`.

| Campo | Tipo SQLite | Chave / nulabilidade | Significado |
|---|---|---|---|
| `usuarioDonoId` | INTEGER | PK, NOT NULL | Proprietário local. |
| `idAtendimento` | TEXT | PK, NOT NULL | Atendimento relacionado. |
| `idEvidencia` | TEXT | PK, NOT NULL | Identificador da evidência. |
| `idOperacaoRegistro` | TEXT | NOT NULL | Operação de registro dos metadados da evidência. |
| `metadadosJson` | TEXT | NOT NULL | Metadados serializados. |
| `registroConfirmadoNoServidor` | INTEGER | NOT NULL | Indica se o registro de metadados foi confirmado pelo servidor. |
| `registroServidorJson` | TEXT | NULL | Representação do registro confirmado pelo servidor. |
| `statusUpload` | TEXT | NOT NULL | Estado do envio do arquivo binário. |
| `tentativasUpload` | INTEGER | NOT NULL | Quantidade de tentativas de upload. |
| `caminhoLocal` | TEXT | NULL | Referência ao arquivo usado pelo rascunho. |

A versão 9 acrescenta `caminhoLocal` com valor inicial nulo nas linhas antigas. O relatório salva os IDs em `dadosJson` e recupera o caminho por ID e proprietário. A tabela admite registros antigos sem atendimento local.

### 2.6 RESULTADO_PUSH_APLICADO

Entidade `ResultadoPushAplicadoEntity`. A tabela mantém registro durável dos resultados já aplicados, independente da remoção de operações concluídas da fila.

A estrutura exportada versão 9 contém `usuarioDonoId`, `idOperacao`, `idAtendimento`, `tipoResultado`, `fingerprint` e `aplicadoEm`. A chave primária é composta por proprietário e identificador da operação; há índice por proprietário/atendimento.

### 2.7 CULTURA_LOCAL e DISTRIBUIDOR_LOCAL

Catálogos atualmente declarados no Room:

- `CULTURA_LOCAL`: `id` (INTEGER, PK) e `nome` (TEXT, NOT NULL).
- `DISTRIBUIDOR_LOCAL`: `id` (INTEGER, PK), `nome` (TEXT, NOT NULL) e `ativo` (INTEGER, NOT NULL).

Essas tabelas foram introduzidas pela migração 6→7. As categorias e subcategorias de problemas são adicionadas na migração 7→8 e estão presentes no schema versão 9. Não há uma tabela genérica `CATALOGO_LOCAL` no Room atual.

### 2.8 CATEGORIA_PROBLEMA_LOCAL e SUBCATEGORIA_PROBLEMA_LOCAL

As duas entidades foram adicionadas na migração 7→8 para disponibilizar offline o catálogo de problemas.

**`CATEGORIA_PROBLEMA_LOCAL`** (`CategoriaProblemaLocalEntity`):

| Campo | Tipo SQLite | Chave / nulabilidade | Significado |
|---|---|---|---|
| `id` | INTEGER | PK, NOT NULL | Identificador da categoria. |
| `nome` | TEXT | NOT NULL | Nome da categoria. |
| `aplicavelA` | TEXT | NOT NULL | Indica a qual contexto/tipo a categoria se aplica. |
| `ordem` | INTEGER | NOT NULL | Ordem de exibição. |

Possui índice não único em (`aplicavelA`, `ordem`).

**`SUBCATEGORIA_PROBLEMA_LOCAL`** (`SubcategoriaProblemaLocalEntity`):

| Campo | Tipo SQLite | Chave / nulabilidade | Significado |
|---|---|---|---|
| `id` | INTEGER | PK composta, NOT NULL | Identificador da subcategoria dentro da categoria. |
| `categoriaId` | INTEGER | PK composta e FK, NOT NULL | Categoria à qual a subcategoria pertence. |
| `descricao` | TEXT | NOT NULL | Descrição da subcategoria. |
| `ordem` | INTEGER | NOT NULL | Ordem de exibição dentro da categoria. |

A chave primária é composta por (`categoriaId`, `id`). A foreign key referencia `CATEGORIA_PROBLEMA_LOCAL(id)` com `ON DELETE CASCADE`; portanto, a exclusão de uma categoria remove suas subcategorias. Há índice não único em (`categoriaId`, `ordem`).


### 2.9 Relatórios, especialistas, assinaturas e treinamento

| Tabela | Chave e vínculo |
|---|---|
| `RELATORIO_LOCAL` | Chave `(usuarioDonoId, idRelatorio)` e índice único `(usuarioDonoId, idAtendimento)`. |
| `RELATORIO_ESPECIALISTA_LOCAL` | Chave `(usuarioDonoId, idRelatorio, idEspecialista)` e índice por proprietário e relatório. |
| `ASSINATURA_LOCAL` | Chave `(usuarioDonoId, idAssinatura)` e índice único `(usuarioDonoId, idAtendimento, tipoAssinante)`. |
| `ATENDIMENTO_TIPO_TREINAMENTO_LOCAL` | Chave `(usuarioDonoId, idAtendimento, idTipoTreinamento)`. |

As três tabelas vinculadas ao atendimento usam a chave composta de `ATENDIMENTO_LOCAL`. Especialistas referenciam `RELATORIO_LOCAL`. As chaves estrangeiras exigem remover os dependentes antes do registro principal.

`RelatorioRepositorioImpl` grava respostas de resolução, confirmação dos tipos e IDs de evidências em `dadosJson`. Identidade, estados, versão base, sequência do servidor e datas locais têm colunas próprias. O protocolo e a data de conclusão vêm do atendimento quando disponíveis. A resolução mantém suas respostas separadas da abertura.

O formulário usa os IDs ativos da tabela de associações. A abertura pode fornecer a seleção inicial antes do primeiro rascunho. Desmarcar mantém a linha inativa e remarcar reativa a mesma chave. O catálogo oficial do #92 usa JSON privado e fornece as opções. `tipos_treinamento_confirmados` registra a confirmação do especialista, inclusive quando ele removeu todos os tipos.

O mesmo commit local grava relatório, especialistas, associações, referências de evidências e assinaturas. A tela precisa conhecer o UUID e a revisão local para alterar um registro existente. Uma leitura malsucedida bloqueia a substituição. Os PNGs substituídos só são removidos após o commit e a conferência de referências.

O Anexo A.6 do MER/DER prevê `especialistas_json`, `EVIDENCIA_LOCAL` e uma assinatura com versão e hash. O Room 9 usa a tabela de especialistas e reaproveita `EVIDENCIA_SYNC`. A versão assinada e o hash do conteúdo são calculados pelo servidor. O dispositivo conserva a captura atual e o servidor mantém o histórico por versão.

## 3. Relacionamentos e integridade

Os vínculos entre as tabelas são em parte lógicos e controlados pelos DAOs/repositórios. Não se deve presumir a existência de foreign keys SQLite onde o schema não as declara.

| Relação | Implementação / observação |
|---|---|
| Atendimento → operação | `idAtendimento` relaciona a operação ao atendimento para ordenação/dependências; referência lógica. |
| Atendimento → conflito | `idAtendimento` identifica o registro envolvido; consultas também filtram pelo proprietário. |
| Atendimento → histórico | `idAtendimento` agrupa os eventos locais; identificação/deduplicação usa `idHistorico` e proprietário. |
| Atendimento → evidência | `idAtendimento` relaciona os metadados ao atendimento; vínculo lógico. |
| Snapshot de abertura → problema | IDs de categoria/subcategoria são serializados no JSON do atendimento e no payload da operação; o repositório os valida contra o catálogo local na transação de abertura. Não há foreign key entre essas tabelas. |
| Operação → operação | Dependências são coordenadas pela aplicação; não há `id_pai_outbox` na entidade Room atual. |
| Categoria → subcategoria | Relação física por foreign key `SUBCATEGORIA_PROBLEMA_LOCAL.categoriaId` → `CATEGORIA_PROBLEMA_LOCAL.id`, com exclusão em cascata. |
| Usuário → dados locais | `usuarioDonoId` participa das chaves/índices e deve integrar os filtros das consultas. |

O isolamento por usuário é requisito de integridade e privacidade. Uma consulta por identificador de atendimento não deve omitir o filtro do proprietário quando a operação envolver dados locais pertencentes a uma conta.

## 4. Estados e sincronização

### 4.1 Estado local versus estado de negócio

`statusLocal` descreve o ciclo de sincronização no dispositivo (por exemplo, sincronizado, pendente de envio, conflito ou erro). O estado de negócio recebido da API permanece dentro dos dados do atendimento (`dadosJson`) e obedece à máquina de estados do backend.

Não substituir o estado de negócio por estado da fila, nem usar um resultado de PUSH como autorização para avançar o atendimento além do que a API confirmou.

### 4.2 PUSH

O contrato vigente em `docs/api/sync.md` descreve `POST /api/v1/sync/push`, com lotes de 1 a 50 operações. Cada item contém `id_operacao`, `entidade`, `tipo`, `id_atendimento`, `versao_esperada` quando aplicável e `payload`.

O aplicativo deve conservar o mesmo `id_operacao` em reenvios, processar os resultados individualmente e aplicar atualizações locais em transações. `OPERACAO_SYNC` mantém a fila; `RESULTADO_PUSH_APLICADO` permite reconhecer resultados que já foram aplicados localmente.

Na abertura, o repositório valida culturas, motivo, categorias e subcategorias dentro da mesma transação que grava o snapshot e a operação. Uma tentativa de retry reutiliza o UUID e o payload persistidos. `data_abertura` é serializada de `Instant` com `toString()` no snapshot e no payload, em UTC. O contrato exige preservar o instante; não exige reter o offset informado pelo aparelho.

Para uma operação antiga de criação cujo payload não contenha `data_abertura`, `SyncOperationRepository` consulta o snapshot pelo usuário proprietário e pelo ID do atendimento. Quando encontra uma data ISO 8601 válida com fuso, acrescenta-a apenas ao payload preparado para envio; novas tentativas recuperam o mesmo valor do snapshot sem reescrever a operação armazenada. Se não for possível recuperá-la, a operação recebe o diagnóstico local `data_abertura_indisponivel`, sai da fila automática e o atendimento passa a `erro` na mesma transação. `dataCriacaoLocal` registra a criação local do registro e nunca substitui a data de abertura. Registros antigos sem data no payload e no snapshot não podem ser recuperados automaticamente.

**Limite servidor documentado:** o contrato consultado informa que `id_operacao` é atualmente devolvido para correlação, mas a deduplicação durável no backend depende da migração 020/tabela `sync_operacao`, ainda não aplicada no estado registrado. Não confundir persistência local do UUID com idempotência já garantida pelo servidor.

### 4.3 PULL e cursor

O contrato vigente descreve `GET /api/v1/sync/pull?desde=<sync_seq>&limite=<n>`. O servidor devolve itens paginados, cursor, indicador `tem_mais` e tombstones para registros excluídos logicamente.

`syncSeqServidor` em `ATENDIMENTO_LOCAL` pertence a cada atendimento. O cursor de progresso do PULL é mantido pelo mecanismo local de estado do coordenador (DataStore, conforme a documentação técnica), e não deve ser confundido com esse campo.

A aplicação local precisa ser idempotente, não sobrescrever alterações locais ainda pendentes e só avançar o cursor depois que a página tiver sido aplicada com sucesso. O contrato `docs/api/sync.md` registra uma limitação de ordenação do `sync_seq`, a mitigação por sobreposição de 1.000 posições e a necessidade de resincronização completa para recuperação; a trava consultiva proposta no backend ainda não está implementada no estado descrito ali.

### 4.4 Evidências

O registro dos metadados da evidência e o upload do binário são etapas distintas. A tabela `EVIDENCIA_SYNC` controla a confirmação do registro no servidor e o estado/tentativas do upload. Os arquivos são mantidos no armazenamento privado do aplicativo.

O [contrato de relatórios](../api/relatorios-openapi.yaml) define rotas próprias para metadados e bytes. A cópia definitiva, a verificação de SHA-256, o envio e a política de retenção pertencem à próxima entrega de evidências.

## 5. Migrações e versionamento

A versão Room conferida é **9**. As migrações implementadas são:

| Migração | Alteração principal |
|---|---|
| 1 → 2 | Cria `OPERACAO_SYNC` e `CONFLITO_SYNC`. |
| 2 → 3 | Cria `HISTORICO_LOCAL`. |
| 3 → 4 | Associa operações ao atendimento e cria `EVIDENCIA_SYNC`. |
| 4 → 5 | Acrescenta diagnóstico de erros à fila. |
| 5 → 6 | Cria `RESULTADO_PUSH_APLICADO`. |
| 6 → 7 | Cria `CULTURA_LOCAL` e `DISTRIBUIDOR_LOCAL`. |
| 7 → 8 | Cria `CATEGORIA_PROBLEMA_LOCAL` e `SUBCATEGORIA_PROBLEMA_LOCAL`, seus índices e a chave estrangeira; também classifica operações antigas de criação de atendimento incompatíveis com o contrato atual. |
| 8 → 9 | Adiciona `caminhoLocal` a `EVIDENCIA_SYNC` e as quatro tabelas do relatório, com índices e chaves estrangeiras. |

Na parte de classificação de operações, a migração consulta registros de `OPERACAO_SYNC` com `entidade = 'atendimento'`, `tipo = 'criar'` e estado `PENDENTE` ou `EM_PROCESSAMENTO`. Ela interpreta `campos` como JSON e verifica os requisitos associados ao campo `motivo`:

- `pos_venda`, `digital_farming` e `duvidas`: exigem `descricao_problema` preenchida;
- `entrega_tecnica` e `treinamento`: exigem `necessidade` preenchida;
- `pos_venda` e `digital_farming`: exigem também ao menos um item em `problemas`.

Quando encontra incompatibilidade, a operação é marcada como `ERRO`, com `codigoErro = abertura_incompativel`, mensagem e detalhes em JSON. São verificadas a validade do JSON, a correspondência do `id_atendimento`, o motivo, os campos condicionais e a estrutura da lista de problemas (limite, IDs positivos e ausência de duplicatas). A atualização não recria a operação nem altera seu UUID, proprietário, payload, contador de tentativas ou associação ao atendimento; payload malformado também é classificado e preservado. Depois da abertura do banco, o callback `RECUPERAR_OPERACOES_EM_PROCESSAMENTO` converte para `PENDENTE` somente as operações que continuaram em processamento.

O fluxo de correção só reativa uma operação `ERRO` com esse código e diagnóstico composto por campos corrigíveis para o motivo. A correção atualiza atendimento e payload da operação na mesma transação, mantendo seu UUID e `data_abertura`; um payload estruturalmente inválido ou com identificador/motivo incompatível não é reconstruído automaticamente.


## 6. Integrações pendentes

- **Abertura, detalhe e PULL de treinamento:** falta transportar o conjunto completo de tipos e aplicar as associações na mesma transação da página. A seleção local pode existir sem relatório. O contrato de atendimento ainda precisa fornecer esses dados.
- **Relatórios:** o salvamento local preserva o rascunho. O envio, a confirmação da finalização e a resolução de conflitos remotos dependem da integração HTTP.
- **Arquivos:** as referências permitem reabrir o rascunho. O controle de registro, upload, retomada e limpeza definitiva depende da próxima entrega.
- **Clientes e propriedades:** o MER/DER conceitual inclui essas tabelas. Os catálogos do Room são culturas, distribuidores, categorias e subcategorias de problemas.
- **Cursor:** o DataStore mantém o cursor por usuário. O coordenador avança após o commit da página.

## 7. Segurança e cuidados de implementação

1. Nunca persistir senha, access token, refresh token ou segredo em texto claro no banco local.
2. Filtrar operações de leitura, atualização e exclusão pelo proprietário (`usuarioDonoId`).
3. Manter os binários em armazenamento privado do aplicativo e validar a existência/integridade do arquivo antes do upload.
4. Preservar UUID de atendimento e `idOperacao` durante retries; não gerar novo identificador para a mesma ação.
5. Não sobrescrever atendimento com alterações recebidas do PULL enquanto houver alteração local pendente; aplicar o tratamento de conflito definido pelo contrato.
6. Aplicar uma página de PULL integralmente antes de avançar o cursor.
7. Tratar tombstones para refletir exclusões lógicas sem confundi-las com registros ausentes por falta de permissão.
8. Atualizar o schema exportado e escrever testes de migração sempre que a estrutura Room mudar.
9. Não documentar tabelas conceituais do MER/DER como se fossem tabelas implementadas.

## 8. Referências e fontes de verdade

- `MER e DER.pdf`: seção “Banco local do aplicativo Android (offline)” (página 16) e Anexo A.6 (páginas 45–47). Fonte do modelo conceitual de nove tabelas.
- `android/app/src/main/java/com/example/netafim/data/local/NetafimDatabase.kt`: declaração das entidades, versão Room e migrações.
- `android/app/schemas/com.example.netafim.data.local.NetafimDatabase/9.json`: esquema Room exportado da versão 9.
- `android/app/src/main/java/com/example/netafim/data/local/AtendimentoEntity.kt`.
- `android/app/src/main/java/com/example/netafim/data/local/HistoricoEntity.kt` e `EvidenciaSyncEntity.kt`.
- `android/app/src/main/java/com/example/netafim/data/sync/SyncOperationEntity.kt` e `SyncConflictEntity.kt`.
- `docs/api/sync.md`: contrato atual das rotas PUSH/PULL e limitações conhecidas do backend.
- Plano da Pessoa 4: auditoria e etapas de abertura offline, relatórios, assinaturas e evidências.

> **Regra de manutenção:** ao alterar este documento, conferir primeiro as entidades e o schema exportado na branch que está sendo documentada. Registrar separadamente (1) modelo conceitual, (2) implementação comprovada e (3) proposta/pendência, com data ou referência da fonte.
