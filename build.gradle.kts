import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.intellij.platform.gradle.tasks.VerifyPluginTask.FailureLevel
import org.jetbrains.kotlin.gradle.dsl.JvmDefaultMode

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.2.20"
    id("org.jetbrains.intellij.platform") version "2.18.1"
}

group = "com.edsuuu.spotify"
version = "1.0.2"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

val platformVersion = providers.gradleProperty("platformVersion").orNull
val verifyIde = providers.gradleProperty("verifyIde").orNull
val localIdePath = providers.gradleProperty("localIdePath")
    .getOrElse("${System.getProperty("user.home")}/Applications/PhpStorm.app")

dependencies {
    intellijPlatform {
        if (platformVersion == null) local(file(localIdePath)) else intellijIdea(platformVersion)
        pluginVerifier()
        testFramework(TestFrameworkType.Platform)
    }
    implementation("com.google.code.gson:gson:2.11.0")
    testImplementation("junit:junit:4.13.2")
}

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "261"
            untilBuild = provider { null }
        }
    }
    pluginVerification {
        failureLevel = listOf(
            FailureLevel.COMPATIBILITY_PROBLEMS,
            FailureLevel.DEPRECATED_API_USAGES,
            FailureLevel.SCHEDULED_FOR_REMOVAL_API_USAGES,
            FailureLevel.EXPERIMENTAL_API_USAGES,
            FailureLevel.INTERNAL_API_USAGES,
            FailureLevel.OVERRIDE_ONLY_API_USAGES,
            FailureLevel.NON_EXTENDABLE_API_USAGES,
            FailureLevel.INVALID_PLUGIN,
        )
        ides {
            verifyIde?.let { create(IntelliJPlatformType.IntellijIdea, it) }
        }
    }
    sandboxContainer = layout.projectDirectory.dir("idea-sandbox")
    publishing {
        token = providers.environmentVariable("PUBLISH_TOKEN")
    }
}

tasks {
    test {
        // A pintura das telas precisa ligar os ícones antes de a plataforma carregar os vazios de teste.
        forkEvery = 1
    }
    runIde {
        providers.gradleProperty("runProjectPath").orNull?.let { args(it) }
    }
}

kotlin {
    jvmToolchain(21)
    compilerOptions {
        // Sem isto o Kotlin copia os métodos padrão das interfaces da plataforma, inclusive os depreciados.
        jvmDefault = JvmDefaultMode.NO_COMPATIBILITY
        // A IDE instalada pode trazer metadados de um Kotlin mais novo. O ZIP de envio sai da IDE baixada, sem isto.
        if (platformVersion == null) freeCompilerArgs.add("-Xskip-metadata-version-check")
    }
}
