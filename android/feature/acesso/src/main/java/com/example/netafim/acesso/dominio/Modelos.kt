package com.example.netafim.acesso.dominio

/** Usuário autenticado, como devolvido por GET /me. */
data class Usuario(
    val id: Int,
    val nome: String,
    val email: String,
    val telefone: String?,
    val situacao: String,
    val perfil: Perfil?,
    val organizacao: Organizacao?,
    val permissoes: Set<String>,
    val exigeTrocaSenha: Boolean,
    /** A pessoa ainda não definiu a senha: só nesse caso a API aceita reenviar o convite. */
    val convitePendente: Boolean = false,
) {
    fun temPermissao(codigo: String): Boolean = codigo in permissoes
}

data class Perfil(
    val id: Int,
    val nome: String,
    val tipoOrganizacao: String,
    val nivel: String,
) {
    val ehAdmin: Boolean get() = nivel == "admin"
}

data class Organizacao(
    val tipo: String,
    val id: Int?,
    val nome: String,
)

/** Resultado do primeiro passo do login: entrou, ou falta o código do segundo fator (MFA). */
sealed interface ResultadoEntrada {
    data class Entrou(val usuario: Usuario) : ResultadoEntrada

    /** Senha correta, mas a conta tem MFA: [desafio] vale 5 minutos e vai junto com o código. */
    data class ExigeSegundoFator(val desafio: String) : ResultadoEntrada
}

/** Situação do MFA (TOTP) da conta logada. */
data class EstadoMfa(val ativo: Boolean, val codigosRecuperacaoRestantes: Int)

/** Segredo novo, ainda não confirmado: a pessoa o cadastra no aplicativo autenticador. */
data class ConfiguracaoMfa(val segredo: String, val otpauthUri: String)

/** Sessão local: tokens e o usuário dono deles. */
data class Sessao(
    val accessToken: String,
    val refreshToken: String,
    val usuario: Usuario,
)

/**
 * Códigos de permissão, exatamente como estão na tabela PERMISSAO do banco do grupo (Anexo B do
 * MER/DER). O banco é a fonte da verdade: se um código mudar lá, mude aqui e no back-end
 * (`apps/contas/constantes.py`).
 */
object Permissoes {
    const val APROVAR_CADASTRO = "aprovar_cadastro"
    const val CRIAR_USUARIO = "criar_usuarios"
    const val EDITAR_USUARIO = "editar_usuarios"
    const val EXCLUIR_USUARIO = "excluir_usuarios"
    const val DEFINIR_PERFIL = "definir_perfil"
    const val ABRIR_ATENDIMENTO = "abrir_atendimento"
    const val VINCULAR_TECNICO = "vincular_tecnico"
    const val RESPONDER_ATENDIMENTO = "responder_atendimento"
    const val ENCERRAR_ATENDIMENTO = "encerrar_atendimento"
    const val CONSULTAR_PROPRIOS_ATENDIMENTOS = "consultar_proprios"
    const val CONSULTAR_ATENDIMENTOS_EMPRESA = "consultar_empresa"
    const val CONSULTAR_ATENDIMENTOS_CLIENTES_VINCULADOS = "consultar_clientes_vinculados"
    const val CONSULTAR_TODOS_ATENDIMENTOS = "consultar_todos"
    const val DASHBOARD_GERENCIAL = "dashboard_gerencial"
    const val DESTINAR_ATENDIMENTO = "destinar_atendimento"
    const val RECLASSIFICAR_ATENDIMENTO = "reclassificar_atendimento"
    const val EDITAR_ATENDIMENTO_FINALIZADO = "editar_atendimento_finalizado"
}
