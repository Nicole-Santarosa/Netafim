// Módulo do relatório de resolução: etapas, evidências (foto, vídeo e anexo),
// assinaturas e validações por motivo. Segue o mesmo padrão de build do módulo
// de acesso: plugins e dependências vêm sempre do catálogo (libs.versions.toml),
// sem versão escrita aqui.
plugins {
    // Transforma este módulo em uma biblioteca Android (não gera APK sozinho,
    // quem gera é o :app).
    alias(libs.plugins.android.library)
    // Compilador do Compose: necessário para as telas das etapas funcionarem.
    alias(libs.plugins.kotlin.compose)
}

android {
    // Pacote base do módulo, usado para gerar a classe R e identificar o código.
    namespace = "com.example.netafim.feature.relatorio"
    // Versão do SDK usada para compilar, igual à do restante do projeto.
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        // Menor versão do Android suportada, igual à do módulo de acesso e do app.
        minSdk = 26
        // Runner dos testes instrumentados (rodam no aparelho ou emulador).
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Alvo JVM 21, conforme a Documentação Técnica de 06/12/2026 (seção 3.1).
    compileOptions {
        // Java 21 no código Java e no bytecode.
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures {
        // Liga o suporte ao Compose neste módulo.
        compose = true
    }
}

dependencies {
    // Extensões Kotlin do Android; aqui traz o FileProvider usado para entregar
    // à câmera o arquivo onde a foto ou o vídeo será gravado.
    implementation(libs.androidx.core.ktx)
    // Lista de versões compatíveis do Compose: as bibliotecas de Compose abaixo
    // ficam sem versão própria porque herdam a deste BOM.
    implementation(platform(libs.androidx.compose.bom))
    // Base do Compose (layouts, desenho, gestos), usada em todas as telas
    // e no campo de assinatura.
    implementation(libs.androidx.compose.ui)
    // Componentes visuais do Material 3 (botões, campos de texto, tema).
    implementation(libs.androidx.compose.material3)
    // Ponte entre o Compose e as Activities: fornece o seletor de arquivos
    // e o lançador da câmera (rememberLauncherForActivityResult).
    implementation(libs.androidx.activity.compose)
    // ViewModel com ciclo de vida: o RelatorioViewModel guarda o estado do
    // relatório e usa o viewModelScope para salvar sem travar a tela.
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // LifecycleEventEffect: grava o rascunho quando o app vai para segundo plano.
    implementation(libs.androidx.lifecycle.runtime.compose)
    // Coroutines para Android: dá o dispatcher principal (Main) que o
    // viewModelScope usa e as ferramentas de fluxo (StateFlow).
    implementation(libs.kotlinx.coroutines.android)
    // Navegação do Compose: permite registrar a tela do relatório no NavHost
    // do :app (composable, navArgument e NavType) por meio do RelatorioNavegacao.
    implementation(libs.androidx.navigation.compose)
    // Leitura do JSON do catálogo de tipos de treinamento (resposta da API e cópia guardada
    // no aparelho). Só o parser genérico; o módulo não usa o plugin de serialização.
    implementation(libs.kotlinx.serialization.json)

    // Testes unitários do ViewModel, do validador e do armazenamento local.
    testImplementation(libs.junit)
}

kotlin {
    compilerOptions {
        // Alvo do bytecode Kotlin em Java 21, igual ao compileOptions acima.
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}
