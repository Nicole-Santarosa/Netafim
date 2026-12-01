from django.apps import AppConfig
from django.conf import settings
from django.core import checks


def verificar_conexao_auth(app_configs, **kwargs):
    """Avisa enquanto o login lê o hash da senha pela conexão comum (modo legado, DT-002)."""
    if getattr(settings, "CONEXAO_AUTH_CONFIGURADA", False):
        return []
    return [
        checks.Warning(
            "A conexão 'auth' não está configurada (DB_AUTH_PASSWORD ausente): o login lê o hash "
            "da senha pela conexão comum (modo legado).",
            hint="Depois de aplicar a proposta 004 no banco, defina DB_AUTH_USER e "
            "DB_AUTH_PASSWORD (ver .env.example).",
            id="contas.W001",
        )
    ]


CACHES_SO_DO_PROCESSO = (
    "django.core.cache.backends.locmem.LocMemCache",
    "django.core.cache.backends.dummy.DummyCache",
)


def verificar_cache_compartilhado(app_configs, **kwargs):
    """Na implantação, recusa cache que não é compartilhado entre os workers.

    O desafio do MFA, o corte de access tokens e o limite de tentativas ficam no cache.
    """
    fora = [
        apelido
        for apelido in ("default", "seguranca")
        if settings.CACHES.get(apelido, {}).get("BACKEND") in CACHES_SO_DO_PROCESSO
    ]
    if not fora:
        return []
    return [
        checks.Error(
            f"Cache não compartilhado entre os workers ({', '.join(fora)}): o segundo passo do "
            "login com MFA pode ser recusado, o corte de access tokens e o limite de tentativas "
            "passam a valer por processo.",
            hint="Defina CACHE_DIR para uma pasta gravável (um único contêiner) ou configure um "
            "cache de rede.",
            id="contas.E001",
        )
    ]


class ContasConfig(AppConfig):
    """Módulo de acesso: usuários, organizações, perfis, permissões e autenticação."""

    default_auto_field = "django.db.models.BigAutoField"
    name = "apps.contas"
    label = "contas"
    verbose_name = "Usuários e permissões"

    def ready(self):
        checks.register(verificar_conexao_auth)
        checks.register(verificar_cache_compartilhado, deploy=True)
