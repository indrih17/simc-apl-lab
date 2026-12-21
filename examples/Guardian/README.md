# Guardian Example

Open this folder as a project with the new SimC APL Lab plugin on Windows. Select a compatible SimulationCraft CLI under **Tools → SimulationCraft Engine**, then run **Guardian Example**. If the IDE does not pick up the shared configuration, create one under **Tools → New Simulation** and select raid.1T, raid.5T and murder_row for **Mangle first**.

The baseline in `Suite/apl.simc` casts Mangle before Thrash. The copy in `Suite/comparisons.simc` swaps their priority. The two lists have the same Moonfire condition. Compare total and priority-target DPS across one target, five targets and the dungeon route. These are minimal teaching profiles.

The optional second character is available for experimenting with different selections. No simulator, downloaded game data or reports are included.

Use **Tools → Edit Simulation** to try five raid target counts (1–5), Murder Row, Murder Row +24 and King's Rest. Dungeon routes use fixed time windows. The Killing Strikes events approximate combat re-entry. Use a compatible SimulationCraft build.
