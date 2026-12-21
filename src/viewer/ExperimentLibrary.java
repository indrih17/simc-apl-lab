package lab.simc;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.regex.Pattern;

final class ExperimentLibrary {
    static final String FILE = "SimCTools/experiments.local.xml";
    private static final String CHARACTERS = "Suite/characters";
    private static final String BUILDS = "Suite/builds";
    private static final Pattern ID = Pattern.compile("[a-f0-9]{32}");
    private static final Pattern STEM = Pattern.compile("[\\p{L}0-9_+][\\p{L}0-9_+-]{0,62}(?:\\.local)?", Pattern.CASE_INSENSITIVE);
    private static final String DIRS="(?:[\\p{L}0-9_+][\\p{L}0-9_+ -]*/)*";
    private static final Pattern CHARACTER=Pattern.compile(DIRS+STEM.pattern(),Pattern.CASE_INSENSITIVE);
    private static final Pattern SCENARIO = Pattern.compile(DIRS+"[A-Za-z0-9_+][A-Za-z0-9_+-]{0,62}(?:\\.[1-9][0-9]*T)?");
    private static final Pattern LAB_NAME = directive("name");
    private static final Pattern LAB_SPEC = directive("spec");
    private static final Pattern ACTOR = Pattern.compile(
        "(?im)^\\h*(death_knight|demon_hunter|druid|evoker|hunter|mage|monk|paladin|priest|rogue|shaman|warlock|warrior)\\h*=\\h*(.+)$");
    private static final Pattern SPEC = Pattern.compile("(?im)^\\h*spec\\h*=\\h*([a-z_]+)\\h*$");
    private static final Pattern TALENTS = Pattern.compile("[A-Za-z0-9+/]+={0,2}");

    record Character(String id, String name, String export, String spec, List<String> copies) {
        @Override public String toString() { return name + " · " + id + ".simc"; }
    }
    record Build(String id, String name, String spec, String talents) {
        @Override public String toString() { return name + " · " + id + ".simc"; }
    }
    record Profile(String character, String build, String variant) {
        Profile(String character,String build){this(character,build,null);}
        String key() { return character + (variant==null?"":"@"+variant) + (build==null?"":":"+build); }
        static Profile parse(String key) {
            String[] ids = key.split(":", -1);
            String[] source=ids[0].split("@",-1);
            if (ids.length>2 || source.length>2 || !CHARACTER.matcher(source[0]).matches()
                    || (source.length==2 && !COPY_NAME.matcher(source[1]).matches())
                    || (ids.length==2 && !STEM.matcher(ids[1]).matches()))
                throw new IllegalArgumentException("Invalid saved profile.");
            return new Profile(source[0], ids.length == 2 ? ids[1] : null, source.length==2?source[1]:null);
        }
    }
    record Trial(String scenario, Profile profile) {
        String key() { return scenario + "=" + profile.key(); }
        static Trial parse(String text) {
            String[] parts = text.split("=", -1);
            if (parts.length != 2 || !SCENARIO.matcher(parts[0]).matches())
                throw new IllegalArgumentException("Invalid saved scenario.");
            return new Trial(parts[0], Profile.parse(parts[1]));
        }
    }
    record Experiment(String id, String name, List<Trial> trials, boolean comparisons) {
        @Override public String toString() { return name; }
    }

    final Map<String, Character> characters = new LinkedHashMap<>();
    final Map<String, Build> builds = new LinkedHashMap<>();
    final Map<String, Experiment> experiments = new LinkedHashMap<>();
    final List<String> problems = new ArrayList<>();

    private static String id() { return UUID.randomUUID().toString().replace("-", ""); }
    private static Pattern directive(String key) { return Pattern.compile("(?im)^\\h*#\\h*lab_" + key + "\\h*=\\h*(.+)$"); }
    private static String directive(Pattern pattern, String text, String fallback) {
        var match = pattern.matcher(text);
        return match.find() ? match.group(1).strip() : fallback;
    }
    private static String fileId(String label, String prefix) {
        String stem = label.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        if (stem.isEmpty()) stem = prefix;
        if (stem.length() > 45) stem = stem.substring(0, 45);
        return stem + "-" + id().substring(0, 8);
    }

    private static final Pattern COPY_NAME=Pattern.compile("[\\p{L}0-9_+][\\p{L}0-9_+.' -]{0,79}");
    private static final Pattern COPY=Pattern.compile("(?i)copy\\h*=\\h*([^#]*)(?:#.*)?");
    private static final Pattern OVERRIDE=Pattern.compile("(?i)(talents|class_talents|spec_talents|hero_talents|omnium_talents|head|neck|shoulder|shoulders|back|chest|shirt|tabard|wrist|wrists|hands|waist|legs|feet|finger[12]|trinket[12]|main_hand|off_hand|ranged|items|set_bonus|temporary_enchant|enchant\\.[a-z_]+|gear_[a-z_]+|race|food|flask|potion|augmentation)\\h*\\+?=.*");
    private static String unquote(String name) {
        return name.strip().replaceFirst("^\"(.*)\"$", "$1").strip();
    }
    private static List<String> copies(String text,String base){
        List<String> names=new ArrayList<>();
        Set<String> seen=new TreeSet<>(String.CASE_INSENSITIVE_ORDER);
        seen.add(base);
        boolean declared=false,hasSpec=false;
        int n=0;
        for(String raw:text.lines().toList()){
            n++;
            String line=raw.strip();
            if(line.isEmpty()||line.startsWith("#"))continue;
            var header=COPY.matcher(line);
            if(header.matches()){
                if(!declared||!hasSpec)throw new IllegalArgumentException("Line "+n+": put copy= after the character and spec.");
                String[] parts=header.group(1).split(",",-1);
                String name=unquote(parts[0]);
                if(parts.length>2||!COPY_NAME.matcher(name).matches())
                    throw new IllegalArgumentException("Line "+n+": expected copy=Name or copy=Name,Parent.");
                if(parts.length==2&&!seen.contains(unquote(parts[1])))
                    throw new IllegalArgumentException("Line "+n+": unknown copy parent "+parts[1]+". Use the actor name or an earlier copy.");
                if(!seen.add(name))throw new IllegalArgumentException("Line "+n+": duplicate copy name "+name);
                names.add(name);
            }else if(!names.isEmpty()){
                if(!OVERRIDE.matcher(line).matches())
                    throw new IllegalArgumentException("Line "+n+": unsupported copy override: "+line.split("=",2)[0]);
            }else{
                if(ACTOR.matcher(line).matches())declared=true;
                if(SPEC.matcher(line).matches())hasSpec=true;
            }
        }
        return List.copyOf(names);
    }

    static Character character(String id, String label, String raw) {
        String text = LAB_NAME.matcher(raw.strip().replaceFirst("^\uFEFF", "")).replaceAll("").strip();
        var actor = ACTOR.matcher(text);
        var spec = SPEC.matcher(text);
        if (!actor.find() || !spec.find())
            throw new IllegalArgumentException("Paste a full /simc export with one character and its spec= line.");
        String name = actor.group(2).strip().replaceFirst("^\"(.*)\"$", "$1");
        String classSpec = (actor.group(1) + "/" + spec.group(1)).toLowerCase(Locale.ROOT);
        if (actor.find()) throw new IllegalArgumentException("Import one character at a time.");
        String display = name(label.isBlank() ? name : label);
        return new Character(id == null ? fileId(display, "character") : id, display, text, classSpec, copies(text,name));
    }
    static Build build(String id, String label, String spec, String raw) {
        String talents = raw.strip().replaceFirst("(?i)^talents\\h*=\\h*", "");
        if (!TALENTS.matcher(talents).matches())
            throw new IllegalArgumentException("Paste a single WoW talent import string.");
        if (spec == null || !spec.matches("[a-z_]+/[a-z_]+")) throw new IllegalArgumentException("Choose a class and specialization.");
        String display = name(label);
        return new Build(id == null ? fileId(display, "build") : id, display, spec, talents);
    }
    static Experiment experiment(String id, String label, List<Trial> trials, boolean comparisons) {
        if (trials.isEmpty()) throw new IllegalArgumentException("Select at least one profile and scenario in the table.");
        if (new HashSet<>(trials).size() != trials.size()) throw new IllegalArgumentException("Duplicate experiment selections.");
        return new Experiment(id == null ? id() : id, name(label), List.copyOf(trials), comparisons);
    }
    private static String name(String value) {
        String name = value.strip();
        if (name.isEmpty() || name.length() > 80 || name.chars().anyMatch(java.lang.Character::isISOControl))
            throw new IllegalArgumentException("Enter a name of 1–80 characters.");
        return name;
    }

    static ExperimentLibrary load(Path root) throws IOException {
        var library = new ExperimentLibrary();
        library.readFiles(root, CHARACTERS, (id, text) -> {
            var item = character(id, directive(LAB_NAME, text, ""), text);
            library.characters.put(id, item);
        });
        library.readFiles(root, BUILDS, (id, text) -> {
            var item = build(id, directive(LAB_NAME, text, id), directive(LAB_SPEC, text, ""),
                text.lines().map(String::strip).filter(line -> !line.isEmpty() && !line.startsWith("#")).collect(java.util.stream.Collectors.joining("\n")));
            library.builds.put(id, item);
        });
        Path file = path(root, FILE);
        if (Files.notExists(file)) return library;
        Properties data = new Properties();
        try (var in = Files.newInputStream(file)) { data.loadFromXML(in); }
        boolean migrate = false;
        try {
            for (String key : data.stringPropertyNames().stream().filter(k -> k.endsWith(".name"))
                    .sorted(Comparator.comparing(data::getProperty, String.CASE_INSENSITIVE_ORDER)).toList()) {
                String[] parts = key.split("\\.");
                if (parts.length != 3 || !ID.matcher(parts[1]).matches())
                    throw new IllegalArgumentException("Invalid saved record.");
                String id = parts[1], prefix = parts[0] + "." + id + ".", label = data.getProperty(key);
                switch (parts[0]) {
                    case "character" -> {
                        var item = character(id, label, required(data, prefix + "export"));
                        if (!library.characters.containsKey(id)) library.writeCharacter(root, item, false);
                        migrate = true;
                    }
                    case "build" -> {
                        var item = build(id, label, required(data, prefix + "spec"), required(data, prefix + "talents"));
                        if (!library.builds.containsKey(id)) library.writeBuild(root, item, false);
                        migrate = true;
                    }
                    case "experiment" -> library.experiments.put(id, experiment(id, label,
                        trials(data, prefix),
                        Boolean.parseBoolean(required(data, prefix + "comparisons"))));
                    default -> throw new IllegalArgumentException("Unknown saved record.");
                }
            }
        } catch (IllegalArgumentException ex) {
            throw new IOException("Unable to read the experiment library. " + ex.getMessage(), ex);
        }
        if (migrate) {
            Path backup = path(root, "SimCTools/experiments-v1.5.local.xml");
            if (Files.notExists(backup)) Files.copy(file, backup);
            library.save(root);
        }
        return library;
    }
    private static List<Trial> trials(Properties data, String prefix) {
        String matrix = data.getProperty(prefix + "matrix");
        if (matrix != null) return Arrays.stream(matrix.split(",")).map(Trial::parse).toList();
        return Arrays.stream(required(data, prefix + "scenarios").split(",")).flatMap(scenario ->
            Arrays.stream(required(data, prefix + "profiles").split(",")).map(profile -> Trial.parse(scenario + "=" + profile))).toList();
    }
    private interface LoadFile { void accept(String id, String text); }
    private void readFiles(Path root, String folder, LoadFile read) throws IOException {
        Path directory = root.resolve(folder);
        if (Files.notExists(directory)) return;
        try (var entries = Files.walk(path(root, folder),folder.equals(CHARACTERS)?Integer.MAX_VALUE:1)) {
            for (Path file : entries.sorted().toList()) {
                if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) continue;
                String filename = directory.relativize(file).toString().replace('\\','/');
                if (!filename.toLowerCase(Locale.ROOT).endsWith(".simc")) continue;
                String id = filename.substring(0, filename.length() - 5);
                try {
                    if (!(folder.equals(CHARACTERS)?CHARACTER:STEM).matcher(id).matches()) throw new IllegalArgumentException("Invalid folder or .simc filename.");
                    read.accept(id, Files.readString(path(root, folder + "/" + filename)));
                } catch (IOException | IllegalArgumentException ex) {
                    problems.add(folder + "/" + filename + ": " + ex.getMessage());
                }
            }
        }
    }
    private static String required(Properties data, String key) {
        String value = data.getProperty(key);
        if (value == null || value.isBlank()) throw new IllegalArgumentException("Missing " + key + ".");
        return value;
    }
    private static Path path(Path root, String relative) throws IOException {
        Path file = root.resolve(relative);
        Path directory = file.getParent();
        if (Files.isSymbolicLink(directory) || Files.isSymbolicLink(file)
                || !directory.toRealPath().equals(root.toRealPath().resolve(Path.of(relative).getParent())))
            throw new IOException("Linked project path: " + relative);
        return file;
    }
    void writeCharacter(Path root, Character character, boolean replace) throws IOException {
        writeProfile(root, CHARACTERS, character.id, "# lab_name=" + character.name + "\n" + character.export + "\n", replace);
        characters.put(character.id, character);
    }
    void writeBuild(Path root, Build build, boolean replace) throws IOException {
        writeProfile(root, BUILDS, build.id, "# lab_name=" + build.name + "\n# lab_spec=" + build.spec + "\ntalents=" + build.talents + "\n", replace);
        builds.put(build.id, build);
    }
    private static void writeProfile(Path root, String folder, String id, String text, boolean replace) throws IOException {
        if (!(folder.equals(CHARACTERS)?CHARACTER:STEM).matcher(id).matches()) throw new IOException("Invalid .simc filename.");
        Files.createDirectories(path(root, folder));
        Path file = path(root, folder + "/" + id + ".simc");
        if (!replace) {
            Files.writeString(file, text, StandardOpenOption.CREATE_NEW);
            return;
        }
        Path temp = Files.createTempFile(file.getParent(), "profile-", ".tmp");
        try {
            Files.writeString(temp, text);
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
    void save(Path root) throws IOException {
        Path file = path(root, FILE);
        Properties data = new Properties();
        experiments.values().forEach(experiment -> {
            String prefix = "experiment." + experiment.id + ".";
            data.setProperty(prefix + "name", experiment.name);
            data.setProperty(prefix + "matrix", String.join(",", experiment.trials.stream().map(Trial::key).toList()));
            data.setProperty(prefix + "comparisons", Boolean.toString(experiment.comparisons));
        });
        Path temp = Files.createTempFile(file.getParent(), "experiments-", ".tmp");
        try {
            try (var out = Files.newOutputStream(temp)) { data.storeToXML(out, null); }
            Files.move(temp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temp);
        }
    }
}
