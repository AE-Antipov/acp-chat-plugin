plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "2.2.20"
    id("org.jetbrains.kotlin.plugin.serialization") version "2.2.20"
    id("org.jetbrains.intellij.platform") version "2.5.0"
}

group = "com.acpchat"
version = "0.1.0"

val isProductionBuild = providers
    .gradleProperty("productionBuild")
    .map { it.toBooleanStrictOrNull() ?: false }
    .orElse(false)

kotlin {
    jvmToolchain(17)
}

repositories {
    mavenCentral()

    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    // ACP Kotlin SDK
    implementation("com.agentclientprotocol:acp-jvm:0.16.6")

    // Coroutines
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.8.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.8.1")

    // JSON
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("com.vladsch.flexmark:flexmark-all:0.64.8")

    testImplementation(kotlin("test"))
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.1")
    testRuntimeOnly("junit:junit:4.13.2")

    intellijPlatform {
        intellijIdeaCommunity("2024.3")
        bundledPlugin("Git4Idea")
        bundledPlugin("com.intellij.java")
        bundledPlugin("org.jetbrains.plugins.terminal")

        pluginVerifier()
        zipSigner()
        instrumentationTools()
    }
}

intellijPlatform {
    pluginConfiguration {
        id = "com.acpchat.acp-chat-plugin"
        name = "ACP Chat"
        version = "0.1.0"
        description = """
            AI Chat plugin for JetBrains IDEs that connects to local coding agents
            via the Agent Client Protocol (ACP).
        """.trimIndent()

        ideaVersion {
            sinceBuild = "241"
        }
    }

    buildSearchableOptions = false
}

tasks.processResources {
    val debugToolWindowXml = if (isProductionBuild.get()) {
        ""
    } else {
        """
        <toolWindow id="ACP Logs"
                    anchor="bottom"
                    factoryClass="com.yourplugin.acp.debug.AcpLogToolWindowFactory"
                    canCloseContents="true"/>
        """.trimIndent()
    }
    inputs.property("productionBuild", isProductionBuild.get())
    filesMatching("META-INF/plugin.xml") {
        expand("debugToolWindowXml" to debugToolWindowXml)
    }
}

tasks.test {
    useJUnitPlatform()
}
