"""Erros do módulo de relatórios no formato ``{"codigo", "detail"}`` (ErroRegra do contrato)."""

from rest_framework import status
from rest_framework.exceptions import APIException


class ErroRegra(APIException):
    """Base: o corpo é atribuído direto para o DRF não converter os valores em texto."""

    status_code = status.HTTP_409_CONFLICT

    def __init__(self, codigo: str, detail: str, **extra):
        super().__init__()
        self.detail = {"codigo": codigo, "detail": detail, **extra}


class SemPermissao(ErroRegra):
    status_code = status.HTTP_403_FORBIDDEN

    def __init__(self, detail: str):
        super().__init__("sem_permissao", detail)


class Duplicado(ErroRegra):
    def __init__(self, detail: str):
        super().__init__("duplicado", detail)


class ConflitoDeVersao(ErroRegra):
    def __init__(self, versao_atual: int):
        super().__init__(
            "conflito_de_versao",
            "O relatório foi alterado por outra pessoa. Atualize e tente de novo.",
            versao_atual=versao_atual,
        )


class ArquivoGrandeDemais(ErroRegra):
    status_code = status.HTTP_413_REQUEST_ENTITY_TOO_LARGE

    def __init__(self, limite: int):
        super().__init__(
            "arquivo_grande_demais", f"O arquivo passa do limite de {limite} bytes para o tipo."
        )


class TipoDeArquivoDiferente(ErroRegra):
    status_code = status.HTTP_415_UNSUPPORTED_MEDIA_TYPE

    def __init__(self, esperado: str):
        super().__init__(
            "tipo_de_midia_nao_suportado",
            f"O Content-Type precisa ser o mesmo registrado na evidência ({esperado}).",
        )


class ArquivoDoRelatorioAusente(ErroRegra):
    """O banco diz que o arquivo chegou, mas ele não está no armazenamento.

    Serve para interromper a geração do PDF e não chega ao aparelho: ``gerar_pdf_se_pronto``
    trata, e quem pediu o PDF recebe ``pdf_em_geracao``.
    """

    def __init__(self):
        super().__init__(
            "arquivo_do_relatorio_ausente",
            "Um arquivo do relatório não foi encontrado no armazenamento.",
        )


class PdfIndisponivel(ErroRegra):
    """O PDF está registrado, mas o arquivo não pode ser entregue: sumiu ou não bate com o hash.

    Não é o caso de ``PdfEmGeracao``. Lá o PDF ainda vai ser gerado e vale tentar de novo; aqui ele
    já foi gerado e não será refeito (o PDF de uma versão é gravado uma vez, e o rodapé leva a hora
    da geração, então o arquivo novo teria outro hash). Repetir a chamada não resolve: é preciso
    restaurar o arquivo no armazenamento.
    """

    status_code = status.HTTP_503_SERVICE_UNAVAILABLE

    def __init__(self):
        super().__init__(
            "pdf_indisponivel",
            "O PDF do relatório está registrado, mas o arquivo não está disponível no momento.",
        )


class PdfEmGeracao(ErroRegra):
    def __init__(self):
        super().__init__(
            "pdf_em_geracao",
            "O relatório está finalizado, mas o PDF ainda não está pronto. Tente de novo depois.",
        )
