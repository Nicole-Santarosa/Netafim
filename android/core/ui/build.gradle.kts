// Componentes visuais comuns a todos os módulos: logo e cabeçalho com o sino de notificações.
// Responsável: Rodrigo. Não depende de nenhum :feature, para qualquer módulo poder usar.
plugins {
    alias(libs.plugins.android.library)
    alias(libs.plugins.kotlin.compose)
}

android {
    namespace = "com.example.netafim.core.ui"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        // Mesmo minSdk do :app e dos :feature.
        minSdk = 26
    }

    // JVM 21, como os demais módulos depois do #68 (de acordo registrado no #68).
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_21
        targetCompatibility = JavaVersion.VERSION_21
    }
    buildFeatures {
        compose = true
    }
}

dependencies {
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.compose.material.icons)
    debugImplementation(libs.androidx.compose.ui.tooling)

    testImplementation(libs.junit)
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_21)
    }
}
