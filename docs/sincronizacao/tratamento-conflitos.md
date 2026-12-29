# Tratamento de conflitos de sincronização

> **Status:** comportamento da v1 documentado conforme o contrato da API em `docs/api/sync.md` (main, estado registrado em 10/12/2026) e o contrato Kotlin compartilhado. Este arquivo é complementar: não define uma política independente nem substitui o contrato da API.
>
> **Escopo atual:** sincronização de `atendimento`. A API não registra conflitos na tabela `sync_conflito` nem oferece resolução administrativa na v1.

## 1. Objetivo

Explicar como o Android e a API lidam com operações concorrentes, duplicidade de identificadores e divergência de versão, preservando os dados locais do usuário sem tratar uma falha de sincronização como mudança no estado de negócio do atendimento.

## 2. Contrato vigente: nomes e identificação da operação

O contrato atual da API usa estes campos — não os nomes da proposta original v0.1:

| Campo | Significado |
|---|---|
| `id_operacao` | UUID único da operação lógica, gerado uma vez no app e reutilizado em reenvios. Na implementação atual, serve para correlacionar a resposta; o servidor ainda não o usa para recuperar resultados previamente processados. |
| `entidade` | Na v1 atual, somente `atendimento`. |
| `tipo` | `criar` ou `atualizar`. |
| `id_atendimento` | UUID do atendimento. |
| `versao_esperada` | Em atualizações, última versão do atendimento conhecida pelo app. Deve ser maior ou igual a 1. |
| `payload` | Campos da criação ou atualização. |

A nomenclatura `versao_base`, `id` e `campos` pertencia ao rascunho v0.1 e não deve ser usada para interpretar as requisições da API atual.

## 3. Conflito de versão

### 3.1 Detecção

Em uma atualização, a API compara `versao_esperada` com a versão atual do atendimento. Se forem diferentes, não aplica a alteração e devolve o resultado `conflito_de_versao` com status 409.

Exemplo simplificado de resultado individual do PUSH:

```json
{
  "id_operacao": "9aa10000-0000-4000-8000-000000000011",
  "id_atendimento": "55d20000-0000-4000-8000-000000000002",
  "resultado": "conflito_de_versao",
  "status": 409,
  "erro": {
    "codigo": "conflito_de_versao",
    "detail": "O atendimento foi alterado por outra pessoa. Atualize e tente de novo.",
    "versao_atual": 8
  },
  "registro_servidor": { "...": "registro atual do servidor" }
}
```

`registro_servidor` contém a representação atual do atendimento, devolvida pelo PUSH para que o app possa comparar o estado confirmado pelo servidor com a alteração local. O PATCH isolado não devolve esse registro; essa informação adicional é específica do PUSH.

### 3.2 Tratamento no Android

Ao receber `conflito_de_versao`, a camada local deve:

1. preservar os dados que o usuário tentou enviar;
2. guardar separadamente o `registro_servidor` e a `versao_atual` recebida;
3. manter a representação do servidor como referência atual, sem apagar a intenção local;
4. marcar o atendimento/operação com estado local `conflito`;
5. permitir que a alteração seja revisada e reaplicada pelo usuário, partindo da versão atual;
6. não reenviar automaticamente a mesma alteração conflitante sem revisão.

O estado local `conflito` não é um estado de negócio do atendimento. O status funcional continua sob autoridade do servidor e das regras da máquina de estados do banco.

### 3.3 Não há mesclagem automática

A camada local não deve tentar combinar campos automaticamente. O contrato não dispõe de histórico completo de alterações por campo que permita determinar com segurança o que mudou desde a versão que o app conhecia. A revisão e eventual reaplicação ficam sob controle do usuário.

## 4. Duplicidade de criação com o mesmo UUID

A API diferencia os casos conforme a visibilidade do registro e a comparação do conteúdo:

| Situação | Resultado da API | Tratamento local |
|---|---|---|
| O UUID já existe, é visível ao usuário e o conteúdo enviado é igual | `duplicado`, `comparacao: igual`, status 200, com `registro` | Sucesso idempotente: aplicar `registro` retornado e marcar como sincronizado. |
| O UUID já existe, é visível ao usuário e o conteúdo enviado é diferente | `duplicado`, `comparacao: diferente`, status 409, com `registro_servidor` | Tratar como conflito de conteúdo; preservar a intenção local e a cópia do servidor para revisão. |
| O UUID já existe, mas o registro não é visível ao usuário | `rejeitado`, status 409, `codigo: duplicado`, sem registro | Marcar como erro local; não fazer GET nem reenviar automaticamente. O servidor não revela a existência do registro. |

A comparação de conteúdo segue a lista fechada de campos aceitos pelo serializer de criação. Campos gerados pelo servidor ficam fora da comparação; culturas e problemas são comparados como conjuntos, sem depender da ordem enviada. A regra detalhada está na seção 3.5 de `docs/api/sync.md`.

## 5. Outros resultados que não são conflito de versão

O app deve distinguir os valores do campo `resultado`:

| Resultado | Significado | Conduta |
|---|---|---|
| `criado` | Atendimento criado no servidor | Aplicar `registro` e marcar como sincronizado. |
| `atualizado` | Alteração aplicada | Aplicar `registro` e marcar como sincronizado. |
| `duplicado` com `comparacao: igual` | Criação já existente com o mesmo conteúdo | Tratar como sucesso idempotente. |
| `duplicado` com `comparacao: diferente` | Mesmo UUID visível, conteúdo divergente | Tratar como conflito de conteúdo. |
| `conflito_de_versao` | `versao_esperada` difere da versão atual | Preservar intenção local e `registro_servidor`; revisão manual. |
| `rejeitado` | Validação, permissão, regra de negócio ou registro invisível | Mostrar `detail` e, quando presentes, `campos`/`codigo`. O atendimento vai para `erro` com os dados preservados; a operação vai para `rejeitado`, ou para `erro` no caso do 409 `duplicado` sem registro visível. Não repetir sem correção. |
| Classificação local `abertura_incompativel` | A migration Room encontrou payload de abertura antigo incompatível; não é resultado HTTP nem conflito do servidor | Preservar atendimento, UUID e payload; manter a operação em `erro` sem retry automático. Campos corrigíveis podem ser editados na camada local, que reativa a mesma operação após persistir a correção. |
| Classificação local `data_abertura_indisponivel` | Uma operação antiga não contém `data_abertura`, e o snapshot do mesmo atendimento não tem uma data original ISO 8601 válida | Preservar atendimento, operação e payload; marcar ambos como `erro` na mesma transação e retirar a operação do envio automático. Não usar `dataCriacaoLocal` nem inventar o horário da abertura. |

Falhas de comunicação ou de lote inteiro não são rejeições individuais: sem uma resposta válida do PUSH, nenhuma operação do lote é descartada. O coordenador devolve para `pendente` as operações que tinha marcado em processamento, somando uma tentativa em cada uma, e elas são reenviadas no próximo ciclo com o mesmo `id_operacao`.

## 6. Limitações conhecidas e decisões fora da v1

- **Registro de conflitos:** a tabela `sync_conflito` existe no modelo de banco, mas não é usada pelo fluxo atual de PUSH. O servidor não grava nela as divergências de versão.
- **Resolução administrativa:** não há tela nem rota para Netafim Admin resolver conflitos. A resolução administrativa permanece fora da v1.
- **Idempotência de atualizações:** `id_operacao` é atualmente um identificador de correlação, não uma chave de deduplicação no servidor. Se uma atualização for aplicada e a resposta se perder, o reenvio pode retornar um `conflito_de_versao` que não representa uma segunda alteração aplicada. O app deve considerar `registro_servidor`, mas a API ainda não recupera a resposta original da operação.
- **Tabela `sync_operacao`:** a migração 020 está versionada na main, mas, conforme o estado registrado em `docs/api/sync.md` em 10/12/2026, não foi aplicada e o `push.py` não usa a tabela. Portanto, não se deve documentar `operacao_reutilizada` como resultado efetivamente retornado hoje.
- **Cursor e PULL:** as limitações de entrega incremental, sobreposição de cursor e resincronização completa estão descritas em `docs/api/sync.md`; não são resolvidas pela política de conflitos deste arquivo.

### Relatórios no PR #98

A proteção de rascunhos compara o UUID e a revisão local dentro da transação Room. Uma tela com leitura malsucedida ou revisão antiga recebe erro e precisa recuperar a versão gravada antes de substituir o registro. Esse controle local preserva o conteúdo e a versão base.

O [contrato de relatórios](../api/relatorios-openapi.yaml) exige a versão conhecida no PUT de atualização. A resposta 409 com `versao_atual` depende do futuro tratamento HTTP. O estado `CONFLITO` do relatório está previsto no Room. A gravação da resposta remota e a resolução do conflito ainda estão pendentes.

## 7. Referências e precedência

- `docs/api/sync.md`: contrato vigente do PUSH/PULL, formatos de requisição e resposta, comparação de duplicados, idempotência, comportamento Android e limitações conhecidas.
- `docs/sincronizacao/estados-sincronizacao.md`: significado dos estados locais de sincronização.
- `docs/sincronizacao/estrategia-idempotencia.md`: identificadores e reenvio seguro, observando que a tabela de operações processadas ainda não está em uso.
- `Sincronizacao.kt` no módulo Android: tipos compartilhados da fronteira de sincronização.

Em caso de divergência, prevalecem o comportamento implementado e validado descrito em `docs/api/sync.md` e os contratos de integração vigentes; este documento deve ser atualizado junto com eles.
