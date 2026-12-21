import org.jetbrains.intellij.platform.gradle.IntelliJPlatformType

plugins {
    java
    id("org.jetbrains.intellij.platform") version "2.20.1"
}

group = "lab.simc"
version = "1.4.1"

repositories {
    mavenCentral()
    intellijPlatform { defaultRepositories() }
}

dependencies {
    intellijPlatform {
        val ideaHome = providers.gradleProperty("ideaHome").orNull
        if (ideaHome == null) intellijIdea("2026.2.4") else local(ideaHome)
        bundledPlugin("com.intellij.modules.jcef")
        pluginVerifier()
    }
}

java { toolchain.languageVersion.set(JavaLanguageVersion.of(25)) }

val assets = layout.buildDirectory.dir("generated/labAssets")
val prepareAssets by tasks.registering(Exec::class) {
    inputs.files("LICENSE", "THIRD_PARTY.md", "Build.cmd", "PrepareAssets.ps1", "src/SuiteRun.cs", "src/Scheduler.cs", "src/Replay.cs", "src/Controls.cs", "src/report.html",
        "src/viewer/plugin.xml", "src/viewer/pluginIcon.svg", "src/viewer/catalog.txt", "src/viewer/live.specs", "src/viewer/ptr.specs", "src/viewer/simcAplLab.svg", "src/viewer/simcReport.svg", "template.txt")
    inputs.file("examples/Guardian/.gitignore")
    inputs.dir("examples/Guardian")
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
