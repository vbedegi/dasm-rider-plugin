import org.jetbrains.changelog.Changelog
import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType
import org.jetbrains.intellij.platform.gradle.TestFrameworkType

plugins {
    id("org.jetbrains.kotlin.jvm")
    id("org.jetbrains.intellij.platform")
    id("org.jetbrains.grammarkit")
    id("org.jetbrains.changelog")
}

val platformVersion = providers.gradleProperty("platformVersion")

/** A locally installed Rider for verification and a sandbox, if it exists on this machine. */
val localRider: File? = file(
    providers.gradleProperty("localRiderPath").getOrElse("C:/Program Files/JetBrains/JetBrains Rider 2026.1"),
).takeIf { it.isDirectory }

kotlin {
    jvmToolchain(21)
}

repositories {
    mavenCentral()
    intellijPlatform {
        defaultRepositories()
    }
}

dependencies {
    testImplementation("junit:junit:4.13.2")

    intellijPlatform {
        intellijIdea(platformVersion)
        testFramework(TestFrameworkType.Platform)
    }
}

intellijPlatform {
    pluginConfiguration {
        id = providers.gradleProperty("pluginId")
        name = providers.gradleProperty("pluginName")
        version = providers.gradleProperty("version")
        ideaVersion {
            sinceBuild = providers.gradleProperty("pluginSinceBuild")
        }
        // "What's New" in Settings → Plugins: this version's CHANGELOG.md section, or [Unreleased] between releases.
        val changelog = project.changelog
        changeNotes = providers.gradleProperty("version").map { pluginVersion ->
            with(changelog) {
                renderItem(
                    (getOrNull(pluginVersion) ?: getUnreleased()).withHeader(false).withEmptySections(false),
                    Changelog.OutputType.HTML,
                )
            }
        }
    }
    // Verify against the development platform (already downloaded) and, if present, the locally installed Rider;
    // avoids pulling extra multi-GB IDEs.
    pluginVerification {
        ides {
            create(IntelliJPlatformType.IntellijIdea, platformVersion)
            if (localRider != null) local(localRider)
        }
    }
}

intellijPlatformTesting {
    runIde {
        register("runRider") {
            type = IntelliJPlatformType.Rider
            version = platformVersion
        }
        // Sandbox in the locally installed Rider (no download). Path: -PlocalRiderPath=... or the default below.
        if (localRider != null) {
            register("runLocalRider") {
                localPath = localRider
            }
        }
    }
}

// Generated lexer/parser sources (JFlex / Grammar-Kit) go to src/main/gen (git-ignored).
sourceSets["main"].java.srcDir("src/main/gen")

tasks.generateLexer {
    sourceFile.set(file("src/main/grammars/Dasm.flex"))
    targetOutputDir.set(file("src/main/gen/org/dasm/lexer"))
    purgeOldFiles.set(true)
}

tasks.generateParser {
    sourceFile.set(file("src/main/grammars/Dasm.bnf"))
    targetRootOutputDir.set(file("src/main/gen"))
    pathToParser.set("org/dasm/parser/DasmParser.java")
    pathToPsiRoot.set("org/dasm/psi")
    purgeOldFiles.set(true)
}

tasks.compileKotlin {
    dependsOn(tasks.generateLexer, tasks.generateParser)
}

tasks.test {
    jvmArgs("-Djava.awt.headless=true")
    // Fixtures and real sources are read from disk by path; without this, changed test data reuses cached results.
    inputs.dir("src/test/testData")
}
