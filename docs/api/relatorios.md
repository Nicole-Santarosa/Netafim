# Relatórios, evidências e assinaturas: resumo da API

> **Estado (16/12/2026):** implementado no backend pelo #86 (merge `b1653c9`), seguindo o contrato
> [`relatorios-openapi.yaml`](relatorios-openapi.yaml) v0.2.0, fechado no #57 e no #85. A rota do
> PDF ainda não existe.
> **Fonte de verdade:** o contrato OpenAPI. Este arquivo só resume. Se os dois divergirem, vale o
> `relatorios-openapi.yaml`, e este resumo deve ser corrigido.
> **Responsável:** Pessoa 3 (Gabriel), dona do contrato e da implementação de relatório,
> evidências, assinaturas e PDF.

---

## 1. Rotas

Base `/api/v1`, rotas sem barra final, `Authorization: Bearer <access>` em todas. As respostas
são sempre JSON. O corpo das requisições muda conforme a rota:

- **JSON** (`application/json`): `PUT .../relatorio`, `POST .../evidencias` e, sem corpo,
  `POST .../relatorio/finalizar`.
- **Bytes do arquivo**: `PUT /evidencias/{id_evidencia}/arquivo` recebe o arquivo inteiro no
  corpo, com `Content-Type` igual ao `mime_type` registrado nos metadados (por exemplo,
  `image/jpeg` ou `video/mp4`).
- **`multipart/form-data`**: `POST .../assinaturas`, com a parte `dados` (JSON) e a parte
  `imagem` (PNG).

| Método e rota | Função | Estado |
|---|---|---|
| `GET /atendimentos/{id_atendimento}/relatorio` | Relatório atual, com especialistas, evidências e assinaturas (sem excluídos) | Implementado (#86) |
| `PUT /atendimentos/{id_atendimento}/relatorio` | Cria ou atualiza o rascunho; idempotente pelo `id_relatorio` | Implementado (#86) |
| `POST /atendimentos/{id_atendimento}/relatorio/finalizar` | Finaliza; o banco confere o que o motivo exige | Implementado (#86) |
| `POST /atendimentos/{id_atendimento}/evidencias` | Registra os metadados de uma evidência; idempotente pelo `id_evidencia` | Implementado (#86) |
| `PUT /evidencias/{id_evidencia}/arquivo` | Envia os bytes do arquivo da evidência | Implementado (#86) |
| `POST /atendimentos/{id_atendimento}/assinaturas` | Registra uma assinatura (`multipart/form-data`: `dados` + `imagem` PNG) | Implementado (#86) |
| `GET /atendimentos/{id_atendimento}/relatorio/pdf` | Metadados e link temporário do PDF gerado pelo servidor | **Pendente** (outro PR, junto com a geração) |

Relatório, evidência e assinatura **não** passam pelo `/sync/push` nem pelo `/sync/pull`: usam
essas rotas próprias, chamadas depois do push do atendimento.

---

## 2. Ordem que o aparelho precisa seguir

1. Atendimento (contrato de atendimentos).
2. Relatório em rascunho (`PUT .../relatorio`), com o especialista responsável.
3. Metadados de todas as evidências (`POST .../evidencias`), uma operação por vez.
4. Assinaturas, depois que o conteúdo estiver completo.
5. Finalizar (`POST .../relatorio/finalizar`).
6. Só depois de HTTP 200 em finalizar, passar o atendimento para `resolvido`.

Finalizar só fica elegível quando todos os metadados de evidência daquele relatório estiverem
confirmados pelo servidor. O envio dos bytes é separado e não bloqueia a finalização (veja
[`upload-evidencias.md`](../sincronizacao/upload-evidencias.md)). Alterar o texto depois de
assinar invalida a assinatura para a finalização.

---

## 3. Regras principais

**Especialista responsável**
- É o `id_tecnico_responsavel` do atendimento. Sem técnico, é o usuário autenticado de Netafim ou
  de distribuidor; um cliente não assume esse papel.
- Quem preenche fica em `id_preenchido_por` (sempre o usuário autenticado), mas só o responsável
  assina como especialista, com a própria conta. Outro usuário recebe 403 `sem_permissao`.
- Na troca de técnico em rascunho, um único PUT faz o antigo virar `apoio` e o novo
  `responsavel`, e a assinatura do antigo é excluída logicamente. Depois de finalizado, só o
  Netafim Admin troca.

**Relatório**
- Um relatório por atendimento: outro `id_relatorio` responde 409 `duplicado`.
- `versao` é obrigatória para atualizar (409 `conflito_de_versao`, com `versao_atual`).
- Finalizar sem tudo o que o motivo exige responde 422 `regra_de_negocio`, e o `detail` lista o
  que falta. Finalizar de novo responde 200. Finalizado não volta a rascunho.
- Depois de finalizado, só o Netafim Admin altera relatório, evidência ou assinatura (migração
  026, aplicada no Supabase em 13/12/2026). Os demais perfis recebem 422.

**Evidências**
- Foto e vídeo só da câmera do app (`camera_app`); documento só como `anexo`, na etapa
  `anexo_extra` e em PDF. PDF nunca vale como evidência `geral`.
- MIME aceitos: foto `image/jpeg`, `image/png`, `image/webp`, `image/heic`; vídeo `video/mp4`,
  `video/quicktime`, `video/3gpp`; documento `application/pdf`.
- Limites: foto e PDF até 20 MB, vídeo até 500 MB.
- O servidor gera a `storage_key` (`evidencias/{id_atendimento}/{id_evidencia}`).

**Assinaturas**
- `forma_assinatura`: `desenho` (exige a imagem PNG, até 2 MB) ou `nome_digitado`.
- O banco calcula `versao_relatorio_assinada` e `conteudo_hash`. Uma assinatura de cada tipo por
  versão do relatório.
- A `storage_key` é `assinaturas/{id_atendimento}/{id_assinatura}.png`. Se o registro for
  recusado, a imagem é descartada.

**Campos que o servidor decide** (ignorados se o app enviar): `versao`, `sync_seq`,
`data_finalizacao`, `data_criacao`, `data_atualizacao`, `versao_relatorio_assinada`,
`conteudo_hash` e `storage_key`. O `sync_seq` não aparece nas respostas na v1.

Erros seguem o formato de [`erros-http.md`](erros-http.md), sempre com `codigo`, exceto a
validação por campo (400):

| Status | `codigo` |
|---|---|
| 401 | `nao_autenticado`, `token_invalido`, `conta_inativa` ou `dispositivo_revogado` |
| 403 | `sem_permissao` |
| 404 | `nao_encontrado` (o que a pessoa não vê responde igual a id inexistente) |
| 409 | `duplicado` ou `conflito_de_versao` |
| 413 | `arquivo_grande_demais` (envio do arquivo da evidência) |
| 415 | `tipo_de_midia_nao_suportado` (`Content-Type` diferente do registrado) |
| 422 | `regra_de_negocio`, `referencia_invalida`, `campo_obrigatorio` ou `arquivo_divergente` |

---

## 4. Onde está o código

| Parte | Local |
|---|---|
| Rotas | `backend/apps/relatorios/urls.py` (incluídas em `/api/v1/`) |
| Regras e acesso ao banco | `backend/apps/relatorios/servicos.py` |
| Gravação dos arquivos | `backend/apps/relatorios/armazenamento.py` (pasta local, veja o [ADR-004](../arquitetura/decisoes-arquiteturais/ADR-004-object-storage.md)) |
| Testes | `backend/apps/relatorios/tests/` (44 funções de teste contra PostgreSQL: API, acesso por perfil, responsável, concorrência e arquivo) |
| Módulo Android | `android/feature/relatorio/` (captura, validação local e assinatura; ainda não chama estas rotas) |

---

## 5. Pendências

| Pendência | Dono |
|---|---|
| Rota e geração do PDF no servidor (`relatorio_pdf`, link temporário de 15 min proposto) | Pessoa 3 |
| Object Storage definitivo e antivírus (`varredura_status`) | Grupo / infraestrutura |
| Envio do relatório, das evidências e das assinaturas pelo app, na ordem da seção 2 | Pessoa 3, com a Pessoa 4 (Room e fila) e a Pessoa 2 (sincronização) |
| Tipos de treinamento e atendimento online/presencial no contrato de atendimentos | Pessoa 2 |
| Pendência 7 do MER: alcance de "Responder atendimento" para perfis de cliente | Netafim |
| Pendência 8 do MER: assinatura do cliente e nova assinatura depois de edição | Netafim |
