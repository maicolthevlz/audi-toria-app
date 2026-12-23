import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// Adapter de persistencia. Solo usa java.io/java.nio (disponibles en Android API 26+),
// por eso es una librería JVM: sus garantías de atomicidad se prueban sin emulador.
plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(project(":core:project"))
    testImplementation(libs.junit)
}
