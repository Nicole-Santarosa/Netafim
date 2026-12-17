"""Filtro do esquema OpenAPI gerado pelo drf-spectacular.

O `docs/api/acesso-openapi.yaml` é gerado e conferido pela CI e cobre só o módulo de acesso. O
contrato dos atendimentos e da sincronização é escrito à mão em `docs/api/atendimentos-openapi.yaml`
(alinhado ao `docs/api/sync.md`), então as rotas do app `atendimentos` ficam de fora do esquema
gerado, para o arquivo do acesso não mudar quando esse app entra na API. O mesmo vale para o app
`relatorios`, cujo contrato fica em `docs/api/relatorios-openapi.yaml`.
"""

# Apps com contrato escrito à mão em docs/api, fora do esquema gerado do acesso.
APPS_COM_CONTRATO_PROPRIO = ("apps.atendimentos", "apps.relatorios")


def somente_acesso(endpoints, **kwargs):
    """Hook de pré-processamento: tira do esquema gerado as rotas dos apps com contrato próprio."""
    mantidos = []
    for caminho, regex, metodo, callback in endpoints:
        # A view de classe fica em `callback.cls`; a de função, no próprio callback.
        modulo = getattr(getattr(callback, "cls", callback), "__module__", "")
        if not modulo.startswith(APPS_COM_CONTRATO_PROPRIO):
            mantidos.append((caminho, regex, metodo, callback))
    return mantidos
