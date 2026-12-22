// PROVISÓRIO: casca do aplicativo (Application, Activity, tema e navegação raiz),
// criada para o módulo de acesso rodar. Alinhar com o grupo antes do merge.
plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

val urlApi = providers.gradleProperty("netafim.apiBaseUrl").get()

// Domínio do App Link dos e-mails de convite e de redefinição de senha (ex.: app.netafim.com.br).
// Em branco no debug; o release exige um valor (ver verificarConfiguracaoRelease).
val linkHost = providers.gradleProperty("netafim.linkHost").orElse("").get().trim()

// Mantém os schemas Room versionados para conferir a compatibilidade das migrations.
ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    namespace = "com.example.netafim"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.example.netafim"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "0.1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "URL_API", "\"$urlApi\"")
        buildConfigField("String", "LINK_HOST", "\"$linkHost\"")
        // Sem domínio, o filtro https do manifesto aponta para um host reservado que não casa com nada.
        manifestPlaceholders["linkHost"] = linkHost.ifEmpty { "link.invalid" }
    }


    // Expoe os schemas exportados como assets para o MigrationTestHelper.
    sourceSets {
        getByName("androidTest").assets.srcDir("$projectDir/schemas")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    // Java e Kotlin usam JVM 21, conforme a documentação técnica vigente.
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures {
        compose = true
        buildConfig = true
    }
}

// O release não pode sair com a URL de desenvolvimento (HTTP, emulador) nem sem o domínio dos links:
// o app só fala HTTPS em produção e, sem o App Link verificado, os links dos e-mails não abrem o app.
val verificarConfiguracaoRelease = tasks.register("verificarConfiguracaoRelease") {
    val url = urlApi
    val host = linkHost
    doLast {
        check(url.startsWith("https://")) {
            "Build release recusado: netafim.apiBaseUrl precisa começar com https:// (recebido: $url). " +
                "Ex.: ./gradlew assembleRelease -Pnetafim.apiBaseUrl=https://SEU_SERVIDOR/api/v1/ " +
                "-Pnetafim.linkHost=app.seu-dominio.com.br"
        }
        check(host.isNotEmpty()) {
            "Build release recusado: defina netafim.linkHost (domínio do App Link, ex.: app.seu-dominio.com.br). " +
                "Sem ele os links de convite e de redefinição de senha não abrem o app."
        }
        // Mesmo formato exigido por padroesDeLink: sem isto o erro só apareceria ao abrir o app.
        val formato = Regex("""^(?=.{4,253}$)([a-z0-9]([a-z0-9-]{0,61}[a-z0-9])?\.)+[a-z]{2,63}$""")
        check(formato.matches(host.lowercase())) {
            "Build release recusado: netafim.linkHost precisa ser só o domínio (ex.: app.seu-dominio.com.br), " +
                "sem https:// nem caminho (recebido: $host)."
        }
    }
}
tasks.matching { it.name == "preReleaseBuild" }.configureEach { dependsOn(verificarConfiguracaoRelease) }

dependencies {
    implementation(project(":feature:acesso"))
    implementation(project(":feature:atendimento"))
    implementation(project(":feature:notificacoes"))
    implementation(project(":feature:relatorio"))
    implementation(project(":feature:dashboard"))
    // Cabeçalho comum (tela Sincronizar).
    implementation(project(":core:ui"))

    // Contratos compartilhados usados pela persistência e pela fila de sincronização.
    implementation(project(":core:modelo"))
    implementation(project(":core:sincronizacao"))

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.navigation.compose)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.test.core)
    // Inclui AndroidJUnitRunner, exigido para iniciar a suíte instrumentada.
    androidTestImplementation(libs.androidx.espresso.core)
    implementation(libs.androidx.room.runtime)
    implementation(libs.room.ktx)
    ksp(libs.androidx.room.compiler)

    // DataStore de preferências mantém o cursor PULL por usuário fora do banco Room.
    implementation(libs.androidx.datastore.preferences)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}
