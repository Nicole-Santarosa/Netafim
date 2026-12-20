# ADR-004 — Object Storage privado e separado para arquivos

- **Status:** Aceito como decisão de arquitetura no Documento de Requisitos e no MER/DER. O
  provedor ainda não foi escolhido; hoje o backend grava numa pasta local (seção "Estado atual").
- **Referência temporal:** Documento de Requisitos (setembro/2026), MER/DER (29/09/2026),
  contrato `docs/api/relatorios-openapi.yaml` v0.2.0 (#57 e #85) e implementação no #86
  (dezembro/2026).

## Contexto
O sistema precisa armazenar fotos, vídeos, assinaturas e PDFs. Esses arquivos precisam de
controle de acesso, integridade e verificação de segurança, sem misturar binários ao banco
relacional.

## Decisão
Utilizar Object Storage separado e privado. O PostgreSQL armazena `storage_key`, hash e
metadados, não o binário nem URL pública permanente.

## Consequências
- O banco relacional mantém metadados e referências.
- Os arquivos ficam fora do PostgreSQL.
- O acesso é autorizado pela API e, para download, gerado sob demanda (link temporário).
- O servidor confere tamanho e SHA-256 antes de gravar.
- O download de evidências só deve ser liberado após `varredura_status = limpo`.
- O upload respeita os tipos, MIME e etapas permitidos pelos CHECKs do banco.

## Fluxo decidido (contrato v0.2.0)
1. O Android registra os metadados (`POST /api/v1/atendimentos/{id}/evidencias`). O servidor
   gera a `storage_key` e devolve `status_upload = pendente`.
2. O binário vai pela própria API, inteiro (`PUT /api/v1/evidencias/{id}/arquivo`). A opção de
   **proxy pela API** foi a escolhida; URL pré-assinada não é usada na v1.
3. O servidor confere `Content-Type`, tamanho e SHA-256 contra os metadados.
4. Se bater, grava o arquivo na `storage_key`, marca `enviado` e preenche `data_upload`.
5. A varredura de segurança ainda não existe (veja Pendências).
6. A assinatura vai junto do registro, em `multipart/form-data`, com a imagem PNG.

Chaves geradas pelo servidor:
- evidência: `evidencias/{id_atendimento}/{id_evidencia}`;
- assinatura: `assinaturas/{id_atendimento}/{id_assinatura}.png`.

Limites: foto e PDF até 20 MB, vídeo até 500 MB, imagem da assinatura até 2 MB.

## Estado atual (16/12/2026)
- `backend/apps/relatorios/armazenamento.py` é uma camada pequena sobre o `Storage` do Django.
  Hoje usa `FileSystemStorage` na pasta `ARMAZENAMENTO_ARQUIVOS_DIR` (variável de ambiente;
  padrão `backend/armazenamento`).
- A gravação do arquivo acompanha a transação do banco: se a transação falha, o arquivo gravado
  é apagado.
- Trocar para o Object Storage definitivo deve mudar só essa camada, sem mexer nas rotas, no
  contrato nem no banco.

## Alternativas consideradas
Os documentos consultados não registram comparação formal entre provedores. Não presumir um
fornecedor específico.

## Pendências
- Escolher o provedor e a região do Object Storage e configurar a camada de armazenamento.
- Antivírus e `varredura_status`: dependem da escolha do armazenamento.
- Link temporário do PDF do relatório: 15 minutos proposto, a confirmar junto com a rota do PDF.
- Retenção e backup dos arquivos.

## Referências
Documento de Requisitos (5.2 e apêndice 10.2); MER e DER (página 3 e EVIDENCIA);
`docs/api/relatorios-openapi.yaml` v0.2.0 (`x-decisoes` e `x-decisoes-em-aberto`);
[`upload-evidencias.md`](../../sincronizacao/upload-evidencias.md).
