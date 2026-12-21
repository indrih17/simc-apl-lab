package lab.simc;

import java.util.*;
import java.util.regex.Pattern;
import static lab.simc.SimcDocumentation.Doc;
import static lab.simc.SimcDocumentation.glossary;

final class OptionHelp {
    private static final Pattern ASSIGN = Pattern.compile("(?i)^\\h*([\\w.]+)\\h*\\+?=\\h*");
    private static final Pattern LAB = Pattern.compile("(?i)^\\h*(?:(\\$\\(lab_\\w+\\))|#\\h*(lab_\\w+|class))\\h*=\\h*([^#\\r\\n]*)");
    private static final Map<String,String> LAB_HELP=Map.of(
        "$(lab_targets)","Runs one scenario per target count. For example, 1,5:120 runs one target for max_time and five for 120 seconds.",
        "$(lab_character)","Scenario character metadata. The experiment uses the character selected in Edit Simulation.",
        "$(lab_baseline)","Scenario baseline metadata. An experiment uses its selected profile for the comparison.",
        "lab_name","Display name for a character or talent build in APL Lab.",
        "lab_spec","Specialization used to match a talent build to a character.",
        "class","Tells the APL Lab editor which class to use for SpellData lookups.");
    static boolean labTitle(String title){
        return (title.startsWith("$(lab_")||title.startsWith("# "))&&LAB_HELP.containsKey(title.replaceFirst("^# ",""));
    }
    static Doc labDirective(CharSequence line){
        var m=LAB.matcher(line);
        if(!m.find())return null;
        String key=(m.group(1)==null?m.group(2):m.group(1)).toLowerCase(Locale.ROOT);
        String body=LAB_HELP.get(key);
        if(body==null)return null;
        if(key.equals("class")){
            if(!WowData.CLASSES.contains(m.group(3).strip().replace("\"","").replace("_","").toLowerCase(Locale.ROOT)))return null;
        }
        return new Doc(m.group(1)==null?"# "+key:key,"SimC APL Lab extension. "+body);
    }
    private static final Set<String> SLOTS = Set.of("head","neck","shoulder","shoulders","back","chest","shirt",
        "tabard","wrist","wrists","hands","waist","legs","feet","finger1","finger2","trinket1","trinket2",
        "main_hand","off_hand","ranged");
    private static final Map<String,String> OPTIONS = glossary("""
        ptr Select the data branch before declaring the character. 1 uses PTR data in a PTR-enabled engine, 0 uses Live. Changing it later does not rebuild an existing character.
        scale_only Restrict scale factors to the listed stats. This filter does not start a scaling run. Enable calculate_scale_factors separately.
        calculate_scale_factors Set to 1 to run additional simulations measuring the effect of changes in each eligible stat.
        report_details Set to 1 to include detailed per-action and buff breakdowns in the report. 0 omits those details.
        single_actor_batch 1 simulates each player separately in the same run. Use it to compare builds without other players affecting the fight. 0 simulates players together.
        optimize_expressions Number of initial iterations used to optimize APL expressions. 1 uses the first iteration, 0 disables this optimization.
        buff_uptime_timeline 1 records how buff uptime changes over the fight. 0 skips the timeline while keeping aggregate uptime.
        buff_stack_uptime_timeline With buff_uptime_timeline enabled, 1 weights active time by the number of stacks. 0 counts active time equally at any stack count.
        collect_action_sequence 1 records sample action sequences for the report. 0 skips recording them. The APL still executes normally.
        chart_show_relative_difference 1 adds differences between results to comparison charts. Differences are shown as percentages by default. 0 hides the comparison labels.
        desired_targets Number of enemy targets to simulate. Use a single count or use $(lab_targets) for a sweep.
        fight_style Selects an encounter preset. Patchwerk models stationary combat and can reset custom raid events.
        fixed_time 1 ends combat at the scheduled time. 0 allows target health to determine when the fight ends.
        max_time Nominal fight length in seconds. With fixed_time=1 and vary_combat_length=0 each iteration lasts this long.
        vary_combat_length Fractional variation around max_time. 0 keeps the duration fixed, 0.2 allows a variation of 20% in either direction.
        ignore_invulnerable_targets 1 excludes invulnerable enemies from available targets while the effect lasts.
        merge_enemy_priority_dmg Include both the primary target and enemies marked as bosses in priority damage.
        raid_events Defines encounter events. Use = to start the list and +=/ to append another event.
        level Character level used for stats and combat calculations.
        race Character race. Determines available racial abilities and passive bonuses.
        region Region of the character's realm, such as eu or us.
        server Realm name for this character.
        role Simulation role, such as tank or attack. This affects role-specific simulation behavior and reporting.
        professions Character professions and skill levels, separated by slashes. Example: alchemy=26/herbalism=38.
        spec Active specialization of the current character. Determines available abilities and talent trees.
        copy Create a new actor by copying an existing character. With just a new name, SimC copies the current actor. Following options modify the copy.
        set_bonus Override a set bonus by season and piece count. Use =1 to enable or =0 to disable each bonus and separate entries with /.
        potion Select the combat potion. The potion action in the APL controls when it is used.
        flask Select the long-duration flask consumable for this character.
        food Select the food buff applied to this character.
        augmentation Select the augment rune used for this character.
        temporary_enchant Apply a temporary weapon enhancement. Specify the weapon slot followed by a colon and the oil or stone name.
        dragonflight.ruby_whelp_shell_training Training for the Ruby Whelp Shell trinket. An empty value specifies no training.
        midnight.crucible_of_erratic_energies_predation 1 enables Protocol of Predation, increasing the critical strike rating granted by the trinket.
        midnight.crucible_of_erratic_energies_sustenance 1 enables Protocol of Sustenance, doubling the duration of the trinket buff.
        midnight.crucible_of_erratic_energies_violence 1 enables Protocol of Violence, increasing the trinket proc rate.
        override.bloodlust 1 enables automatic Bloodlust. Use 0 when scheduling it explicitly with raid_events.
        override.bleeding 1 treats the target as bleeding without dealing damage. With 0, actual bleeds still count.
        override.blessing_of_the_bronze Reduce movement ability cooldowns with Blessing of the Bronze.
        override.mortal_wounds Apply the Mortal Wounds healing reduction.
        override.allow_potions Allow potion use.
        override.allow_flasks Allow flask use.
        override.allow_food Allow food buffs.
        override.allow_augmentations Allow augmentation runes.
        override.target_health Set target health values.
        override.spell_data Override a SimulationCraft spell data field.
        override.player.spell_data Override spell data for this character.
        override.precombat_state Set the character's initial combat state.
        override.item_slot. Override equipment for a named slot.
        override.arcane_intellect Apply the Arcane Intellect raid buff to increase Intellect.
        override.power_word_fortitude Apply Power Word: Fortitude to increase Stamina.
        override.battle_shout Apply Battle Shout to increase attack power.
        override.mystic_touch Apply Mystic Touch to increase physical damage taken by enemies.
        override.chaos_brand Apply Chaos Brand to increase magic damage taken by enemies.
        override.skyfury Apply the Skyfury raid buff for Mastery and additional auto-attack strikes.
        override.mark_of_the_wild Apply Mark of the Wild to increase Versatility.
        override.hunters_mark Apply Hunter's Mark to increase damage against high-health enemies.
        """);
    private static final Map<String,String> STATS = glossary("""
        strength Strength, a primary stat for Strength-based attacks.
        intellect Intellect, a primary stat for spell power.
        agility Agility, a primary stat for Agility-based attacks.
        crit Critical strike rating.
        mastery Mastery rating. Its effect depends on specialization.
        vers Versatility rating. Increases damage and healing and reduces damage taken.
        haste Haste rating. Speeds up attacks, casts and affected cooldowns.
        weapon_dps Main-hand weapon damage per second.
        weapon_offhand_dps Off-hand weapon damage per second.
        """);
    private static final Map<String,String> ITEMS = glossary("""
        id Numeric item ID used to look up the base item.
        bonus_id Slash-separated item bonus IDs defining the specific variant, including upgrades, sockets or stat changes.
        content_tuning Content tuning ID used for item scaling. This is not an item level.
        ilevel Explicit item level for this item.
        enchant_id Permanent enchantment ID for this slot.
        gem_id Socketed gem item IDs in socket order, separated by slashes.
        crafted_stats Stat IDs selected when crafting this item.
        crafting_quality Quality rank of the crafted item.
        redirected_base_stats ID of the source item providing the base stats for this variant.
        """);
    private static final Map<String,String> EVENTS = glossary("""
        adds Spawn additional enemies for the event duration. Count controls how many appear together.
        buff Trigger the specified buff on eligible players.
        invulnerable Make the target immune to damage for the duration of this event.
        vulnerable Change the target's damage taken by the specified multiplier.
        damage_done_buff Change the affected players' outgoing damage by the specified multiplier.
        first Time in seconds from combat start to the first occurrence.
        cooldown Interval in seconds between successive starts of this event. A value longer than the fight prevents repeats.
        duration Event length in seconds. For adds this controls how long the group remains active.
        duration_stddev Standard deviation in seconds for randomized event duration.
        duration_min Lower limit in seconds for event duration.
        duration_max Upper limit in seconds for event duration.
        name Event identifier. For adds this names the spawned group.
        count Number of enemies spawned by each occurrence.
        type Enemy type. add_boss marks the spawned enemy as a boss for priority damage.
        retarget 1 requests a target switch when the current target becomes invulnerable.
        timestamps Explicit event start times in seconds from combat start, separated by colons.
        multiplier Fractional change in damage. 0.3 adds 30%, while -0.8 leaves 20% of the original damage.
        stacks Number of buff stacks to trigger.
        buff_name Internal name of the buff to trigger on each eligible player.
        player_if Evaluate this condition for each player. Only players with a nonzero result receive the event.
        """);

    static final Map<String,String> OVERRIDES=new TreeMap<>();
    static {
        OPTIONS.forEach((key,help)->{if(key.startsWith("override."))OVERRIDES.put(key,help);});
    }
    static boolean toggle(String key){
        return OVERRIDES.containsKey(key)&&!key.endsWith("spell_data")&&!key.equals("override.target_health")
            &&!key.equals("override.precombat_state")&&!key.equals("override.item_slot.");
    }
    static String reference(String key){
        if(key.equals("raid_events")||key.startsWith("raid_events."))return "RaidEvents";
        if(SLOTS.contains(key)||ITEMS.containsKey(key))return "Equipment";
        if(STATS.containsKey(key)||key.equals("scale_only")||key.equals("calculate_scale_factors"))return "StatsScaling";
        if(OPTIONS.containsKey(key)||WowData.CLASSES.contains(key))return "Options";
        return null;
    }

    static Doc lookup(CharSequence line,int offset){
        if(offset<0||offset>=line.length())return null;
        var lab=labDirective(line);
        if(lab!=null){
            int comment=line.toString().indexOf('#',line.toString().indexOf('=')+1);
            return comment<0||offset<comment?lab:null;
        }
        char c=line.charAt(offset);
        if(!Character.isLetterOrDigit(c)&&c!='_'&&c!='$')return null;
        var m=ASSIGN.matcher(line);
        if(!m.find()||offset<m.start(1))return null;
        String key=m.group(1).toLowerCase(Locale.ROOT);
        if(key.equals("actions")||key.startsWith("actions.")){
            if(offset<m.end(1))return new Doc(key,key.equals("actions.precombat")
                ?"Actions checked before combat begins. Use non-harmful actions here."
                :"Action priority list. SimC checks entries from top to bottom and executes the first available action.");
            return null;
        }
        String text=line.toString();
        int comment=text.indexOf('#');
        if(comment>=0&&offset>=comment)return null;
        boolean gear=SLOTS.contains(key);
        if(offset>=m.end()){
            int comma=text.lastIndexOf(',',offset);
            if(key.equals("scale_only")){
                int end=text.indexOf(',',offset);
                String stat=text.substring(Math.max(m.end(),comma+1),end<0?text.length():end).split("#",2)[0].strip().toLowerCase(Locale.ROOT);
                if(STATS.containsKey(stat))return new Doc(stat,STATS.get(stat)+" Included in the scale factor filter.");
            }else if(key.equals("raid_events")||gear){
                int start=Math.max(m.end(),comma+1);
                int end=text.indexOf(',',offset);
                String field=text.substring(start,end<0?text.length():end).split("[=#]",2)[0].strip().toLowerCase(Locale.ROOT);
                if(field.startsWith("/"))field=field.substring(1);
                String help=(gear?ITEMS:EVENTS).get(field);
                if(help!=null)return new Doc(gear?field:"raid_events."+field,help);
                if(comma>=0)return null;
            }
        }
        if(key.equals("death_knight")||key.equals("demon_hunter"))key=key.replace("_","");
        if(WowData.CLASSES.contains(key))return offset<m.end(1)?new Doc(key,"Create a "+key+" character with the given name. Set ptr before this line to choose the data branch."):null;
        if(gear)return new Doc(key,"Equip an item in the "+key.replace('_',' ')+" slot. The id selects the item and bonus_id describes its variant.");
        String body=OPTIONS.get(key);
        if(toggle(key))body+=" 1 enables the override, 0 disables it.";
        return body==null?null:new Doc(key,body);
    }
}
