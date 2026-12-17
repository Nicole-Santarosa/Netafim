"""
Fazendas (propriedades) dos clientes: ``/api/v1/propriedades``.

Mesmas regras do RLS de ``propriedade``: lê quem enxerga o cliente; cadastra, altera e exclui quem,
além disso, tem ``abrir_atendimento``. A exclusão é lógica (o ``app_django`` não tem DELETE).
"""

URL = "/api/v1/propriedades"


def _fazenda(banco_sql, id_cliente, nome="Fazenda Boa Vista", **extra):
    colunas = {"id_cliente": id_cliente, "nome_fazenda": nome, "localizacao": "Ribeirão Preto/SP"}
    colunas.update(extra)
    nomes = ", ".join(colunas)
    marcas = ", ".join(["%s"] * len(colunas))
    return banco_sql.um(
        f"insert into propriedade ({nomes}) values ({marcas}) returning id_propriedade",  # noqa: S608
        *colunas.values(),
    )


def _ids(resposta):
    return {f["id_propriedade"] for f in resposta.data["results"]}


def test_cada_um_ve_as_fazendas_dos_clientes_que_enxerga(
    banco_sql, como, netafim_usuario, distrib_usuario, cliente_usuario, cliente, outro_cliente
):
    minha = _fazenda(banco_sql, cliente.pk)
    de_outro = _fazenda(banco_sql, outro_cliente.pk, "Sítio Esperança")

    assert _ids(como(netafim_usuario).get(URL)) == {minha, de_outro}
    assert _ids(como(distrib_usuario).get(URL)) == {minha}
    assert _ids(como(cliente_usuario).get(URL)) == {minha}
    assert como(distrib_usuario).get(f"{URL}/{de_outro}").status_code == 404


def test_filtra_pelo_cliente(banco_sql, como, netafim_usuario, cliente, outro_cliente):
    minha = _fazenda(banco_sql, cliente.pk)
    _fazenda(banco_sql, outro_cliente.pk, "Sítio Esperança")

    r = como(netafim_usuario).get(URL, {"id_cliente": cliente.pk})
    assert r.status_code == 200
    assert _ids(r) == {minha}
    assert como(netafim_usuario).get(URL, {"id_cliente": "x"}).status_code == 400


def test_distribuidor_cadastra_fazenda_de_cliente_da_carteira(como, distrib_usuario, cliente):
    corpo = {
        "id_cliente": cliente.pk,
        "nome_fazenda": "  Fazenda Primavera ",
        "localizacao": "Uberaba/MG",
        "latitude": "-19.747",
        "longitude": "-47.939",
    }
    r = como(distrib_usuario).post(URL, corpo, format="json")
    assert r.status_code == 201, r.data
    assert r.data["nome_fazenda"] == "Fazenda Primavera"
    assert r.data["id_cliente"] == cliente.pk
    assert float(r.data["latitude"]) == -19.747

    r = como(distrib_usuario).get(URL, {"id_cliente": cliente.pk})
    assert [f["nome_fazenda"] for f in r.data["results"]] == ["Fazenda Primavera"]


def test_nao_cadastra_para_cliente_que_nao_enxerga(como, distrib_usuario, outro_cliente):
    corpo = {"id_cliente": outro_cliente.pk, "nome_fazenda": "X", "localizacao": "Y"}
    r = como(distrib_usuario).post(URL, corpo, format="json")
    assert r.status_code == 400
    assert "id_cliente" in r.data


def test_cliente_cadastra_so_para_a_propria_empresa(como, cliente_usuario, cliente, outro_cliente):
    ok = {"id_cliente": cliente.pk, "nome_fazenda": "Sede", "localizacao": "Franca/SP"}
    assert como(cliente_usuario).post(URL, ok, format="json").status_code == 201
    outro = {**ok, "id_cliente": outro_cliente.pk}
    assert como(cliente_usuario).post(URL, outro, format="json").status_code == 400


def test_sem_abrir_atendimento_so_consulta(banco_sql, como, distrib_usuario, cliente):
    id_fazenda = _fazenda(banco_sql, cliente.pk)
    banco_sql.executar(
        "delete from perfil_permissao pp using perfil p, permissao pe "
        "where pp.id_perfil = p.id_perfil and pp.id_permissao = pe.id_permissao "
        "and p.nome_perfil = 'Distribuidor Usuário' and pe.codigo = 'abrir_atendimento'"
    )
    api = como(distrib_usuario)
    assert api.get(URL).status_code == 200
    corpo = {"id_cliente": cliente.pk, "nome_fazenda": "X", "localizacao": "Y"}
    assert api.post(URL, corpo, format="json").status_code == 403
    assert api.patch(f"{URL}/{id_fazenda}", {"nome_fazenda": "Z"}, format="json").status_code == 403
    assert api.delete(f"{URL}/{id_fazenda}").status_code == 403


def test_campos_obrigatorios_e_coordenadas(como, netafim_usuario, cliente):
    api = como(netafim_usuario)
    r = api.post(URL, {"id_cliente": cliente.pk}, format="json")
    assert r.status_code == 400
    assert {"nome_fazenda", "localizacao"} <= set(r.data)

    base = {"id_cliente": cliente.pk, "nome_fazenda": "X", "localizacao": "Y"}
    r = api.post(URL, {**base, "latitude": "-20.1"}, format="json")
    assert r.status_code == 400
    assert "latitude" in r.data
    r = api.post(URL, {**base, "latitude": "-91", "longitude": "0"}, format="json")
    assert r.status_code == 400
    r = api.post(URL, {**base, "latitude": "0", "longitude": "181"}, format="json")
    assert r.status_code == 400


def test_altera_mas_nao_troca_o_cliente(banco_sql, como, netafim_usuario, cliente, outro_cliente):
    id_fazenda = _fazenda(banco_sql, cliente.pk, latitude=-21.1, longitude=-47.8)
    api = como(netafim_usuario)

    r = api.patch(f"{URL}/{id_fazenda}", {"nome_fazenda": "Fazenda Nova"}, format="json")
    assert r.status_code == 200, r.data
    assert r.data["nome_fazenda"] == "Fazenda Nova"

    r = api.patch(f"{URL}/{id_fazenda}", {"id_cliente": outro_cliente.pk}, format="json")
    assert r.status_code == 400
    assert "id_cliente" in r.data

    # Tirar só uma das coordenadas quebraria o par.
    r = api.patch(f"{URL}/{id_fazenda}", {"longitude": None}, format="json")
    assert r.status_code == 400
    r = api.patch(f"{URL}/{id_fazenda}", {"latitude": None, "longitude": None}, format="json")
    assert r.status_code == 200
    assert r.data["latitude"] is None


def test_exclusao_e_logica(banco_sql, como, distrib_usuario, cliente):
    id_fazenda = _fazenda(banco_sql, cliente.pk)
    api = como(distrib_usuario)

    assert api.delete(f"{URL}/{id_fazenda}").status_code == 204
    assert api.get(f"{URL}/{id_fazenda}").status_code == 404
    assert _ids(api.get(URL)) == set()
    assert banco_sql.um(
        "select deletado_em is not null from propriedade where id_propriedade = %s", id_fazenda
    )
