# Política de integridade e acesso: Netafim

> **Fontes:** `MER e DER.pdf` (páginas 19 a 23 e Anexo B, página 48) e o código da `main`: base `infra/db/base/001_schema_inicial.sql` e migrações em `infra/db/migracoes/`.
>
> **Objetivo:** registrar as regras de integridade, os estados do atendimento, a visibilidade por perfil, a proteção de relatórios, arquivos e auditoria, e onde cada regra está no banco.
>
> Escrito em 21/11/2026 (PR #38) e revisado em 11/12/2026 contra a `main`. Estado da migração 026 atualizado em 16/12/2026; migrações 025, 027 e 029 incluídas em 21/12/2026; 025, 027, 028, 029 e 031 aplicadas em 23/12/2026.

## 1. Princípios

As regras essenciais ficam no PostgreSQL, além das validações da API Django REST Framework. Uma escrita pela API não consegue violar as regras protegidas por CHECK, FK, índice único e gatilho. Uma escrita pelo SQL Editor também não, salvo nas travas que só valem para a sessão da API (`fn_usuario_protege`).

A visibilidade é aplicada por Row Level Security (RLS) no banco e também pela API. A API conecta como `app_django`, sem `BYPASSRLS`, e informa o usuário logado em `app.current_user_id` a cada transação.

Estados usados neste texto:
- **na base**: está em `001_schema_inicial.sql`, que já está aplicada no Supabase (`infra/db/README.md`).
- **aplicada** ou **não aplicada**: migração com arquivo na `main`, com o estado no Supabase conforme `infra/db/README.md` e a tabela "Estado das migrações" de `docs/modulos/acesso.md`.
- **previsto**: está no MER/DER, sem código conferido aqui.

## 2. Regras de integridade do banco

Salvo indicação, tudo nesta tabela está na base.

| Regra | Tabela(s) | Mecanismo |
|---|---|---|
| Um vínculo organizacional por usuário | USUARIO | CHECK `ck_usuario_organizacao`: tipo de organização coerente com `id_cliente` ou `id_distribuidor`, nunca os dois |
| Perfil coerente com a organização | USUARIO, PERFIL | FK composta `fk_usuario_perfil (id_perfil, tipo_organizacao)` |
| Aprovação de cadastro | USUARIO, DOMINIO_EMAIL_CORPORATIVO | CHECK `ck_usuario_ativo_completo`: ativo exige perfil e organização. Gatilho `fn_usuario_antes`: Netafim e distribuidor exigem domínio de e-mail ativo |
| Campos sensíveis do usuário | USUARIO | Gatilho `fn_usuario_protege`, só na sessão do `app_django`: perfil, organização e aprovação só pelo Netafim Admin; contadores de login só por `fn_registrar_login` |
| Último Netafim Admin ativo | USUARIO | Gatilho `trg_usuario_ultimo_admin`, migração 024 (**não aplicada**). Até lá a regra vale só na API |
| Atendimento de cliente final | ATENDIMENTO | CHECK `ck_atend_cliente_final`: `origem = cliente_final` exige `id_cliente` |
| Atendimento da Netafim | ATENDIMENTO | CHECK `ck_atend_area_netafim`: `origem = netafim` exige `area_setor`, de lista fechada |
| Destinação a distribuidor | ATENDIMENTO | CHECK `ck_atend_destino`: `destinado_a = distribuidor` exige `id_distribuidor` |
| Propriedade pertence ao cliente | ATENDIMENTO, PROPRIEDADE | FK composta `(id_propriedade, id_cliente)` e CHECK que exige cliente quando há propriedade |
| Protocolo | ATENDIMENTO | Gatilho gera `OS-####`, ignora o valor enviado e impede alteração |
| Transições de status | ATENDIMENTO | Gatilho `fn_atendimento_antes` (versão da migração 013) permite só as transições da seção 3 |
| Encerramento | ATENDIMENTO, PESQUISA_SATISFACAO | `encerrado` exige pesquisa respondida; `encerrado_sem_avaliacao` só depois do prazo e sem resposta; CHECK exige data de encerramento |
| Data de conclusão | ATENDIMENTO | Hoje o gatilho só preenche quando vazia. A migração 022 (**não aplicada**) grava o relógio do servidor e impede mudança depois |
| Autoria do histórico | HISTORICO_ATENDIMENTO | CHECK condiciona `id_usuario_responsavel` a `origem_evento`; gatilhos recusam UPDATE, DELETE e TRUNCATE |
| Um agendamento ativo | AGENDAMENTO | Índice único parcial por `id_atendimento` onde status = ativo; o gatilho cancela o ativo anterior |
| Categoria e subcategoria coerentes | ATENDIMENTO_PROBLEMA, PROBLEMA_SUBCATEGORIA | FK composta, índice único da combinação e gatilho que confere a categoria com o motivo |
| Referência do envio | ENVIO_COMUNICACAO | CHECK exige exatamente uma FK, agendamento ou PDF, coerente com o tipo |
| Especialista responsável | RELATORIO_ESPECIALISTA | Índice único parcial: no máximo um responsável. Constraint trigger adiado: pelo menos um no relatório finalizado |
| Finalização de relatório | RELATORIO_ATENDIMENTO | `fn_valida_finalizacao`: campos exigidos pelo motivo, responsável, evidências e assinaturas do conteúdo atual |
| Edição após finalização | RELATORIO_ATENDIMENTO, RELATORIO_VERSAO | Só o Netafim Admin edita o conteúdo; a versão anterior vai para RELATORIO_VERSAO, que é somente inserção |
| Exclusão de relatório finalizado, evidências e assinaturas depois da finalização | RELATORIO_ATENDIMENTO, EVIDENCIA, ASSINATURA | Migração 026 (aplicada em 13/12/2026): só Netafim Admin ou sistema. A 029 (aplicada em 23/12/2026) fecha a troca do `id_atendimento` de uma evidência de relatório finalizado |
| Assinatura de especialista | ASSINATURA, RELATORIO_ESPECIALISTA | CHECK exige usuário para especialista; gatilho exige que seja o responsável. A 026 (aplicada em 13/12/2026) exige também que ele mesmo grave |
| Integridade da assinatura | ASSINATURA | O banco calcula versão e hash e recusa alteração do que foi assinado. Índice único parcial por atendimento, tipo de assinante e versão |
| Evidências | EVIDENCIA | CHECK de etapa, tipo, origem, tamanho, MIME, hash e formato da `storage_key` |
| Tipos de treinamento depois da finalização | ATENDIMENTO_TIPO_TREINAMENTO | Migração 027 (aplicada em 23/12/2026; PR #91): tipo novo, desmarcar, remarcar ou mover só Netafim Admin ou sistema |
| Respostas únicas | RESPOSTA_SATISFACAO, RESPOSTA_PERGUNTA_FORMULARIO | UNIQUE por pesquisa e pergunta, e por atendimento e pergunta |
| Uma avaliação por atendimento | PESQUISA_SATISFACAO, AVALIACAO_FORMULARIO | UNIQUE em `id_atendimento` |
| Perguntas configuráveis | PERGUNTA_FORMULARIO, PERGUNTA_SATISFACAO | Formulário: UNIQUE de código e versão e índice parcial da versão ativa. Satisfação: gatilho limita a cinco perguntas ativas |
| Sessões e convites | TOKEN_ACESSO | Sem privilégio nem policy para a API; só `fn_emitir_token`, `fn_rotacionar_token`, `fn_revogar_token` e `fn_revogar_tokens_usuario` (migração 001, aplicada). Token guardado como hash |
| Auditoria | LOG_AUDITORIA | Gravação só por `fn_audit`; cadeia SHA-256; somente inserção |
| Sincronização | Tabelas com `sync_seq` | Gatilho `fn_sync_meta` atribui sequência global (`seq_sync`) e atualiza `data_atualizacao`, ignorando o valor enviado. O tombstone de registro excluído é montado pela API (`docs/api/sync.md`) |
| Domínios fechados | Colunas enumeradas | CHECK em campos de lista fechada, como status, origem, motivo e tipos |
| Arquivos privados | EVIDENCIA, ASSINATURA, RELATORIO_PDF | O banco guarda `storage_key` e hash, não URL. Link gerado sob demanda: **previsto** |
| Visibilidade | Tabelas de atendimento | RLS conforme a seção 4 |

## 3. Máquina de estados do atendimento

O banco recusa transições fora desta tabela (`fn_atendimento_antes`). Toda mudança de status gera evento `status_alterado` em HISTORICO_ATENDIMENTO (`fn_atendimento_depois`).

| Estado atual | Significado | Próximos estados | Quem e o que exige |
|---|---|---|---|
| `aberto` | Pedido registrado; protocolo gerado | `destinado`, `cancelado` | Só o Netafim Admin destina |
| `destinado` | Definido se Netafim ou distribuidor atende | `agendado`, `cancelado` | Exige um agendamento ativo |
| `agendado` | Data marcada | `em_atendimento`, `cancelado` | Só o técnico responsável, o Netafim Admin ou o Distribuidor Admin do distribuidor de destino inicia (migração 008, aplicada em 14/11/2026) |
| `em_atendimento` | Visita em execução | `resolvido`, `cancelado` | Exige o relatório finalizado |
| `resolvido` | Aguardando avaliação | `encerrado`, `encerrado_sem_avaliacao` | Ver abaixo |
| `encerrado` | Ciclo concluído com avaliação | Estado final | Exige a pesquisa respondida |
| `encerrado_sem_avaliacao` | Encerrado sem resposta no prazo | Estado final | Só depois do prazo e sem resposta |
| `cancelado` | Interrompido antes da resolução | Estado final | Só o Netafim Admin ou o sistema |

Regras complementares:

- `cancelado`, `encerrado` e `encerrado_sem_avaliacao` só pelo Netafim Admin ou pelo sistema (`app.acao_sistema`). Em estado final, outros perfis não alteram mais o atendimento.
- Quando a pesquisa é respondida, o gatilho `fn_pesquisa_depois` passa o atendimento `resolvido` para `encerrado`, como ação do sistema.
- Hoje `fn_registrar_resposta_pesquisa` não confere quem responde nem o prazo. A migração 022 (**não aplicada**) passa a aceitar só o solicitante logado, com `responder_atendimento`, em atendimento resolvido e dentro do prazo.
- Prazo da avaliação: `fn_prazo_avaliacao_dias()` devolve 7 dias na base. A migração 012 (**não aplicada**) muda para 30 dias. O mesmo prazo vale para a passagem manual a `encerrado_sem_avaliacao`.
- Não há encerramento automático agendado: o job foi dispensado pelo grupo (`infra/db/README.md`). A função `fn_encerrar_atendimentos_vencidos()` continua na base. A migração 025 (aplicada em 23/12/2026) retirou o EXECUTE dela de `app_django`.
- Reagendamento não muda o status: o novo agendamento ativo cancela o anterior e gera o evento `reagendado`.
- Depois da abertura, só o Netafim Admin ou o sistema muda a situação do projeto (migração 013, aplicada em 14/11/2026).
- Edição administrativa de relatório finalizado não reabre o atendimento.

## 4. Matriz de visibilidade dos atendimentos

A regra está em `app_atendimento_visivel_linha` (na base). A policy `atendimento_select` a chama com as colunas da própria linha. As tabelas filhas usam `app_atendimento_visivel` sobre o atendimento ao qual pertencem.

| Perfil | Atendimentos visíveis |
|---|---|
| Netafim Admin | Todos |
| Netafim Usuário | Os que abriu e aqueles em que é o técnico responsável |
| Distribuidor Admin | Os destinados ao seu distribuidor (`id_distribuidor`), os que têm o seu distribuidor como origem (`id_distribuidor_origem`) e os de clientes da sua carteira (`cliente.id_distribuidor`) |
| Distribuidor Usuário | Os que abriu e aqueles em que é o técnico responsável |
| Cliente Admin | Todos da própria empresa (`id_cliente`) |
| Cliente Usuário | Somente os que abriu |

Observações:

- Sem usuário logado, ou com conta que não está ativa, nada é visível.
- A visibilidade usa tipo de organização e nível do perfil, não os códigos `consultar_*` da matriz da seção 5.
- O Distribuidor Admin não enxerga um atendimento só por tê-lo aberto: precisa da origem, do destino ou do cliente da carteira. O cabeçalho da migração 021 registra esse efeito: sem origem e sem cliente, a abertura feita por ele recebe 403.
- **Alteração** (`app_atendimento_operavel`): perfis de Netafim e de distribuidor alteram o que enxergam; perfis de cliente, só o que abriram.
- **Abertura** (policy `atendimento_insert`): exige `abrir_atendimento`, o solicitante é o usuário logado e o usuário de cliente só abre para a própria empresa. A migração 021 (**não aplicada**) acrescenta, para distribuidor, `id_distribuidor_origem` igual ao próprio e cliente nulo ou da carteira.
- Configuração e catálogos: qualquer usuário ativo lê; só o Netafim Admin altera.
- Auditoria, pedidos do titular, incidentes e domínios de e-mail: só o Netafim Admin. Com a migração 005 (aplicada em 08/11/2026), `app_django` nem lê `log_auditoria`.
- Notificações: cada usuário vê e marca só as suas.

## 5. Permissões funcionais

A matriz abaixo é a do Anexo B do MER/DER e é a carga inicial da base (`perfil_permissao`, em `04_dados_iniciais`). O Netafim Admin pode mudá-la pela API (`PUT perfis/{id}/permissoes`), então o estado atual no Supabase pode ser diferente. Ele não foi conferido aqui.

| Permissão | Netafim Admin | Netafim Usuário | Distribuidor Admin | Distribuidor Usuário | Cliente Admin | Cliente Usuário |
|---|:---:|:---:|:---:|:---:|:---:|:---:|
| Aprovar cadastros | ✔ | – | – | – | – | – |
| Criar usuários | ✔ | – | ✔ | – | ✔ | – |
| Editar usuários | ✔ | – | ✔ | – | ✔ | – |
| Excluir usuários | ✔ | – | ✔ | – | ✔ | – |
| Definir perfil/hierarquia | ✔ | – | – | – | – | – |
| Abrir atendimento | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| Vincular técnico ao atendimento | ✔ | – | ✔* | – | – | – |
| Responder atendimento | ✔ | ✔ | ✔ | ✔ | ✔† | ✔† |
| Encerrar atendimento | ✔ | – | – | – | – | – |
| Consultar próprios atendimentos | ✔ | ✔ | ✔ | ✔ | ✔ | ✔ |
| Consultar atendimentos da empresa | ✔ | – | ✔ | – | ✔ | – |
| Consultar atendimentos de clientes vinculados | ✔ | – | ✔ | – | – | – |
| Consultar todos os atendimentos da plataforma | ✔ | – | – | – | – | – |
| Dashboard gerencial | ✔ | – | ✔ | – | ✔ | – |
| Destinar atendimento | ✔ | – | – | – | – | – |
| Reclassificar atendimento | ✔ | – | – | – | – | – |
| Editar atendimento finalizado | ✔ | – | – | – | – | – |

\* O Distribuidor Admin só vincula técnicos do próprio distribuidor (gatilho `fn_atendimento_antes`).

† O alcance de "Responder atendimento" para perfis de cliente continua pendente de confirmação com a Netafim (pendência 7 do MER/DER).

Encerrar e cancelar, no banco, não dependem desta matriz: o gatilho exige Netafim Admin ou ação do sistema.

## 6. Cadastro e autenticação

- Autocadastro nasce `pendente`, sem perfil, sem organização e sem aprovação gravada (policy `usuario_insert_cadastro`).
- O Netafim Admin aprova e define a organização e o perfil. A aprovação é da pessoa (USUARIO), não da organização.
- Admin de distribuidor ou de cliente cria usuário só na própria organização. No Supabase, a policy `usuario_insert_admin` também exige usuário pendente e de nível Usuário (migração 002, aplicada em 18/11/2026). O arquivo da 002 não está na `main` e a base ainda traz a versão antiga da policy.
- Usuários de Netafim e de distribuidor dependem de domínio corporativo ativo. Alterações em `dominio_email_corporativo` vão para a auditoria (migração 016, aplicada em 21/11/2026).
- Senhas guardadas como hash do Django. Com as migrações 004 e 005 (aplicadas em 08/11/2026), a conexão comum da API não lê o hash: só o papel `app_auth`, por função.
- Tokens guardados só como hash SHA-256.
- Tokens revogados pelo banco quando a conta fica inativa, bloqueada, recusada ou excluída, e quando o aparelho é revogado.
- MFA opcional (migração 007, aplicada em 08/11/2026): o segredo fica em `usuario_mfa`, fora de USUARIO, sem privilégio para `app_django`.
- Detalhes do fluxo em `docs/modulos/acesso.md`.

## 7. Proteção de relatórios e assinaturas

Na base:
- Relatório finalizado não volta a rascunho.
- A finalização valida os campos obrigatórios de MOTIVO_CAMPO_RELATORIO, o especialista responsável, as evidências e as assinaturas do conteúdo atual.
- Depois de finalizado, só o Netafim Admin edita o conteúdo e os especialistas. Antes da edição, a versão anterior vai para RELATORIO_VERSAO.
- A assinatura guarda a versão e o hash do conteúdo assinado, calculados pelo banco.
- O especialista que assina precisa ser o responsável em RELATORIO_ESPECIALISTA.
- Assinaturas anteriores ficam depois de uma edição administrativa. Se a edição exige nova assinatura continua pendente (pendência 8 do MER/DER).

Edição de relatório finalizado, comportamento atual. O que o sistema faz hoje em quatro situações, com o relatório já finalizado:
- Mudança nos campos de texto: a versão do relatório sobe em 1 quando muda um destes campos, comparados pelo gatilho `fn_relatorio_antes`: `descricao_constatacoes`, `atividades_executadas`, `plano_acao`, `conclusao_visita`, `local_treinamento`, `qtd_pessoas_treinadas` e `estacao_funcionando`. Só o Netafim Admin pode alterá-los, e a versão anterior do texto vai para `relatorio_versao`. Uma alteração que não muda nenhum deles mantém a versão.
- Edição de texto pelo Netafim Admin: a versão sobe e o servidor gera o PDF da nova versão. O PDF anterior continua registrado. As assinaturas ativas continuam ativas e entram no PDF novo; cada uma mostra a versão do relatório em que foi feita e, quando essa versão é anterior, o PDF avisa que o relatório foi alterado depois. Se uma edição depois da assinatura exige nova assinatura é a pendência 8 do MER/DER, ainda em aberto com a Netafim.
- Edição só dos especialistas pelo Netafim Admin: a versão não sobe, porque o gatilho só compara os campos de texto, mas o servidor gera um PDF novo da mesma versão. O anterior continua registrado, sem alteração.
- Troca do responsável (comportamento atual, não a regra definitiva): a assinatura do especialista responsável antigo sofre exclusão lógica. A versão não sobe e o servidor gera um PDF novo da mesma versão sem ela; o PDF anterior continua registrado com a assinatura. O relatório fica sem assinatura de especialista ativa até alguém assinar de novo. O texto continua chamando essas assinaturas de ativas, não de válidas.

PDF depois da finalização. Cada PDF é identificado pela versão e por uma impressão do que ele mostra (`relatorios/{id_atendimento}/v{versao}-{impressao}.pdf`, com `-2`, `-3` e assim por diante quando o mesmo conteúdo ganha outro PDF):
- A versão só sobe com mudança de texto. Mudança nos especialistas, nas assinaturas ou nos tipos de treinamento gera um PDF novo da mesma versão, sem apagar o anterior. Se o conteúdo volta a um estado que já teve PDF, sai outro PDF, para o mais recente ser sempre o do conteúdo atual. Ler o PDF sem nada ter mudado não gera outro.
- Antes de devolver o link, a API confere o SHA-256 do arquivo guardado, com a mesma conferência do download. Se o arquivo sumiu ou não bate, as duas rotas respondem 503 `pdf_indisponivel`.
- Requisições que salvam, finalizam ou geram o PDF do mesmo atendimento esperam a vez numa trava consultiva, pega sempre antes da linha de `relatorio_atendimento`. A assinatura e o envio de arquivo só pedem essa trava no fim, na hora de gerar o PDF, para um envio demorado não segurar os outros. A trava não exige permissão de escrita, então a leitura pelo Cliente Admin continua funcionando.
- A assinatura registrada em relatório finalizado também gera o PDF novo, na mesma requisição.
- Os nomes do cliente e da fazenda não entram na impressão, porque dependem do que o RLS deixa quem gera enxergar. Corrigir o cadastro do cliente não gera PDF novo, e o nome que aparece no PDF depende de quem o gera, o que já era assim na primeira geração.
- O Cliente Admin vê o atendimento sem operá-lo: se o PDF atual ainda não foi gerado, recebe 409 `pdf_em_geracao` até um operador pedir o PDF.
- Se uma edição administrativa depois da assinatura exige nova assinatura segue em aberto (pendência 8 do MER/DER).

PDF depois de uma anonimização. A regra é do responsável pela LGPD, e quem informa as anonimizações é `fn_anonimizacoes_do_atendimento` (migração 031), que olha o cliente do atendimento, os especialistas e os assinantes, inclusive os excluídos logicamente:
- Cada PDF leva na chave a marca das anonimizações que ele já respeita, um resumo de quem foi anonimizado e quando: `v{versao}-{impressao}-a{marca}.pdf`. Sem anonimização a chave não leva marca, como nos PDFs que já existiam. O PDF só vale enquanto a marca dele é igual à atual. Quando ela muda, ele está vencido e não é mais entregue por nenhum caminho: nem pela rota do PDF, nem por um link já emitido, nem para outros módulos (`pdf_mais_recente` o ignora e `ler_pdf` o recusa). O registro e o arquivo ficam guardados.
- No lugar sai um PDF novo. Quem não pode gerar (o Cliente Admin) recebe 409 `pdf_em_geracao` até um operador pedir o PDF, nunca o antigo.
- Cliente anonimizado: o PDF novo mostra "Cliente anonimizado" e "Fazenda anonimizada", e a assinatura do cliente sai com esse nome e sem o desenho. Especialista ou assinante anonimizado: "Usuário anonimizado" na lista e na assinatura, também sem o desenho. No lugar do desenho aparece um aviso de titular anonimizado, e a falta desse arquivo não impede a geração. O documento do assinante não aparece no PDF em caso nenhum. As linhas de `assinatura` não mudam.
- O link de download leva o id de quem o pediu. A rota não tem login, então define essa pessoa como ator e só entrega o arquivo se ela ainda vê o atendimento e se o PDF não está vencido. Link sem essa informação, conta inativa, acesso perdido ou PDF sem registro respondem 404, como link inválido.
- Limitação: isto é pseudonimização, não anonimização completa. Os textos livres do relatório, a cidade, as fotos, o protocolo e as datas continuam no PDF e podem identificar a pessoa. Os PDFs antigos seguem no armazenamento, e uma cópia já baixada ou enviada não é recolhida. `GET .../relatorio` continua devolvendo o `nome_assinante` gravado.
- Anonimização ao mesmo tempo que uma geração: a geração lê a marca antes de qualquer nome ou assinatura. Se a anonimização já tinha sido confirmada, os dados saem ocultos. Se for confirmada depois da leitura da marca, mesmo no meio da geração, a marca atual passa a ser outra e o PDF gerado já não vale: a leitura do PDF responde 409 `pdf_em_geracao` e a seguinte gera o certo. Por isso a validade não depende de `data_geracao`. Só não é interrompido o download que já tinha passado pela conferência quando a anonimização foi confirmada.

Migrações 028 (`fn_especialistas_do_relatorio`, nomes dos especialistas no PDF) e 031 (`fn_anonimizacoes_do_atendimento`): aplicadas no Supabase pelo Rodrigo em 23/12/2026.

Migração 026, aplicada no Supabase em 13/12/2026, igual ao arquivo da `main` (registro no PR #86; gatilhos conferidos ativos em 16/12/2026, só com leitura):
- exclusão lógica de relatório finalizado só pelo Netafim Admin ou pelo sistema;
- com o relatório finalizado, evidência nova, mudança de conteúdo da evidência e assinatura nova ou excluída só pelo Netafim Admin ou pelo sistema;
- assinatura do especialista gravada só por ele mesmo.

Migração 029 (aplicada no Supabase em 23/12/2026, igual ao arquivo da `main`; registro no PR #101): a 026 conferia só o atendimento novo da evidência, então trocar o `id_atendimento` de uma evidência de relatório finalizado para um atendimento em rascunho passava. A 029 substitui `fn_evidencia_final_protege` e recusa essa troca para quem não é Netafim Admin nem sistema. A assinatura já era protegida: `fn_assinatura_antes` recusa a troca do `id_atendimento`.

Migração 027 (aplicada no Supabase em 23/12/2026, igual ao arquivo da `main`; registro no PR #91): com o relatório finalizado, os tipos de treinamento do atendimento só mudam pelo Netafim Admin ou pelo sistema, no mesmo critério da 026.

## 8. Evidências e armazenamento de arquivos

Na base (CHECK de EVIDENCIA):
- Foto e vídeo só com origem `camera_app`. Documento só como anexo, em PDF e na etapa `anexo_extra`.
- Tamanho de 1 byte a 1 GiB, lista fechada de MIME e hash SHA-256 do arquivo.
- O banco guarda a chave opaca (`storage_key`) e o hash, não URL. A chave não aceita `..` nem barra inicial.
- A origem de captura é declarada pelo aplicativo. O servidor não consegue prová-la pelo metadado.

**Previsto**, sem código conferido:
- liberar download só com `varredura_status = limpo`;
- fotos, vídeos, assinaturas e PDFs em Object Storage privado, separado do banco.

## 9. Auditoria

LOG_AUDITORIA aceita as ações do CHECK `ck_audit_acao`, entre elas:

- login com sucesso e com falha, logout, bloqueio e troca de senha;
- MFA alterado;
- cadastro solicitado, aprovado ou recusado;
- situação, perfil ou permissões alteradas;
- acesso negado;
- relatório editado após a finalização ou baixado;
- evidência baixada e dados exportados;
- aparelho revogado e limpeza remota;
- dados anonimizados;
- pedido de titular e incidente registrado;
- configuração alterada.

A trilha é encadeada por SHA-256 e somente inserção. A API não grava direto na tabela: o banco grava por gatilhos e funções, e a API chama `fn_audit`. `detalhes` não aceita e-mail nem chaves de segredo. Uma âncora externa periódica (`fn_ancora_auditoria`) é necessária para detectar a remoção dos eventos mais recentes; a exportação dela não está implementada. Quem grava cada evento está em `docs/modulos/acesso.md`.

## 10. LGPD e retenção: propostas e decisões pendentes

O MER/DER ressalta que o modelo não substitui validação jurídica. Dependem de decisão da Netafim, do jurídico ou do DPO:

- Base legal para cada finalidade.
- Prazo definitivo de retenção e descarte.
- Identificação do encarregado (DPO).
- Política de segurança e homologação corporativa.
- Contratos com provedores e região de hospedagem dos dados.
- Uso de coordenadas GPS e consentimento correspondente.
- Uso exclusivo de dados fictícios em desenvolvimento e homologação.

Já implementado: pedidos do titular (migração 010), anonimização de usuário (migrações 011 e 023, aplicadas) e de cliente (`fn_anonimizar_cliente`, na base). Detalhes em `docs/modulos/acesso.md`.

Prazos de retenção do MER/DER são propostas de trabalho, não prazos aprovados:

| Dados | Prazo proposto | Situação no banco |
|---|---|---|
| LOG_AUDITORIA | 5 anos | A validar. Sem expurgo |
| ATENDIMENTO, relatórios, evidências e assinaturas | 5 anos | A validar. Sem expurgo |
| SOLICITACAO_TITULAR e INCIDENTE_SEGURANCA | 5 anos após conclusão | A validar. Sem expurgo |
| TOKEN_ACESSO | 30 dias após expirar ou ser revogado | Em `fn_expurgo_manutencao` |
| SYNC_CONFLITO | 1 ano após resolução | Em `fn_expurgo_manutencao` |
| DISPOSITIVO revogado | Enquanto houver auditoria que o referencie | Sem expurgo |
| NOTIFICACAO | 90 dias após leitura | Em `fn_expurgo_manutencao`, contando da criação (aproximação) |

Não foi conferido se `fn_expurgo_manutencao` está agendada no Supabase.

## 11. Pendências registradas no MER/DER

1. Prazo de espera pela avaliação: a proposta era 7 dias. A migração 012 (**não aplicada**) adota 30 dias, conforme a decisão de 18/11/2026 registrada no cabeçalho dela.
2. Retenção de dados: proposta de cinco anos, a validar.
3. Confirmar uso de prioridade e prazos em dias.
4. Confirmar uso de coordenadas GPS.
5. Confirmar se Programação de Feiras permanece como motivo de solicitação.
6. Confirmar a categoria "Avaliação de sistema" em Pós-venda (na base, continua comentada).
7. Confirmar o alcance de "Responder atendimento" para perfis de cliente.
8. Confirmar se edição administrativa após assinatura exige nova assinatura.
9. Definir base legal, DPO, política corporativa, localização dos dados e dados de teste.

Os itens 7 e 8 seguem abertos (cabeçalho da migração 026). O estado atual dos itens 3, 4, 5 e 9 não foi conferido nesta revisão.

## 12. Checklist de validação técnica

- [x] CHECK, FKs simples e compostas e índices únicos da tabela da seção 2 existem na base.
- [x] Gatilhos de transição de status e de finalização existem na base.
- [x] RLS ligado nas 41 tabelas da base; `token_acesso` sem policy.
- [x] Policies cobrem os seis perfis e os escopos de organização (`app_atendimento_visivel_linha`).
- [x] Migração 026 aplicada no Supabase (13/12/2026).
- [x] Migrações 025, 027, 028, 029 e 031 aplicadas no Supabase (23/12/2026).
- [ ] Migrações 012, 021, 022 e 024 aplicadas no Supabase.
- [ ] A API aplica permissões coerentes com a política do banco, conferido no Supabase e não só no banco local.
- [x] Histórico e auditoria somente inserção.
- [ ] Arquivos privados não servidos sem autorização e sem varredura limpa.
- [ ] Testes cobrindo isolamento entre organizações, estados, relatórios finalizados e concorrência, rodados contra o estado real do Supabase. Os testes do backend usam a base e **todas** as migrações da pasta, inclusive as não aplicadas (`infra/db/README.md`).

> Uma regra marcada como "na base" ou "aplicada" está no banco do grupo. Uma regra marcada como "não aplicada" tem arquivo na `main`, mas ainda não vale no Supabase. Uma regra "prevista" está só no MER/DER.
