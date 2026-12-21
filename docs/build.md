# Building SimC APL Lab 1.4.1

## Windows build

Run `BuildPlugin.ps1` from PowerShell 7 with an IntelliJ IDEA 2026.2 installation containing JCEF and the JBR 25 compiler. The runner uses the Windows .NET Framework 4.x C# compiler. No prebuilt plugin, simulator or WoW cache is required.

The script compiles `src/*.cs` with the embedded HTML report, stages the files listed in `template.txt` from `examples/Guardian`, compiles the Java plugin and runs the tests against the resulting JAR. A new project receives only the listed files. The demo ZIP also includes its README and a shared run configuration.

## Gradle

Set JAVA_HOME to JDK 25. Run `.\gradlew.bat buildPlugin` for the distribution in `build/distributions`. To compile against an installed IDE, pass `"-PideaHome=$env:LOCALAPPDATA\Programs\IntelliJ IDEA"`. The default Gradle build downloads IDEA 2026.2.4. Run `.\gradlew.bat verifyPlugin` for JetBrains Plugin Verifier.

## Source history

The 1.4.0 Marketplace build reused editor classes from a local base JAR. Version 1.4.1 builds entirely from source. Both build scripts package the Live and PTR specialization lists and the editor icons. LabFiles comes from the earlier repository. LabWizard and Simc use that source with the project path and highlighting changes recovered from 1.4.0. AplCheck, AplWords, Catalog, EngineWords and SimcCompletion were reconstructed from the project’s own 1.4.0 bytecode. The original comments and some local names were unavailable. The rebuilt archive will have a different checksum.

The standalone Quick and Full runner is maintained separately in `standalone/`. Its original build and packaging scripts remain available in [the 1.3.1 tree](https://github.com/indrih17/simc-apl-lab/tree/8886d008c0f33baa31650a8ea6222e31e4101faf).
