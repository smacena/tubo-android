package com.tubo.android

/** Versão do app (vem do arquivo version.properties, preenchido pelo Gradle). */
object BuildConfig {
    private val props = java.util.Properties().also { p ->
        BuildConfig::class.java.getResourceAsStream("/version.properties")?.use { p.load(it) }
    }
    val VERSION_NAME: String = props.getProperty("name") ?: "0.1.0"
    val VERSION_CODE: Int = props.getProperty("code")?.toIntOrNull() ?: 1
}
