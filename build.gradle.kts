import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType

plugins {
    java
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "lab.simc"
version = "1.3.1"

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    intellijPlatform {
        intellijIdea("2026.2.4")
        bundledPlugin("com.intellij.modules.jcef")
        pluginVerifier()
    }
}

java { toolchain.languageVersion.set(JavaLanguageVersion.of(25)) }

val assets = layout.buildDirectory.dir("generated/labAssets")
val prepareAssets by tasks.registering(Exec::class) {
    inputs.files("LICENSE", "THIRD_PARTY.md", "Build.cmd", "PrepareAssets.ps1", "src/SuiteRun.cs", "src/report.html",
        "src/viewer/plugin.xml", "src/viewer/pluginIcon.svg", "SimCTools/config.ini", "SimCTools/apl-lab.marker", ".gitignore")
    inputs.dir("src/viewer/colorSchemes")
    inputs.dir("Suite")
    outputs.dir(assets)
    outputs.file("SimCTools/SuiteRun.exe")
    commandLine("pwsh", "-NoProfile", "-File", "PrepareAssets.ps1", "-Destination", assets.get().asFile)
}

sourceSets.main {
    java.setSrcDirs(listOf("src/viewer"))
    resources.srcDir(assets)
}
tasks.processResources { dependsOn(prepareAssets) }
tasks.patchPluginXml { inputFile.set(layout.projectDirectory.file("src/viewer/plugin.xml")) }

intellijPlatform {
    pluginConfiguration {
        ideaVersion {
            sinceBuild = "262"
            untilBuild = "262.*"
        }
    }
    pluginVerification {
        ides {
            val target = providers.gradleProperty("verifyIde").orElse("IntellijIdea").get()
            val product = when (target) {
                "PyCharm" -> IntelliJPlatformType.PyCharm
                "CLion" -> IntelliJPlatformType.CLion
                "IntellijIdea" -> IntelliJPlatformType.IntellijIdea
                else -> error("Unknown verification target: $target")
            }
            create(product, if (target == "IntellijIdea") "2026.2.4" else "2026.2")
        }
    }
}
