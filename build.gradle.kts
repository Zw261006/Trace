plugins {
    id("java")
    id("org.jetbrains.kotlin.jvm") version "1.9.21"
    id("org.jetbrains.intellij") version "1.17.4"
}

group = "com.trace"
version = "1.0.1"

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.xerial:sqlite-jdbc:3.44.1.0")
    implementation("com.google.code.gson:gson:2.10.1")
    implementation("org.dhatim:fastexcel:0.18.4")
    // kotlin("stdlib") is auto-added by Gradle Kotlin plugin; explicit declaration may
    // conflict with the IntelliJ Platform's bundled stdlib — removed per verifyPlugin advice
}

intellij {
    version.set("2023.3")
    type.set("IC")
    plugins.set(emptyList())
    updateSinceUntilBuild.set(false)
}

tasks {
    // Enabled so Settings global search ("⌘," then type "Trace") finds our fields.
    // If build becomes slow, can be disabled — only used by Settings indexing.
    buildSearchableOptions { enabled = true }

    patchPluginXml {
        sinceBuild.set("233")
        untilBuild.set("253.*")
    }

    withType<JavaCompile> {
        sourceCompatibility = "17"
        targetCompatibility = "17"
    }
    withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile> {
        kotlinOptions.jvmTarget = "17"
    }

    runIde {
        // Sandbox-only: disable bundled IDE plugins that crash on JetBrains-side
        // compat data referencing Java 25 (IDE 2023.3's JavaVersion.parse can't
        // handle it). Has no effect on the published plugin zip.
        doFirst {
            val configDir = layout.buildDirectory.dir("idea-sandbox/config").get().asFile
            configDir.mkdirs()
            configDir.resolve("disabled_plugins.txt").writeText(
                listOf(
                    "com.intellij.gradle",
                    "org.jetbrains.plugins.gradle",
                ).joinToString("\n") + "\n"
            )
        }
    }
}
