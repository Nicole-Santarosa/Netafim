"""Onde os arquivos das evidências e das assinaturas são gravados.

O contrato (docs/api/relatorios-openapi.yaml, x-decisoes) decide que o arquivo passa pela API e
que o banco guarda só a ``storage_key``. O armazenamento definitivo (Object Storage, ADR-004)
ainda não foi escolhido, então aqui fica uma camada pequena sobre o ``Storage`` do Django:
hoje grava numa pasta local (ARMAZENAMENTO_ARQUIVOS_DIR); trocar por S3 ou similar depois muda
só esta função, sem mexer nas rotas nem no banco.
"""

import logging
from contextlib import contextmanager

from django.conf import settings
from django.core.files.storage import FileSystemStorage
from django.db import Error as ErroDeBanco
from django.db import connection, transaction

logger = logging.getLogger(__name__)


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
        storage.delete(nome_gravado)
        raise RuntimeError(f"o armazenamento gravou {nome_gravado!r} em vez de {chave!r}")


def existe(chave: str) -> bool:
    return _storage().exists(chave)


class TransacaoComArquivos:
    """Arquivos gravados e travas de uma transação (veja ``transacao_com_arquivos``)."""

    def __init__(self):
        self._gravados: list[str] = []
        self._travas: list[str] = []

    def travar(self, nome: str) -> None:
        """Faz requisições simultâneas sobre o mesmo ``nome`` esperarem a vez.

        É uma trava consultiva de SESSÃO: continua valendo depois do commit ou do rollback, até a
        limpeza dos arquivos terminar. Assim a limpeza de uma requisição que falhou não apaga o
        arquivo que outra acabou de gravar. Precisa de conexão direta ou Session pooler.
        """
        with connection.cursor() as cursor:
            cursor.execute("select pg_advisory_lock(hashtextextended(%s, 0))", [nome])
        self._travas.append(nome)

    def salvar(self, chave: str, arquivo) -> None:
        # Anota antes de gravar: uma falha no meio da escrita deixa um arquivo pela metade.
        self._gravados.append(chave)
        salvar(chave, arquivo)

    def _apagar_gravados(self) -> None:
        for chave in self._gravados:
            try:
                _storage().delete(chave)
            except OSError:
                logger.exception("arquivo órfão: não foi possível apagar %s", chave)

    def _soltar_travas(self) -> None:
        try:
            with connection.cursor() as cursor:
                for nome in self._travas:
                    cursor.execute("select pg_advisory_unlock(hashtextextended(%s, 0))", [nome])
        except ErroDeBanco:
            # Fechar a conexão solta as travas, e o erro original da requisição não é escondido.
            logger.exception("falha ao soltar travas; a conexão será fechada")
            connection.close()


@contextmanager
def transacao_com_arquivos():
    """Transação em que os arquivos gravados só ficam se o banco confirmar.

    Se houver exceção, rollback (inclusive o que o tratador de erros do DRF pede) ou falha no
    próprio commit, os arquivos gravados por ``TransacaoComArquivos.salvar`` são apagados. Tem de
    ser a transação mais externa (``durable=True``): dentro de outra, o commit só viria depois da
    limpeza. Um processo encerrado entre a gravação e o commit ainda pode deixar arquivo órfão.
    """
    pendente = TransacaoComArquivos()
    confirmou = False

    def marcar_confirmado():
        nonlocal confirmou
        confirmou = True

    try:
        with transaction.atomic(durable=True):
            transaction.on_commit(marcar_confirmado)
            yield pendente
    finally:
        if not confirmou:
            pendente._apagar_gravados()
        pendente._soltar_travas()
