import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}

dependencies {
    api(project(":core:foundation"))
    // El modelo de asset forma parte del documento de proyecto (ADR-004/005): necesita serializadores.
    api(libs.kotlinx.serialization.json)
    testImplementation(libs.junit)
}
