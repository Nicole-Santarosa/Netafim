"""Onde os arquivos das evidências, das assinaturas e dos PDFs do relatório são gravados.

O contrato (docs/api/relatorios-openapi.yaml, x-decisoes) decide que o arquivo passa pela API e
que o banco guarda só a ``storage_key``. O armazenamento definitivo (Object Storage, ADR-004)
ainda não foi escolhido, então aqui fica uma camada pequena sobre o ``Storage`` do Django:
hoje grava numa pasta local (ARMAZENAMENTO_ARQUIVOS_DIR); trocar por S3 ou similar depois muda
só esta função, sem mexer nas rotas nem no banco.
"""

import logging
from contextlib import contextmanager
from datetime import datetime, timedelta

from django.conf import settings
from django.core import signing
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


def ler(chave: str) -> bytes:
    """Conteúdo inteiro do arquivo da ``chave``. Usado para arquivos pequenos (PDF, assinatura e
    foto do relatório); vídeo não passa por aqui."""
    with _storage().open(chave, "rb") as arquivo:
        return arquivo.read()


def apagar(chave: str) -> None:
    try:
        _storage().delete(chave)
    except OSError:
        logger.exception("arquivo órfão: não foi possível apagar %s", chave)


# ------------------------------------------------------------------ link temporário
# Enquanto o arquivo fica numa pasta local, o link temporário é uma rota da própria API com um
# token assinado pela SECRET_KEY (chave, nome do arquivo, hash esperado, quem pediu e hora de
# emissão). O hash é o que a rota do download confere contra o arquivo. Quem pediu vai no token
# porque a rota não tem login: é com esse usuário que ela pergunta ao banco, na hora do download,
# se o atendimento ainda está visível e se o PDF não venceu por uma anonimização.
#
# Atenção para quando o Object Storage definitivo for escolhido: uma URL pré-assinada do provedor
# não passa pela API e entregaria um PDF vencido até expirar. O download precisa continuar passando
# por aqui, ou a URL precisa ser revogada na anonimização.
_SAL_DO_LINK = "relatorios.link-temporario"


def validade_do_link() -> timedelta:
    return timedelta(minutes=settings.RELATORIO_PDF_LINK_MINUTOS)


def token_do_link(chave: str, nome_arquivo: str, hash_arquivo: str, id_usuario: int) -> str:
    """Token do link: chave, nome do arquivo, o SHA-256 que o conteúdo precisa ter e quem pediu."""
    dados = {"chave": chave, "nome": nome_arquivo, "hash": hash_arquivo, "ator": id_usuario}
    return signing.dumps(dados, salt=_SAL_DO_LINK)


def ler_token_do_link(token: str) -> tuple[str, str, str, int] | None:
    """Chave, nome, hash e id de quem pediu, de um token ainda válido.

    Devolve ``None`` se o token expirou, foi alterado ou não traz o hash ou quem pediu. Token sem
    um dos dois é o de um link emitido antes de eles entrarem no payload: aceitá-lo entregaria o
    arquivo sem conferir a integridade ou o acesso, então o aparelho precisa pedir um link novo.
    """
    try:
        dados = signing.loads(token, salt=_SAL_DO_LINK, max_age=validade_do_link())
    except signing.BadSignature:  # inclui SignatureExpired
        return None
    if "hash" not in dados or not isinstance(dados.get("ator"), int):
        return None
    return dados["chave"], dados["nome"], dados["hash"], dados["ator"]


def expiracao_do_link(agora: datetime) -> datetime:
    return agora + validade_do_link()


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

    def descartar(self, chave: str) -> None:
        """Apaga um arquivo gravado nesta transação cuja parte no banco foi desfeita (savepoint),
        enquanto o resto da transação continua."""
        if chave in self._gravados:
            self._gravados.remove(chave)
        apagar(chave)

    def _apagar_gravados(self) -> None:
        for chave in self._gravados:
            apagar(chave)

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
