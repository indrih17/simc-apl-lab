<img src="src/viewer/pluginIcon.svg" width="56" alt="">

# SimC APL Lab

**Compare a change to your SimulationCraft action list across several fights with one run.** Edit ordinary `.simc` files in a compatible JetBrains IDE, or run the same suite from Windows without an IDE.

[First run](#first-run-in-a-jetbrains-ide) · [Standalone Windows](#standalone-windows) · [Scenarios](#composition) · [Build from source](#build-and-verification)

![Quick report comparing Guardian Druid rotations on one target, five targets and a dungeon route](docs/quick.png)

In this demo, prioritizing Thrash raised total dungeon DPS by 1.42% while priority DPS fell by 8.55%. The two metrics answer different questions. Check both before keeping a change. These figures come from a short run with teaching profiles, not a gearing or rotation recommendation.

## First run in a JetBrains IDE

**Windows · IntelliJ Platform 2026.2 (build 262.*) with JCEF · SimulationCraft CLI for simulations**

Use the same plugin in any compatible JetBrains IDE. The plugin requires the shared platform and the embedded browser module (JCEF). It has no Java or product-specific plugin dependency. The [automated checks](https://github.com/indrih17/simc-apl-lab/actions/workflows/check.yml) sample IntelliJ IDEA, PyCharm and CLion. Other products may also work. Project creation menus can vary by IDE.

[Download SimCReports.jar for Windows (1.3.0 Beta 1)](https://github.com/indrih17/simc-apl-lab/releases/download/v1.3.0-beta.1/SimCReports.jar)

1. Open **Settings > Plugins > Gear > Install Plugin from Disk**. Select the downloaded `SimCReports.jar` or the plugin ZIP from a verified build. Restart if prompted.
2. Choose **File > New > Project > SimC APL Lab**. Pick a fresh folder and select `simc.exe`. You can also choose it on your first run.
3. Leave the import field empty for the Guardian Druid demo. Click **Create**, then run **SimC Quick**. Click a scenario in the report to inspect its detailed breakdown.
4. Edit `Suite/apl.simc` and rerun. Use `Suite/comparisons.simc` to test variants side by side. Switch to **SimC Full** when you need more iterations.

Only want syntax highlighting? Open any `.simc` file with the plugin installed. You can edit without setting up a project or installing the simulator.

Import copies an action list into a new workspace and keeps the demo characters. For a different spec, update the characters and comparisons before running.


### Get SimulationCraft

Use the Download SimulationCraft for Windows link in the wizard, engine settings or missing-engine dialog. On the [official downloads page](https://www.simulationcraft.org/download.html), follow the nightly builds link and extract the Windows .7z archive. Keep the extracted folder intact and select simc.exe. The plugin opens the page in your browser and leaves downloads and updates to you.

### Change the engine

Open **Tools > SimulationCraft Engine**. A project override wins over the default. With both fields blank the plugin uses SimCTools/simc.exe in the project. Find simc.exe checks SIMC_EXE, PATH and common installation directories. Confirm the proposed file before using it. Paths are saved in the IDE on your machine.

Point the plugin at your build output once. Replace the executable and its supporting files between runs. The next run opens the current file at that path. The report shows a 12-character SHA-256 prefix alongside the SimC version. Each scenario command file records the full digest and executable path. If the engine is missing, Quick and Full open a chooser. Select the executable and click Run Quick or Run Full to continue the pending run. Cancel leaves paths unchanged. Replacing a missing project override affects that project only.

**Existing 1.1 projects** can keep their files. Open Tools > SimulationCraft Engine and click OK to add native configurations. If the old shell configurations already own the names SimC Quick and SimC Full, use **APL Lab Quick** and **APL Lab Full**. The older shell launchers use the standalone selection rules. Set report_viewer=idea for the integrated panel.

## Updating a project

Install the newer plugin over the existing one. Keep your project folder. On the first native Quick or Full run, the plugin checks the workspace format independently of the plugin version.

For a standard format 1 project with legacy settings, the plugin asks before changing anything. It replaces scenario entries named `etc` with `etc.` and appends `report_viewer=idea` only if missing. It preserves disabled rows and comments. Cancel stops the run. Compatible projects require no edits.

The backup in `reports/backup-schema-1-*/` contains the exact previous `settings.txt` and `apl-lab.marker`. To restore them, close the project and copy both files back to `Suite/` and `SimCTools/` respectively. If the project uses `config.local.ini` or custom settings paths, review those two settings manually. Standalone runs never migrate files.


## Standalone Windows

Extract the Windows ZIP. Put your trusted simc.exe and runtime files in SimCTools, or set SIMC_EXE to the full executable path. Double-click **Quick.cmd** or **Full.cmd** to view the report in your browser. The standalone search order is an explicit --simc path, the project copy, then SIMC_EXE. IDE preferences only apply to native plugin launches.

Only run trusted profiles and binaries. SimulationCraft inputs and reports are not sandboxed. The packages exclude the engine, reports, IDE state and local overrides. Use a build compatible with the supplied profiles.


## Switch class

For a working Frost Mage example copy `examples/Frost/config.ini` to `SimCTools/config.local.ini`. Run Quick again. Remove the local override to switch back. The two examples are intentionally minimal teaching rotations. Their DPS is not a class benchmark. The Frost variant delays the start by ten seconds as a control.

For your own specialization, supply one standalone character per profile. Start with the normal SimC character declaration, then level, specialization, talents, equipment and consumables. Keep APLs and fight options separate. The first declaration supplies the baseline name. If the exported name differs, specify `$(lab_baseline)=ExactActorName` in that scenario. The class and specialization shown come from the engine's JSON. Keep actor names unique. Do not rely on implicit includes outside the declared sources.

For private experiments copy config.ini to config.local.ini, point it at private files ending in .local.simc or .local.txt. Check Git changes before publishing. The normal template files are versioned.

## Composition

Each process reads details, character, main APL, fight and comparisons in order. Put all `copy=` blocks in `Suite/comparisons.simc`. The `comparisons` key is optional. An empty comparisons file is valid. Supply the entire action list that each copy replaces.

Set $(lab_character)=raid or another [characters] key in each scenario. Optional $(lab_targets)=1,2,5 expands a single file into 1T, 2T and 5T. Without it, the filename stem is the scenario ID. The runner passes desired_targets to SimC for each target count. Use $(lab_targets)=1,5:120,8:60 to keep the default max_time for 1T and override it for 5T (120 seconds) and 8T (60 seconds). Timers must be positive whole seconds. Use unique IDs with letters, digits, underscores, plus or minus signs. Reserve etc, lab, index and all.

Use one entry per line in the scenarios array in Suite/settings.txt. A filename stem such as raid selects all its variants. A single ID such as 5T selects one. Prefix a row with # to exclude it even from automatic discovery. An inline # after an entry starts a note. Commas at line ends are optional. The `etc.` entry (period required) includes unlisted scenarios. Disable `etc.` to run only listed scenarios.

1T and 5T are 300-second fixed fights. **M+ uses the supplied 1,765-second route by default** with the original 13 pull groups and Bloodlust timestamps 18, 795 and 1530. This is a supplied model, not an independently validated combat log. Its original comments have been retained. Route SHA-256 is `CE6F1FDA8AC865EDF5E65E6243E8CFB4E9E2A07109BD7AC2501E68984DA1F8E2`.

## Settings

Edit `Suite/settings.txt`. No recompilation is needed. The runner schedules up to four scenarios at once, accounting for available processors and the thread count. Each run stays in its own folder under `reports`. Shared SimC options live in `Suite/details.simc`.

| Key | Meaning |
| --- | --- |
| iterations_quick, iterations_full | Requested iterations per scenario. Defaults are 100 and 3000. Use actual sample counts in the report. |
| threads | Threads per process or auto. Auto divides available logical processors among concurrent jobs. |
| scenarios | One name per array row. Use `etc.` for automatic discovery. |
| report_viewer | browser, idea or none. Standalone CMD launchers use the browser for idea. |

### Editing .simc files

The plugin highlights action lists, expressions, profiles and raid events by syntax. New spell names work without a spell database. Colors are editable under Settings → Editor → Color Scheme → SimulationCraft. If a custom file type owns *.simc, reassign the pattern to SimulationCraft under Editor → File Types. Use Ctrl+/ for line comments and the gutter to fold consecutive lines in an action list. Matching names are highlighted with the IDE's usages highlighting enabled. This editor does not validate game data.

## Interpreting results

The summary shows Total DPS and Priority DPS together. A dash means the metric is unavailable. The variant tables compare named copies against the baseline within each scenario. A color indicates direction only. The reported confidence half-width is for each mean. Quick is for diagnostics. Review the engine warnings and use repeated controlled runs before accepting small differences.

Each run saves the summary, full scenario reports, engine JSON, commands, logs, a copy of the inputs and the Git revision when available. Do not share generated reports without reviewing them for personal information.

## Distribution

The original code, documentation and included M+ route are available under the [MIT license](LICENSE). See [third-party notices](THIRD_PARTY.md) for the Gradle wrapper and external simulator.

## Build and verification

Use PowerShell 7 on Windows. The offline build uses the .NET Framework 4.x compiler and a local IntelliJ IDEA 2026.2 installation with JBR javac and JCEF. Node is needed for report tests.

```powershell
.\BuildPlugin.ps1 -Idea "$HOME\AppData\Local\Programs\IntelliJ IDEA"
.\tests\Smoke.ps1 -Simc "C:\SimulationCraft\simc.exe"
.\tests\ExternalEngine.ps1 -Simc "C:\SimulationCraft\simc.exe"
.\Package.ps1
```

BuildPlugin compiles the runner, embeds it with the clean template and runs the Java tests. ExternalEngine runs the packaged template, swaps a temporary copy of the engine for a test program, restores the copy and tests missing paths. Smoke uses an isolated folder. Pass -Long for the configured iterations.

The Gradle path requires JDK 25 and network access. Run **.\gradlew.bat buildPlugin verifyPlugin** for the JetBrains distribution and compatibility check. The GitHub workflow builds artifacts for review. It does not publish to Marketplace or GitHub Releases. Before a public release, verify the plugin in a fresh IDE profile, confirm the template inputs are public and review distribution rights. Use one version across the descriptor and Gradle.

## Manual acceptance checks

- Install the JAR in a fresh build 262 IDE profile. Open a .simc file outside a Lab and check syntax colors, Ctrl+/, folding and matching names.
- Create a Lab in a new folder. Confirm the APL opens, no SDK is required, Quick is selected and the panel shows 1T, 5T and M+.
- Open a detail report, restart the IDE and verify both Quick and Full retain their modes.
- With no engine, cancel Quick and confirm no simulation starts. Retry, open the download link and select a CLI build. Confirm a single Quick run starts. Repeat with Full and a missing project override.
- Choose a different engine for one project. Compare the hash in both projects, clear the override and rerun.
- Open a 1.1 workspace, save engine settings and check the new run configurations alongside the originals.

