import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Camada de rede da sincronização: chama POST /sync/push e GET /sync/pull e traduz as respostas para tipos
// do app (contrato em docs/api/sync.md). É Kotlin/JVM puro, como o :core:modelo, para os testes rodarem na
// JVM sem emulador. Não conhece Room, DataStore, fila nem cursor: isso fica com a camada local, que usa este
// módulo por meio do ClienteDeSincronizacao.
plugins {
    alias(libs.plugins.kotlin.jvm)
    // Os corpos do push e do pull são lidos e escritos aqui mesmo, com kotlinx.serialization.
    alias(libs.plugins.kotlin.serialization)
}

// Java 21 no código Java e no Kotlin, seguindo a decisão do grupo de usar Java 21 em todos os módulos. Este
// módulo depende do :core:modelo e precisa estar na mesma versão dele: se ficasse numa versão mais antiga, o
// Gradle não conseguiria resolver a dependência.
java {
    sourceCompatibility = JavaVersion.VERSION_21
    targetCompatibility = JavaVersion.VERSION_21
}
kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_21)
    }
}

// O CI roda "./gradlew testDebugUnitTest" pelo nome, e essa tarefa só existe nos módulos Android, que têm a
// variante debug. Num módulo Kotlin/JVM puro como este, os testes ficam na tarefa test, então o comando do CI
// passaria por aqui sem rodar nada. Esta tarefa não faz nada sozinha: só depende de test, para que pedir
// testDebugUnitTest também execute os testes deste módulo.
tasks.register("testDebugUnitTest") {
    dependsOn(tasks.named("test"))
}

dependencies {
    // IdDaOperacao e as falhas de transporte (FalhaDeTransporte e FalhaDoLote) vêm do contrato do core e
    // aparecem na interface pública deste módulo.
    api(project(":core:modelo"))

    // O ClienteDeSincronizacao recebe um Retrofit pronto (o autenticado do módulo de acesso), então o Retrofit
    // faz parte da interface pública. Não há conversor: o corpo vai como RequestBody e volta como ResponseBody.
    api(libs.retrofit)
    implementation(libs.okhttp)

    // O payload de cada operação é um JsonObject, então quem monta a operação também precisa da biblioteca.
    api(libs.kotlinx.serialization.json)

    // Testes unitários na JVM, com um servidor HTTP falso no lugar da API.
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}
