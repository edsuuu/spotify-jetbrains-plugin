import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.2.20"
    id("org.jetbrains.intellij.platform") version "2.18.1"
}

group = "com.edsuuu.spotify"
version = "1.0.1"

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
    runIde {
        providers.gradleProperty("runProjectPath").orNull?.let { args(it) }
    }
}

kotlin {
    jvmToolchain(21)
}
