"""API do relatório, das evidências e das assinaturas, contra o PostgreSQL real (RLS e gatilhos).

Cenário: atendimento de Dúvidas (online) com um técnico da Netafim vinculado. Dúvidas exige
constatações, conclusão, evidência de constatação e as duas assinaturas.
"""

import hashlib
import json
import uuid

import pytest

from apps.relatorios import servicos

PNG = b"\x89PNG\r\n\x1a\n" + b"desenho de teste"
FOTO = b"\xff\xd8\xff" + b"foto de teste" * 10


def url_relatorio(id_atendimento):
    return f"/api/v1/atendimentos/{id_atendimento}/relatorio"


def criar_relatorio(api, id_atendimento, responsavel, **campos):
    corpo = {
        "id_relatorio": str(uuid.uuid4()),
        "especialistas": [{"id_usuario": responsavel.pk, "papel": "responsavel"}],
        **campos,
    }
    return api.put(url_relatorio(id_atendimento), corpo, format="json")


def metadados_foto(conteudo=FOTO, **extra):
    return {
        "id_evidencia": str(uuid.uuid4()),
        "etapa": "constatacao",
        "tipo_arquivo": "foto",
        "mime_type": "image/jpeg",
        "tamanho_bytes": len(conteudo),
        "hash_arquivo": hashlib.sha256(conteudo).hexdigest(),
        "origem_captura": "camera_app",
        "data_captura": "2026-12-12T10:00:00-03:00",
        **extra,
    }


def assinar(api, id_atendimento, tipo, *, imagem=None, forma="nome_digitado", ident=None):
    dados = {
        "id_assinatura": ident or str(uuid.uuid4()),
        "tipo_assinante": tipo,
        "nome_assinante": "Pessoa de Teste",
        "forma_assinatura": forma,
        "data_hora": "2026-12-12T11:00:00-03:00",
    }
    corpo = {"dados": json.dumps(dados)}
    if imagem is not None:
        from django.core.files.uploadedfile import SimpleUploadedFile

        corpo["imagem"] = SimpleUploadedFile("assinatura.png", imagem, content_type="image/png")
    return api.post(
        f"/api/v1/atendimentos/{id_atendimento}/assinaturas", corpo, format="multipart"
    ), dados


def enviar_arquivo(api, id_evidencia, conteudo, mime="image/jpeg"):
    return api.generic(
        "PUT", f"/api/v1/evidencias/{id_evidencia}/arquivo", conteudo, content_type=mime
    )


def trocar_tecnico(banco_sql, id_atendimento, tecnico):
    """Vincula outro técnico ao atendimento direto no banco, sem mexer no relatório."""
    banco_sql.executar("begin")
    banco_sql.executar("set local app.acao_sistema = 'on'")
    banco_sql.executar(
        "update atendimento set id_tecnico_responsavel = %s where id_atendimento = %s",
        tecnico.pk,
        id_atendimento,
    )
    banco_sql.executar("commit")


# ------------------------------------------------------------------------- fluxo completo
def test_fluxo_completo_ate_finalizar(
    como, tecnico, atendimento, banco_sql, _armazenamento_temporario
):
    api = como(tecnico)

    criado = criar_relatorio(api, atendimento, tecnico, descricao_constatacoes="Gotejador entupido")
    assert criado.status_code == 201, criado.data
    assert criado.data["status"] == "rascunho"
    assert criado.data["id_preenchido_por"] == tecnico.pk
    assert criado.data["especialistas"] == [{"id_usuario": tecnico.pk, "papel": "responsavel"}]

    atualizado = api.put(
        url_relatorio(atendimento),
        {
            "id_relatorio": criado.data["id_relatorio"],
            "versao": criado.data["versao"],
            "conclusao_visita": "Orientado a limpar o filtro",
        },
        format="json",
    )
    assert atualizado.status_code == 200
    assert atualizado.data["conclusao_visita"] == "Orientado a limpar o filtro"
    assert atualizado.data["descricao_constatacoes"] == "Gotejador entupido"  # ausente não muda

    meta = metadados_foto()
    evidencia = api.post(f"/api/v1/atendimentos/{atendimento}/evidencias", meta, format="json")
    assert evidencia.status_code == 201
    assert evidencia.data["storage_key"] == f"evidencias/{atendimento}/{meta['id_evidencia']}"
    assert evidencia.data["status_upload"] == "pendente"

    enviado = enviar_arquivo(api, meta["id_evidencia"], FOTO)
    assert enviado.status_code == 200, enviado.data
    assert enviado.data["status_upload"] == "enviado"
    assert (_armazenamento_temporario / evidencia.data["storage_key"]).read_bytes() == FOTO

    especialista, _ = assinar(api, atendimento, "especialista")
    assert especialista.status_code == 201, especialista.data
    assert especialista.data["id_usuario"] == tecnico.pk
    cliente, dados_cliente = assinar(api, atendimento, "cliente", imagem=PNG, forma="desenho")
    assert cliente.status_code == 201, cliente.data
    assert cliente.data["id_usuario"] is None
    chave = f"assinaturas/{atendimento}/{dados_cliente['id_assinatura']}.png"
    assert cliente.data["storage_key"] == chave
    assert (_armazenamento_temporario / chave).read_bytes() == PNG

    finalizado = api.post(f"{url_relatorio(atendimento)}/finalizar")
    assert finalizado.status_code == 200, finalizado.data
    assert finalizado.data["status"] == "finalizado"
    assert finalizado.data["data_finalizacao"] is not None

    de_novo = api.post(f"{url_relatorio(atendimento)}/finalizar")
    assert de_novo.status_code == 200

    lido = api.get(url_relatorio(atendimento))
    assert lido.status_code == 200
    assert len(lido.data["evidencias"]) == 1
    assert len(lido.data["assinaturas"]) == 2


def test_finalizar_com_pendencias_responde_422_com_o_que_falta(como, tecnico, atendimento):
    api = como(tecnico)
    criar_relatorio(api, atendimento, tecnico)

    resposta = api.post(f"{url_relatorio(atendimento)}/finalizar")

    assert resposta.status_code == 422
    assert resposta.data["codigo"] == "regra_de_negocio"
    assert "falta" in resposta.data["detail"]


def test_finalizar_sem_relatorio_responde_404(como, tecnico, atendimento):
    assert como(tecnico).post(f"{url_relatorio(atendimento)}/finalizar").status_code == 404


# ------------------------------------------------------------------------- relatório
def test_get_sem_relatorio_e_atendimento_invisivel_respondem_404(
    como, tecnico, outro_tecnico, atendimento
):
    assert como(tecnico).get(url_relatorio(atendimento)).status_code == 404
    criar_relatorio(como(tecnico), atendimento, tecnico)
    # Netafim Usuário não vê atendimento de terceiros (RN04): 404, como se não existisse.
    assert como(outro_tecnico).get(url_relatorio(atendimento)).status_code == 404
    assert criar_relatorio(como(outro_tecnico), atendimento, outro_tecnico).status_code == 404


def test_put_repetido_sem_mudanca_responde_200(como, tecnico, atendimento):
    api = como(tecnico)
    criado = criar_relatorio(api, atendimento, tecnico, plano_acao="Trocar filtro")
    corpo = {
        "id_relatorio": criado.data["id_relatorio"],
        "versao": criado.data["versao"],
        "plano_acao": "Trocar filtro",
        "especialistas": [{"id_usuario": tecnico.pk, "papel": "responsavel"}],
    }
    assert api.put(url_relatorio(atendimento), corpo, format="json").status_code == 200


def test_put_exige_versao_e_recusa_versao_antiga_e_outro_id(como, tecnico, atendimento):
    api = como(tecnico)
    criado = criar_relatorio(api, atendimento, tecnico)
    ident = criado.data["id_relatorio"]

    sem_versao = api.put(url_relatorio(atendimento), {"id_relatorio": ident}, format="json")
    assert sem_versao.status_code == 400
    assert "versao" in sem_versao.data

    antiga = api.put(
        url_relatorio(atendimento), {"id_relatorio": ident, "versao": 9}, format="json"
    )
    assert antiga.status_code == 409
    assert antiga.data["codigo"] == "conflito_de_versao"
    assert antiga.data["versao_atual"] == 1

    outro = criar_relatorio(api, atendimento, tecnico)
    assert outro.status_code == 409
    assert outro.data["codigo"] == "duplicado"


@pytest.mark.parametrize(
    "especialistas",
    [
        [{"id_usuario": 1, "papel": "responsavel"}, {"id_usuario": 2, "papel": "responsavel"}],
        [{"id_usuario": 1, "papel": "apoio"}, {"id_usuario": 1, "papel": "apoio"}],
    ],
)
def test_especialistas_invalidos_respondem_400(como, tecnico, atendimento, especialistas):
    resposta = como(tecnico).put(
        url_relatorio(atendimento),
        {"id_relatorio": str(uuid.uuid4()), "especialistas": especialistas},
        format="json",
    )
    assert resposta.status_code == 400
    assert "especialistas" in resposta.data


def test_troca_de_tecnico_rebaixa_o_antigo_e_exclui_a_assinatura_dele(
    como, tecnico, outro_tecnico, atendimento, banco_sql
):
    api = como(tecnico)
    criado = criar_relatorio(api, atendimento, tecnico)
    assert assinar(api, atendimento, "especialista")[0].status_code == 201
    trocar_tecnico(banco_sql, atendimento, outro_tecnico)

    trocado = api.put(
        url_relatorio(atendimento),
        {
            "id_relatorio": criado.data["id_relatorio"],
            "versao": criado.data["versao"],
            "especialistas": [
                {"id_usuario": tecnico.pk, "papel": "apoio"},
                {"id_usuario": outro_tecnico.pk, "papel": "responsavel"},
            ],
        },
        format="json",
    )

    assert trocado.status_code == 200, trocado.data
    papeis = {e["id_usuario"]: e["papel"] for e in trocado.data["especialistas"]}
    assert papeis == {tecnico.pk: "apoio", outro_tecnico.pk: "responsavel"}
    assert trocado.data["assinaturas"] == []

    # E quem sai da lista é excluído (exclusão lógica).
    sem_apoio = api.put(
        url_relatorio(atendimento),
        {
            "id_relatorio": criado.data["id_relatorio"],
            "versao": criado.data["versao"],
            "especialistas": [{"id_usuario": outro_tecnico.pk, "papel": "responsavel"}],
        },
        format="json",
    )
    assert sem_apoio.status_code == 200
    assert sem_apoio.data["especialistas"] == [
        {"id_usuario": outro_tecnico.pk, "papel": "responsavel"}
    ]


def test_so_o_responsavel_assina_como_especialista(como, tecnico, netafim_admin, atendimento):
    criar_relatorio(como(tecnico), atendimento, tecnico)

    resposta, _ = assinar(como(netafim_admin), atendimento, "especialista")

    assert resposta.status_code == 403
    assert resposta.data["codigo"] == "sem_permissao"


# ------------------------------------------------------------------------- evidências
def test_metadados_idempotentes_e_conflito(como, tecnico, atendimento):
    api = como(tecnico)
    url = f"/api/v1/atendimentos/{atendimento}/evidencias"
    meta = metadados_foto(latitude=-21.1775, longitude=-47.8103)

    assert api.post(url, meta, format="json").status_code == 201
    repetido = api.post(url, meta, format="json")
    assert repetido.status_code == 200

    diferente = api.post(url, {**meta, "etapa": "atividade"}, format="json")
    assert diferente.status_code == 409
    assert diferente.data["codigo"] == "duplicado"


def test_metadados_fora_dos_limites_respondem_400(como, tecnico, atendimento):
    url = f"/api/v1/atendimentos/{atendimento}/evidencias"
    api = como(tecnico)

    grande = api.post(
        url, metadados_foto(tamanho_bytes=servicos.LIMITE_POR_TIPO["foto"] + 1), format="json"
    )
    assert grande.status_code == 400
    assert "tamanho_bytes" in grande.data

    so_latitude = api.post(url, metadados_foto(latitude=-21.0), format="json")
    assert so_latitude.status_code == 400


def test_combinacao_recusada_pelo_banco_responde_422(como, tecnico, atendimento):
    # Foto só pela câmera do app (CHECK ck_evid_origem_tipo do banco).
    resposta = como(tecnico).post(
        f"/api/v1/atendimentos/{atendimento}/evidencias",
        metadados_foto(origem_captura="anexo"),
        format="json",
    )
    assert resposta.status_code == 422


def test_arquivo_divergente_marca_erro_e_soma_tentativa(como, tecnico, atendimento, banco_sql):
    api = como(tecnico)
    meta = metadados_foto()
    api.post(f"/api/v1/atendimentos/{atendimento}/evidencias", meta, format="json")

    errado = enviar_arquivo(api, meta["id_evidencia"], FOTO + b"x")

    assert errado.status_code == 422
    assert errado.data["codigo"] == "arquivo_divergente"
    assert (
        banco_sql.um(
            "select status_upload || ':' || tentativas_upload from evidencia"
            " where id_evidencia = %s",
            meta["id_evidencia"],
        )
        == "erro:1"
    )

    certo = enviar_arquivo(api, meta["id_evidencia"], FOTO)
    assert certo.status_code == 200
    assert certo.data["status_upload"] == "enviado"
    # Reenvio do mesmo arquivo já enviado: 200 sem regravar.
    assert enviar_arquivo(api, meta["id_evidencia"], FOTO).status_code == 200


def test_envio_com_tipo_errado_grande_demais_ou_sem_metadados(
    como, tecnico, atendimento, monkeypatch
):
    api = como(tecnico)
    meta = metadados_foto()
    api.post(f"/api/v1/atendimentos/{atendimento}/evidencias", meta, format="json")

    tipo_errado = enviar_arquivo(api, meta["id_evidencia"], FOTO, mime="image/png")
    assert tipo_errado.status_code == 415

    monkeypatch.setitem(servicos.LIMITE_POR_TIPO, "foto", 10)
    grande = enviar_arquivo(api, meta["id_evidencia"], FOTO)
    assert grande.status_code == 413
    assert grande.data["codigo"] == "arquivo_grande_demais"

    assert enviar_arquivo(api, uuid.uuid4(), FOTO).status_code == 404


# ------------------------------------------------------------------------- assinaturas
def test_assinatura_idempotente_e_conflito(como, tecnico, atendimento):
    api = como(tecnico)
    criar_relatorio(api, atendimento, tecnico)
    primeira, dados = assinar(api, atendimento, "cliente")
    assert primeira.status_code == 201

    repetida, _ = assinar(api, atendimento, "cliente", ident=dados["id_assinatura"])
    assert repetida.status_code == 200

    diferente, _ = assinar(api, atendimento, "especialista", ident=dados["id_assinatura"])
    assert diferente.status_code == 409


@pytest.mark.parametrize(
    ("imagem", "campo"),
    [(None, "imagem"), (b"GIF89a nao e png", "imagem")],
)
def test_desenho_exige_png(como, tecnico, atendimento, imagem, campo):
    api = como(tecnico)
    criar_relatorio(api, atendimento, tecnico)

    resposta, _ = assinar(api, atendimento, "cliente", imagem=imagem, forma="desenho")

    assert resposta.status_code == 400
    assert campo in resposta.data


def test_desenho_grande_demais_e_dados_invalidos(como, tecnico, atendimento, monkeypatch):
    api = como(tecnico)
    criar_relatorio(api, atendimento, tecnico)
    monkeypatch.setattr(servicos, "LIMITE_IMAGEM_ASSINATURA", 4)
    grande, _ = assinar(api, atendimento, "cliente", imagem=PNG, forma="desenho")
    assert grande.status_code == 400

    sem_json = api.post(
        f"/api/v1/atendimentos/{atendimento}/assinaturas", {"dados": "{"}, format="multipart"
    )
    assert sem_json.status_code == 400
    assert "dados" in sem_json.data


def test_assinatura_sem_relatorio_e_recusada_e_nao_grava_imagem(
    como, tecnico, atendimento, _armazenamento_temporario
):
    resposta, _ = assinar(como(tecnico), atendimento, "cliente", imagem=PNG, forma="desenho")

    assert resposta.status_code == 422
    assert not (_armazenamento_temporario / "assinaturas").exists()


def test_reenvio_divergente_de_evidencia_ja_enviada_nao_muda_o_estado(
    como, tecnico, atendimento, banco_sql, _armazenamento_temporario
):
    api = como(tecnico)
    meta = metadados_foto()
    resposta = api.post(f"/api/v1/atendimentos/{atendimento}/evidencias", meta, format="json")
    assert enviar_arquivo(api, meta["id_evidencia"], FOTO).status_code == 200

    cortado = enviar_arquivo(api, meta["id_evidencia"], FOTO[:5])

    assert cortado.status_code == 422
    assert cortado.data["codigo"] == "arquivo_divergente"
    assert (
        banco_sql.um(
            "select status_upload || ':' || tentativas_upload from evidencia"
            " where id_evidencia = %s",
            meta["id_evidencia"],
        )
        == "enviado:0"
    )
    assert (_armazenamento_temporario / resposta.data["storage_key"]).read_bytes() == FOTO
