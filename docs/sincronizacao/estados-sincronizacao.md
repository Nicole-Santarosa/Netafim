# Estados de sincronização

> **Escopo:** estados locais do aplicativo Android/Room e estados das operações da fila.  
> **Referência de implementação:** Room 8 na `main` e alterações do PR #98 para o Room 9.
>
> **Última revisão documental:** 27/12/2026.
>
> Este documento descreve os estados que já possuem representação no código Android. Ele não define nem substitui a máquina de estados de negócio do atendimento, controlada pelo backend e pelo banco central.

## 1. Objetivo

Documentar os estados usados pela persistência local para indicar a relação entre um atendimento e a cópia confirmada pelo servidor, além dos estados independentes das operações que aguardam processamento na fila de sincronização.

A distinção é importante porque um atendimento pode estar, por exemplo, `aberto` do ponto de vista do negócio e `pendente_envio` do ponto de vista local. Da mesma forma, uma operação pode estar `rejeitado` sem que isso crie um novo estado de negócio para o atendimento.

## 2. Três dimensões distintas

O aplicativo deve manter separados:

1. **Estado de negócio:** situação funcional do atendimento, definida pelas regras do servidor (por exemplo, `aberto`, `destinado` e demais estados aceitos pela máquina de estados).
2. **Estado local do atendimento (`statusLocal`):** indica se a cópia local está sincronizada, pendente, em conflito ou com erro.
3. **Estado da operação (`OPERACAO_SYNC.estado`):** indica a situação de uma unidade de trabalho na fila local de PUSH.

Falhas de comunicação do ciclo de sincronização também não são estados do atendimento. Uma falha de transporte significa que a chamada não produziu uma resposta aplicável; em regra, a fila e o cursor devem ser preservados para nova tentativa.

## 3. Estados locais do atendimento

Os valores abaixo estão definidos em `android/app/src/main/java/com/example/netafim/data/local/SyncStatus.kt`:

| Valor | Significado | Tratamento esperado |
|---|---|---|
| `sincronizado` | A cópia local foi confirmada/alinhada com uma representação recebida do servidor. | Pode ser atualizada por resposta válida do PUSH ou por PULL, respeitando versão/sequência e as regras para dados pendentes. |
| `pendente_envio` | Existe criação ou alteração local ainda não confirmada pelo servidor. | Deve ser preservada localmente e processada pela fila; não pode ser sobrescrita pelo PULL. |
| `conflito` | Há divergência entre a versão local pretendida e a versão atual do servidor. | Preservar a intenção local e a cópia do servidor separadamente para revisão/reconciliação. |
| `erro` | Uma operação foi rejeitada ou exige intervenção antes de novo envio. | Exibir diagnóstico e permitir correção ou descarte; não repetir automaticamente a mesma operação rejeitada. |

Os valores são constantes de string em `SyncStatus`; não são enumerações Kotlin. A semântica de apresentação e recuperação deve continuar alinhada com os repositórios e com o contrato da API.

Na classificação de uma abertura antiga incompatível, a migration altera o estado da operação para `erro`, mas preserva o atendimento, seu `statusLocal` e o payload. A abertura não é enviada automaticamente; a correção permitida reativa a mesma operação após atualizar seus campos corrigíveis.

## 4. Origem do registro

O mesmo arquivo define `OrigemRegistro`, com estes valores:

| Valor | Significado |
|---|---|
| `local` | Atendimento criado diretamente no dispositivo. |
| `servidor` | Atendimento recebido do servidor por sincronização. |

A origem não indica se o registro está sincronizado. Um registro `local` pode passar de `pendente_envio` para `sincronizado` após a confirmação do servidor.

## 5. Campos de sincronização do atendimento

A entidade `AtendimentoEntity`, em `android/app/src/main/java/com/example/netafim/data/local/AtendimentoEntity.kt`, persiste:

| Campo | Finalidade |
|---|---|
| `usuarioDonoId` | Identifica o usuário proprietário da cópia local. Faz parte da chave primária composta com `idAtendimento`. |
| `idAtendimento` | UUID que identifica o atendimento. |
| `numeroProtocolo` | Protocolo atribuído pelo servidor; pode ser nulo enquanto o registro ainda não foi confirmado. |
| `dadosJson` | Dados do atendimento serializados em JSON. |
| `origemRegistro` | Origem local ou servidor. |
| `statusLocal` | Um dos estados locais descritos na seção 3. |
| `versaoBase` | Última versão do servidor conhecida pelo aplicativo; a entidade inicializa o campo em `0`. |
| `syncSeqServidor` | Sequência de sincronização do registro individual recebida do servidor; pode ser nula antes da confirmação. |
| `dataCriacaoLocal` | Instante de criação local, armazenado como timestamp em milissegundos. |

### Cursor global do PULL

O cursor global da paginação não é `syncSeqServidor`. O cursor representa o progresso do ciclo de PULL e deve ser armazenado separadamente (o desenho técnico do projeto prevê DataStore). `syncSeqServidor` pertence a cada atendimento.

## 6. Estados da fila de operações

A fila local está representada por `SyncOperationEntity`, na tabela Room `OPERACAO_SYNC`. Os valores documentados no código `SyncOperationStatus.kt` são:

| Valor | Significado | Tratamento esperado |
|---|---|---|
| `pendente` | Operação registrada localmente e aguardando envio. | Elegível para processamento/envio. |
| `em_processamento` | Operação em preparação ou processamento para envio. | Evitar processamento concorrente indevido. A volta para `pendente` acontece por dois caminhos distintos: (a) o coordenador do ciclo devolve para `pendente`, somando uma tentativa, as operações que ele marcou e ainda não resolveu quando há falha de transporte, cancelamento do ciclo, falha local ao aplicar um resultado ou exceção inesperada; a operação cuja marcação em processamento falhou nunca saiu de `pendente` e por isso não é devolvida; (b) ao abrir o banco, o callback `RECUPERAR_OPERACOES_EM_PROCESSAMENTO` (`NetafimDatabase`) volta para `pendente` toda operação que ficou em `em_processamento`, por exemplo quando o aplicativo foi encerrado no meio do ciclo. Esse callback altera só o estado e preserva UUID, payload e `tentativas`, sem somar tentativa. |
| `conflito` | O servidor identificou divergência de versão. | Preservar a operação e encaminhá-la ao tratamento de conflito. |
| `rejeitado` | O servidor recusou a operação por regra de negócio ou validação. | Não reenviar automaticamente sem correção ou descarte. |
| `erro` | Falha terminal local, resultado desconhecido ou abertura antiga classificada como incompatível. | Preservar a operação e o diagnóstico; não enviar automaticamente. Também inclui `data_abertura_indisponivel` quando uma abertura antiga não tem data recuperável no payload nem no snapshot. |

**Importante:** `rejeitado` e `erro` são estados da operação (`SyncOperationStatus.REJEITADA` e `SyncOperationStatus.ERRO`); `erro` também existe em `SyncStatus` para o atendimento. A classificação local `abertura_incompativel` altera a operação e não muda o `statusLocal` do atendimento. Uma rejeição do PUSH segue o fluxo próprio de atualização dos dois estados.

Quando não é possível recuperar `data_abertura` de uma operação antiga, a classificação local `data_abertura_indisponivel` marca a operação e o atendimento como `erro` na mesma transação.

A entidade de operação contém `idOperacao`, `usuarioDonoId`, `entidade`, `id`, `tipo`, `versaoBase`, `campos` (JSON), `feitoEm`, `tentativas`, `estado` e os campos de diagnóstico `codigoErro`, `mensagemErro`, `detalhesErroJson`, `httpStatus` e `dataUltimoErro`. O identificador da operação deve permanecer estável durante os reenvios da mesma operação lógica.

Na abertura atual, `data_abertura` vem de `Instant` e é gravada no snapshot local e no payload em UTC. O retry reutiliza o payload persistido e, portanto, o mesmo instante. O contrato exige preservar o instante e não exige preservar o offset informado pelo aparelho. Para uma operação antiga sem a chave no payload, a fila recupera uma data ISO 8601 válida do snapshot do mesmo atendimento e proprietário e a inclui apenas no payload de envio. Se não houver data recuperável, marca a operação `ERRO` com `data_abertura_indisponivel`, sem usar `dataCriacaoLocal` ou o horário de sincronização.

O repositório `SyncOperationRepository` oferece operações para inserir, consultar por usuário/estado, atualizar estado, incrementar tentativas, remover após confirmação persistida e contar operações. A remoção só deve ocorrer depois de o resultado definitivo ter sido aplicado de forma persistente no banco local.

## 7. Persistência dos conflitos

A tabela Room `CONFLITO_SYNC`, representada por `SyncConflictEntity`, mantém uma cópia do conflito por usuário e atendimento. Ela armazena:

- `idConflito`;
- `usuarioDonoId`;
- `idAtendimento`;
- `registroLocalJson`;
- `registroServidorJson`;
- `versaoLocal`;
- `versaoServidor`;
- `dataIdentificacao`.

Assim, a cópia local e a cópia do servidor podem ser preservadas separadamente. O `SyncConflictRepository` permite registrar, consultar e remover conflitos por identificador ou atendimento.

A existência dessas estruturas locais não significa que exista uma interface administrativa para resolver conflitos no servidor. A resolução administrativa, suas rotas e sua política permanecem sujeitas ao contrato e às decisões documentadas pela equipe.

## 8. Transições operacionais

As situações abaixo descrevem o comportamento esperado a partir dos estados e contratos disponíveis. Não constituem, por si só, uma enumeração exaustiva de transições implementadas.

| Evento | Estado do atendimento | Estado da operação |
|---|---|---|
| Atendimento criado/alterado localmente e operação enfileirada | `pendente_envio` | `pendente` |
| Operação selecionada para execução | Permanece conforme a operação local | `em_processamento` |
| PUSH confirma a operação (`criado` ou `atualizado`) | `sincronizado`, após persistir o registro retornado | Operação removida da fila na mesma transação que grava o registro |
| PUSH devolve `duplicado` com `comparacao: igual` (reenvio da mesma criação, sucesso idempotente) | `sincronizado`, após persistir o registro retornado | Operação removida da fila na mesma transação que grava o registro |
| PUSH devolve `duplicado` com `comparacao: diferente` (mesmo id com dados diferentes) | `conflito`, com o registro do servidor guardado em `CONFLITO_SYNC` | `conflito` |
| PUSH devolve `conflito_de_versao` | `conflito`, com o registro do servidor guardado em `CONFLITO_SYNC` | `conflito` |
| PUSH devolve `rejeitado` por validação, permissão, inexistência ou regra de negócio | `erro`, com os dados locais preservados | `rejeitado` na maioria dos casos (400, 403, 404 e 422), guardando código, mensagem, campos e status HTTP. Fica `erro` nos três casos que `registrarErroPush` trata assim: `rejeitado` 409 `duplicado` sem registro visível, `operacao_reutilizada` e resultado desconhecido |
| Resposta obsoleta (`RespostaObsoleta`): ainda não há resultado gravado para a operação e ela não existe mais na fila ou já não está em `em_processamento` | Não muda | Não muda: o resultado é descartado sem alterar nada no aparelho, e o coordenador segue o ciclo com as demais operações do lote |
| Migration identifica uma abertura pendente/em processamento incompatível | O registro e o `statusLocal` são preservados | `erro`, `codigoErro = abertura_incompativel`; não reenvia até correção |
| Correção aceita para uma abertura incompatível | `pendente_envio` | A mesma operação e UUID voltam a `pendente`, com os campos corrigidos e a `data_abertura` original |
| Abertura antiga sem data no payload e sem data válida no snapshot | Registro e data de criação local permanecem intactos; `statusLocal = erro` | `erro`, `codigoErro = data_abertura_indisponivel`; não envia nem inventa data |
| Falha de rede, timeout ou erro de servidor sem resposta aplicável | Preservar os dados e o estado pendente | Manter a operação para retry, com o mesmo `idOperacao` |
| PULL recebe atualização válida para registro sem alteração local pendente | Atualizar a cópia se a versão/sequência recebida for mais nova; estado `sincronizado` | Não se aplica |
| PULL recebe item de exclusão lógica (`removido = true`) | Aplicar o tombstone conforme política de persistência local | Não se aplica |

A aplicação de resposta do PUSH, atualização do atendimento, tratamento de conflito e remoção da operação deve respeitar as transações locais previstas para evitar que a fila seja apagada antes de o resultado estar persistido.

## 9. Regras para o PULL

- Aplicar os dados recebidos de forma idempotente.
- Não substituir um atendimento com `statusLocal = pendente_envio`.
- Comparar versão/sequência recebida com os valores locais antes de substituir uma cópia existente.
- Deduplicar eventos do histórico pelo identificador estável do evento (`id_historico`/identificador mapeado no modelo local).
- Tratar `removido = true` como tombstone, não como um registro comum.
- Manter o cursor global separado dos campos por atendimento.
- Avançar o cursor somente depois de a página correspondente ter sido aplicada com sucesso, conforme o coordenador e o contrato de sincronização.

O contrato de API registra um risco de ordenação do cursor: `sync_seq` é atribuído na escrita e não representa necessariamente a ordem de commit. A sobreposição de cursor é uma mitigação descrita no contrato, mas não deve ser tratada como garantia absoluta de entrega. A alternativa de trava/marca-d'água no servidor deve ser considerada apenas conforme o estado de decisão e implementação registrado na documentação de sincronização e técnica.

## 10. Falhas de transporte e tentativas

Falha de transporte não equivale a `rejeitado`:

- **Sem comunicação / timeout / erro 5xx:** não há resposta de operação que possa ser aplicada; preservar fila e cursor e tentar novamente conforme a política de retry.
- **Sessão inválida (401 após tentativa de renovação):** interromper o ciclo e solicitar autenticação novamente; não descartar operações pendentes.
- **Pedido PULL inválido (400):** corrigir os parâmetros antes de repetir; reenviar o mesmo pedido inválido não resolve.
- **Lote PUSH inválido:** a requisição inteira foi recusada antes do processamento das operações; corrigir a montagem do lote. Não marcar todas as operações como aplicadas nem removê-las.

O contador `tentativas` da fila conta as devoluções de `em_processamento` para `pendente` feitas pelo coordenador (`devolverParaPendente`, que soma 1 no mesmo `UPDATE`). A recuperação feita ao abrir o banco também volta a operação para `pendente`, mas não soma tentativa. A política exata de backoff, limites, retomada e classificação de falhas deve seguir o coordenador de sincronização e a documentação técnica vigente, sem inventar novos valores de estado.

## 11. Estados de relatórios e evidências

O PR #98 grava `RASCUNHO` em `statusServidor` e `LOCAL` em `statusSincronizacao` ao criar um relatório. Uma edição de conteúdo sincronizado retorna a `LOCAL`. O servidor precisa confirmar a finalização para que o aplicativo grave `FINALIZADO`. A edição local de conteúdo finalizado é bloqueada. A exceção administrativa depende da autorização do servidor.

`PENDENTE_ENVIO`, `EM_PROCESSAMENTO`, `ERRO`, `SINCRONIZADO` e `CONFLITO` existem na modelagem do relatório. O fluxo HTTP que aplica esses resultados permanece pendente. Assinaturas locais podem ser invalidadas por uma mudança de conteúdo, especialistas ou tipos. Uma troca real do conjunto de tipos marca as associações alteradas com `alteradoLocalmente = true`.

Tombstones e a reconciliação após full-PULL completo só removem a cópia sincronizada do proprietário. A remoção exige ausência de operações e conflitos, relatório sincronizado, assinaturas sincronizadas, associações sem alterações e evidências com registro confirmado e upload enviado. A aplicação remove dependentes e atendimento na mesma transação. A ausência no full-PULL indica perda de visibilidade local.

O PULL atual considera o `sync_seq` do atendimento. O alinhamento do #91 prevê selecionar e paginar pelo maior `sync_seq` do atendimento e de suas associações de treinamento, inclusive exclusões lógicas. A versão de negócio do atendimento permanece independente. Essa alteração depende do contrato de detalhe e PULL.

O PUSH v1 processa atendimentos. O [contrato de relatório](../api/relatorios-openapi.yaml) define rotas próprias para relatório, assinaturas e evidências. A confirmação dos metadados e o estado do upload têm controles independentes.

Também não se deve inferir que:

- toda falha transitória gera `erro` no atendimento;
- todo estado da fila possui um estado homônimo no atendimento;
- o estado local substitui o estado de negócio do servidor;
- a persistência local, por si só, comprova a implementação de todos os endpoints ou uploads;
- a presença de uma entidade Room prova que todos os fluxos de ponta a ponta foram testados.

## 12. Referências no repositório

- `android/app/src/main/java/com/example/netafim/data/local/SyncStatus.kt` — estados locais e origem do registro.
- `android/app/src/main/java/com/example/netafim/data/local/AtendimentoEntity.kt` — campos locais do atendimento.
- `android/app/src/main/java/com/example/netafim/data/sync/SyncOperationStatus.kt` — estados da fila.
- `android/app/src/main/java/com/example/netafim/data/sync/SyncOperationEntity.kt` — estrutura da operação pendente.
- `android/app/src/main/java/com/example/netafim/data/sync/SyncOperationDao.kt` — consultas e alterações da fila.
- `android/app/src/main/java/com/example/netafim/data/repository/SyncOperationRepository.kt` — operações de persistência da fila.
- `android/app/src/main/java/com/example/netafim/data/sync/SyncConflictEntity.kt` — cópias locais e do servidor para conflitos.
- `android/app/src/main/java/com/example/netafim/data/repository/SyncConflictRepository.kt` — persistência e consulta de conflitos.
- `docs/api/sync.md`: contrato vigente da sincronização (rotas, resultados do PUSH, cursor do PULL e tratamento de cada resultado no aparelho).
- `docs/sincronizacao/estrategia-idempotencia.md`: identificadores estáveis, reenvio e regras de idempotência do aplicativo.
- `docs/sincronizacao/tratamento-conflitos.md`: como os conflitos do PUSH são registrados e preservados no aparelho.
- Documentação técnica consolidada do projeto — referência para separar código, decisões, validações e pendências.

## 13. Manutenção

Ao alterar os valores das constantes, o esquema Room, a resposta da API ou a política do coordenador:

1. atualizar este documento e os documentos relacionados de sincronização;
2. verificar o contrato OpenAPI e os exemplos de payload;
3. registrar se a mudança foi apenas proposta, aprovada, implementada ou validada;
4. atualizar os testes correspondentes;
5. evitar afirmar que uma funcionalidade está validada sem registrar a evidência (teste, commit, ambiente e data).
