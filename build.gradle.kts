import java.util.Properties
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("java")
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "dev.dsavisualizer"
version = "0.5.0"

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    intellijPlatform {
        intellijIdea(providers.gradleProperty("platformVersion")) { useInstaller = false }
        bundledPlugin("com.intellij.java")
        bundledPlugin("org.jetbrains.kotlin") // tests only: real Kotlin PSI for the text analysis
        testFramework(TestFrameworkType.Platform)
    }
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.opentest4j:opentest4j:1.3.0")
}

java {
    toolchain { languageVersion = JavaLanguageVersion.of(21) }
}

intellijPlatform {
    buildSearchableOptions = false
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "253"
            untilBuild = provider { null }
        }
    }
}

// `gradlew runIde -PrunIdeProject=<path>` opens that project in the sandbox right away.
tasks.runIde {
    providers.gradleProperty("runIdeProject").orNull?.let { args(it) }
}

// `gradlew runLocalIde`: the same sandbox flow, but in an IntelliJ IDEA you already have installed (no download).
// Set its folder with -PlocalIdePath=... or `localIdePath=...` in local.properties (git-ignored), e.g.
//   localIdePath=C:/Program Files/JetBrains/IntelliJ IDEA 2026.1
//   runIdeProject=C:/path/to/a/java/project
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.isFile) f.inputStream().use { load(it) }
}
fun localProp(name: String): String? = providers.gradleProperty(name).orNull ?: localProps.getProperty(name)

localProp("localIdePath")?.let { idePath ->
    intellijPlatformTesting {
        runIde {
            register("runLocalIde") {
                localPath = file(idePath)
                task {
                    localProp("runIdeProject")?.let { args(it) }
                }
            }
        }
    }
}
