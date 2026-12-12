"""Onde os arquivos das evidências e das assinaturas são gravados.

O contrato (docs/api/relatorios-openapi.yaml, x-decisoes) decide que o arquivo passa pela API e
que o banco guarda só a ``storage_key``. O armazenamento definitivo (Object Storage, ADR-004)
ainda não foi escolhido, então aqui fica uma camada pequena sobre o ``Storage`` do Django:
hoje grava numa pasta local (ARMAZENAMENTO_ARQUIVOS_DIR); trocar por S3 ou similar depois muda
só esta função, sem mexer nas rotas nem no banco.
"""

from django.conf import settings
from django.core.files.storage import FileSystemStorage


def _storage() -> FileSystemStorage:
    return FileSystemStorage(location=settings.ARMAZENAMENTO_ARQUIVOS_DIR)


def salvar(chave: str, arquivo) -> None:
    """Grava o conteúdo de ``arquivo`` (objeto de arquivo do Django) na ``chave``.

    Reenviar a mesma chave substitui o arquivo anterior: o FileSystemStorage criaria um nome
    novo, e a ``storage_key`` do banco precisa continuar valendo.
    """
    storage = _storage()
    if storage.exists(chave):
        storage.delete(chave)
    nome_gravado = storage.save(chave, arquivo)
    if nome_gravado != chave:  # pragma: no cover - proteção, o nome é sempre o pedido
        raise RuntimeError(f"o armazenamento gravou {nome_gravado!r} em vez de {chave!r}")


def existe(chave: str) -> bool:
    return _storage().exists(chave)
