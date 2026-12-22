import logging

from django.db import connection, transaction
from rest_framework.exceptions import NotFound

from apps.atendimentos.excecoes import ConflitoDeVersao, SemPermissaoParaAlterar
from apps.atendimentos.models import Atendimento, AtendimentoCultura, AtendimentoProblema, Status
from apps.notificacoes.models import TipoNotificacao
from apps.notificacoes.servicos import notificacoes

logger = logging.getLogger(__name__)


def _notificar(id_usuario, tipo, id_atendimento):
    try:
        notificacoes.criar_notificacao(id_usuario, tipo, id_atendimento)
    except Exception:
        logger.exception(
            "Falha ao criar notificação de atendimento "
            "(tipo=%s, id_usuario=%s, id_atendimento=%s)",
            tipo,
            id_usuario,
            id_atendimento,
        )

# Colunas que quem abre o atendimento pode informar. Qualquer chave fora desta
# lista é descartada antes do INSERT. Ficam de fora, por grupo:
#
# - Colunas que o banco preenche sozinho no gatilho fn_atendimento_antes:
#   numero_protocolo (o servidor gera o OS-####), versao (sempre 1 na abertura)
#   e sync_seq (cursor da sincronização, sobrescrito pelo gatilho).
# - status: o gatilho recusa qualquer valor diferente de "aberto" na abertura,
#   então a gente nem deixa passar e o banco usa o padrão.
# - Datas controladas pelo servidor: data_criacao e data_atualizacao (relógio
#   do servidor), data_conclusao e data_encerramento (o gatilho preenche quando
#   o status muda), e deletado_em (exclusão lógica, não existe na abertura).
# - Destinação e responsável: destinado_a, id_distribuidor e
#   id_tecnico_responsavel. Só o Netafim Admin destina e só quem tem a
#   permissão vincular_tecnico aloca o técnico, então não nascem no pedido.
# - id_solicitante: é sempre o usuário logado (o RLS exige). Por isso não vem
#   dos dados: a view passa o usuário autenticado como primeiro argumento da
#   função, e assim ninguém abre atendimento em nome de outra pessoa mandando
#   esse campo no corpo do pedido.
# - id_atualizado_por: o gatilho define a partir do usuário logado.
# - prioridade: não é escolha de quem abre; vale o padrão do banco (media).
COLUNAS_ACEITAS_NA_ABERTURA = (
    # O UUID vem do aparelho offline. Assim reenviar o mesmo atendimento é
    # reconhecível (a idempotência fica para outra peça).
    "id_atendimento",
    # Classificação do pedido.
    "origem",
    "motivo",
    # Para quem é o pedido (quem pediu entra como argumento da função).
    "id_cliente",
    "id_propriedade",
    "id_distribuidor_origem",
    "nome_produtor",
    "nome_fazenda_informado",
    "cidade",
    "area_setor",
    "contato_solicitante",
    # Dados do projeto e do atendimento solicitado.
    "numero_projeto_br",
    "situacao_projeto",
    "estado_projeto",
    "tipo_venda",
    "tipo_atendimento",
    "descricao_problema",
    "data_inicio_problema",
    "data_sugerida",
    "necessidade",
    "qtd_participantes_prevista",
    # Cópias do cliente e da propriedade no momento da abertura (a API monta).
    "snapshot_cliente",
    "snapshot_propriedade",
    # Relógio do aparelho, que pode estar offline quando o pedido é feito.
    "data_abertura",
)


def abrir_atendimento(id_solicitante: int, dados: dict) -> Atendimento:
    """Grava um novo atendimento e devolve o objeto já com o que o banco gerou.

    Recebe o id do usuário autenticado, que quem chama (a view) deve passar a
    partir de request.user, e os dados já validados (a validação por campo é do
    serializer). O solicitante é sempre o id recebido no argumento, mesmo que
    os dados tragam outro. Esta função só filtra as chaves e insere. As regras de negócio
    (protocolo, status inicial, versão, histórico) ficam no banco, e os erros dele não são
    capturados aqui: o tradutor de apps/core/erros.py converte em HTTP.

    A chave opcional "culturas" (lista de ids) não é coluna do atendimento:
    cada id vira uma linha de atendimento_cultura, gravada junto com ele. Do
    mesmo jeito, cada item da chave opcional "problemas" ({id_categoria,
    id_subcategoria}) vira uma linha de atendimento_problema.
    """
    # Mantém só as colunas permitidas; o resto (status, numero_protocolo etc.)
    # é ignorado em silêncio.
    campos = {coluna: dados[coluna] for coluna in COLUNAS_ACEITAS_NA_ABERTURA if coluna in dados}
    # O solicitante vem do argumento, nunca dos dados: sobrescreve qualquer valor
    # que tenha escapado do filtro.
    campos["id_solicitante"] = id_solicitante

    # Os ids de cultura chegam separados das colunas (não estão em
    # COLUNAS_ACEITAS_NA_ABERTURA). Sem a chave, nenhum vínculo é gravado.
    ids_cultura = dados.get("culturas") or []
    # Os problemas também chegam à parte. Lista ausente ou vazia não grava nada
    # (é o caso dos motivos sem catálogo de problemas).
    problemas = dados.get("problemas") or []

    # O atendimento e os vínculos (culturas e problemas) entram juntos: se algum vínculo falhar, o
    # atomic desfaz também o INSERT do atendimento. Dentro de uma requisição
    # (ATOMIC_REQUESTS) isto vira um savepoint; chamado fora dela, garante o
    # mesmo tudo ou nada.
    with transaction.atomic():
        # create() faz o INSERT direto. O save() tentaria um UPDATE antes, porque o
        # pk UUID não tem valor padrão e o Django não saberia que o registro é novo.
        atendimento = Atendimento.objects.create(**campos)

        # Um INSERT só para todos os vínculos. O RLS deixa o próprio
        # solicitante gravar (app_atendimento_operavel), e o sync_seq vem do
        # gatilho.
        if ids_cultura:
            AtendimentoCultura.objects.bulk_create(
                [
                    AtendimentoCultura(
                        id_atendimento=atendimento.id_atendimento, id_cultura=id_cultura
                    )
                    for id_cultura in ids_cultura
                ]
            )

        # Um INSERT só para todos os problemas. sync_seq, data_criacao e
        # data_atualizacao não são informados: o gatilho fn_sync_meta e os
        # valores padrão do banco preenchem. O gatilho fn_atend_problema_antes
        # confere de novo se a categoria é do motivo do atendimento, e o RLS
        # deixa o próprio solicitante gravar (app_atendimento_operavel), como
        # nas culturas.
        if problemas:
            AtendimentoProblema.objects.bulk_create(
                [
                    AtendimentoProblema(
                        id_atendimento=atendimento.id_atendimento,
                        id_categoria=problema["id_categoria"],
                        # O serializer sempre preenche a chave (nulo quando não vem); o get só
                        # protege quem chamar o serviço direto com um item sem subitem.
                        id_subcategoria=problema.get("id_subcategoria"),
                    )
                    for problema in problemas
                ]
            )

    # Relê a linha para trazer o que os gatilhos preencheram: numero_protocolo,
    # versao, sync_seq e status.
    atendimento.refresh_from_db()

    # Os administradores ativos são obtidos pela função prevista na migration
    # 015. Notificações são efeitos secundários e não podem desfazer a abertura.
    try:
        with connection.cursor() as cursor:
            cursor.execute("select id_usuario from public.app_admins_netafim_ativos()")
            administradores = [linha[0] for linha in cursor.fetchall()]
        for id_admin in administradores:
            _notificar(id_admin, TipoNotificacao.NOVO_ATENDIMENTO, atendimento.id_atendimento)
    except Exception:
        logger.exception(
            "Falha ao listar administradores para notificação de novo atendimento "
            "(id_atendimento=%s)",
            atendimento.id_atendimento,
        )
    return atendimento


# Colunas que o PATCH pode mudar. Ficam de fora todas as outras: os dados do
# pedido (quem abriu, o que foi pedido) não se editam depois da abertura, e o
# resto é controle do banco (protocolo, versao, sync_seq, datas, deletado_em).
# - status: a mudança de estado; a máquina de estados e quem pode cada
#   transição estão no gatilho do banco.
# - destinado_a e id_distribuidor: a destinação, que só o Netafim Admin define.
# - id_tecnico_responsavel: o técnico, que exige a permissão vincular_tecnico.
# - situacao_projeto: a situação do projeto (garantia, fora da garantia ou
#   instalação). Quem pode alterar depois da abertura é regra do gatilho do
#   banco (só o Netafim Admin ou o processo automático): a API não repete essa
#   checagem, só repassa o erro do banco.
COLUNAS_ALTERAVEIS = (
    "status",
    "destinado_a",
    "id_distribuidor",
    "id_tecnico_responsavel",
    "situacao_projeto",
)


def atualizar_atendimento(id_atendimento, versao_esperada: int, mudancas: dict) -> Atendimento:
    """Altera status, destinação, técnico ou situação do projeto, desde que a versão do aplicativo
    seja a do banco, e devolve o atendimento atualizado.

    O gatilho do banco só soma 1 à versão a cada alteração e não compara com a
    versão do aplicativo. Por isso a comparação é feita aqui, dentro do próprio
    UPDATE (WHERE versao = esperada), sem janela entre ler e gravar. As regras de
    transição e de quem pode o quê são do gatilho: os erros dele não são
    capturados aqui e o tradutor de apps/core/erros.py converte em 422.
    """
    # Só as colunas permitidas; o resto é descartado.
    mudancas = {c: v for c, v in mudancas.items() if c in COLUNAS_ALTERAVEIS}
    if not mudancas:
        raise ValueError("Nenhuma coluna alterável informada.")

    # Guarda o estado anterior para disparar a notificação apenas na transição
    # real para resolvido (e não em edições posteriores do atendimento).
    consulta = Atendimento.objects.filter(
        id_atendimento=id_atendimento,
        deletado_em__isnull=True,
    )
    anterior = consulta.first()

    id_tecnico_novo = mudancas.get("id_tecnico_responsavel")

    # update() altera só as colunas pedidas (nunca save() do objeto inteiro).
    linhas = consulta.filter(versao=versao_esperada).update(**mudancas)

    if linhas == 0:
        # Nenhuma linha mudou. Descobre o motivo olhando o atendimento atual.
        atual = Atendimento.objects.filter(
            id_atendimento=id_atendimento, deletado_em__isnull=True
        ).first()
        if atual is None:
            # Não existe, foi excluído ou o RLS esconde do usuário. Nos três
            # casos a resposta é a mesma, para não revelar que o id existe.
            raise NotFound()
        if atual.versao != versao_esperada:
            # Alguém alterou antes: a versão do aplicativo está velha.
            raise ConflitoDeVersao(atual.versao)
        # Visível e com a versão certa, mas o UPDATE não pegou nenhuma linha:
        # só pode ter sido a policy de UPDATE (RLS) que impediu.
        raise SemPermissaoParaAlterar()

    # A migration 014 cria a pesquisa na transição para resolvido; a 015
    # valida a notificação contra essa pesquisa. Isola qualquer falha para
    # que a alteração de status continue sendo bem-sucedida.
    if (
        mudancas.get("status") == Status.RESOLVIDO
        and anterior is not None
        and anterior.status != Status.RESOLVIDO
    ):
        _notificar(anterior.id_solicitante, TipoNotificacao.AVALIACAO_PENDENTE, id_atendimento)

    if (
        id_tecnico_novo is not None
        and id_tecnico_novo != getattr(anterior, "id_tecnico_responsavel", None)
    ):
        _notificar(id_tecnico_novo, TipoNotificacao.ATRIBUIDO, id_atendimento)

    # Releitura para devolver o que o gatilho mudou (versao, sync_seq, datas).
    return Atendimento.objects.get(id_atendimento=id_atendimento)
