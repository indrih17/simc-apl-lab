package lab.simc;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class Catalog {
    static final Map<String, String> rows = new HashMap<>();
    static final Pattern SPELL;
    static final Pattern FIELD;

    static String get(String key) {
        return (String)rows.getOrDefault(key, "");
    }

    static String params(String key) {
        String params = get(key);
        return params.isBlank() ? "" : params.replace(" ", "= ") + "=";
    }

    static String token(String name) {
        return name.strip().toLowerCase(Locale.ROOT).replace(' ', '_').replaceAll("[^a-z0-9_]", "");
    }

    static String describe(String className, String spec, String dump) {
        HashSet actions = new HashSet(List.of(get(className + ".action").split(" ")));
        HashMap auras = new HashMap();

        for(String pair : get(className + ".aura").split(" ")) {
            if (pair.contains(":")) {
                String[] parts = pair.split(":");
                auras.put(parts[1], parts[0]);
            }
        }

        StringBuilder result = new StringBuilder();
        HashSet seen = new HashSet();

        for(String block : dump.split("(?m)(?=^Name +:)")) {
            Matcher spell = SPELL.matcher(block);
            if (spell.find()) {
                String name = token(spell.group(1));
                String id = spell.group(2);
                if (auras.containsKey(id) || actions.contains(name)) {
                    LinkedHashMap fields = new LinkedHashMap();
                    Matcher field = FIELD.matcher(block);

                    while(field.find()) {
                        fields.put(field.group(1), field.group(2).strip());
                    }

                    String owner = token((String)fields.getOrDefault("Class", ""));
                    if (owner.isEmpty() || owner.equals(className) || owner.contains(spec)) {
                        if (auras.containsKey(id)) {
                            String aura = (String)auras.get(id);
                            result.append("@buff " + aura + " " + id + " " + (String)fields.getOrDefault("Duration", "") + " " + (String)fields.getOrDefault("Stacks", "") + "\n");
                        }

                        if (actions.contains(name) && !spell.group(3).contains("Passive") && seen.add(name)) {
                            StringBuilder details = new StringBuilder(id);

                            for(String label : List.of("School", "Charges", "Cooldown", "Cast Time", "Duration")) {
                                if (fields.containsKey(label)) {
                                    details.append(" · ").append(label).append(": ").append((String)fields.get(label));
                                }
                            }

                            result.append("@spell " + name + " " + String.valueOf(details) + "\n");
                        }
                    }
                }
            }
        }

        return result.toString();
    }

    static {
        try (InputStream stream = Catalog.class.getResourceAsStream("catalog.txt")) {
            if (stream == null) throw new IOException("Missing SimC completion catalog");
            new String(stream.readAllBytes(), StandardCharsets.UTF_8).lines().filter(line -> !line.isBlank()).forEach(line -> {
                int space = line.indexOf(' ');
                rows.merge(line.substring(0, space), line.substring(space + 1), (a, b) -> a + " " + b);
            });
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }

        SPELL = Pattern.compile("(?m)^Name +: (.+?) \\(id=(\\d+)\\)(.*)$");
        FIELD = Pattern.compile("(?m)^(Duration|Stacks|Charges|Cooldown|School|Cast Time|Class) +: (.+)$");
    }
}
