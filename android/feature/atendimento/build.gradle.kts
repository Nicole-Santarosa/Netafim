// Módulo de atendimento: abertura, listagem, detalhe e acompanhamento dos atendimentos de pós-venda.
// Responsável: Rafael. Por enquanto só a camada de interface; a de dados entra depois.
plugins {
    // Biblioteca Android (o :app é quem gera o APK). Desde o AGP 9 o suporte a Kotlin vem
    // embutido no plugin Android, então não há mais um plugin Kotlin separado aqui.
    alias(libs.plugins.android.library)
    // Compilador do Compose, necessário para as funções @Composable.
    alias(libs.plugins.kotlin.compose)
}

android {
    // Pacote base do módulo; o R (recursos) deste módulo nasce dele.
    namespace = "com.example.netafim.atendimento"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        // Mesmo minSdk do :app e do :feature:acesso.
        minSdk = 26
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Java 17 no código Java, igual aos demais módulos. O alvo do Kotlin fica no bloco kotlin { },
    // no fim do arquivo, que é onde o AGP 9 passa a ler essa configuração.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // Liga o Compose neste módulo.
    buildFeatures {
        compose = true
    }
    // Nos testes unitários, chamadas ao framework Android devolvem valor padrão em vez de lançar erro.
    testOptions {
        unitTests.isReturnDefaultValues = true
    }
}

dependencies {
    // Modelos e regras puras (status, motivo, protocolo e busca). Vai como api, e não implementation, porque o
    // app raiz precisa enxergar AtendimentoRepository e SessaoDoUsuario para chamar telasAtendimento.
    api(project(":core:modelo"))

    // Compose: o BOM fixa as versões de todas as bibliotecas Compose, por isso as demais não têm versão.
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    // Anotação @Preview e utilitários de pré-visualização.
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    // Ferramentas de inspeção e preview, só nas builds de debug.
    debugImplementation(libs.androidx.compose.ui.tooling)

    // Ciclo de vida: collectAsStateWithLifecycle e viewModel() dentro de composables.
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    // Navegação entre as telas do módulo.
    implementation(libs.androidx.navigation.compose)
    // Coroutines para as chamadas assíncronas dos ViewModels.
    implementation(libs.kotlinx.coroutines.android)

    // Testes unitários (rodam na JVM, sem aparelho).
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
}

// Fixa o bytecode gerado pelo Kotlin em Java 17, igual ao :app e ao :feature:acesso. Precisa bater
// com o compileOptions acima, senão o Gradle recusa a mistura de alvos entre Java e Kotlin.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
