import org.jetbrains.intellij.platform.gradle.TestFrameworkType
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm") version "2.4.21"
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = providers.gradleProperty("pluginGroup").get()
version = providers.gradleProperty("pluginVersion").get()

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

kotlin {
    jvmToolchain(27)
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_25)
    }
}

// The IntelliJ Platform plugin derives jvmTarget from the toolchain, and Kotlin does not know JVM 27 yet;
// pin it on the task.
tasks.withType<org.jetbrains.kotlin.gradle.tasks.KotlinCompile>().configureEach {
    compilerOptions.jvmTarget.set(JvmTarget.JVM_25)
}

java {
    targetCompatibility = JavaVersion.VERSION_25
}

dependencies {
    implementation(project(":shared"))
    // Provided by the IDE at runtime; not bundled into the plugin.
    compileOnly("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")

    intellijPlatform {
        // Use a local IDE when -PplatformLocalPath or CC_AGENTS_SEATS_FOR_AIR_IDE_PATH is set, otherwise download platformVersion.
        val localPath = providers.gradleProperty("platformLocalPath")
            .orElse(providers.environmentVariable("CC_AGENTS_SEATS_FOR_AIR_IDE_PATH"))
        if (localPath.isPresent) {
            local(localPath.get())
        } else {
            intellijIdea(providers.gradleProperty("platformVersion"))
        }
        testFramework(TestFrameworkType.Platform)
    }
}

intellijPlatform {
    pluginConfiguration {
        name = providers.gradleProperty("pluginName")
        version = providers.gradleProperty("pluginVersion")
        ideaVersion {
            sinceBuild = providers.gradleProperty("sinceBuild")
            untilBuild = provider { null }
        }
    }

    // Run verifyPlugin in CI or before publishing; it downloads IDEs.
    pluginVerification {
        ides {
            recommended()
        }
    }
}

// The bridge jar goes into <sandbox>/plugins/<plugin>/bridge/, beside the plugin's lib/ folder.
tasks.prepareSandbox {
    val bridgeJar = project(":bridge").tasks.named("bridgeJar")
    val bridgeDir = pluginName.map { "$it/bridge" }
    from(bridgeJar) {
        into(bridgeDir)
    }
}

// Raises the patch number of pluginVersion in gradle.properties. Run it before each build handed out, in its own Gradle call.
tasks.register("bumpBuild") {
    group = "build"
    description = "Increments the patch number of pluginVersion in gradle.properties."
    val propertiesFile = layout.projectDirectory.file("gradle.properties").asFile
    doLast {
        val text = propertiesFile.readText()
        val versionLine = Regex("""(?m)^(pluginVersion[ \t]*=[ \t]*)(\d+)\.(\d+)\.(\d+)[ \t]*$""")
        val match = versionLine.find(text) ?: throw GradleException("pluginVersion = X.Y.Z not found in gradle.properties")
        val (prefix, major, minor, patch) = match.destructured
        val next = "$major.$minor.${patch.toInt() + 1}"
        propertiesFile.writeText(text.replaceRange(match.range, "$prefix$next"))
        logger.lifecycle("pluginVersion $major.$minor.$patch -> $next")
    }
}

// Writes updatePlugins.xml next to the plugin zip, so build/distributions can be added in the IDE as a custom
// plugin repository and each new build shows up as a plugin update.
val updatePluginsXml = tasks.register("updatePluginsXml") {
    group = "build"
    description = "Writes build/distributions/updatePlugins.xml for a local custom plugin repository."
    val zip = tasks.named<Zip>("buildPlugin").flatMap { it.archiveFile }
    val pluginId = providers.gradleProperty("pluginGroup")
    val pluginVersion = providers.gradleProperty("pluginVersion")
    val sinceBuild = providers.gradleProperty("sinceBuild")
    val output = layout.buildDirectory.file("distributions/updatePlugins.xml")
    inputs.file(zip)
    outputs.file(output)
    doLast {
        val zipUrl = zip.get().asFile.toURI().toString()
        output.get().asFile.writeText(
            """
            |<?xml version="1.0" encoding="UTF-8"?>
            |<plugins>
            |  <plugin id="${pluginId.get()}" url="$zipUrl" version="${pluginVersion.get()}">
            |    <idea-version since-build="${sinceBuild.get()}"/>
            |  </plugin>
            |</plugins>
            |""".trimMargin(),
        )
    }
}

tasks.named("buildPlugin") { finalizedBy(updatePluginsXml) }
