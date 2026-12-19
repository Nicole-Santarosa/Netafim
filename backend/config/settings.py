"""
Configuração do projeto Django da API Netafim.

PROVISÓRIO: esta base foi criada junto com o módulo de acesso para que ele pudesse
rodar e ser testado. Deve ser revisada e alinhada com o grupo antes do merge.

Toda configuração sensível vem de variáveis de ambiente (ver .env.example na raiz).
"""

import os
import tempfile
import warnings
from datetime import timedelta
from pathlib import Path

import dj_database_url
from django.core.exceptions import ImproperlyConfigured

BASE_DIR = Path(__file__).resolve().parent.parent


def carregar_env(caminho: Path) -> None:
    """Lê o arquivo .env (CHAVE=valor por linha) e joga em os.environ.

    Variáveis que já existem no ambiente têm prioridade sobre o arquivo, assim
    um servidor ou o CI conseguem sobrescrever sem mexer no .env.
    """
    if not caminho.exists():
        return
    for linha in caminho.read_text(encoding="utf-8").splitlines():
        linha = linha.strip()
        if not linha or linha.startswith("#") or "=" not in linha:
            continue
        chave, valor = linha.split("=", 1)
        os.environ.setdefault(chave.strip(), valor.strip().strip("'\""))


carregar_env(BASE_DIR / ".env")


def env(*nomes: str, default: str | None = None, required: bool = False) -> str | None:
    """Primeira variável preenchida entre as informadas (o nome curto do grupo e o DJANGO_*)."""
    value = next((os.environ[n] for n in nomes if os.environ.get(n)), default)
    if required and not value:
        raise ImproperlyConfigured(
            f"Variável de ambiente obrigatória ausente: {' ou '.join(nomes)}"
        )
    return value


def env_bool(*nomes: str, default: bool = False) -> bool:
    return str(env(*nomes, default=str(default))).strip().lower() in {"1", "true", "yes", "sim"}


def env_list(*nomes: str, default: str = "") -> list[str]:
    return [item.strip() for item in str(env(*nomes, default=default)).split(",") if item.strip()]


DEBUG = env_bool("DEBUG", "DJANGO_DEBUG", default=False)
# Sem valor padrão em produção: se faltar, o projeto não sobe com segredo fraco.
SECRET_KEY = env(
    "SECRET_KEY",
    "DJANGO_SECRET_KEY",
    default="dev-inseguro-troque-em-producao" if DEBUG else None,
    required=not DEBUG,
)
ALLOWED_HOSTS = env_list(
    "ALLOWED_HOSTS", "DJANGO_ALLOWED_HOSTS", default="localhost,127.0.0.1" if DEBUG else ""
)
CSRF_TRUSTED_ORIGINS = env_list("DJANGO_CSRF_TRUSTED_ORIGINS")

# API pura com JWT: sem admin, sessões, mensagens nem as tabelas do Django. O esquema (tabelas,
# gatilhos, funções e RLS) é do banco do grupo; o Django nunca roda migrate nele (ver
# apps/contas/models.py). django.contrib.auth e contenttypes ficam só porque o simplejwt e o
# AbstractBaseUser os importam.
INSTALLED_APPS = [
    "django.contrib.auth",
    "django.contrib.contenttypes",
    "django.contrib.staticfiles",
    "rest_framework",
    "apps.atendimentos",
    "apps.notificacoes",
    "apps.agendamentos",
    "apps.satisfacao",
    "apps.relatorios",
    "drf_spectacular",
    "apps.contas",
]

MIDDLEWARE = [
    "django.middleware.security.SecurityMiddleware",
    "django.middleware.common.CommonMiddleware",
    "django.middleware.clickjacking.XFrameOptionsMiddleware",
]

ROOT_URLCONF = "config.urls"
WSGI_APPLICATION = "config.wsgi.application"

TEMPLATES = [
    {
        "BACKEND": "django.template.backends.django.DjangoTemplates",
        "DIRS": [],
        "APP_DIRS": True,
        "OPTIONS": {
            "context_processors": [
                "django.template.context_processors.request",
            ],
        },
    },
]

# Banco: PostgreSQL (Supabase em produção). O módulo depende de RLS, gatilhos e funções do
# PostgreSQL. A API conecta como app_django (sem BYPASSRLS), nunca como dono do esquema nem como
# postgres. No Supabase use o Session pooler (IPv4, porta 5432): usuário
# "app_django.<ref-do-projeto>".
if os.environ.get("DB_HOST"):
    # Variáveis separadas (convenção do grupo): sem o problema de caractere especial na senha.
    DATABASES = {
        "default": {
            "ENGINE": "django.db.backends.postgresql",
            "NAME": env("DB_NAME", default="postgres"),
            "USER": env("DB_USER", default="app_django"),
            "PASSWORD": env("DB_PASSWORD", required=True),
            "HOST": env("DB_HOST", required=True),
            "PORT": env("DB_PORT", default="5432"),
            "CONN_MAX_AGE": int(env("DATABASE_CONN_MAX_AGE", default="60")),
            "CONN_HEALTH_CHECKS": True,
            # Sem criptografia o padrão do libpq ("prefer") aceitaria uma conexão em texto puro.
            # Fora da própria máquina exige SSL; DB_SSLMODE troca (ex.: "disable" num banco local).
            "OPTIONS": {
                "sslmode": env(
                    "DB_SSLMODE",
                    default="prefer"
                    if os.environ["DB_HOST"] in {"localhost", "127.0.0.1", "db"}
                    else "require",
                )
            },
        }
    }
else:
    DATABASES = {
        "default": dj_database_url.parse(
            env("DATABASE_URL", default="postgres://app_django:app_django@localhost:5432/netafim"),
            conn_max_age=int(env("DATABASE_CONN_MAX_AGE", default="60")),
            conn_health_checks=True,
        )
    }
# Cada requisição é uma transação: o ator informado ao banco (set_config local) só vale dentro dela.
DATABASES["default"]["ATOMIC_REQUESTS"] = True
# Pooler do Supabase: sem cursor no servidor e sem prepared statements.
DATABASES["default"]["DISABLE_SERVER_SIDE_CURSORS"] = True
DATABASES["default"].setdefault("OPTIONS", {})["prepare_threshold"] = None

# Conexão "auth" (DT-002): papel app_auth, sem privilégio em nenhuma tabela, que só executa
# fn_credencial_por_email e fn_credencial_por_id. É a única que recebe o hash da senha; a conexão
# "default" (app_django) não lê usuario.password. Mesmo banco e servidor, outro usuário. No pooler
# do Supabase o usuário é "app_auth.<ref-do-projeto>". Sem ATOMIC_REQUESTS (só leitura de função).
#
# OPCIONAL de propósito: só existe quando DB_AUTH_PASSWORD está definida. Sem ela nada falha na
# subida (quem importa este settings, como os testes do módulo de atendimentos, segue funcionando) e
# o login usa o modo LEGADO (ver servicos/credenciais.py), que só funciona enquanto o banco ainda
# deixa o app_django ler a senha, isto é, antes de aplicar a proposta 004.
CONEXAO_AUTH_CONFIGURADA = bool(env("DB_AUTH_PASSWORD"))
if CONEXAO_AUTH_CONFIGURADA:
    DATABASES["auth"] = {
        **DATABASES["default"],
        "OPTIONS": dict(DATABASES["default"]["OPTIONS"]),
        "USER": env("DB_AUTH_USER", default="app_auth"),
        "PASSWORD": env("DB_AUTH_PASSWORD"),
        "ATOMIC_REQUESTS": False,
    }

AUTH_USER_MODEL = "contas.Usuario"

# O e-mail é único só entre usuários não excluídos (índice único parcial ux_usuario_email, sem
# diferenciar maiúsculas), o que o Django não reconhece sozinho.
SILENCED_SYSTEM_CHECKS = ["auth.E003"]

PASSWORD_HASHERS = [
    "django.contrib.auth.hashers.Argon2PasswordHasher",
    "django.contrib.auth.hashers.PBKDF2PasswordHasher",
]

AUTH_PASSWORD_VALIDATORS = [
    {"NAME": "django.contrib.auth.password_validation.UserAttributeSimilarityValidator"},
    {
        "NAME": "django.contrib.auth.password_validation.MinimumLengthValidator",
        "OPTIONS": {"min_length": 8},
    },
    {"NAME": "django.contrib.auth.password_validation.CommonPasswordValidator"},
    {"NAME": "django.contrib.auth.password_validation.NumericPasswordValidator"},
]

LANGUAGE_CODE = "pt-br"
TIME_ZONE = "America/Sao_Paulo"
USE_I18N = True
USE_TZ = True

STATIC_URL = "static/"
STATIC_ROOT = BASE_DIR / "staticfiles"

# Arquivos das evidências, das assinaturas e dos PDFs (apps/relatorios/armazenamento.py). Pasta
# local até o grupo escolher o Object Storage (ADR-004); o banco guarda só a storage_key, nunca o
# caminho.
ARMAZENAMENTO_ARQUIVOS_DIR = Path(
    env("ARMAZENAMENTO_ARQUIVOS_DIR", default=str(BASE_DIR / "armazenamento"))
)
# Validade do link temporário de download do PDF do relatório (contrato de relatórios, 15 min).
RELATORIO_PDF_LINK_MINUTOS = int(env("RELATORIO_PDF_LINK_MINUTOS", default="15"))
DEFAULT_AUTO_FIELD = "django.db.models.BigAutoField"


# Cache do limite de tentativas por IP (DRF throttling). A memória local é POR PROCESSO: com
# vários workers do gunicorn (Dockerfile: 3) o limite efetivo viraria N vezes o configurado. O cache
# em arquivo é compartilhado entre os processos do mesmo contêiner. Com mais de um contêiner,
# troque por um cache de rede (por exemplo Redis) em CACHES["default"].
def _pasta_do_cache() -> str | None:
    """Pasta do cache compartilhado, ou ``None`` se não der para gravar nela (disco só de leitura).

    Não cria a pasta aqui: no build da imagem isto roda como root e o usuário da aplicação ficaria
    sem acesso. O Django cria a pasta na primeira gravação, já com o dono certo.
    """
    try:
        pasta = Path(env("CACHE_DIR") or Path(tempfile.gettempdir()) / "netafim-cache")
        existente = pasta
        while not existente.exists() and existente != existente.parent:
            existente = existente.parent
        return str(pasta) if os.access(existente, os.W_OK | os.X_OK) else None
    except OSError:  # sem pasta temporária utilizável ou sem permissão para consultar a pasta
        return None


_PASTA_CACHE = _pasta_do_cache()
if _PASTA_CACHE:
    CACHES = {
        "default": {
            "BACKEND": "django.core.cache.backends.filebased.FileBasedCache",
            "LOCATION": _PASTA_CACHE,
        },
        # Estado de segurança (desafios do MFA e corte de access tokens) em pasta própria: o limite
        # de tentativas não pode expulsar essas chaves quando o cache dele enche.
        "seguranca": {
            "BACKEND": "django.core.cache.backends.filebased.FileBasedCache",
            "LOCATION": str(Path(_PASTA_CACHE) / "seguranca"),
            "OPTIONS": {"MAX_ENTRIES": 100_000},
        },
    }
else:
    # Nunca impedir a API de subir por causa do cache; o limite volta a valer por processo.
    warnings.warn(
        "Sem pasta gravável para o cache: o limite de tentativas por IP vale por processo. "
        "Defina CACHE_DIR para uma pasta gravável.",
        stacklevel=1,
    )
    # Neste modo cada processo tem a própria memória: com mais de um worker, o segundo passo do
    # login com MFA pode cair em outro processo e ser recusado. Defina CACHE_DIR.
    CACHES = {
        "default": {"BACKEND": "django.core.cache.backends.locmem.LocMemCache"},
        "seguranca": {
            "BACKEND": "django.core.cache.backends.locmem.LocMemCache",
            "LOCATION": "seguranca",
        },
    }

REST_FRAMEWORK = {
    # Sem sessão do Django não existe AnonymousUser: o anônimo é None.
    "UNAUTHENTICATED_USER": None,
    "UNAUTHENTICATED_TOKEN": None,
    "DEFAULT_AUTHENTICATION_CLASSES": [
        "apps.contas.autenticacao.AutenticacaoJWT",
    ],
    "DEFAULT_PERMISSION_CLASSES": ["rest_framework.permissions.IsAuthenticated"],
    "DEFAULT_PAGINATION_CLASS": "rest_framework.pagination.PageNumberPagination",
    "PAGE_SIZE": 25,
    "DEFAULT_SCHEMA_CLASS": "drf_spectacular.openapi.AutoSchema",
    # Tratador central (apps.core.erros): traduz os erros do PostgreSQL (SQLSTATE) e, para o resto,
    # chama padronizar_erro do acesso, que põe "codigo" no 401, 403, 404, 405 e 415 (o 400 de
    # validação segue o formato padrão do DRF). Documentação Técnica, seção 2.2.
    "EXCEPTION_HANDLER": "apps.core.erros.tratar_excecao",
    "DEFAULT_THROTTLE_CLASSES": ["rest_framework.throttling.ScopedRateThrottle"],
    "DEFAULT_THROTTLE_RATES": {
        "login": env("THROTTLE_LOGIN", default="10/min"),
        "cadastro": env("THROTTLE_CADASTRO", default="5/hour"),
        "mfa": env("THROTTLE_MFA", default="10/min"),
        "titular": env("THROTTLE_TITULAR", default="20/hour"),
    },
}

# Token de acesso curto (JWT). O refresh token é opaco, guardado só como hash
# em TOKEN_ACESSO, com rotação e detecção de reuso (MER/DER, Anexo A.5).
SIMPLE_JWT = {
    "ACCESS_TOKEN_LIFETIME": timedelta(minutes=int(env("JWT_ACCESS_MINUTOS", default="15"))),
    "ALGORITHM": "HS256",
    # "or": variável presente porém vazia (como no .env.example) cai na chave do Django.
    "SIGNING_KEY": env("JWT_SIGNING_KEY") or SECRET_KEY,
    "USER_ID_FIELD": "id_usuario",
    "USER_ID_CLAIM": "sub",
    "AUTH_HEADER_TYPES": ("Bearer",),
    "UPDATE_LAST_LOGIN": False,
}

CONTAS = {
    # Validades e bloqueio por tentativas são regras do BANCO (fn_emitir_token e
    # fn_registrar_login):
    # refresh 90 dias, convite 14 dias, redefinição 2 horas, bloqueio de 15 min após 5 falhas.
    # Estes dois valores só alimentam o texto dos e-mails.
    "CONVITE_DIAS": 14,
    "RESET_SENHA_HORAS": 2,
    "VERSAO_TERMO_VIGENTE": env("VERSAO_TERMO_VIGENTE", default="1.0"),
    "URL_APP_CONVITE": env("URL_APP_CONVITE", default="netafim://convite"),
}

SPECTACULAR_SETTINGS = {
    "TITLE": "API Netafim Pós-venda",
    "DESCRIPTION": "Contrato da API do aplicativo de atendimento técnico Netafim.",
    "VERSION": "0.1.0",
    "SERVE_INCLUDE_SCHEMA": False,
    "COMPONENT_SPLIT_REQUEST": True,
    # O esquema gerado cobre só o acesso; atendimentos e sync têm contrato próprio em docs/api.
    "PREPROCESSING_HOOKS": ["apps.core.esquema.somente_acesso"],
    "ENUM_NAME_OVERRIDES": {
        "TipoOrganizacaoEnum": "apps.contas.constantes.TipoOrganizacao",
        "SituacaoUsuarioEnum": "apps.contas.constantes.SituacaoUsuario",
        "NivelPerfilEnum": "apps.contas.constantes.NivelPerfil",
        "StatusOrganizacaoEnum": "apps.contas.constantes.StatusOrganizacao",
        "TipoNotificacaoEnum": "apps.notificacoes.models.TipoNotificacao",
        "StatusAgendamentoEnum": "apps.agendamentos.models.StatusAgendamento",
    },
}

EMAIL_BACKEND = env("EMAIL_BACKEND", default="django.core.mail.backends.console.EmailBackend")
DEFAULT_FROM_EMAIL = env("DEFAULT_FROM_EMAIL", default="nao-responda@netafim.local")
EMAIL_HOST = env("EMAIL_HOST", default="localhost")
EMAIL_PORT = int(env("EMAIL_PORT", default="587"))
EMAIL_HOST_USER = env("EMAIL_HOST_USER", default="")
EMAIL_HOST_PASSWORD = env("EMAIL_HOST_PASSWORD", default="")
EMAIL_USE_TLS = env_bool("EMAIL_USE_TLS", default=True)

if not DEBUG:
    SECURE_PROXY_SSL_HEADER = ("HTTP_X_FORWARDED_PROTO", "https")
    SECURE_SSL_REDIRECT = env_bool("DJANGO_SECURE_SSL_REDIRECT", default=True)
    SESSION_COOKIE_SECURE = True
    CSRF_COOKIE_SECURE = True
    SECURE_HSTS_SECONDS = int(env("DJANGO_HSTS_SECONDS", default="31536000"))
    SECURE_HSTS_INCLUDE_SUBDOMAINS = True
    SECURE_CONTENT_TYPE_NOSNIFF = True

LOGGING = {
    "version": 1,
    "disable_existing_loggers": False,
    "formatters": {"padrao": {"format": "%(asctime)s %(levelname)s %(name)s %(message)s"}},
    "handlers": {"console": {"class": "logging.StreamHandler", "formatter": "padrao"}},
    "root": {"handlers": ["console"], "level": env("LOG_LEVEL", default="INFO")},
}
