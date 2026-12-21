# SimC APL Lab

**Edit SimulationCraft action priority lists and compare them across fights.** Test the same change on one target, five targets and a Mythic+ route in one run.

[JetBrains Marketplace](https://plugins.jetbrains.com/plugin/37303-simc-apl-lab) · [Download Guardian Example](https://raw.githubusercontent.com/indrih17/simc-apl-lab/main/docs/Guardian-Example.zip) · [First run](#first-run) · [WoW data](#optional-wow-data) · [Report an issue](https://github.com/indrih17/simc-apl-lab/issues)

![S3 M+ Elune Guardian Druid comparing the baseline and new_apl on three routes](docs/compare.png)

In a **10,000-iteration PTR run** with the S3 M+ Elune Guardian Druid profile, `new_apl` gained **6.49% total DPS** and **6.79% priority DPS** on Murder Row. The same change gained 6.35% total DPS in King's Rest and 3.14% on Murder Row +24. On +24, damage taken per second also rose by 1.34%.

These results come from the December 22 Full test with WildGuardian Extend (WoW 12.2.0.71330 PTR). They apply to this profile and these routes. The downloadable Guardian Example is a separate starter project.

## First run

**Plugin 1.4.1 · Windows · IntelliJ Platform 2026.2 (build 262.*) with JCEF · SimulationCraft CLI for simulations**

1. Install **SimC APL Lab** from **Settings → Plugins**. Open any `.simc` file to try the editor without installing a simulator.
2. Choose **File → New → Project → SimC APL Lab**. Leave the import field empty to create the Guardian Druid example.
3. Extract a compatible [SimulationCraft Windows build](https://www.simulationcraft.org/download.html). Keep the folder intact. Select its `simc.exe` under **Tools → SimulationCraft Engine**.
4. Run **Guardian Example**. Compare Total DPS and Priority DPS in **APL Lab**. Open a scenario heading for its full report.

Use **Tools → Edit Simulation** to try five raid target counts (1–5), Murder Row, Murder Row +24 and King's Rest. Dungeon routes use fixed time windows. The Killing Strikes events approximate combat re-entry. Use a compatible SimulationCraft build.

Existing projects keep their files. To add the routes, copy the desired files from the [example scenarios](examples/Guardian/Suite/scenarios) into `Suite/scenarios`, keep any edited local variants, then choose **Sync from Files**.

## Try a change

Edit `Suite/apl.simc` for the baseline or `Suite/comparisons.simc` for the named copy. Keep everything else fixed when testing a single change. A dash means a metric is unavailable. The confidence interval belongs to each mean. Repeat close comparisons before choosing a rotation.

Use **Tools → Edit Simulation** to choose characters, fights, iterations, CPU budget and Live or PTR data. Use **Sync from Files** after changing the suite. Save another setup with **New Simulation** or **Copy Simulation**. Check **APL Lab Report History** to revisit results, rerun saved inputs or resume an interrupted run with the matching engine.

<details>
<summary>Files in a Lab project</summary>

| Path | Contents |
| --- | --- |
| `Suite/characters/` | Character profiles, starting with the class declaration |
| `Suite/details.simc` | Options read before the character |
| `Suite/apl.simc` | Baseline rotation |
| `Suite/comparisons.simc` | Named variants starting with `copy=` |
| `Suite/scenarios/` | Fight models, target counts and dungeon events |
| `reports/` | Local results, input snapshots, commands and logs |

Use trusted inputs and executables. Review generated reports for personal information before sharing. Live/PTR selection does not convert unavailable gear, spells or talents.

</details>

<details>
<summary>Preview the editor, spell details and scenario planner</summary>

![Guardian Druid APL with spell icons and syntax highlighting](docs/editor.jpg)

![Spell details in the editor](docs/spell-card.jpg)

![Full test with 32 simulations across S2 and S3 profiles](docs/plan.jpg)

</details>

## Spell overrides and target charts

With spell data downloaded for your class, type `override.spell_data=effect.sinister` and choose a Sinister Strike effect. Completion inserts the numeric ID. Type a dot to see fields grouped by relevance, then hover over a field for its meaning and original value. Ctrl+Click the effect ID to open the spell dump. Matching colors connect effect numbers to their references in the description.

For a raid scenario with `$(lab_targets)=1,2,3,4,5`, select several target counts in **Edit Simulation** and keep **Show DPS by target count chart** enabled. Open the report to compare how each profile scales. Compatible saved reports can show the chart without another simulation.

## Optional WoW data

Click a download arrow in the editor to fetch a group. Gear downloads cover the current file. Consumables and raid buffs have separate groups. Talent imports, Omnium and APL requests are independent. The talent arrow loads the selected build's trees, including both hero branches. Cached entries work offline in other projects and IDE installations for the same OS user. Live and PTR remain separate. Retry missing icons after reconnecting.

By default, the IDE checks for new SimC builds after the first project opens and every six hours. It updates only previously cached data in enabled groups for the affected branch. You can turn off automatic updates in WoW Data.

Data comes from SimulationCraft on GitHub, Wowhead and its icon CDN, and Raidbots for talent layouts. Requests can include item and spell IDs. Choose **Settings → Tools → SimC APL Lab → WoW Data** to hide arrows, disable integration, refresh data or clear the cache. Disabling downloads keeps saved data.

[Preview the talent tree](docs/tree.png)

## Build from source

Build **1.4.1** on Windows with PowerShell 7, .NET Framework 4.x and IntelliJ IDEA 2026.2 with JCEF and JBR 25.

```powershell
.\BuildPlugin.ps1 -Idea "$HOME\AppData\Local\Programs\IntelliJ IDEA"
```

This compiles the runner and plugin, embeds the [Guardian template](examples/Guardian) and runs the Java tests. Install `SimCTools/SimCReports.jar` from disk or use `.\gradlew.bat buildPlugin` with JDK 25 for a distribution ZIP. See [build notes](docs/build.md) for verification and source provenance.

The [standalone Windows runner](standalone) retains the 1.3.1 Quick and Full workflow. Run `Build.cmd` inside that folder and follow the [standalone guide](https://github.com/indrih17/simc-apl-lab/blob/8886d008c0f33baa31650a8ea6222e31e4101faf/README.md#standalone-windows).

[MIT license](LICENSE) · [Third-party notices](THIRD_PARTY.md)
