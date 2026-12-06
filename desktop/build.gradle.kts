import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    kotlin("jvm") version "2.4.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21"
    id("org.jetbrains.compose") version "1.13.0"
    id("com.google.devtools.ksp") version "2.3.14"
    id("com.gradleup.shadow") version "9.0.0"
}

// Versão: no GitHub Actions usa o número da execução da versão Linux
val ciRunNumber = System.getenv("GITHUB_RUN_NUMBER")?.toIntOrNull()
val appVersion = "0.1.${ciRunNumber ?: 0}"

tasks.processResources {
    val name = appVersion
    val code = ciRunNumber ?: 1
    inputs.property("v", "$name/$code")
    doLast {
        File(destinationDir, "version.properties").writeText("name=$name\ncode=$code\n")
    }
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        optIn.addAll(
            "androidx.compose.material3.ExperimentalMaterial3Api",
            "androidx.compose.foundation.ExperimentalFoundationApi",
            "androidx.compose.ui.ExperimentalComposeUiApi",
            "kotlinx.coroutines.ExperimentalCoroutinesApi",
        )
    }
}

val castOnly: Configuration by configurations.creating { isTransitive = false }
val castShadow = tasks.register<com.github.jengelman.gradle.plugins.shadow.tasks.ShadowJar>("castShadow") {
    archiveBaseName.set("cast-shaded")
    archiveClassifier.set("")
    configurations = listOf(castOnly)
    relocate("com.google.protobuf", "tubo.shaded.protobuf")
}

dependencies {
    castOnly("su.litvak.chromecast:api-v2:0.11.3")
    castOnly("com.google.protobuf:protobuf-java:2.6.0")
    implementation("com.github.TeamNewPipe:NewPipeExtractor:v0.27.1")
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation("org.jetbrains.androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.11.0")
    implementation("io.coil-kt.coil3:coil-compose:3.6.3")
    implementation("io.coil-kt.coil3:coil-network-okhttp:3.6.3")
    implementation("com.squareup.okhttp3:okhttp:5.5.1")
    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.sqlite:sqlite-bundled:2.6.2")
    ksp("androidx.room:room-compiler:2.8.5")
    implementation("uk.co.caprica:vlcj:4.12.1")
    implementation("org.json:json:20260814")
    // Chromecast: a biblioteca usa protobuf 2.6 e o extrator do YouTube usa protobuf 4 (as duas têm as mesmas
    // classes e uma quebra a outra). Aqui a 2.6 vai para um pacote próprio (castShadow) e não conflita mais.
    implementation(files(castShadow.flatMap { it.archiveFile }))
    implementation("org.jmdns:jmdns:3.5.5")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.17.2")
    implementation("com.github.hypfvieh:dbus-java-core:5.1.0")
    implementation("com.github.hypfvieh:dbus-java-transport-native-unixsocket:5.1.0")
}

ksp {
    arg("room.generateKotlin", "true")
}

compose.desktop {
    application {
        mainClass = "com.tubo.android.MainKt"
        // Permite trocar o nome da janela na barra de tarefas (ver nameWindowClass em Main.kt)
        jvmArgs += "--add-opens=java.desktop/sun.awt.X11=ALL-UNNAMED"
        nativeDistributions {
            targetFormats(TargetFormat.Deb)
            packageName = "tubo"
            packageVersion = appVersion.let { if (it == "0.1.0") "0.1.1" else it }
            description = "Tubo: cliente de YouTube sem anúncios"
            vendor = "Tubo"
            modules("java.instrument", "java.net.http", "java.sql", "java.naming", "java.management", "jdk.dynalink", "jdk.security.auth", "jdk.unsupported", "jdk.crypto.ec", "jdk.localedata")
            linux {
                debMaintainer = "smacena@users.noreply.github.com"
                menuGroup = "AudioVideo"
                appCategory = "AudioVideo"
                debPackageVersion = packageVersion
                iconFile.set(project.file("packaging/tubo.png"))
                shortcut = true
            }
        }
    }
}

configurations.all {
    resolutionStrategy.eachDependency {
        if (requested.group == "com.fasterxml.jackson.core") useVersion("2.17.2")
    }
}
