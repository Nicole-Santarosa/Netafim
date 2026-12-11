package com.example.netafim.acesso.dados

import com.example.netafim.acesso.dominio.Aparelho
import com.example.netafim.acesso.dominio.Dominio
import com.example.netafim.acesso.dominio.Fazenda
import com.example.netafim.acesso.dominio.Organizacao
import com.example.netafim.acesso.dominio.Perfil
import com.example.netafim.acesso.dominio.Usuario
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

// Contrato: docs/api/acesso-openapi.yaml (gerado pelo back-end).

@Serializable
data class LoginRequisicao(
    val email: String,
    val senha: String,
    val dispositivo: DispositivoDto? = null,
)

@Serializable
data class DispositivoDto(
    @SerialName("id_dispositivo") val idDispositivo: String,
    val modelo: String? = null,
    @SerialName("versao_app") val versaoApp: String? = null,
)

@Serializable
data class RefreshRequisicao(val refresh: String)

@Serializable
data class TokensResposta(
    val access: String,
    val refresh: String,
    @SerialName("access_expira_em") val accessExpiraEm: String,
    @SerialName("refresh_expira_em") val refreshExpiraEm: String,
    val usuario: UsuarioDto,
)

/**
 * Resposta do login: tokens e usuário, ou (conta com MFA) só o desafio. Os campos de sessão são
 * opcionais porque a API devolve um formato ou o outro.
 */
@Serializable
data class LoginResposta(
    @SerialName("mfa_necessario") val mfaNecessario: Boolean = false,
    val desafio: String? = null,
    val access: String? = null,
    val refresh: String? = null,
    @SerialName("access_expira_em") val accessExpiraEm: String? = null,
    @SerialName("refresh_expira_em") val refreshExpiraEm: String? = null,
    val usuario: UsuarioDto? = null,
) {
    /** Falha com [IllegalStateException] (erro inesperado) se a API não mandou a sessão. */
    fun paraTokens() = TokensResposta(
        access = checkNotNull(access) { "login sem access" },
        refresh = checkNotNull(refresh) { "login sem refresh" },
        accessExpiraEm = accessExpiraEm.orEmpty(),
        refreshExpiraEm = refreshExpiraEm.orEmpty(),
        usuario = checkNotNull(usuario) { "login sem usuario" },
    )
}

@Serializable
data class MfaVerificarRequisicao(val desafio: String, val codigo: String)

@Serializable
data class MfaCodigoRequisicao(val codigo: String)

@Serializable
data class MfaDesativarRequisicao(val senha: String, val codigo: String)

@Serializable
data class AlterarSenhaRequisicao(
    @SerialName("senha_atual") val senhaAtual: String,
    @SerialName("nova_senha") val novaSenha: String,
)

@Serializable
data class MfaEstadoResposta(
    val ativo: Boolean,
    @SerialName("codigos_recuperacao_restantes") val codigosRecuperacaoRestantes: Int = 0,
)

@Serializable
data class MfaIniciadoResposta(
    val segredo: String,
    @SerialName("otpauth_uri") val otpauthUri: String,
)

@Serializable
data class MfaConfirmadoResposta(
    @SerialName("codigos_recuperacao") val codigosRecuperacao: List<String>,
)

@Serializable
data class UsuarioDto(
    @SerialName("id_usuario") val idUsuario: Int,
    val nome: String,
    val email: String,
    val telefone: String? = null,
    val situacao: String,
    @SerialName("tipo_organizacao") val tipoOrganizacao: String? = null,
    val organizacao: OrganizacaoDto? = null,
    val perfil: PerfilDto? = null,
    val permissoes: List<String> = emptyList(),
    @SerialName("exige_troca_senha") val exigeTrocaSenha: Boolean = false,
    @SerialName("convite_pendente") val convitePendente: Boolean = false,
) {
    fun paraDominio() = Usuario(
        id = idUsuario,
        nome = nome,
        email = email,
        telefone = telefone,
        situacao = situacao,
        perfil = perfil?.let { Perfil(it.idPerfil, it.nomePerfil, it.tipoOrganizacao, it.nivel) },
        organizacao = organizacao?.let { Organizacao(it.tipo, it.id, it.nome) },
        permissoes = permissoes.toSet(),
        exigeTrocaSenha = exigeTrocaSenha,
        convitePendente = convitePendente,
    )
}

@Serializable
data class PerfilDto(
    @SerialName("id_perfil") val idPerfil: Int,
    @SerialName("nome_perfil") val nomePerfil: String,
    @SerialName("tipo_organizacao") val tipoOrganizacao: String,
    val nivel: String,
)

@Serializable
data class OrganizacaoDto(
    val tipo: String,
    val id: Int? = null,
    val nome: String,
)

@Serializable
data class CadastroRequisicao(
    val nome: String,
    val email: String,
    val telefone: String? = null,
    val senha: String,
    @SerialName("aceite_termo") val aceiteTermo: Boolean,
    @SerialName("versao_termo") val versaoTermo: String,
)

@Serializable
data class EsqueciSenhaRequisicao(val email: String)

@Serializable
data class AceitarConviteRequisicao(
    val token: String,
    val senha: String,
    @SerialName("aceite_termo") val aceiteTermo: Boolean,
    @SerialName("versao_termo") val versaoTermo: String,
)

@Serializable
data class RedefinirSenhaRequisicao(
    val token: String,
    @SerialName("nova_senha") val novaSenha: String,
)

@Serializable
data class TermoResposta(@SerialName("versao_vigente") val versaoVigente: String)

@Serializable
data class MensagemResposta(val detail: String)

/** Lista paginada do DRF (PageNumberPagination): [next] é nulo na última página. */
@Serializable
data class PaginaDto<T>(
    val next: String? = null,
    val results: List<T> = emptyList(),
)

@Serializable
data class DistribuidorDto(
    @SerialName("id_distribuidor") val idDistribuidor: Int,
    val nome: String,
    val status: String = "ativo",
)

@Serializable
data class ClienteDto(
    @SerialName("id_cliente") val idCliente: Int,
    val nome: String,
    val status: String = "ativo",
)

/** Corpo de POST /usuarios/{id}/aprovar. */
@Serializable
data class AprovarRequisicao(
    @SerialName("tipo_organizacao") val tipoOrganizacao: String,
    @SerialName("id_distribuidor") val idDistribuidor: Int? = null,
    @SerialName("id_cliente") val idCliente: Int? = null,
    @SerialName("id_perfil") val idPerfil: Int,
)

/** Corpo de POST /usuarios feito por admin de distribuidor ou cliente: organização e perfil vêm da sessão. */
@Serializable
data class CriarUsuarioRequisicao(
    val nome: String,
    val email: String,
    val telefone: String? = null,
)

@Serializable
data class SituacaoRequisicao(val situacao: String)

@Serializable
data class DefinirPerfilRequisicao(@SerialName("id_perfil") val idPerfil: Int)

/** Telefone vazio limpa o telefone (a API troca o vazio por nulo). */
@Serializable
data class EditarUsuarioRequisicao(val nome: String, val telefone: String)

@Serializable
data class PerfilCompletoDto(
    @SerialName("id_perfil") val idPerfil: Int,
    @SerialName("nome_perfil") val nomePerfil: String,
    @SerialName("tipo_organizacao") val tipoOrganizacao: String,
    val nivel: String,
    val descricao: String? = null,
    val permissoes: List<String> = emptyList(),
)

@Serializable
data class PermissaoDto(val codigo: String, val descricao: String = "")

@Serializable
data class PermissoesRequisicao(val permissoes: List<String>)

/** Item de `GET me/solicitacoes-lgpd` e resposta de `POST me/solicitacoes-lgpd`. */
@Serializable
data class PedidoTitularDto(
    @SerialName("id_solicitacao") val idSolicitacao: Int,
    val tipo: String,
    val status: String,
    val observacao: String? = null,
    @SerialName("data_solicitacao") val dataSolicitacao: String,
    @SerialName("data_prazo") val dataPrazo: String,
    @SerialName("data_conclusao") val dataConclusao: String? = null,
    @SerialName("justificativa_negativa") val justificativaNegativa: String? = null,
)

/** Corpo de `POST me/solicitacoes-lgpd`; a observação é opcional (a API não aceita nulo, por isso sai omitida). */
@Serializable
data class PedidoNovoRequisicao(val tipo: String, val observacao: String? = null)

/** Item de `GET solicitacoes-lgpd` e resposta de analisar, atender e negar (Netafim Admin). */
@Serializable
data class PedidoAdminDto(
    @SerialName("id_solicitacao") val idSolicitacao: Int,
    @SerialName("id_usuario") val idUsuario: Int? = null,
    @SerialName("nome_titular") val nomeTitular: String? = null,
    @SerialName("email_contato") val emailContato: String = "",
    val tipo: String,
    val status: String,
    val observacao: String? = null,
    @SerialName("data_solicitacao") val dataSolicitacao: String,
    @SerialName("data_prazo") val dataPrazo: String,
    @SerialName("data_conclusao") val dataConclusao: String? = null,
    @SerialName("id_responsavel") val idResponsavel: Int? = null,
    @SerialName("justificativa_negativa") val justificativaNegativa: String? = null,
    val atrasada: Boolean = false,
)

@Serializable
data class NegarPedidoRequisicao(val justificativa: String)

/** Aparelho de um usuário (`GET usuarios/{id}/dispositivos` e `POST dispositivos/{id}/revogar`). */
@Serializable
data class AparelhoDto(
    @SerialName("id_dispositivo") val idDispositivo: String,
    val modelo: String? = null,
    @SerialName("versao_app") val versaoApp: String? = null,
    @SerialName("ultima_sincronizacao") val ultimaSincronizacao: String? = null,
    @SerialName("revogado_em") val revogadoEm: String? = null,
) {
    fun paraDominio() = Aparelho(
        id = idDispositivo,
        modelo = modelo,
        versaoApp = versaoApp,
        ultimaSincronizacao = ultimaSincronizacao,
        revogado = revogadoEm != null,
    )
}

/** Domínio de e-mail corporativo (`GET dominios`). */
@Serializable
data class DominioDto(
    @SerialName("id_dominio") val idDominio: Int,
    val dominio: String,
    @SerialName("tipo_organizacao") val tipoOrganizacao: String,
    @SerialName("id_distribuidor") val idDistribuidor: Int? = null,
    val ativo: Boolean = true,
) {
    fun paraDominio() = Dominio(idDominio, dominio, tipoOrganizacao, idDistribuidor, ativo)
}

@Serializable
data class DominioRequisicao(
    val dominio: String,
    @SerialName("tipo_organizacao") val tipoOrganizacao: String,
    @SerialName("id_distribuidor") val idDistribuidor: Int? = null,
)

@Serializable
data class DominioAtivoRequisicao(val ativo: Boolean)

/** Fazenda como a API devolve (`/propriedades`). Latitude e longitude vêm como número; guardamos o texto. */
@Serializable
data class PropriedadeDto(
    @SerialName("id_propriedade") val idPropriedade: Int,
    @SerialName("id_cliente") val idCliente: Int,
    @SerialName("nome_fazenda") val nomeFazenda: String,
    val localizacao: String,
    val latitude: JsonPrimitive? = null,
    val longitude: JsonPrimitive? = null,
) {
    fun paraDominio() = Fazenda(
        id = idPropriedade,
        idCliente = idCliente,
        nome = nomeFazenda,
        localizacao = localizacao,
        latitude = latitude?.takeUnless { it is JsonNull }?.content,
        longitude = longitude?.takeUnless { it is JsonNull }?.content,
    )
}
