import json

from django.db import DatabaseError, connection, transaction

from apps.satisfacao.models import PerguntaSatisfacao, PesquisaSatisfacao, RespostaSatisfacao


class PesquisaJaRespondida(Exception):
    pass


class PerguntasInvalidas(Exception):
    pass


def listar(id_atendimento=None):
    pesquisas = PesquisaSatisfacao.objects.all().order_by("-data_envio", "-id_pesquisa")
    if id_atendimento is not None:
        pesquisas = pesquisas.filter(id_atendimento=id_atendimento)
    return pesquisas


def obter(id_pesquisa):
    return PesquisaSatisfacao.objects.filter(pk=id_pesquisa).first()


def perguntas_ativas():
    return PerguntaSatisfacao.objects.filter(ativa=True).order_by("ordem", "id_pergunta")


def respostas_da_pesquisa(id_pesquisa):
    return RespostaSatisfacao.objects.filter(id_pesquisa=id_pesquisa).order_by("id_pergunta")


def _pode_operar_atendimento(id_atendimento):
    with connection.cursor() as cursor:
        cursor.execute("select app_atendimento_operavel(%s)", [id_atendimento])
        return cursor.fetchone()[0]


def registrar_resposta(id_pesquisa, nota_geral, respostas):
    with transaction.atomic():
        # Desde a 022, app_django só lê pesquisa_satisfacao. A resposta passa por
        # fn_registrar_resposta_pesquisa (SECURITY DEFINER), que confere no banco:
        # usuário logado com responder_atendimento, ser o solicitante (42501, 403),
        # atendimento resolvido, não excluído e dentro do prazo (23514, 422) e
        # grava o respondente como app_usuario_id().
        pesquisa = PesquisaSatisfacao.objects.filter(pk=id_pesquisa).first()
        if pesquisa is None or not _pode_operar_atendimento(pesquisa.id_atendimento):
            return None
        if pesquisa.data_resposta is not None:
            raise PesquisaJaRespondida

        ids_perguntas = {item["id_pergunta"] for item in respostas}
        ids_existentes = set(
            PerguntaSatisfacao.objects.filter(pk__in=ids_perguntas).values_list(
                "id_pergunta", flat=True
            )
        )
        if ids_existentes != ids_perguntas:
            raise PerguntasInvalidas

        notas = json.dumps(respostas, ensure_ascii=False)
        try:
            # Savepoint permite traduzir apenas a duplicidade concorrente; os
            # demais erros do banco continuam visíveis em vez de serem ocultados.
            with transaction.atomic(), connection.cursor() as cursor:
                cursor.execute(
                    """
                    select fn_registrar_resposta_pesquisa(
                        %s::integer, %s::text, %s::smallint, %s::jsonb
                    )
                    """,
                    [id_pesquisa, None, nota_geral, notas],
                )
        except DatabaseError as exc:
            causa = exc.__cause__
            mensagem = getattr(getattr(causa, "diag", None), "message_primary", "")
            if "esta pesquisa já foi respondida" in mensagem:
                raise PesquisaJaRespondida from exc
            raise

        return obter(id_pesquisa)
