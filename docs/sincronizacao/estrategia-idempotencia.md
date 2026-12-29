# Estratégia de idempotência da sincronização

> **Estado em 17/12/2026:** parcialmente implementada. A criação de atendimentos é idempotente pelo UUID do atendimento e pela comparação do conteúdo. O Android persiste um `id_operacao` estável na fila e reaproveita esse identificador em reenvios. A persistência de operações processadas no servidor (`sync_operacao`) está especificada em migração, mas a migração não foi aplicada e o `push` ainda não consulta nem grava essa tabela.
>
> Este documento complementa `docs/api/sync.md`. Em caso de divergência, o contrato da API descreve o comportamento HTTP efetivamente implementado; esta página registra o objetivo, as garantias disponíveis e as limitações. Não trate as propostas como funcionalidades entregues.

## 1. Objetivo e escopo

Idempotência significa que repetir a mesma operação lógica, por exemplo depois de um timeout ou de uma resposta perdida, não deve produzir uma segunda alteração. A estratégia tem duas partes distintas:

1. **Idempotência da criação:** usa o UUID do atendimento como chave estável e compara o conteúdo quando o UUID já existe.
2. **Idempotência de operações de atualização:** usa `id_operacao` para reconhecer a mesma operação mesmo quando a primeira execução foi confirmada pelo servidor, mas a resposta não chegou ao aparelho. Esta segunda garantia completa ainda não está ativa no backend.

O PUSH v1 processa `atendimento`. Os relatórios, as assinaturas e as evidências usam as rotas próprias do [contrato de relatórios](../api/relatorios-openapi.yaml).

## 2. Dois identificadores com responsabilidades diferentes

| Identificador | O que identifica | Regra |
|---|---|---|
| `id_atendimento` | O atendimento persistido no servidor e no aparelho | UUID gerado pelo app. É a chave do registro e protege a criação contra duplicação. |
| `id_operacao` | Uma ação lógica colocada na fila de sincronização | UUID gerado uma única vez quando a operação é criada. Deve permanecer igual em toda tentativa/reenvio daquela operação. |

Não gerar um novo `id_operacao` por timeout, queda de rede, erro 5xx ou resposta perdida. Uma nova ação do usuário, com intenção nova, recebe outro identificador. O `id_operacao` não substitui o identificador do atendimento.

No contrato efetivo, os nomes do corpo são `id_operacao`, `entidade`, `tipo`, `id_atendimento`, `versao_esperada` (somente em atualização) e `payload`. Não usar os nomes do rascunho inicial (`id`, `versao_base` e `campos`) ao descrever a API vigente.

## 3. Garantias atualmente disponíveis

### 3.1 Criação de atendimento pelo UUID

O backend tenta criar o atendimento. Se o banco informar que o UUID já existe, a API tenta ler o registro sob as permissões do usuário da sessão e compara o conteúdo enviado com os campos de criação aceitos.

| Situação | Resposta efetiva do PUSH | Interpretação |
|---|---|---|
| UUID ainda não existe e criação válida | `resultado: criado` (201) | Criação concluída. |
| UUID já existe, é visível ao usuário e o conteúdo é igual | `resultado: duplicado`, `comparacao: igual` (200) | Sucesso idempotente. Aplicar o registro retornado como no resultado `criado`. |
| UUID já existe, é visível ao usuário e o conteúdo é diferente | `resultado: duplicado`, `comparacao: diferente` (409) | Conflito de conteúdo; preservar a intenção local e tratar como conflito. |
| UUID já existe, mas o registro não é visível ao usuário | `resultado: rejeitado` (409, código `duplicado`), sem registro | Erro; não fazer GET nem tentar contornar a proteção de visibilidade. |

A comparação considera os campos aceitos pelo serializer de criação, culturas e problemas como conjuntos sem ordem e `data_abertura` somente quando enviada. Campos gerados pelo servidor ficam fora da comparação. Consulte `docs/api/sync.md`, seção 3.5, para as regras completas.

### 3.2 Atualização com controle otimista de versão

O app envia `versao_esperada`, correspondente à última versão que recebeu do servidor. A atualização só é aplicada quando essa versão ainda corresponde à versão atual no banco. Se não corresponder, a API devolve `conflito_de_versao` (409), incluindo a versão/registro do servidor conforme descrito no contrato.

Isso impede que o mesmo PATCH seja aplicado duas vezes: depois da primeira atualização, a versão já mudou e o reenvio não executa outro incremento. Porém, **não distingue** um reenvio da mesma operação já aplicada de uma operação realmente baseada em uma versão antiga.

Consequentemente, se a atualização for aplicada e a resposta se perder, o reenvio pode resultar em um `conflito_de_versao` falso. A camada local pode comparar o estado devolvido e preservar os dados do usuário, mas o backend não consegue devolver a resposta original da operação sem persistir a chave da operação processada.

### 3.3 Reenvio do lote

O PUSH atual processa operações na ordem do array, com resultado individual. Reenviar um lote não cria um segundo atendimento para uma criação cujo UUID já foi usado. Atualizações continuam sujeitas à limitação de resposta perdida descrita acima.

## 4. Papel do Android e da fila local

A fila local `OPERACAO_SYNC` já persiste `idOperacao`, proprietário, entidade, identificador do registro, tipo, versão-base, payload, horário, tentativas e estado. `SyncOperationRepository` seleciona operações pendentes e o coordenador envia o mesmo `IdDaOperacao` armazenado; em falha recuperável, a operação retorna para pendente sem trocar seu identificador.

Na abertura local, o snapshot do atendimento e o payload da criação são gravados juntos com a operação. O payload inclui os campos da abertura, como culturas, origem, motivo, contato, dados condicionais, `numero_projeto_br` quando a venda é projeto, descrição e problemas selecionados. `data_abertura` é criada a partir de `Instant`, aparece no snapshot e no payload e permanece igual em retries da mesma operação. Se o usuário corrige uma abertura classificada como `abertura_incompativel`, a camada local atualiza somente os dados corrigidos e reativa a operação existente com o mesmo UUID; essa correção não é um retry sem alteração.

Para operações antigas sem `data_abertura` no payload, a fila recupera uma data ISO 8601 válida do snapshot local do mesmo atendimento e proprietário e a inclui no envio sem reescrever o payload persistido. Novas tentativas reconstruem o mesmo payload a partir do snapshot. Se não houver data recuperável, a operação recebe `data_abertura_indisponivel` e sai da fila automática; `dataCriacaoLocal` e o horário de sincronização não substituem a data original.

`Instant` preserva o instante e `Instant.toString()` gera a representação UTC usada no payload. O contrato exige manter o instante nos retries e não exige preservar o offset originalmente informado pelo aparelho.

Regras para o aplicativo:

- gravar o atendimento e a operação na persistência local antes de tentar a rede;
- gerar o UUID da operação uma única vez;
- reenviar com o mesmo `id_operacao` e o mesmo conteúdo lógico;
- não substituir uma operação já em processamento ou concluída por uma nova tentativa;
- marcar como em processamento as operações do lote antes de enviá-lo; se a marcação de uma operação falhar, ela continua `pendente`, não é devolvida pelo coordenador e não ganha tentativa;
- descartar uma resposta obsoleta (`RespostaObsoleta`, quando a operação não existe mais na fila ou já não está em processamento) sem alterar o estado local, seguindo o ciclo com as demais operações;
- só encerrar/remover a operação após o resultado definitivo ter sido aplicado localmente;
- manter dados locais quando houver falha de transporte ou falha de persistência ao aplicar a resposta;
- não reenviar automaticamente operações rejeitadas, em erro ou em conflito sem a correção/revisão prevista;
- aplicar resultados de modo transacional e idempotente no Room, inclusive protegendo contra a mesma resposta local ser aplicada mais de uma vez.

A idempotência da aplicação local da resposta (guardar o resultado processado por `id_operacao`) é uma proteção do Android. Ela não equivale à persistência de operações processadas no servidor.

## 5. Persistência de operações processadas no servidor (`sync_operacao`)

### Estado

A migração `infra/db/migracoes/020_sync_operacao.sql` existe na `main`, mas `infra/db/README.md` registra que ela **não foi aplicada no banco compartilhado**. Além disso, `docs/api/sync.md` registra que `push.py` não consulta nem grava a tabela. Portanto, a existência do arquivo SQL não representa uma garantia ativa de idempotência de atualizações.

### Estrutura prevista na migração

A migration cria `public.sync_operacao` com:

- `id_operacao` UUID como chave primária;
- `id_usuario` e `id_dispositivo` (este último anulável);
- `id_atendimento`;
- `hash_conteudo`;
- `resultado` (restrito a `atualizado` na v1 da proposta);
- `resposta` (`jsonb`);
- `criado_em`;
- índice por `criado_em` e RLS por usuário.

A role `app_django` recebe SELECT e INSERT; não recebe UPDATE nem DELETE. A migration não implementa, por si só, o fluxo transacional de consulta/gravação no `push`, nem a política de concorrência ou a limpeza por retenção.

### Comportamento planejado quando integrado

A decisão documentada para a v1 é guardar o resultado de operações `atualizado`. Para uma repetição:

1. adquirir uma trava transacional por `id_operacao`;
2. consultar a operação sob RLS e no escopo do usuário autenticado;
3. se existir e o hash corresponder, devolver a resposta original sem reaplicar a atualização;
4. se existir com hash diferente, devolver `409 operacao_reutilizada`, sem revelar a resposta armazenada;
5. se não existir, aplicar a atualização e registrar o resultado na mesma transação.

O desenho detalhado de concorrência e as condições de isolamento estão descritos em `docs/api/sync.md`, seção 6. Até a integração efetiva no backend, os passos acima são **planejados**, não comportamento disponível.

## 6. Hash do conteúdo e reutilização indevida

A proposta para `sync_operacao` exige hash determinístico do conteúdo da operação, para que o servidor possa diferenciar uma repetição legítima de uma reutilização indevida do identificador.

A especificação atual da API descreve que o hash deve considerar a operação, o atendimento, a versão esperada e o payload, mas o tratamento ainda não está implementado no `push`. A canonicalização exata deve seguir a implementação aprovada e testada; esta página não define um algoritmo adicional.

Quando o mesmo `id_operacao` for apresentado com conteúdo diferente, o comportamento desejado é `operacao_reutilizada` (409). Enquanto o backend não implementa a tabela, o aplicativo não deve assumir que o servidor já detecta esse cenário por `id_operacao`.

## 7. Relatórios e evidências

O PR #98 mantém um UUID por relatório e proprietário. Atualizar uma cópia exige o UUID do registro e a revisão local conhecida pela tela. Repetir a seleção de tipos mantém as associações e as assinaturas vigentes. A versão do servidor continua independente da data de atualização local.

O contrato 0.5.0 prevê `POST /api/v1/evidencias` com `id_evidencia` estável. O registro idempotente retorna 200 para os mesmos dados. A confirmação local exige a resposta compatível com o identificador e os metadados enviados. O `PUT /api/v1/evidencias/{id_evidencia}/arquivo` envia o arquivo inteiro. O servidor confere tamanho e SHA-256 e aceita a repetição dos mesmos bytes.

A aplicação dessas respostas, o controle das tentativas e a verificação dos bytes no dispositivo pertencem à integração de evidências. O rascunho do #98 guarda a referência e o identificador local da operação.

## 8. Limitações e riscos conhecidos

1. **Atualização com resposta perdida:** sem `sync_operacao` em uso, pode voltar como `conflito_de_versao` falso. Não duplica a atualização, mas não recupera a resposta original.
2. **Migração não aplicada:** `020_sync_operacao.sql` é apenas estrutura proposta no repositório; não habilita o comportamento no banco.
3. **Retenção:** a decisão registrada para a futura tabela prevê retenção de 90 dias. Esse prazo ainda não está operacional e não é necessariamente o tempo máximo que uma operação pode permanecer pendente no aparelho. Após expurgo, uma atualização antiga pode voltar como conflito de versão.
4. **Concorrência:** a serialização por `id_operacao` depende do fluxo transacional no backend e da confirmação do desenho de isolamento; a tabela sozinha não resolve corridas.
5. **Pull:** a aplicação local do PULL também precisa ser idempotente, comparando versão/sequência e preservando registros com operações locais pendentes. Isso é uma garantia de persistência local, distinta do dedupe de PUSH.
6. **Evidências:** o contrato prevê até cinco tentativas automáticas de upload em falhas temporárias. Erros definitivos exigem intervenção antes de novo envio.

## 9. Testes necessários

A validação completa deve cobrir, no mínimo:

- repetir uma criação depois de timeout antes e depois de o servidor gravá-la;
- repetir a mesma criação com conteúdo igual e com conteúdo diferente;
- tentar criar com UUID existente que não é visível ao usuário, sem revelar o registro;
- repetir uma atualização após a resposta ter sido perdida;
- enviar simultaneamente a mesma operação em dois lotes;
- reutilizar `id_operacao` com payload diferente ou por outro usuário;
- falhar ao persistir a resposta no Room e reaplicar a resposta depois;
- repetir o upload após a gravação do arquivo e a perda da resposta, conforme o contrato de evidências.

Os testes devem distinguir o que já é coberto pelo backend atual, pelo Room e pelo fluxo futuro com `sync_operacao`. Não marcar como validado um cenário que depende de migration ainda não aplicada ou código ausente.

## 10. Fontes e documentos relacionados

- `docs/api/sync.md`: contrato vigente da sincronização, com as rotas, os formatos, os resultados do PUSH e as limitações atuais.
- `infra/db/migracoes/020_sync_operacao.sql` — estrutura SQL proposta para operações processadas.
- `infra/db/README.md` — estado de aplicação das migrações no banco compartilhado.
- `android/core/sincronizacao` — transporte e coordenação do ciclo PUSH/PULL.
- `android/app/src/main/java/com/example/netafim/data/repository/SyncOperationRepository.kt` e `android/app/src/main/java/com/example/netafim/data/sync/SyncOperationDao.kt`: persistência e seleção da fila local.
