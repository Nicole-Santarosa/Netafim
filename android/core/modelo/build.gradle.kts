import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Modelos e regras puras do atendimento. É Kotlin/JVM puro (sem plugin Android) para poder ser
// usado pelo :feature:atendimento e pelo módulo de dados sem puxar nada do Android.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

// Código Java e Kotlin gera bytecode JVM 21 conforme a versão técnica do projeto.
java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

// O CI roda "./gradlew testDebugUnitTest", e essa tarefa só existe nos módulos Android, que têm a variante
// debug. Este módulo é Kotlin/JVM puro e só tem a tarefa test, então o comando do CI passaria por aqui sem
// rodar nenhum teste. Esta tarefa não faz nada sozinha: só depende de test, para que pedir testDebugUnitTest
// também execute os testes deste módulo.
tasks.register("testDebugUnitTest") {
    dependsOn(tasks.named("test"))
}

dependencies {
    // Flow aparece na interface pública do repositório, então quem usa o módulo também precisa da biblioteca.
    api(libs.kotlinx.coroutines.core)

    // Testes unitários (rodam na JVM).
    testImplementation(libs.junit)
}
