# Formulário de solicitação de atendimento: campos e regras de obrigatório

> **Para que serve:** fonte versionada da regra de "obrigatório" do app e da API (quem abre uma solicitação preenche o quê, conforme a origem e o motivo).
> **Origem do conteúdo:** transcrição da estrutura do formulário original da Netafim ("Estruturação — Formulário de Solicitação de Atendimento", pasta de documentação do projeto; o arquivo não traz data). O arquivo original **não** é versionado aqui: é um documento interno da Netafim e o repositório é público. Aqui ficam só os nomes dos campos, as opções e se são obrigatórios (`*`).
> **Estado (21/11/2026):** as seções 1 a 3 transcrevem o formulário original; a seção 4 registra a regra na época do PR #3 (21/11/2026), seguindo o serializer daquele PR (`OBRIGATORIOS_POR_ORIGEM`) e as decisões de 18/11, e a abertura atual, na API e no app, está na seção 5. A conferir com a Netafim a cada mudança do formulário original. Esta tabela descreve a **solicitação** (a abertura do atendimento); o relatório de resolução (preenchido pelo especialista) é outro documento.

## 1. Campos comuns a todas as origens

| Campo | Obrigatório | Observação |
|---|---|---|
| Nome | não marcado no original | |
| E-mail | não marcado no original | |
| Telefone | não marcado no original | |
| Origem/Solicitante | sim (define o bloco seguinte) | Cliente Final, Distribuidor ou Netafim |

## 2. Bloco por origem

Depois da origem, o formulário pede os campos 5 a 9. **Cultura** e **Motivo do Atendimento** são iguais nas três origens.

| Origem | Campos obrigatórios (`*`) |
|---|---|
| **Cliente Final** | Nome do Distribuidor da sua região (**opcional na API**, ver seção 4), Cidade\*, Nome da Fazenda\*, Cultura\*, Motivo do Atendimento\* |
| **Distribuidor** | Nome do Distribuidor (**opcional na API**, ver seção 4), Nome do Produtor\*, Cidade\*, Cultura\*, Motivo do Atendimento\* |
| **Netafim** | Área/Setor\*, Nome do Produtor\*, Cidade\*, Cultura\*, Motivo do Atendimento\* |

- **Tipo de Venda** (Projeto ou Venda Regular): na API é **obrigatório em todo atendimento**, em todas as origens e motivos. No formulário original ele aparece dentro do Digital Farming, mas **não é só do Digital Farming**.
- **Área/Setor** (só Netafim): Comercial, Engenharia, Instalação, Marketing, Pós Venda.
- **Cultura**: Cacau, Café, Cana-de-açúcar, Citrus, Grãos, Outros.
- **Motivo do Atendimento** (na solicitação são **5**): Digital Farming, Dúvidas, Entrega Técnica, Pós-venda, Treinamento.
- "Programação de Feiras" **não** é motivo de solicitação. Ele existe só no **relatório de resolução** (que lista 6 motivos), com campos próprios (conclusão sobre a visita, fotos/vídeos e assinatura do especialista).

## 3. Campos por motivo

Todos terminam com a pergunta "Formulário atendeu suas expectativas?" (nota de 1 a 5 estrelas, obrigatória).

### Digital Farming
Situação do Projeto\* (Fora da Garantia, Garantia, Instalação) · Tipo de Venda\* (Projeto, Venda Regular) · Número do Projeto (BR) · Estado do Projeto (Operando, Não operando) · Onde ocorreu o problema\* (Controlador, Estação Meteorológica, GS One, Plataforma, RadioNet/NETRTU, cada um com seus problemas típicos) · Data do Início do Problema\* · Descritivo do Problema\* · Enviar fotos e/ou vídeos\*.

### Dúvidas
Descrição da Dúvida\* · Enviar fotos e/ou vídeos\*.

### Entrega Técnica
Situação do Projeto\* (Fora de Garantia, Garantia, Instalação) · Nº Projeto (BR)\* · Estado do Projeto\* (Operando, Não Operando) · Data Sugerida\* · Descreva brevemente a necessidade\*.

### Pós-venda
Situação do Projeto\* (Fora de Garantia, Garantia, Instalação) · Nº Projeto (BR)\* · Estado do Projeto\* (Operando, Não Operando) · Localidade do Problema\* · Data do Início do Problema\* · Descritivo do Problema\* · Enviar fotos e/ou vídeos\*.

- **Localidade do Problema:** Automação, Bombeamento, Cavalete, Emissores, Fertirrigação, Filtragem, Tubulação (cada uma com uma lista de problemas típicos no formulário original) e três opções sem detalhe: Chave de partida, Avaliação de sistema, Cronograma de Garantia.

### Treinamento
Tipo de Treinamento\* (Agronômico, Digital Farming, Manutenção Preventiva, Operação/Manutenção, Padronização de Instalação) · Data Sugerida\* · Descreva brevemente a necessidade\* · Número de participantes\*.

## 4. Regra vigente na API (PR #3)

Esta seção registra a regra vigente na API na época do PR #3 (21/11/2026). A abertura atual, na API e no app, está descrita na seção 5.

A validação **está implementada** no serializer de abertura (`AberturaAtendimentoSerializer`, constante `OBRIGATORIOS_POR_ORIGEM`). Vale só na API: os `CHECK` do banco não mudaram (o banco ainda aceita, por exemplo, atendimento sem cidade). Ausente, nulo, vazio e "só espaços" contam igual e voltam como 400 no campo.

| Origem | Obrigatórios na API |
|---|---|
| **Cliente Final** | `id_cliente`, `cidade`, `nome_fazenda_informado` |
| **Distribuidor** | `nome_produtor`, `cidade` |
| **Netafim** | `area_setor`, `nome_produtor`, `cidade` |

Valem em **todas as origens**:
- **Cultura**: ao menos uma (lista não vazia).
- **Motivo**: um dos **5** motivos de abertura (seção 2). `programacao_feiras` não é motivo de abertura.
- **Tipo de Venda** (`projeto` ou `venda_regular`): obrigatório sempre, não só no Digital Farming.
- **Distribuidor de origem**: **opcional** em todas as origens. Para o Cliente Final isso é decisão de 18/11: o nome do distribuidor deixou de ser obrigatório e, sem ele, o atendimento fica `aberto` até o **Netafim Admin** destinar (é a única transição `aberto → destinado`). Quando houver distribuidor, a escolha pode usar `GET /api/v1/distribuidores/opcoes` (distribuidores ativos, exige login).

Continuam valendo:
- **Distribuidor e Netafim:** sem "Nome da Fazenda".
- O motivo define os campos seguintes (seção 3).
- O app não deve depender só da validação da tela: a API é quem decide.

## 5. Abertura no app: campos novos, ordem dos campos e estado

### 5.1 Modelo compartilhado

O modelo compartilhado do app (`:core:modelo`) define os tipos para o tipo de venda, o Nº do projeto (BR), o problema por categoria e subitem e a descrição. É um acréscimo: os campos novos têm valor padrão e quem já monta a solicitação continua valendo. O formulário, o banco local e o repositório usam esses campos: o repositório desde o PR #87, a tela neste PR (branch `rafael-formulario-abertura`).

Campos novos de `SolicitacaoDeAbertura` (vazio significa não informado):

| Campo | Tipo | Padrão | Uso |
|---|---|---|---|
| `numeroProjetoBr` | `String` | `""` | Nº do projeto (BR). Só vale com tipo de venda Projeto. |
| `descricao` | `String` | `""` | Descritivo do problema ou da dúvida (`pos_venda`, `digital_farming`, `duvidas`) ou a necessidade (`entrega_tecnica`, `treinamento`). Quem monta o payload escolhe a chave pelo motivo: `descricao_problema` ou `necessidade`. |
| `problemas` | `List<ProblemaDaSolicitacao>` | lista vazia | Problemas escolhidos no catálogo. Só vale em `pos_venda` e `digital_farming`. |

`ProblemaDaSolicitacao(idCategoria: Int, idSubcategoria: Int?)`: um problema da abertura. `idSubcategoria` nulo quando a categoria não tem subitem.

Tipos do catálogo de problemas (`GET /api/v1/problemas`), em `Catalogos.kt`:

- `CategoriaDeProblema(id, nome, aplicavelA: MotivoAtendimento, subcategorias: List<SubcategoriaDeProblema>)`. `aplicavelA` só pode ser `POS_VENDA` ou `DIGITAL_FARMING`; `subcategorias` vazia significa que a categoria não tem subitem.
- `SubcategoriaDeProblema(id, descricao)`.
- As listas chegam da API já ordenadas e essa ordem deve ser preservada.

Regras do `init` (só a forma dos dados, com `require`; se um campo é obrigatório para o motivo é regra da validação do formulário e do repositório):

- `SolicitacaoDeAbertura`: `numeroProjetoBr` preenchido (não só espaços) exige tipo de venda `PROJETO`; `problemas` não vazia exige motivo `POS_VENDA` ou `DIGITAL_FARMING`; nenhum par (categoria, subitem) repetido.
- `CategoriaDeProblema`: recusa `aplicavelA` fora de `POS_VENDA` e `DIGITAL_FARMING`, inclusive `DESCONHECIDO`.

### 5.2 Ordem dos campos na tela

A tela segue a ordem da tabela, de cima para baixo. O que é obrigatório na tela também é obrigatório na API.

| Campo | Cliente final | Distribuidor | Netafim |
|---|---|---|---|
| Tipo de venda | obrigatório | obrigatório | obrigatório |
| Nº do projeto (BR), só com tipo de venda Projeto | opcional | opcional | opcional |
| Distribuidor / revenda que te atende | opcional | não aparece | não aparece |
| Área / setor | não aparece | não aparece | obrigatório |
| Nome do produtor | não aparece | obrigatório | obrigatório |
| Cidade | obrigatório | obrigatório | obrigatório |
| Nome da fazenda | obrigatório | não aparece | não aparece |
| Cultura (uma ou mais) | obrigatório | obrigatório | obrigatório |
| Motivo do atendimento | obrigatório | obrigatório | obrigatório |
| Problemas identificados, só em Pós-venda e Digital Farming | obrigatório | obrigatório | obrigatório |
| Descrição, depois de escolhido o motivo | obrigatório | obrigatório | obrigatório |
| Contato, só se o cadastro não tiver telefone que sirva | obrigatório | obrigatório | obrigatório |
| Enviar solicitação | botão | botão | botão |

Na origem Distribuidor o app preenche `id_distribuidor_origem` com o distribuidor da sessão. Não é um campo da tela, e a API o exige desse perfil.

### 5.3 Descrição por motivo

É um campo só na tela, obrigatório nos cinco motivos. O rótulo e o campo da API mudam com o motivo, e o texto digitado é mantido quando a pessoa troca de motivo.

| Motivo | Rótulo na tela | Campo da API | De onde vem o rótulo |
|---|---|---|---|
| Pós-venda | Descrição do problema | `descricao_problema` | Figma v2 (o formulário original diz "Descritivo do Problema") |
| Digital Farming | Descrição do problema | `descricao_problema` | Decisão do app: o mesmo do Pós-venda (o formulário original diz "Descritivo do Problema") |
| Dúvidas | Descrição da dúvida | `descricao_problema` | Formulário original |
| Entrega técnica | Descreva brevemente a necessidade | `necessidade` | Formulário original e Figma v2 |
| Treinamento | Descreva brevemente a necessidade | `necessidade` | Formulário original (o mesmo texto do Figma v2 em Entrega técnica) |

### 5.4 Contato

O contato (`contato_solicitante`) é obrigatório na API. O campo só aparece na tela quando o telefone do cadastro não serve: em branco, ausente ou com mais de 20 caracteres depois de aparado. Quando o telefone serve, é ele que vai na solicitação.

Falta a Netafim reconfirmar o uso do telefone do cadastro como contato.

### 5.5 Seletor de problemas

Pós-venda e Digital Farming exigem ao menos um problema. Nos outros motivos a seção não aparece e a API recusa a lista.

- São dois níveis: chips de categoria e, em cada categoria marcada que tem subitens, um campo de escolha múltipla com os subitens.
- Mais de um subitem da mesma categoria é aceito.
- Categoria sem subitem vai com o subitem nulo.
- Categoria marcada sem subitem escolhido barra o envio.
- O limite é de 30 pares (categoria, subitem).
- Só aparecem as categorias do motivo escolhido. Trocar de motivo desmarca os problemas.
- O catálogo vem do banco local, e a seção distingue quatro situações: carregando, disponível, vazio (não há problemas cadastrados para o motivo) e indisponível (o aparelho não tem o catálogo e a busca falhou, então pede para sincronizar). Só com ele disponível a solicitação é enviada. Nas outras, tocar em Enviar mostra a mensagem da situação.
- O catálogo guardado no aparelho continua valendo quando a busca falha ou volta vazia. Trocar de motivo não mostra a mensagem de vazio de passagem. A tela de correção da abertura segue as mesmas situações.
- Quando o catálogo muda durante o preenchimento (uma sincronização que tira uma categoria, tira um subitem marcado ou deixa uma categoria sem subitens), a seleção deixa de bater com ele. O app não descarta nada em silêncio: mostra, acima do seletor, o aviso "O catálogo de problemas mudou enquanto você preenchia" com o botão Atualizar seleção, e barra o envio enquanto a diferença existir. O aviso aparece assim que o catálogo muda, sem esperar uma tentativa de envio; a mensagem de erro "Atualize a seleção de problemas antes de enviar." vem depois da primeira tentativa. Ao tocar em Atualizar seleção, saem os itens que não existem mais, o subitem que saiu é trocado pela escolha pendente e a categoria sem subitens fica só marcada. O que ainda pede escolha (um subitem novo, por exemplo) continua barrando o envio pelo erro de subitem de sempre. O aviso não cita nomes, porque as categorias removidas já não têm nome conhecido. Se o motivo ficar sem nenhuma categoria no catálogo local (uma sincronização tirou a última dele, enquanto o outro motivo continua com as suas), a seleção antiga conta toda como removida: o aviso também aparece, acima da mensagem de catálogo vazio, e o botão Atualizar seleção limpa a seleção do motivo. Depois disso vale a mensagem de catálogo vazio de sempre, que barra o envio. Só vale com o catálogo conhecido: enquanto ele carrega ou está indisponível não há com o que comparar, e nada é avisado nem alterado.
- A tela de correção da abertura tem o mesmo aviso e o mesmo botão, no trecho dos problemas, calculados sobre a seleção em edição, o motivo da abertura e o catálogo conhecido. Salvar fica barrado, com a mesma mensagem de erro, enquanto a seleção não bater com o catálogo. Ao escolher um subitem de uma categoria, o par antigo sem subitem dela sai da seleção, como na abertura (uma categoria que não tinha subitens e passou a ter). O repositório continua recusando a seleção inválida como última barreira. A categoria que não tinha subitens quando foi marcada, passou a ter e continua só marcada é sinalizada na própria tela, abaixo do nome dela, com o texto de subitem obrigatório (o par antigo não aparece entre os subitens): ela conta como seleção a revisar, acende o aviso e barra o salvar. O botão Atualizar seleção remove esse par, e escolher um subitem da categoria resolve a pendência sem o botão; as outras categorias da seleção ficam como estão. Na abertura esse mesmo par é só a pendência normal de escolher o subitem. A correção também respeita o limite de 30 problemas por atendimento: acima dele o salvar fica barrado com a mesma mensagem da abertura, e o erro some quando a seleção volta a ter 30 ou menos. Como na abertura, a tela não impede marcar o 31º: a mensagem aparece ao tentar salvar.

Pergunta em aberto, para confirmar com a Netafim: um atendimento pode ter mais de um subitem da mesma categoria? O MER, o banco e a API aceitam.

### 5.6 Diferenças em relação ao Figma e ao formulário original

Estas diferenças ainda não foram combinadas com o grupo.

- Os campos de uma linha têm altura mínima de 56dp (no Figma, 44), por padrão do Material e acessibilidade.
- Os chips têm alvo de toque de 48dp, o que dá um vão visível de 24dp entre linhas (no Figma, 10), também por padrão do Material e acessibilidade.
- O app escreve "Entrega técnica"; o Figma, "Entrega Técnica".
- O texto de apoio do distribuidor não está no Figma v2. Ele já existia na `main`.
- O campo de subitem aceita escolha múltipla. O Figma v2 não desenha o menu aberto nem o estado com vários subitens.
- O Nº do projeto é opcional no app. O formulário original o marca como obrigatório em Entrega Técnica e em Pós-venda (seção 3). É uma pergunta em aberto para a Netafim.
- Os textos de erro novos e os textos da situação do catálogo são sugestão, não vêm do Figma.

### 5.7 Estado e verificação

- Implementado na branch `rafael-formulario-abertura`, não mesclado, com estado de 18/12/2026.
- Os testes unitários de domínio e do ViewModel passam. Em 21/12/2026, com a categoria pendente de subitem e o limite de problemas na correção, são 385 testes em `:feature:atendimento` e 994 no total (módulos Android e JVM), sem falhas. Em 20/12/2026 eram 346 e 955.
- Visual conferido nas prévias do Android Studio em 18/12/2026, sem emulador.
- Pendente: conferir nas prévias as situações do catálogo e o aviso de catálogo alterado, que entraram depois dessa data.
- Pendente: validar o aviso de catálogo alterado no emulador, com teclado e com o TalkBack (região viva anunciada, botão Atualizar seleção com 48dp de toque). Não foi feito.
- Pendente: o fluxo real no emulador (Android 16 ou inferior), com o Rodrigo.
