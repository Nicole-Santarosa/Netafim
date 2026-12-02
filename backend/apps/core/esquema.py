"""Filtro do esquema OpenAPI gerado pelo drf-spectacular.

O `docs/api/acesso-openapi.yaml` é gerado e conferido pela CI e cobre só o módulo de acesso. O
contrato dos atendimentos e da sincronização é escrito à mão em `docs/api/atendimentos-openapi.yaml`
(alinhado ao `docs/api/sync.md`), então as rotas do app `atendimentos` ficam de fora do esquema
gerado, para o arquivo do acesso não mudar quando esse app entra na API.
"""


def somente_acesso(endpoints, **kwargs):
    """Hook de pré-processamento: tira do esquema gerado as rotas do app `atendimentos`."""
    mantidos = []
    for caminho, regex, metodo, callback in endpoints:
        # A view de classe fica em `callback.cls`; a de função, no próprio callback.
        modulo = getattr(getattr(callback, "cls", callback), "__module__", "")
        if not modulo.startswith("apps.atendimentos"):
            mantidos.append((caminho, regex, metodo, callback))
    return mantidos
