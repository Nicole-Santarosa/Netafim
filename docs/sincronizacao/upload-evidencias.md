# Upload de evidências

> **Status (16/12/2026):** contrato fechado no #57 e no #85 (`docs/api/relatorios-openapi.yaml`
> v0.2.0) e implementado no backend pelo #86. No aparelho, o envio ainda não está ligado: o
> módulo `:feature:relatorio` captura e valida os arquivos, mas não chama estas rotas.
> Se este resumo divergir do contrato, vale o contrato.

## 1. Objetivo

Documentar o envio de evidências do aplicativo Android ao servidor, separando os metadados do
arquivo binário. Assim o cadastro da evidência é confirmado mesmo quando o arquivo ainda não
conseguiu ser transferido.

Evidências **não** passam pelo `/sync/push` nem pelo `/sync/pull`. Usam rotas próprias,
chamadas depois do push do atendimento e do `PUT` do relatório em rascunho.

## 2. Fluxo geral

1. O app registra os metadados da evidência localmente.
2. O app envia os metadados: `POST /api/v1/atendimentos/{id_atendimento}/evidencias`.
3. O servidor gera a `storage_key` (`evidencias/{id_atendimento}/{id_evidencia}`) e devolve o
   registro com `status_upload = pendente`.
4. Com os metadados confirmados, o app envia o binário:
   `PUT /api/v1/evidencias/{id_evidencia}/arquivo`.
5. O servidor confere `Content-Type`, tamanho e SHA-256 contra os metadados.
6. Se bater, grava o arquivo, marca `status_upload = enviado` e preenche `data_upload`.
7. Se falhar, o app agenda nova tentativa conforme a seção 6.

## 3. Metadados (`POST .../evidencias`)

Campos enviados pelo aparelho, com o `id_evidencia` (UUID) gerado no próprio aparelho:

- `etapa` (`constatacao`, `atividade`, `geral`, `anexo_extra`);
- `tipo_arquivo` (`foto`, `video`, `documento`);
- `origem_captura` (`camera_app` ou `anexo`);
- `mime_type`;
- `tamanho_bytes`;
- `hash_arquivo` (SHA-256 em hexadecimal minúsculo);
- `data_captura`;
- `latitude` e `longitude`, juntas ou ausentes.

O servidor decide `storage_key`, `status_upload`, `tentativas_upload`, `data_upload` e
`varredura_status`.

**Quando o registro conta como confirmado**
- HTTP 201 com corpo válido, o mesmo `id_evidencia` e os mesmos valores enviados.
- HTTP 200 na repetição idempotente (mesmo `id_evidencia`, mesmos dados), sob o mesmo critério.
- Não confirmam: 409 `duplicado` (mesmo id com dados diferentes), 400, 403, 404, 422, corpo
  ausente ou inválido, id ou campos divergentes.

Um `tamanho_bytes` acima do limite do tipo é recusado já aqui, com 400 no campo.

## 4. Envio do binário (`PUT /evidencias/{id_evidencia}/arquivo`)

O corpo é o arquivo inteiro (sem envio em partes), com `Content-Type` igual ao `mime_type`
registrado.

| Resposta | Quando | Efeito no registro |
|---|---|---|
| 200 | Tamanho e SHA-256 conferem, ou o arquivo já estava gravado igual | `enviado`, `data_upload` preenchida |
| 413 `arquivo_grande_demais` | Os bytes recebidos passam do limite do tipo | Nada muda. Erro definitivo daquele arquivo |
| 415 `tipo_de_midia_nao_suportado` | `Content-Type` diferente do `mime_type` registrado | Nada muda |
| 422 `arquivo_divergente` | Tamanho diferente do declarado (dentro do limite) ou SHA-256 diferente | `status_upload = erro`, `tentativas_upload` + 1, metadados intactos |
| 422 `arquivo_divergente`, evidência já `enviado` | Reenvio que não bate (por exemplo, cortado no meio) | Nada muda; o arquivo bom continua gravado |
| 403 `sem_permissao`, 404 `nao_encontrado` | Sem permissão ou evidência não visível | Nada muda |

## 5. Ordem dentro do atendimento

1. Atendimento → relatório em rascunho → metadados de **todas** as evidências → assinaturas →
   finalizar → atendimento `resolvido`.
2. Uma operação de metadados de evidência por vez; a próxima só fica elegível depois de
   confirmar a anterior.
3. Em 409 ou 422 não há reenvio automático: as operações seguintes do mesmo atendimento ficam
   na fila até a recusa ser resolvida. Outros atendimentos seguem independentes.
4. **Finalizar só fica elegível depois que todos os metadados de evidência estiverem
   confirmados** pelo servidor (o banco aplica a migração 026 desde 13/12/2026: depois de
   finalizado, só o Netafim Admin acrescenta evidência).
5. O upload dos bytes não bloqueia finalizar, e finalizar não muda o estado nem as tentativas
   do upload.

## 6. Reenvio e idempotência

- Repetir o `POST` de metadados com o mesmo `id_evidencia` e os mesmos dados responde 200.
- Repetir o `PUT` do arquivo igual ao já gravado responde 200, sem regravar.
- No aparelho: até 5 tentativas automáticas, com espera de 1, 2, 4, 8 e 16 minutos. Depois,
  só reenvio manual. 413 não tem nova tentativa automática.
- Falha de validação (tamanho ou hash) pede correção ou descarte, não repetição cega.
- Requisições simultâneas sobre a mesma evidência esperam a vez no servidor (trava no
  PostgreSQL), e um arquivo gravado numa transação que falhou é apagado.

## 7. Tipos e limites

- Foto e vídeo só pela câmera do app (`camera_app`); documento só como `anexo`, na etapa
  `anexo_extra`, em PDF. PDF nunca vale como evidência `geral`.
- MIME: foto `image/jpeg`, `image/png`, `image/webp`, `image/heic`; vídeo `video/mp4`,
  `video/quicktime`, `video/3gpp`; documento `application/pdf`.
- Limites: foto e PDF até 20 MB, vídeo até 500 MB.

Não ampliar os formatos aceitos sem revisar os CHECKs do banco e o contrato.

## 8. Armazenamento

O binário vai pela API (proxy), não por URL pré-assinada. O banco guarda só a `storage_key` e os
metadados. Hoje o backend grava numa pasta local; a troca pelo Object Storage definitivo fica
na camada `backend/apps/relatorios/armazenamento.py` (veja o
[ADR-004](../arquitetura/decisoes-arquiteturais/ADR-004-object-storage.md)).

## 9. Pendências

- Ligar o envio no app: o módulo `:feature:relatorio` precisa passar as evidências para a
  camada local e a fila da Pessoa 4 e para a sincronização da Pessoa 2, nesta ordem.
- Antivírus e `varredura_status`: dependem da escolha do Object Storage.
- Provedor do Object Storage, retenção e backup.

## 10. Referências

- `docs/api/relatorios-openapi.yaml` v0.2.0 (rotas de evidência, `x-decisoes`).
- [`docs/api/relatorios.md`](../api/relatorios.md).
- Implementação: `backend/apps/relatorios/` (#86).
