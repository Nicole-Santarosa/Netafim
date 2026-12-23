# App Android Netafim (Kotlin + Jetpack Compose)

## Módulos

| Módulo | Conteúdo | Responsável |
|---|---|---|
| `:app` | Application, MainActivity, tema e navegação raiz (**provisório**). Também guarda a persistência local (Room, fila de operações e cursor em DataStore, em `data/`) e liga o coordenador da sincronização em `PersistenciaGrafo.kt`. Em `ui/`: a barra inferior (`BarraInferior.kt`), a tela Sincronizar, a ligação das telas de atendimento com a sessão e o repositório (`NavegacaoRaiz.kt`), a `SincronizacaoDoApp` (um ciclo por vez, por conta), o `CatalogoDoApp` (culturas e problemas depois de cada ciclo) e o `MonitorDeConexao` (sincroniza quando a internet volta) | a alinhar |
| `:feature:acesso` | login, solicitação de cadastro, esqueci a senha, perfil, sessão e links de convite e redefinição de senha | Rodrigo |
| `:feature:atendimento` | telas, ViewModels e regras de domínio da abertura, das listas, do detalhe e da edição de atendimentos, por perfil | Rafael Avelar |
| `:feature:notificacoes` | tela de notificações, com camadas de dados, domínio e interface | Douglas Mateus de Souza |
| `:feature:relatorio` | relatório de resolução: etapas, evidências (foto, vídeo e anexo), assinaturas e validações por motivo | Gabriel Augusto Ravaneli |
| `:core:modelo` | modelos e regras do atendimento e o contrato da sincronização, em Kotlin/JVM puro, sem dependência do Android | compartilhado |
| `:core:sincronizacao` | rede e ciclo da sincronização: cliente de `/sync/push` e `/sync/pull` e o coordenador do ciclo, em Kotlin/JVM puro (detalhes em [`docs/api/sync.md`](../docs/api/sync.md), seção 4.3) | Rafael Avelar |
| `:core:ui` | componentes visuais comuns: `LogoNetafim`, `SinoDeNotificacoes` e `CabecalhoNetafim` (logo à esquerda, sino à direita). Para usar: `implementation(project(":core:ui"))` | Rodrigo |

Todos os módulos compilam com Java 21 (`sourceCompatibility`, `targetCompatibility` e `jvmTarget`), e o CI usa o Java 21.

Cada integrante cria o próprio módulo em `feature/` e o registra no `settings.gradle.kts`, assim ninguém precisa editar o código do outro.

### Detalhe do técnico (`:feature:atendimento`)

O detalhe do técnico tem uma ação principal por vez. No atendimento agendado é "Iniciar atendimento". O botão "Preencher relatório" fica no mesmo lugar e só aparece quando o app fornece o que fazer no toque e a regra permite aquele atendimento.

Quem liga o botão ao relatório é o `:app`, porque o relatório mora em outro módulo. O `telasAtendimento` recebe dois parâmetros opcionais, `aoPreencherRelatorio` e `podePreencherRelatorio`, e a tela recebe só o callback já decidido. Sem os dois parâmetros o botão não aparece, que é como está hoje: o `:app` ainda não os passa.

## Rodando

1. Suba a API (veja `backend/README.md`).
2. Abra a pasta `android/` no Android Studio e rode o app `app` no emulador.

O emulador acessa a API do computador em `http://10.0.2.2:8000/api/v1/` (padrão em `gradle.properties`). Para outro endereço:

```bash
./gradlew assembleDebug -Pnetafim.apiBaseUrl=https://SEU_SERVIDOR/api/v1/
```

HTTP sem TLS só é permitido no build de debug e para `10.0.2.2`/`localhost` (`src/debug/res/xml/network_security_config.xml`).

### Celular físico (USB)

O celular não enxerga o `10.0.2.2`. Com a depuração USB autorizada, encaminhe a porta da API pelo cabo e gere o app apontando para `localhost`:

```bash
adb reverse tcp:8000 tcp:8000
./gradlew installDebug -Pnetafim.apiBaseUrl=http://localhost:8000/api/v1/
```

### Links dos e-mails (convite e redefinição de senha)

Abrem o app numa tela do módulo de acesso. Para testar sem e-mail:

```bash
adb shell am start -a android.intent.action.VIEW -c android.intent.category.BROWSABLE   -d 'netafim://convite?acao=redefinir-senha&token=<token do e-mail>'
```

O esquema `netafim://` só existe no **debug**: qualquer app instalado pode registrá-lo e receber o token do link. No **release** o link é um App Link `https://<domínio>/convite?acao=...&token=...`, verificado pelo sistema.

Para o release (e para o App Link funcionar em produção) são necessários, **fora do app**:

1. Um domínio HTTPS (ex.: `app.seu-dominio.com.br`) publicando `https://<domínio>/.well-known/assetlinks.json` com o `package_name` `com.example.netafim` e o SHA-256 do certificado de assinatura do release.
2. No servidor da API, a variável `URL_APP_CONVITE=https://<domínio>/convite` (o padrão do back-end é `netafim://convite`, só para desenvolvimento).
3. Gerar o app com o domínio, e a API em HTTPS:

```bash
./gradlew assembleRelease -Pnetafim.apiBaseUrl=https://SEU_SERVIDOR/api/v1/ -Pnetafim.linkHost=app.seu-dominio.com.br
```

O `assembleRelease` **falha** se a API não for `https://` ou se `netafim.linkHost` estiver vazio (tarefa `verificarConfiguracaoRelease`), para não gerar um APK que aponta para o emulador ou cujos links dos e-mails não abrem.

> No Windows, se o caminho do projeto tiver acento (como `Repositório`), o Gradle recusa a compilação. Use `-Pandroid.overridePathCheck=true` ou mova o projeto para uma pasta sem acento.

## Testes

```bash
./gradlew testDebugUnitTest      # testes unitários de todos os módulos
./gradlew lintDebug
```

O `testDebugUnitTest` roda os testes de todos os módulos. Nos módulos Android a tarefa já existe. Os módulos Kotlin/JVM puros (`:core:modelo` e `:core:sincronizacao`) só têm a tarefa `test`, então cada um registra uma tarefa `testDebugUnitTest` ligada ao `test`. É o mesmo comando que o CI roda, junto com `lintDebug` e `assembleDebug`.

## Catálogo de problemas

A abertura e a correção de um atendimento usam o catálogo de problemas guardado no aparelho. Ele é buscado no servidor depois de cada ciclo de sincronização, e a seção de problemas mostra uma destas situações:

| Situação | Quando |
|---|---|
| Carregando | o banco do aparelho ainda não respondeu, ou não há catálogo guardado e a busca ainda não trouxe resultado |
| Disponível | há problemas guardados para o motivo escolhido |
| Vazio | há catálogo guardado, mas nada para aquele motivo, ou o servidor respondeu sem nenhum problema |
| Indisponível | não há catálogo guardado e a busca falhou |

O que já está no aparelho sempre vale. Uma busca que falha ou volta vazia não apaga a cópia guardada, e com ela no aparelho o resultado da busca não muda a tela. Numa nova tentativa continua valendo o último resultado, até ela terminar. Ao trocar de conta a situação da busca recomeça do zero, mas o catálogo guardado fica, porque é o mesmo para todos.

Em Pós-venda e Digital Farming a solicitação só é enviada com o catálogo disponível.

Quem faz o quê: `CatalogoDeProblemasDoApp` (no `:app`) informa como foi a busca, `telasAtendimento` recebe isso em `estadoDaBuscaDoCatalogo`, e `CatalogoDeProblemasNaTela` (no `:feature:atendimento`) junta com o que está guardado e decide a situação. Sem esse parâmetro, a falta do catálogo aparece como indisponível.

Se o catálogo mudar enquanto a abertura é preenchida e a seleção de problemas deixar de bater com ele, a tela de abertura mostra um aviso com o botão Atualizar seleção e não deixa enviar até a seleção ser atualizada. A comparação é de `alteracoesDaSelecao` e o ajuste é de `comSelecaoAjustadaAoCatalogo`, ambos em `FormularioAbertura.kt` (por baixo, as funções puras `alteracoesDosProblemas` e `problemasAjustadosAoCatalogo`, que recebem o motivo, o conjunto de problemas e as categorias). Só compara com o catálogo conhecido, isto é, disponível ou vazio para o motivo: se o motivo ficou sem categorias, o aviso também aparece e o botão limpa a seleção. A tela de correção da abertura usa o mesmo aviso, o mesmo ajuste e a mesma barreira no botão de salvar.

## Sessão e segurança

- Tokens guardados em DataStore, cifrados com AES-256-GCM por uma chave do Android Keystore.
- Access token renovado automaticamente ao receber 401 (rotação do refresh, com uma única renovação para requisições simultâneas).
- A sessão é restaurada ao abrir o app **sem precisar de internet**; o perfil mostra os últimos dados salvos quando estiver offline.
- Backup na nuvem desativado (`allowBackup=false` e `data_extraction_rules.xml`).

## Usando o acesso em outro módulo

```kotlin
val api = AcessoGrafo.retrofitAutenticado.create(MinhaApi::class.java)
val usuario = AcessoGrafo.repositorio.sessao.value?.usuario
usuario?.temPermissao(Permissoes.ABRIR_ATENDIMENTO)
```

Detalhes: [`docs/modulos/acesso.md`](../docs/modulos/acesso.md).
