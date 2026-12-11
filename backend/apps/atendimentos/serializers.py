from collections import Counter

from django.db import connection
from django.db.models import F, OuterRef, Subquery
from rest_framework import serializers

from apps.atendimentos.models import (
    Atendimento,
    AtendimentoCultura,
    AtendimentoProblema,
    Cultura,
    DestinadoA,
    HistoricoAtendimento,
    Motivo,
    ProblemaCategoria,
    ProblemaSubcategoria,
    SituacaoProjeto,
    Status,
    TipoVenda,
)
from apps.atendimentos.servicos import COLUNAS_ALTERAVEIS

# Este serializer só recebe dados (a resposta fica para outra peça). Ele aceita
# as mesmas colunas de COLUNAS_ACEITAS_NA_ABERTURA (servicos.py), menos duas:
#
# - snapshot_cliente e snapshot_propriedade: são a cópia do cliente e da
#   propriedade no momento da abertura. Quem monta é o servidor, a partir do
#   cadastro; se o aplicativo pudesse enviar, alguém poderia gravar dados falsos.
#
# O id_distribuidor_origem entra, porque o usuário escolhe o distribuidor numa
# lista na tela. Se o id não existir, o banco recusa com erro de chave
# estrangeira e o tradutor de erros responde 422. As únicas validações daqui
# são as do usuário de distribuidor (_erros_do_distribuidor, chamado pelo
# validate): ele é obrigado a informar o próprio distribuidor e, se mandar
# id_cliente, o cliente precisa ser da carteira dele. Para os demais
# perfis o id_distribuidor_origem é sempre opcional (decisão da Netafim de 18/11/2026): o cliente
# final sem distribuidor padrão abre o atendimento sem ele, e o atendimento
# fica sem distribuidor de origem, direto na fila do Netafim Admin. O banco já
# aceita o campo nulo.
#
# Além das colunas, aceita a lista culturas (ids de cultura) e a lista
# problemas (categoria e subitem do catálogo), que não são colunas do
# atendimento: o serviço grava cada cultura em atendimento_cultura e cada
# problema em atendimento_problema.
#
# Chaves que não estão em fields (status, numero_protocolo, id_solicitante,
# snapshots etc.) são simplesmente ignoradas pelo DRF e não chegam ao
# validated_data.
#
# Campos obrigatórios por origem, cultura obrigatória e os 5 motivos da
# abertura vêm do formulário de solicitação da Netafim. Essas regras são só
# da API, não do banco: deixei os CHECKs como estão e não criei migração. O
# banco continua aceitando, por exemplo, atendimento sem cidade ou com o
# motivo programacao_feiras (que o relatório de resolução usa); quem barra na
# abertura é este serializer.

# Campos que o formulário exige em cada origem, conferidos no validate. Dois
# deles já eram exigidos também pelos CHECKs do banco: id_cliente no
# cliente_final e area_setor na netafim. Os outros são só da API. A cidade vale
# nas três origens e o nome da fazenda só no cliente_final. O distribuidor de
# origem não aparece aqui: é opcional em todas as origens.
#
# O tipo_venda também não aparece, porque é obrigatório em todas as origens e
# por isso é declarado direto no campo (extra_kwargs), e não por origem.
# Texto único do erro do tipo_venda (ausente, nulo, vazio ou fora da lista).
MENSAGEM_TIPO_VENDA = "Informe o tipo de venda (projeto ou venda_regular)."
# Texto do erro do id_distribuidor_origem do usuário de distribuidor.
MENSAGEM_DISTRIBUIDOR_DO_CADASTRO = "Informe o distribuidor do seu cadastro."
# Texto do erro do id_cliente do usuário de distribuidor.
MENSAGEM_CLIENTE_DA_CARTEIRA = "Informe um cliente da carteira do seu distribuidor."

OBRIGATORIOS_POR_ORIGEM = {
    "cliente_final": ("id_cliente", "cidade", "nome_fazenda_informado"),
    "distribuidor": ("nome_produtor", "cidade"),
    "netafim": ("area_setor", "nome_produtor", "cidade"),
}

# Regras por motivo, também só da API (o banco aceita os campos nulos). Vêm do
# formulário de solicitação: quem relata um defeito (pós-venda e Digital
# Farming) escolhe o problema no catálogo e descreve o que acontece; quem tira
# uma dúvida descreve a dúvida; quem pede entrega técnica ou treinamento diz a
# necessidade. Os campos de texto ficam no mesmo formato de
# OBRIGATORIOS_POR_ORIGEM e são conferidos no validate, junto com os da origem.
OBRIGATORIOS_POR_MOTIVO = {
    "pos_venda": ("descricao_problema",),
    "digital_farming": ("descricao_problema",),
    "duvidas": ("descricao_problema",),
    "entrega_tecnica": ("necessidade",),
    "treinamento": ("necessidade",),
}

# Motivos que têm catálogo de problemas. São os mesmos valores que o CHECK de
# problema_categoria.aplicavel_a aceita: nos outros motivos não existe
# categoria nenhuma para escolher.
MOTIVOS_COM_PROBLEMA = (Motivo.POS_VENDA, Motivo.DIGITAL_FARMING)

# Teto da lista de problemas de um atendimento. O catálogo inteiro de um motivo
# tem menos de 50 combinações, e ninguém relata tudo de uma vez; o teto só
# impede que um pedido malformado faça a API validar e gravar milhares de itens.
LIMITE_DE_PROBLEMAS = 30

MENSAGEM_BR_SO_EM_PROJETO = "O Nº do projeto só se aplica ao tipo de venda Projeto."


class ProblemaDaAberturaSerializer(serializers.Serializer):
    """Um item da lista problemas da abertura: a categoria e, quando a
    categoria tem subitens, o subitem escolhido. A conferência contra o
    catálogo (existe, está ativo, é do motivo certo) fica no
    AberturaAtendimentoSerializer, que vê a lista inteira e consulta o banco
    uma vez só para todos os itens."""

    id_categoria = serializers.IntegerField()
    # Nulo quando a categoria não tem subitens (Chave de partida, por exemplo).
    # A chave ausente vale como nulo, para o aplicativo não precisar mandar
    # "id_subcategoria": null nesses casos.
    id_subcategoria = serializers.IntegerField(required=False, allow_null=True, default=None)


class AberturaAtendimentoSerializer(serializers.ModelSerializer):
    # Ids das culturas do atendimento. O formulário pede ao menos uma cultura em
    # todas as origens, então a lista é obrigatória e não pode vir vazia (o
    # próprio ListField responde 400 no campo culturas nos dois casos). A
    # validação de cada id fica em validate_culturas.
    culturas = serializers.ListField(
        child=serializers.IntegerField(), required=True, allow_empty=False
    )

    # Problemas relatados, cada um gravado como uma linha de
    # atendimento_problema. Não é coluna do atendimento, como as culturas. A
    # lista é opcional aqui porque depende do motivo: obrigatória em pós-venda e
    # Digital Farming, ausente ou vazia nos outros. Essa regra e a conferência
    # contra o catálogo ficam em _erros_dos_problemas, chamado pelo validate,
    # porque precisam do motivo e o DRF não chama validate_<campo> quando o
    # campo vem omitido.
    problemas = serializers.ListField(
        child=ProblemaDaAberturaSerializer(),
        required=False,
        allow_empty=True,
        max_length=LIMITE_DE_PROBLEMAS,
        error_messages={
            "max_length": f"Informe no máximo {LIMITE_DE_PROBLEMAS} problemas.",
            "not_a_list": "Informe a lista de problemas.",
        },
    )

    class Meta:
        model = Atendimento
        fields = (
            "id_atendimento",
            "origem",
            "motivo",
            "id_cliente",
            "id_propriedade",
            "id_distribuidor_origem",
            "nome_produtor",
            "nome_fazenda_informado",
            "cidade",
            "area_setor",
            "contato_solicitante",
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
            "data_abertura",
            "culturas",
            "problemas",
        )
        # Os campos de lista fixa (origem, motivo, area_setor etc.) viram
        # ChoiceField sozinhos, porque o model usa TextChoices. Obrigatórios
        # ficam id_atendimento, origem, motivo e contato_solicitante, que o
        # banco exige e não têm valor padrão, e o tipo_venda, que o banco aceita
        # nulo mas a API exige (veja o bloco do tipo_venda mais abaixo). O resto
        # aceita nulo.
        extra_kwargs = {
            # O DRF criaria um validador de unicidade para o pk, que consulta o
            # banco. Aqui não: quem decide duplicado é o banco, e o tradutor de
            # erros responde 409.
            "id_atendimento": {"validators": []},
            # O banco tem valor padrão (agora). O DRF não enxerga o db_default e
            # marcaria o campo como obrigatório, então liberamos aqui.
            "data_abertura": {"required": False},
            # Mesma regra do CHECK ck_atend_qtd_participantes: maior que zero.
            "qtd_participantes_prevista": {"min_value": 1},
            # Lista fechada: o model tem blank=True nesses quatro campos e o DRF
            # copia isso para allow_blank, então "" passaria na validação e o
            # CHECK do banco ("nulo ou um dos valores") recusaria depois, com um
            # 422 genérico. Sem allow_blank, "" vira 400 apontando o campo. O
            # allow_null e o required continuam como o model definiu: nulo e
            # ausente seguem aceitos.
            "situacao_projeto": {"allow_blank": False},
            "estado_projeto": {"allow_blank": False},
            "tipo_atendimento": {"allow_blank": False},
            "area_setor": {"allow_blank": False},
            # O tipo de venda é obrigatório em todo atendimento, em todas as
            # origens (decisão da Netafim de 18/11/2026). Por isso, ao contrário
            # dos outros campos de lista, não aceita ausente, nulo nem "": cada
            # caso devolve 400 no campo, com mensagem em português. Os valores
            # aceitos continuam sendo os do model (projeto e venda_regular). O
            # PATCH não usa este serializer, então a edição parcial não muda.
            "tipo_venda": {
                "required": True,
                "allow_null": False,
                "allow_blank": False,
                # A mesma mensagem nos quatro casos. O "" cai em invalid_choice
                # (o ChoiceField do DRF só usa "blank" quando allow_blank é
                # verdadeiro) e um valor fora da lista também; para quem usa a
                # API não importa a diferença, o que falta é escolher um dos dois.
                "error_messages": {
                    "required": MENSAGEM_TIPO_VENDA,
                    "null": MENSAGEM_TIPO_VENDA,
                    "blank": MENSAGEM_TIPO_VENDA,
                    "invalid_choice": MENSAGEM_TIPO_VENDA,
                },
            },
        }

    def _erros_do_distribuidor(self, dados):
        """Devolve os erros de campo que só valem para o usuário de
        distribuidor (Admin e Usuário), num dicionário campo -> mensagem.
        Vazio quando não há erro ou quando a regra não se aplica.

        Duas regras, avaliadas com uma única consulta ao banco sobre o ator:

        1. id_distribuidor_origem é obrigatório e precisa ser o distribuidor do
        cadastro dele: ausente, nulo ou de outro distribuidor, tudo vale como
        erro. Dois motivos. O Distribuidor Admin só enxerga o atendimento cujo
        distribuidor de origem é o dele (ou de cliente da carteira); sem o
        campo ele não consegue ler de volta o que acabou de abrir, e o banco
        responderia um 403 enganoso no RETURNING. E um atendimento de
        funcionário de distribuidor sem distribuidor de origem não faz
        sentido. Netafim e cliente seguem com o campo opcional, e o servidor
        NÃO preenche o valor: preencher mudaria o conteúdo gravado e, com
        isso, a comparação do reenvio duplicado do sync (sync.md, seção 3.5).

        2. Se vier id_cliente (em qualquer origem), o cliente precisa ser da
        carteira dele. O banco só barra isso para usuário de cliente; para o
        distribuidor, sem esta regra, ele abriria atendimento no nome de um
        cliente de outro distribuidor e o atendimento apareceria para o
        Distribuidor Admin dono dessa carteira. Quem decide é a função
        app_cliente_visivel do banco, a mesma da policy de leitura de cliente,
        para não repetir a regra aqui. Ela é security definer, então o RLS da
        tabela cliente não esconde a linha de dentro dela. Como no banco, não
        filtra cliente excluído nem inativo, e cliente inexistente também
        conta como fora da carteira. Sem id_cliente a regra não se aplica.

        Quem chama informa o usuário em context["id_usuario"] (a view e o push
        fazem isso). Sem ele as regras são puladas, que é o caso dos testes do
        serializer sozinho. Também são puladas se o banco não achar o ator ou
        se o tipo não for distribuidor; o RLS barra o INSERT de qualquer jeito.
        """
        id_usuario = self.context.get("id_usuario")
        if id_usuario is None:
            return {}

        # O ator já foi informado ao banco na autenticação (set_config local da
        # transação da requisição), antes de a view chegar aqui. As funções
        # leem esse ator, então uma consulta só devolve o tipo da organização
        # e o distribuidor do usuário (nulos se não houver ator ativo). A
        # checagem da carteira entra na mesma consulta, só quando há
        # id_cliente, e o id vai como parâmetro.
        id_cliente = dados.get("id_cliente")
        consulta = "select app_tipo_org(), app_id_distribuidor()"
        parametros = []
        if id_cliente is not None:
            consulta += ", app_cliente_visivel(%s)"
            parametros.append(id_cliente)
        with connection.cursor() as cursor:
            cursor.execute(consulta, parametros)
            tipo_organizacao, id_do_cadastro, *carteira = cursor.fetchone()

        if tipo_organizacao != "distribuidor":
            return {}

        erros = {}
        if dados.get("id_distribuidor_origem") != id_do_cadastro:
            erros["id_distribuidor_origem"] = MENSAGEM_DISTRIBUIDOR_DO_CADASTRO
        # carteira só tem valor quando id_cliente veio preenchido.
        if carteira and not carteira[0]:
            erros["id_cliente"] = MENSAGEM_CLIENTE_DA_CARTEIRA
        return erros

    def _erros_do_motivo(self, dados):
        """Campos de texto obrigatórios por motivo (OBRIGATORIOS_POR_MOTIVO) e
        a regra do Nº do projeto. Devolve um dicionário campo -> mensagem,
        vazio quando está tudo certo.

        O numero_projeto_br continua opcional em todas as origens e motivos,
        mas só faz sentido em venda de projeto: o BR é o número do projeto na
        Netafim, e venda regular não tem projeto. Com venda_regular e o campo
        preenchido, o mais provável é sobra de uma troca de tipo de venda no
        formulário, então recusar é melhor que gravar um número sem sentido.
        """
        motivo = dados.get("motivo")
        erros = {}
        for campo in OBRIGATORIOS_POR_MOTIVO.get(motivo, ()):
            valor = dados.get(campo)
            # Mesmo critério das regras por origem: ausente, nulo e vazio
            # contam igual, e "só espaços" já chega aqui como "".
            if valor is None or valor == "":
                erros[campo] = f"Obrigatório quando o motivo é {motivo}."

        if dados.get("tipo_venda") == TipoVenda.VENDA_REGULAR and dados.get("numero_projeto_br"):
            erros["numero_projeto_br"] = MENSAGEM_BR_SO_EM_PROJETO
        return erros

    def _erros_dos_problemas(self, dados):
        """Confere a lista problemas contra o motivo e o catálogo. Devolve um
        dicionário {"problemas": [mensagens]} ou vazio quando está tudo certo.

        As regras, na ordem em que são avaliadas:

        1. Em pós-venda e Digital Farming a lista é obrigatória e precisa de ao
        menos um item. Nos outros motivos não há catálogo, então a lista tem
        de vir ausente ou vazia.
        2. Nenhum par (categoria, subitem) se repete. O banco também barraria
        pelo índice ux_atend_problema, mas com 409, que o aplicativo lê como
        atendimento duplicado; por isso a repetição é barrada aqui.
        3. Cada categoria existe, está ativa, não foi excluída e vale para o
        motivo do atendimento. O gatilho fn_atend_problema_antes também confere
        o motivo, mas responde 422 genérico; aqui o erro aponta o campo.
        4. O subitem, quando vem, é um subitem ativo da própria categoria. Se a
        categoria tem subitens ativos, escolher um é obrigatório; se não tem,
        o subitem precisa vir nulo.

        Todas as categorias e subitens citados são lidos com duas consultas,
        qualquer que seja o tamanho da lista: uma para as categorias e outra
        para os subitens ativos dessas categorias. A segunda responde às duas
        perguntas da regra 4 (o subitem pertence e está ativo? a categoria tem
        algum?) sem consulta por item. As duas passam pelo RLS, que libera o
        catálogo a qualquer usuário ativo.
        """
        motivo = dados.get("motivo")
        problemas = dados.get("problemas") or []

        if motivo not in MOTIVOS_COM_PROBLEMA:
            if problemas:
                return {
                    "problemas": [
                        "Problemas só se aplicam aos motivos pos_venda e digital_farming."
                    ]
                }
            return {}
        if not problemas:
            return {"problemas": [f"Informe ao menos um problema quando o motivo é {motivo}."]}

        mensagens = []

        pares = [(item["id_categoria"], item["id_subcategoria"]) for item in problemas]
        repetidos = sorted(
            {par for par in pares if pares.count(par) > 1}, key=lambda p: (p[0], p[1] or 0)
        )
        for id_categoria, id_subcategoria in repetidos:
            mensagens.append(
                f"Problema repetido na lista: categoria {id_categoria}, subitem {id_subcategoria}."
            )

        ids_categoria = {id_categoria for id_categoria, _ in pares}
        categorias = {
            categoria.id_categoria: categoria
            for categoria in ProblemaCategoria.objects.filter(
                id_categoria__in=ids_categoria, ativa=True, deletado_em__isnull=True
            )
        }
        # Subitens ativos de cada categoria citada, agrupados por categoria.
        subitens_ativos = {}
        for id_categoria, id_subcategoria in ProblemaSubcategoria.objects.filter(
            id_categoria__in=ids_categoria, ativa=True, deletado_em__isnull=True
        ).values_list("id_categoria", "id_subcategoria"):
            subitens_ativos.setdefault(id_categoria, set()).add(id_subcategoria)

        # Cada par é avaliado uma vez só, na ordem em que apareceu, para a
        # mesma mensagem não sair duas vezes quando o item está repetido.
        for id_categoria, id_subcategoria in dict.fromkeys(pares):
            categoria = categorias.get(id_categoria)
            if categoria is None:
                mensagens.append(f"Categoria inexistente ou fora de uso: {id_categoria}.")
                continue
            if categoria.aplicavel_a != motivo:
                mensagens.append(
                    f"A categoria {id_categoria} ({categoria.nome}) não se aplica ao motivo "
                    f"{motivo}."
                )
                continue
            subitens = subitens_ativos.get(id_categoria, set())
            if id_subcategoria is None:
                if subitens:
                    mensagens.append(
                        f"Escolha o subitem da categoria {id_categoria} ({categoria.nome})."
                    )
            elif not subitens:
                mensagens.append(
                    f"A categoria {id_categoria} ({categoria.nome}) não tem subitens; "
                    "envie id_subcategoria nulo."
                )
            elif id_subcategoria not in subitens:
                mensagens.append(
                    f"O subitem {id_subcategoria} não pertence à categoria {id_categoria} "
                    "ou está fora de uso."
                )

        return {"problemas": mensagens} if mensagens else {}

    def validate_culturas(self, ids):
        """Recusa ids repetidos e ids de cultura inexistente ou excluída, com o
        erro apontando o campo culturas. Lista ausente ou vazia já foi barrada
        pelo próprio campo antes de chegar aqui."""
        # Um id repetido violaria a chave composta (atendimento, cultura), e o
        # banco responderia 409, que o aplicativo lê como atendimento
        # duplicado. Por isso a repetição é barrada aqui.
        repetidos = sorted(i for i, vezes in Counter(ids).items() if vezes > 1)
        if repetidos:
            raise serializers.ValidationError(
                f"Culturas repetidas na lista: {', '.join(map(str, repetidos))}."
            )

        # A chave estrangeira só confere se o id existe; não barra cultura
        # excluída logicamente. Uma consulta só para a lista inteira.
        ativas = set(
            Cultura.objects.filter(id_cultura__in=ids, deletado_em__isnull=True).values_list(
                "id_cultura", flat=True
            )
        )
        fora_de_uso = [i for i in ids if i not in ativas]
        if fora_de_uso:
            raise serializers.ValidationError(
                f"Cultura inexistente ou fora de uso: {', '.join(map(str, fora_de_uso))}."
            )
        return ids

    def validate_motivo(self, motivo):
        # Na abertura só valem 5 motivos: o formulário de solicitação da Netafim
        # não lista Programação de Feiras, que só existe no relatório de
        # resolução. Quem garante isso é a API, porque o app não é barreira (dá
        # para chamar a rota direto). O banco continua aceitando os 6 valores no
        # CHECK, já que o relatório usa programacao_feiras; por isso a regra
        # fica aqui e não em migração.
        if motivo == "programacao_feiras":
            raise serializers.ValidationError(
                "programacao_feiras não é motivo de abertura; use um dos outros cinco."
            )
        return motivo

    def validate(self, dados):
        """Campos obrigatórios conforme a origem e o motivo, mais a lista de
        problemas. Dois deles (id_cliente no cliente final e area_setor na
        Netafim) espelham CHECKs do banco; os outros são regra do formulário,
        só da API. Junto todos os erros numa resposta só, cada um apontando o
        campo, para o aplicativo marcar tudo de uma vez.
        """
        origem = dados.get("origem")
        faltando = {}
        for campo in OBRIGATORIOS_POR_ORIGEM.get(origem, ()):
            valor = dados.get(campo)
            # Ausente, nulo ou vazio contam igual. O "só espaços" também cai
            # aqui: o CharField do DRF já tira os espaços das pontas antes do
            # validate (trim_whitespace), então "   " chega como "".
            if valor is None or valor == "":
                faltando[campo] = f"Obrigatório quando a origem é {origem}."
        # Junto os erros do usuário de distribuidor (distribuidor de origem e
        # cliente da carteira) na mesma resposta. Ficam aqui no validate e não
        # num validate_<campo>, porque o DRF não chama esse método quando o
        # campo vem omitido.
        faltando.update(self._erros_do_distribuidor(dados))
        # Regras por motivo (texto obrigatório e Nº do projeto) e a lista de
        # problemas entram na mesma resposta. Nenhuma delas usa um campo das
        # regras de origem nem do distribuidor, então uma não apaga o erro da
        # outra.
        faltando.update(self._erros_do_motivo(dados))
        faltando.update(self._erros_dos_problemas(dados))
        if faltando:
            raise serializers.ValidationError(faltando)
        return dados


class AtendimentoCriadoSerializer(serializers.ModelSerializer):
    """Resposta da abertura: só leitura. Devolve o que o aplicativo precisa
    guardar depois de abrir o atendimento, que é o protocolo gerado pelo banco e
    os campos de sincronização. Não é o serializer de detalhe, que virá em outra
    peça.
    """

    class Meta:
        model = Atendimento
        fields = (
            "id_atendimento",
            "numero_protocolo",
            "status",
            "prioridade",
            "versao",
            "sync_seq",
            "data_abertura",
        )
        # Nenhum campo é aceito na entrada: este serializer só mostra dados.
        read_only_fields = fields


class AtendimentoListaSerializer(serializers.ModelSerializer):
    """Item da lista de atendimentos: só leitura.

    A tela calcula o "Aberto há X dias" a partir de data_abertura, então o
    servidor não manda esse número pronto. O nome do produtor só vem preenchido
    quando o atendimento o informou; o nome do cliente virá do snapshot, em
    outra peça. O id_tecnico_responsavel vem nulo enquanto ninguém foi atribuído
    e deixa a fila do técnico saber, sem abrir o detalhe, de quem é cada pedido.
    """

    class Meta:
        model = Atendimento
        fields = (
            "id_atendimento",
            "numero_protocolo",
            "status",
            "motivo",
            "origem",
            "nome_produtor",
            "nome_fazenda_informado",
            "cidade",
            "id_tecnico_responsavel",
            "data_abertura",
            "data_atualizacao",
            "versao",
            "sync_seq",
        )
        # Nenhum campo é aceito na entrada: este serializer só mostra dados.
        read_only_fields = fields


class AtendimentoDetalheSerializer(serializers.ModelSerializer):
    """Detalhe de um atendimento: só leitura. A lista de campos é explícita
    (sem exclude) para uma coluna nova do banco não aparecer na API por acidente.
    deletado_em fica de fora: o atendimento excluído nem chega aqui.
    """

    # Culturas ligadas ao atendimento, como lista de {id_cultura, nome}.
    culturas = serializers.SerializerMethodField()
    # Problemas relatados, como lista de {id_categoria, categoria,
    # id_subcategoria, subcategoria}. Montada por problemas_por_atendimento.
    problemas = serializers.SerializerMethodField()

    class Meta:
        model = Atendimento
        fields = (
            "id_atendimento",
            "numero_protocolo",
            "origem",
            "motivo",
            "status",
            "prioridade",
            "id_solicitante",
            "id_cliente",
            "id_propriedade",
            "id_distribuidor_origem",
            "nome_produtor",
            "nome_fazenda_informado",
            "cidade",
            "area_setor",
            "destinado_a",
            "id_distribuidor",
            "id_tecnico_responsavel",
            "contato_solicitante",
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
            "snapshot_cliente",
            "snapshot_propriedade",
            "data_abertura",
            "data_conclusao",
            "data_encerramento",
            "versao",
            # Cursor da sincronização. Vem no detalhe (e na resposta do PATCH, que usa
            # o mesmo formato) para o app guardar o registro inteiro sem outra ida à
            # lista; o pull da sincronização devolve este mesmo formato.
            "sync_seq",
            "data_criacao",
            "data_atualizacao",
            "culturas",
            "problemas",
        )
        read_only_fields = fields

    def get_problemas(self, atendimento):
        # Uma consulta só, pela mesma função que o pull usa para a página
        # inteira, para os dois formatos não divergirem.
        return problemas_por_atendimento([atendimento.id_atendimento]).get(
            atendimento.id_atendimento, []
        )

    def get_culturas(self, atendimento):
        # Uma consulta só: os vínculos do atendimento entram como subconsulta
        # (o values("id_cultura") dentro do __in não é executado à parte).
        # O RLS já limita os vínculos a quem pode ver o atendimento, mas não
        # esconde linhas excluídas logicamente; por isso o deletado_em é filtrado
        # nas duas tabelas. Ordem por nome, com o id para desempatar. Sem
        # cultura, a lista sai vazia.
        vinculos = AtendimentoCultura.objects.filter(
            id_atendimento=atendimento.id_atendimento, deletado_em__isnull=True
        ).values("id_cultura")
        return list(
            Cultura.objects.filter(id_cultura__in=vinculos, deletado_em__isnull=True)
            .order_by("nome", "id_cultura")
            .values("id_cultura", "nome")
        )


class CulturaSerializer(serializers.ModelSerializer):
    """Uma cultura do catálogo, para o formulário de abertura: só leitura, com
    o id que vai na lista culturas do POST e o nome que aparece na tela."""

    class Meta:
        model = Cultura
        fields = ("id_cultura", "nome")
        read_only_fields = fields


def problemas_por_atendimento(ids_atendimento):
    """Problemas de vários atendimentos numa consulta só, agrupados por
    atendimento, no formato [{id_categoria, categoria, id_subcategoria,
    subcategoria}]. Usada pelo detalhe (com um id) e pelo pull (com a página
    inteira), para não haver uma consulta por atendimento.

    Só entram as linhas de atendimento_problema não excluídas. O nome da
    categoria e do subitem vem do catálogo mesmo que a categoria tenha sido
    desligada ou excluída depois: o atendimento continua mostrando o que foi
    relatado na época, e o catálogo nunca apaga linha de verdade. A ordem é a
    do formulário: ordem da categoria, depois a do subitem (categoria sem
    subitem vem antes dos subitens), com nome e id para desempatar.

    Atendimento sem problema não aparece no dicionário; quem chama usa lista
    vazia. O RLS de atendimento_problema libera as linhas a quem vê o
    atendimento, então não há filtro de usuário aqui.

    Limitação: o gatilho de atendimento_problema sobe o sync_seq só da própria
    linha, não o do atendimento. Um problema incluído ou removido depois da
    abertura (reclassificação) não faz o atendimento descer de novo pelo pull;
    só chega ao aparelho quando o atendimento mudar por outro motivo, ou pelo
    GET do detalhe, que lê a tabela na hora. Na abertura não há esse problema,
    porque as linhas nascem na mesma transação do atendimento.
    """
    if not ids_atendimento:
        return {}
    categoria = ProblemaCategoria.objects.filter(id_categoria=OuterRef("id_categoria"))
    subitem = ProblemaSubcategoria.objects.filter(id_subcategoria=OuterRef("id_subcategoria"))
    linhas = (
        AtendimentoProblema.objects.filter(
            id_atendimento__in=ids_atendimento, deletado_em__isnull=True
        )
        .annotate(
            categoria=Subquery(categoria.values("nome")[:1]),
            ordem_categoria=Subquery(categoria.values("ordem")[:1]),
            subcategoria=Subquery(subitem.values("descricao")[:1]),
            ordem_subcategoria=Subquery(subitem.values("ordem")[:1]),
        )
        .order_by(
            "id_atendimento",
            "ordem_categoria",
            "categoria",
            "id_categoria",
            # Sem subitem, a ordem vem nula; o PostgreSQL põe nulo por último
            # na ordem crescente, então pedimos nulos primeiro de propósito.
            F("ordem_subcategoria").asc(nulls_first=True),
            "subcategoria",
            "id_subcategoria",
        )
        .values("id_atendimento", "id_categoria", "categoria", "id_subcategoria", "subcategoria")
    )
    problemas = {}
    for linha in linhas:
        id_atendimento = linha.pop("id_atendimento")
        problemas.setdefault(id_atendimento, []).append(linha)
    return problemas


class ProblemaSubcategoriaCatalogoSerializer(serializers.ModelSerializer):
    """Um subitem do catálogo de problemas, dentro da categoria: só leitura."""

    class Meta:
        model = ProblemaSubcategoria
        fields = ("id_subcategoria", "descricao", "ordem")
        read_only_fields = fields


class ProblemaCategoriaCatalogoSerializer(serializers.ModelSerializer):
    """Uma categoria do catálogo de problemas com os subitens dela, para o
    formulário de abertura: só leitura. Os subitens não são buscados aqui (seria
    uma consulta por categoria): a view entrega cada categoria já com a lista
    pronta em subcategorias_ativas."""

    subcategorias = serializers.SerializerMethodField()

    class Meta:
        model = ProblemaCategoria
        fields = ("id_categoria", "nome", "aplicavel_a", "ordem", "subcategorias")
        read_only_fields = fields

    def get_subcategorias(self, categoria):
        return ProblemaSubcategoriaCatalogoSerializer(
            categoria.subcategorias_ativas, many=True
        ).data


class HistoricoAtendimentoSerializer(serializers.ModelSerializer):
    """Um evento da linha do tempo do atendimento: só leitura. A observação e o
    responsável ficam de fora por enquanto, porque a observação é texto livre e
    pode ter dado pessoal.
    """

    class Meta:
        model = HistoricoAtendimento
        fields = (
            "id_historico",
            "tipo_evento",
            "origem_evento",
            "valor_anterior",
            "valor_novo",
            "data_evento",
        )
        read_only_fields = fields


class AtendimentoAlteracaoSerializer(serializers.Serializer):
    """Entrada do PATCH: a versão que o aplicativo conhece mais o que mudar
    (status, destinação, técnico ou situação do projeto).

    Só valida formato e lista de valores. As regras de transição de status e de
    quem pode destinar, cancelar ou trocar o técnico são do banco (gatilho), e
    por isso não se repetem aqui. Chaves desconhecidas são ignoradas e não
    chegam ao validated_data.
    """

    # Versão que o aplicativo tem; a API compara com a do banco no UPDATE.
    versao = serializers.IntegerField(min_value=1)

    # As escolhas vêm dos TextChoices do model.
    status = serializers.ChoiceField(choices=Status.choices, required=False)
    destinado_a = serializers.ChoiceField(choices=DestinadoA.choices, required=False)
    id_distribuidor = serializers.IntegerField(required=False)
    # Aceita nulo para desvincular o técnico.
    id_tecnico_responsavel = serializers.IntegerField(required=False, allow_null=True)
    # Mesma lista e mesma anulabilidade do campo no POST de abertura (as escolhas
    # vêm do mesmo TextChoices do model). Ausente não muda nada; nulo limpa a
    # situação; valor fora da lista responde 400 apontando o campo. Quem pode
    # alterar é regra do gatilho do banco, por isso não há checagem de perfil aqui.
    situacao_projeto = serializers.ChoiceField(
        choices=SituacaoProjeto.choices, required=False, allow_null=True
    )

    def validate(self, dados):
        # Um PATCH só com a versão não muda nada: pede ao menos uma alteração.
        if not any(coluna in dados for coluna in COLUNAS_ALTERAVEIS):
            raise serializers.ValidationError(
                "Informe ao menos uma alteração: " + ", ".join(COLUNAS_ALTERAVEIS) + "."
            )
        return dados
