# ADR-003 — Room + SQLite para persistência offline no Android

- **Status:** Aceito.
- **Data da decisão:** setembro/2026 (Documento de Requisitos).
- **Última revisão:** 17/12/2026.
- **Escopo:** persistência local do aplicativo Android e sua integração com a sincronização.

## Contexto

Os técnicos realizam atendimentos em campo, inclusive em locais sem conexão com a internet. O aplicativo precisa permitir a continuidade do trabalho offline, preservando atendimentos e dados relacionados até que a comunicação com a API esteja disponível.

A decisão original foi registrada no Documento de Requisitos e refletida no MER/DER. A documentação técnica consolidada em 11/12/2026 detalha as responsabilidades da camada local e distingue o modelo conceitual do banco local do inventário efetivo de entidades Room.

## Decisão

Utilizar **Room sobre SQLite** como mecanismo de persistência local no aplicativo Android.

A camada de persistência local é responsável por:

- entidades Room, DAOs, conversores e migrations locais;
- adaptadores que implementam os contratos de repositório do domínio;
- persistência do atendimento e dos dados locais relacionados;
- fila de operações de sincronização;
- cursor de PULL mantido no DataStore;
- histórico, conflitos e aplicação local transacional dos resultados recebidos;
- gerenciamento dos arquivos no armazenamento privado do aplicativo, mantendo no banco os caminhos/referências e metadados necessários.

As telas e ViewModels consomem contratos de domínio e não manipulam DAOs, SQL ou entidades Room diretamente. A camada de comunicação é responsável por Retrofit, DTOs, chamadas HTTP e coordenação do ciclo; ela não deve construir entidades Room. A persistência local não executa chamadas HTTP nem implementa regras de autorização do servidor.

O servidor permanece como fonte autoritativa para protocolo, versão, `sync_seq`, destinação, técnico responsável e demais valores controlados centralmente. O aplicativo pode criar localmente um atendimento com UUID próprio; o protocolo pode permanecer indisponível até a confirmação do servidor.

## Modelo local e identidade

O MER/DER de 29/09/2026 apresenta nove tabelas locais como referência conceitual. Esse desenho orienta a solução, mas não deve ser interpretado como uma lista exata das entidades Room atualmente implementadas. A estrutura real deve ser verificada no código e nos schemas exportados do Room.

Regras de identidade e propriedade:

- `idAtendimento`: UUID estável do atendimento, gerado localmente quando necessário.
- `idOperacao`: UUID próprio de cada operação de sincronização, gerado uma única vez e preservado em todas as tentativas.
- `usuarioDonoId`: identifica o proprietário da cópia local e deve ser considerado nas consultas, na fila e na aplicação dos resultados.
- O ID do registro e o ID da operação são conceitos distintos e não devem ser confundidos.

Na criação offline, a persistência local deve gravar atendimento e operação correspondente na mesma transação Room. A operação mantém o payload necessário, tipo, versão base quando aplicável, estado, tentativas e diagnóstico.

## Fila e sincronização

A sincronização possui fronteira explícita entre P2 e P4:

- **P2:** transporte HTTP, Retrofit, DTOs e coordenação do ciclo PUSH/PULL.
- **P4:** interfaces e implementação da persistência local, fila, cursor DataStore, conversão/aplicação local e armazenamento offline sob sua responsabilidade.

O contrato `sync.md` descreve `POST /api/v1/sync/push` e `GET /api/v1/sync/pull` como implementados no backend e registrados na `main` em 05/12/2026. Portanto, não é correto manter como pendência genérica a implementação dos endpoints de sincronização. A existência das rotas no backend, por si só, não comprova que cada integração local ou cada cenário esteja validado.

Regras locais vigentes:

- O reenvio de uma mesma operação reutiliza o mesmo `idOperacao`; falhas de rede, timeout e erros transitórios não justificam gerar outro identificador.
- A criação do atendimento e sua operação de fila são persistidas atomicamente.
- A aplicação dos resultados de PUSH deve ser transacional e idempotente no lado local.
- Uma página PULL deve ser recebida e convertida integralmente antes da aplicação; atendimento, histórico e tombstones são aplicados como unidade.
- O cursor só avança depois do commit bem-sucedido da aplicação local da página.
- Registros locais pendentes, conflitantes ou com erro não podem ser sobrescritos indiscriminadamente por dados recebidos do servidor.
- Tombstones representam remoções explícitas. A ausência de um atendimento em uma página incremental não significa exclusão.
- A reconciliação por ausência ocorre somente depois de um Full-PULL concluído com sucesso; registros pendentes, conflitantes e com erro são preservados.

Para operações antigas de criação sem `data_abertura` no payload, a fila recupera uma data ISO 8601 válida do snapshot do mesmo atendimento e proprietário para montar o envio. Essa recuperação não altera o payload armazenado e produz o mesmo valor em novas tentativas. Se não houver data válida no snapshot, a operação recebe `data_abertura_indisponivel` e não é enviada; operação e atendimento passam a `erro` na mesma transação. `dataCriacaoLocal` não substitui a data original.

## Versões, conflitos e erros

A versão base registra a versão do servidor conhecida pelo aplicativo ao preparar uma atualização. O backend compara a versão esperada com a versão atual e pode devolver conflito de versão. O aplicativo deve preservar a intenção local para tratamento, sem substituir silenciosamente os dados do usuário.

A camada local distingue, no mínimo, os estados de sincronização documentados: `SINCRONIZADO`, `PENDENTE_ENVIO`, `CONFLITO` e `ERRO` (a grafia concreta deve respeitar os enums/contratos efetivamente integrados no código). Rejeições de negócio não são falhas transitórias de transporte: repetir o mesmo payload sem correção não resolve o problema.

A idempotência central tem limites documentados. O contrato `sync.md` registra que a criação é reconhecida por UUID/conteúdo, mas o reenvio de uma atualização cuja resposta se perdeu pode ser interpretado como conflito de versão falso enquanto não houver comprovação de persistência central de operações processadas. A idempotência local não substitui a idempotência central.

## Cursor de PULL e consistência

O cursor global do PULL é mantido no DataStore, separado do `sync_seq` de cada atendimento. A política documentada utiliza sobreposição:

`desde = max(0, cursor - 1000)`

A janela é medida em posições da sequência global, não em quantidade de atendimentos. Ela reduz o risco de lacunas causadas por commits fora de ordem, mas **não é garantia absoluta de entrega**. A documentação técnica registra que a recuperação de uma lacuna fora da janela pode exigir resincronização completa.

O fluxo local deve manter o cursor anterior caso ocorra falha de transporte, conversão, processamento ou persistência Room. O avanço é posterior à aplicação integral e confirmada da página.

## Dados, relatórios e evidências

O banco local deve persistir os dados necessários à operação offline, respeitando a separação entre atendimento, relatório, assinaturas, evidências e fila conforme os contratos e modelos vigentes.

Arquivos binários (fotos, vídeos, assinaturas e anexos) devem permanecer no armazenamento privado do aplicativo. O Room guarda os caminhos/referências e metadados necessários, sem tratar o conteúdo binário como substituto de uma referência persistente. O arquivo deve continuar recuperável após falhas de rede e reinício do aplicativo.

A documentação técnica de 11/12/2026 ainda registra como pendentes de comprovação a persistência Room de relatório/assinaturas e a persistência do caminho local das evidências; a integração definitiva de evidências depende do fechamento da issue #57 e dos contratos entre backend, interface, HTTP e persistência. Esta ADR não declara esses itens concluídos.

## Migrações

Migrations Room devem preservar os dados existentes. O plano original previa a migração Room 7 → 8 para o catálogo de problemas e para classificar operações de abertura pendentes incompatíveis com as regras de validação atuais; essa migração está implementada nesta branch.

A regra especificada é preservar atendimento, operação, payload e UUID, marcar a operação incompatível com erro e registrar diagnóstico explicativo, sem inventar campos ausentes nem reenviar automaticamente até que os dados sejam corrigidos.

**Estado na branch `feature/p4-abertura-offline`, em 17/12/2026:** `MIGRATION_7_8` cria as tabelas de categorias e subcategorias, seus índices e a chave estrangeira, sem recriar as tabelas existentes. A migração examina aberturas pendentes e em processamento e classifica como `ERRO` os payloads incompatíveis com o contrato atual, preservando o UUID, proprietário, payload, tentativas e vínculo com o atendimento. O callback recupera para pendente somente as operações que não foram classificadas como incompatíveis. `AtendimentoAberturaMigrationTest` passou na execução instrumentada desta revisão; a suíte completa do app também passou (134 testes, 0 falhas).

O aplicativo implementa a tela **Corrigir abertura** e o botão correspondente nos detalhes do atendimento para aberturas incompatíveis corrigíveis. O protótipo original consultado inclui uma tela genérica **Edição de atendimento**, mas não representa especificamente a tela nem o botão **Corrigir abertura** nos detalhes; a implementação desenvolve essa funcionalidade além da representação visual original.

## Consequências

### Positivas

- O atendimento pode ser registrado sem depender de conectividade contínua.
- Os dados locais e as operações pendentes sobrevivem a falhas de rede e podem ser sincronizados posteriormente.
- A separação entre domínio, persistência e comunicação reduz o acoplamento entre telas, Room e API.
- Transações e identificadores estáveis permitem preservar a consistência entre atendimento e fila.
- O cursor, histórico e tombstones permitem atualizar a cópia local de forma incremental e controlada.

### Custos e responsabilidades

- É necessário manter migrations Room e testes de atualização sem perda de dados.
- A sincronização exige tratamento explícito de retries, idempotência, conflitos, rejeições e falhas de persistência.
- A consistência depende da aplicação transacional das páginas/resultados e do avanço do cursor somente após commit.
- Arquivos locais exigem gerenciamento de ciclo de vida, integridade e política de remoção alinhada ao contrato de upload.
- Isolamento por usuário deve ser preservado nas consultas locais, na fila e na troca de sessão.

## Estado atual e pontos ainda não comprovados

A revisão do código na branch `feature/p4-abertura-offline` confirmou a migration Room 7 → 8, as tabelas de categorias e subcategorias, a consulta offline e a classificação de aberturas antigas incompatíveis. A interface e o mapeamento de campos do formulário continuam sob responsabilidade de P3.

Permanecem como itens de implementação/validação ou dependências, conforme as fontes:

1. **Validado nesta revisão:** regressão instrumentada de PUSH/PULL, conflitos, retry, tombstones, cursor e isolamento entre usuários; 134 testes passaram em `:app:connectedDebugAndroidTest` no Moto G60, Android 12.
2. Mapeamento dos novos campos no formulário e na tela de abertura, sob responsabilidade de P3; a camada local deste PR valida e persiste os campos recebidos.
3. Persistência Room de relatórios, respostas condicionais, tipos de treinamento, evidências e assinaturas, no segundo PR.
4. Persistência do caminho privado dos arquivos de evidência e fechamento da issue #57.
5. Definição do contrato dos tipos de treinamento e respectiva exposição pela API, pendente de P1/P2; o schema SQL atual não distingue tipos `solicitados` de `ministrados`.

A existência de implementação em uma branch, contrato ou plano não equivale a merge, execução de testes, implantação ou validação no ambiente compartilhado. Esses estados devem continuar sendo registrados separadamente.

## Cuidados de segurança e integridade

- Aplicar isolamento local por `usuarioDonoId` em consultas, fila e operações de sincronização.
- Não confiar no estado visual da interface como mecanismo de autorização; permissões e regras centrais permanecem no backend/banco.
- Não armazenar credenciais em texto claro ou incluí-las em documentação.
- Manter arquivos em armazenamento privado e preservar dados pendentes diante de falhas.
- Não remover dados pendentes, em conflito ou com erro durante PULL, tombstones ou reconciliação completa.

## Referências

- Documento de Requisitos — Aplicativo Netafim (2026), especialmente seção 5.3 (funcionamento offline) e tecnologias Room/SQLite.
- MER e DER do sistema de atendimento técnico (29/09/2026), seção do banco local Android.
- Documentação Técnica do App Netafim, referência 11/12/2026, especialmente capítulos 2, 9 a 19, 22 e 23.
- `sync.md` — contrato e estado das rotas de sincronização.
- `Sincronizacao.kt` — tipos compartilhados de resultados, falhas e itens de PULL.
- Plano da Pessoa 4 — auditoria e execução por etapas.
- `docs/api/sync.md` — contrato vigente de PUSH/PULL. O antigo `contrato-sincronizacao-proposta.md` não está mais na árvore; não use aquela proposta como fonte de implementação.

---

**Nota de revisão:** esta revisão descreve o estado do código e os testes executados na branch em 17/12/2026. As pendências listadas não foram implementadas; a execução local não equivale à integração na `main` nem à validação no ambiente compartilhado.
