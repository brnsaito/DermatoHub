plugins {
    id("com.android.application") version "8.9.3"
    id("org.jetbrains.kotlin.android") version "2.1.20"
}

android {
    namespace = "br.com.saitovet.dermatohub.testprovider"
    compileSdk = 35
    defaultConfig {
        applicationId = namespace
        minSdk = 28
        targetSdk = 35
    }
    buildFeatures { aidl = true }
    sourceSets.getByName("main").aidl.srcDir(project(":app").file("src/main/aidl"))
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
kotlin { compilerOptions.jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
