package lab.simc;

import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AplWords {
    static final String RES = "health mana rage energy focus astral_power combo_points runic_power soul_shard holy_power chi insanity maelstrom fury essence";
    static final String FLIGHT = "in_flight in_flight_count in_flight_to_target in_flight_to_target_count in_flight_remains";
    static final Map PROPS = Map.ofEntries(Map.entry("buff", Catalog.get("buff")), Map.entry("debuff", Catalog.get("buff")), Map.entry("talent", "enabled disabled rank"), Map.entry("apex", "enabled disabled rank"), Map.entry("dot", Catalog.get("dot")), Map.entry("cooldown", Catalog.get("cooldown")), Map.entry("action", Catalog.get("action") + " in_flight in_flight_count in_flight_to_target in_flight_to_target_count in_flight_remains"), Map.entry("target", "health. time_to_die distance debuff. dot. " + Catalog.get("player")), Map.entry("gcd", "max remains"), Map.entry("movement", "remains distance speed"), Map.entry("raid_event", "adds. movement. damage. invulnerable. casting. vulnerable."), Map.entry("trinket", "1. 2."), Map.entry("druid", "no_cds time_spend_healing initial_orbit_breaker_stacks"));
    private final Map info = new HashMap();
    private final Set<String> classes = new TreeSet<>();
    private static final Map HELP = Map.ofEntries(Map.entry("up", "Active or ready"), Map.entry("down", "Not active"), Map.entry("remains", "Seconds remaining"), Map.entry("duration", "Duration in seconds"), Map.entry("react", "Stacks visible after reaction time"), Map.entry("stack", "Current stack count"), Map.entry("at_max_stacks", "At the stack limit"), Map.entry("refreshable", "Can refresh without losing ticks"), Map.entry("rank", "Selected talent rank"), Map.entry("enabled", "Enabled for this character"), Map.entry("recharge_time", "Seconds until the next charge"), Map.entry("full_recharge_time", "Seconds until all charges return"), Map.entry("max_rage=", "Use maximum Rage"), Map.entry("if=", "Only execute when true"), Map.entry("target_if=", "Choose a target by expression"), Map.entry("line_cd=", "Cooldown for this APL line in seconds"));
    private static final Pattern HEAD = Pattern.compile("^actions(?:\\.(\\w+))?\\s*\\+?=\\s*/?(\\w*)");
    private static final Pattern REF = Pattern.compile("\\b(buff|debuff|dot|talent|cooldown|action)\\.(\\w+)\\.");
    private static final Pattern NAME = Pattern.compile(",\\s*name=(\\w+)");
    private static final Pattern WORD = Pattern.compile("[\\w.]*$");
    private final Map<String, Set<String>> names = new HashMap<>();

    void profile(String className, String spec) {
        this.classes.add(className);

        for(String key : List.of(className + ".expr", className + "." + spec + ".expr")) {
            for(String expression : Catalog.get(key).split(" ")) {
                if (!expression.isEmpty()) {
                    this.group("expr").add(expression);
                }
            }
        }

        if (className.equals("druid")) {
            this.group("expr").add("druid.");
        }

        for(String action : Catalog.get(className + ".action").split(" ")) {
            if (!action.isEmpty()) {
                this.group("classAction").add(action);
                this.info.putIfAbsent("action." + action, className + " · class action");
            }
        }

    }

    private void metadata(String line) {
        String[] parts = line.split(" ", 3);
        if (parts.length == 3) {
            String name = parts[1];
            String details = parts[2];
            if (parts[0].equals("@profile")) {
                this.profile(name, details);
            } else {
                String category = parts[0].substring(1);
                if (category.equals("spell")) {
                    category = "action";
                }

                this.group(category).add(name);
                this.info.put(category + "." + name, "#" + details);
            }
        }
    }

    String hint(String input, String value) {
        String line = input.toLowerCase(Locale.ROOT);
        String[] tokens = line.split("[^a-z0-9_.]+", -1);
        String[] path = tokens[tokens.length - 1].split("\\.", -1);
        String category = path.length > 1 ? path[path.length - 2] : (line.contains(",") ? "" : "action");
        if (category.equals("cooldown")) {
            category = "action";
        }

        String hint = (String)this.info.get(category + "." + value);
        if (hint != null) {
            return hint;
        } else {
            return path.length > 2 && path[path.length - 3].equals("buff") && Set.of("duration", "stack", "stack_pct", "max_stack", "at_max_stacks", "react_pct").contains(value) ? (String)this.info.getOrDefault("buff." + category, (String)HELP.getOrDefault(value, "")) : (String)HELP.getOrDefault(value, "");
        }
    }

    Set<String> known(String... categories) {
        HashSet result = new HashSet();

        for(String category : categories) {
            result.addAll((Collection)this.names.getOrDefault(category, Set.of()));
        }

        return result;
    }

    private Set<String> group(String category) {
        return (Set)this.names.computeIfAbsent(category, (ignored) -> new TreeSet());
    }

    void add(String text, boolean local) {
        text.lines().forEach((source) -> {
            if (!local && source.startsWith("@")) {
                this.metadata(source);
            } else {
                String line = source.substring(0, source.indexOf(35) < 0 ? source.length() : source.indexOf(35)).strip();
                Matcher header = HEAD.matcher(line);
                if (header.find()) {
                    if (local && header.group(1) != null) {
                        this.group("list").add(header.group(1));
                    }

                    String action = header.group(2);
                    if (!action.equals("variable") && !action.equals("cycling_variable")) {
                        if (!action.isEmpty()) {
                            this.group("action").add(action);
                        }
                    } else {
                        Matcher name = NAME.matcher(line);
                        if (local && name.find()) {
                            this.group("variable").add(name.group(1));
                        }
                    }

                    Matcher reference = REF.matcher(line);

                    while(reference.find()) {
                        this.group(reference.group(1)).add(reference.group(2));
                    }

                }
            }
        });
    }

    void merge(AplWords other) {
        this.info.putAll(other.info);
        this.classes.addAll(other.classes);
        other.names.forEach((category, values) -> this.group(category).addAll(values));
    }

    private Options options(String prefix, String defaults, String... categories) {
        TreeSet<String> matches = new TreeSet<>();
        if (!defaults.isEmpty()) {
            Collections.addAll(matches, defaults.strip().split(" +"));
        }

        for(String category : categories) {
            matches.addAll((Collection)this.names.getOrDefault(category, Set.of()));
        }

        matches.removeIf((value) -> value.isEmpty() || !value.startsWith(prefix) || value.equals(prefix));
        return new Options(prefix, matches);
    }

    Options suggest(String input) {
        String line = input.stripLeading().toLowerCase(Locale.ROOT);
        if (!line.contains("#") && !line.contains("\"")) {
            if (line.matches("\\w*")) {
                return this.options(line, "actions+=/ actions.precombat+=/ spec= level= role= talents= iterations= fight_style= max_time= desired_targets= fixed_time= vary_combat_length= raid_events+=/");
            } else if (line.matches("actions\\.\\w*")) {
                return this.options(line.substring(8), "precombat", "list");
            } else {
                Matcher header = HEAD.matcher(line);
                if (!header.find()) {
                    return null;
                } else if (header.end() == line.length()) {
                    return this.options(header.group(2), "variable cycling_variable call_action_list run_action_list use_item use_items potion wait pool_resource snapshot_stats auto_attack cancel_buff", "action", "classAction");
                } else {
                    String argument = line.substring(line.lastIndexOf(44) + 1).stripLeading();
                    String action = header.group(2);
                    if (!argument.matches("\\w*")) {
                        if (argument.startsWith("op=") && action.endsWith("variable")) {
                            return this.options(argument.substring(3), Catalog.get("op"));
                        } else if (argument.startsWith("sync=")) {
                            return this.options(argument.substring(5), "", "action", "classAction");
                        } else if (argument.equals("target_if=")) {
                            return this.options("", "min: max: first: buff. debuff. dot. target.");
                        } else if (argument.startsWith("name=")) {
                            if (action.equals("cancel_buff")) {
                                return this.options(argument.substring(5), "", "buff");
                            } else {
                                return Set.of("call_action_list", "run_action_list").contains(header.group(2)) ? this.options(argument.substring(5), "", "list") : null;
                            }
                        } else if (!argument.matches("(if|target_if|value|value_else|condition|interrupt_if|sec|wait|early_chain_if|cancel_if|line_cd)=.*")) {
                            return null;
                        } else {
                            Matcher var11 = WORD.matcher(argument);
                            if (!var11.find()) {
                                return null;
                            } else {
                                String[] var13 = var11.group().split("\\.", -1);
                                String var15 = var13[var13.length - 1];
                                if (var13.length == 1) {
                                    String var10002 = Catalog.get("player");
                                    return this.options(var15, "buff. debuff. talent. apex. dot. cooldown. variable. action. target. health. gcd. spell_targets. active_dot. prev_gcd.1. prev_off_gcd. prev. time_to_die raid_event. movement. trinket. health mana rage energy focus astral_power combo_points runic_power soul_shard holy_power chi insanity maelstrom fury essence " + var10002 + " " + Catalog.get("sim") + " " + Catalog.get("action") + " " + Catalog.get("dot"), "expr");
                                } else {
                                    String var9 = var13[var13.length - 2];
                                    if (var13.length >= 3) {
                                        String var10 = var13[var13.length - 3];
                                        if (var10.equals("raid_event")) {
                                            return this.options(var15, "in remains cooldown duration exists up");
                                        }

                                        if (var10.equals("trinket")) {
                                            return this.options(var15, "has_cooldown cooldown. has_stat. is. ilvl");
                                        }

                                        if (Set.of("buff", "debuff", "action", "talent", "apex", "dot", "cooldown").contains(var10)) {
                                            return this.options(var15, (String)PROPS.get(var10));
                                        }
                                    }

                                    if (Arrays.asList("health mana rage energy focus astral_power combo_points runic_power soul_shard holy_power chi insanity maelstrom fury essence".split(" ")).contains(var9)) {
                                        return this.options(var15, Catalog.get("resource") + " time_to_max");
                                    } else if (var9.equals("prev_gcd")) {
                                        return this.options(var15, "1. 2. 3.");
                                    } else if (var9.equals("action")) {
                                        return this.options(var15, "", "action", "classAction");
                                    } else if (var9.equals("apex")) {
                                        return this.options(var15, "", "talent");
                                    } else if (var9.equals("active_dot")) {
                                        return this.options(var15, "", "dot");
                                    } else if (var9.equals("cooldown") && var13[0].equals("trinket")) {
                                        return this.options(var15, (String)PROPS.get("cooldown"));
                                    } else if (var9.equals("cooldown")) {
                                        return this.options(var15, "", "cooldown", "action");
                                    } else if (!Set.of("prev", "prev_off_gcd", "spell_targets").contains(var9) && !var13[0].equals("prev_gcd")) {
                                        if (Set.of("buff", "talent", "debuff", "action", "dot", "variable").contains(var9)) {
                                            return this.options(var15, "", var9);
                                        } else {
                                            return PROPS.containsKey(var9) ? this.options(var15, (String)PROPS.get(var9)) : null;
                                        }
                                    } else {
                                        return this.options(var15, "", "action");
                                    }
                                }
                            }
                        }
                    } else {
                        String var10000;
                        switch (action) {
                            case "variable":
                            case "cycling_variable":
                                var10000 = Catalog.params("variable");
                                break;
                            case "call_action_list":
                            case "run_action_list":
                                var10000 = "name= random=";
                                break;
                            case "use_item":
                                var10000 = "name= slot=";
                                break;
                            case "wait":
                                var10000 = "sec=";
                                break;
                            case "pool_resource":
                                var10000 = "for_next= extra_amount=";
                                break;
                            case "cancel_buff":
                            case "potion":
                                var10000 = "name=";
                                break;
                            default:
                                var10000 = "";
                        }

                        String var6 = var10000;

                        for(String var14 : this.classes) {
                            var6 = var6 + " " + Catalog.params(var14 + ".opt." + action);
                        }

                        Options var12 = this.options(argument, Catalog.params("params") + " " + var6);
                        var12.values.removeIf((var1x) -> line.contains("," + var1x));
                        return var12;
                    }
                }
            }
        } else {
            return null;
        }
    }

    static record Options(String prefix, Set<String> values) {
    }
}
