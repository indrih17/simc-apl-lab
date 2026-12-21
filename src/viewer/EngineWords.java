package lab.simc;

import com.intellij.execution.process.ProcessAdapter;
import com.intellij.execution.process.ProcessEvent;
import com.intellij.execution.process.ProcessHandler;
import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import java.io.IOException;
import java.lang.ProcessBuilder.Redirect;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.SortedSet;
import java.util.TreeSet;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class EngineWords {
    private static final String DATA = "lab.simc.completion.v2";
    private static final Key CACHE = Key.create("lab.simc.completion.v2");
    private static final Pattern CLASS = Pattern.compile("(?m)^\\s*(death_?knight|demon_?hunter|druid|evoker|hunter|mage|monk|paladin|priest|rogue|shaman|warlock|warrior)=");
    private static final Pattern SPEC = Pattern.compile("(?m)^\\s*spec=(\\w+)");
    private static final Pattern FIELD = Pattern.compile("(?m)^(Name|Spec) +: (.+)$");

    static void include(Project project, AplWords words) {
        AplWords cached = (AplWords)project.getUserData(CACHE);
        if (cached == null) {
            cached = new AplWords();
            cached.add(PropertiesComponent.getInstance(project).getValue("lab.simc.completion.v2", ""), false);
            project.putUserData(CACHE, cached);
        }

        words.merge(cached);
    }

    static String talents(String dump, String spec) {
        StringBuilder result = new StringBuilder();
        Pattern pattern = Pattern.compile("\\b" + Pattern.quote(spec.replace('_', ' ')) + "\\b");

        for(String block : dump.split("(?m)(?=^Name +:)")) {
            Matcher field = FIELD.matcher(block);
            if (field.find() && field.group(1).equals("Name")) {
                String talent = field.group(2).strip().toLowerCase(Locale.ROOT).replace(' ', '_').replaceAll("[^a-z0-9_]", "");
                if ((!field.find() || pattern.matcher(field.group(2).toLowerCase(Locale.ROOT).replace('_', ' ')).find()) && !talent.isEmpty() && !talent.equals("0")) {
                    Matcher spell = Pattern.compile("(?m)^Spell +: (\\d+)").matcher(block);
                    Matcher rank = Pattern.compile("(?m)^Max Rank +: (\\d+)").matcher(block);
                    result.append("@talent " + talent + " " + (spell.find() ? spell.group(1) : "0") + " · max rank " + (rank.find() ? rank.group(1) : "?") + "\n");
                }
            }
        }

        return result.toString();
    }

    static String profile(String text) {
        Matcher player = CLASS.matcher(text);
        Matcher spec = SPEC.matcher(text);
        if (player.find() && spec.find()) {
            String className = player.group(1).replace("deathknight", "death_knight").replace("demonhunter", "demon_hunter");
            return className + ":" + spec.group(1);
        } else {
            return null;
        }
    }

    static SortedSet profiles(Path root) throws IOException {
        TreeSet result = new TreeSet();
        DirectoryStream<Path> files = Files.newDirectoryStream(root.resolve("Suite/characters"), "*.simc");

        try {
            for(Path file : files) {
                if (Files.isRegularFile(file, new LinkOption[0]) && Files.size(file) <= 524288L) {
                    String text = Files.readString(file);
                    String profile = profile(text);
                    if (profile != null) {
                        result.add(profile);
                    }
                }
            }
        } catch (Throwable var8) {
            if (files != null) {
                try {
                    files.close();
                } catch (Throwable var7) {
                    var8.addSuppressed(var7);
                }
            }

            throw var8;
        }

        if (files != null) {
            files.close();
        }

        return result;
    }

    private static void run(Path directory, Path engine, String... args) throws IOException, InterruptedException {
        ArrayList command = new ArrayList(List.of(engine.toAbsolutePath().toString()));
        Collections.addAll(command, args);
        Process process = (new ProcessBuilder(command)).directory(directory.toFile()).redirectOutput(directory.resolve("query").toFile()).redirectError(Redirect.DISCARD).start();

        try {
            if (!process.waitFor(10L, TimeUnit.SECONDS) || process.exitValue() != 0) {
                throw new IOException("SimC lookup failed");
            }
        } finally {
            if (process.isAlive()) {
                process.destroyForcibly();
            }

        }

    }

    static void logFailure(IOException error) {
        Logger.getInstance(EngineWords.class).debug(error);
    }

    static String probe(Path engine, Set<String> profiles) throws IOException, InterruptedException {
        StringBuilder result = new StringBuilder();
        Path directory = Files.createTempDirectory("simc-words-");
        Path apl = directory.resolve("apl.simc");
        Path query = directory.resolve("query");

        String output;
        try {
            for(String profile : profiles) {
                String[] parts = profile.split(":");
                String player = parts[0].replace("_", "");
                result.append("@profile " + parts[0] + " " + parts[1] + "\n");
                String var10 = "";

                try {
                    run(directory, engine, "spell_query=talent.class=" + player);
                    var10 = talents(Files.readString(query), parts[1]);
                    result.append(var10);
                    run(directory, engine, "spell_query=spell.class=" + player);
                    result.append(Catalog.describe(parts[0], parts[1], Files.readString(query)));
                } catch (IOException var22) {
                    logFailure(var22);
                }

                try {
                    ArrayList args = new ArrayList(List.of(player + "=Completion", "spec=" + parts[1], "save_actions=apl.simc", "iterations=1", "threads=1", "max_time=1"));
                    if (Set.of("deathknight", "demonhunter", "rogue", "warrior", "monk", "shaman", "paladin", "hunter").contains(player)) {
                        if (player.equals("hunter") && !parts[1].equals("survival")) {
                            args.add("main_hand=probe,weapon=bow_2.8speed_10dps");
                        } else {
                            args.add("main_hand=probe,weapon=dagger_1.8speed_10dps");
                            args.add("off_hand=probe,weapon=dagger_1.8speed_10dps");
                        }
                    }

                    if (profile.equals("druid:balance")) {
                        args.add("class_talents=sunfire:1");
                    }

                    run(directory, engine, (String[])args.toArray((var0x) -> new String[var0x]));
                    result.append(Files.readString(apl)).append('\n');
                } catch (IOException var23) {
                    logFailure(var23);
                } finally {
                    Files.deleteIfExists(apl);
                }
            }

            output = result.toString();
        } finally {
            Files.deleteIfExists(apl);
            Files.deleteIfExists(query);
            Files.deleteIfExists(directory);
        }

        return output;
    }

    static void afterRun(ProcessHandler handler, final Project project, final Path root, final Path engine) {
        handler.addProcessListener(new ProcessAdapter() {
            public void processTerminated(ProcessEvent event) {
                if (event.getExitCode() == 0 && !project.isDisposed()) {
                    ApplicationManager.getApplication().executeOnPooledThread(() -> {
                        try {
                            SortedSet profiles = EngineWords.profiles(root);
                            String enginePath = String.valueOf(engine);
                            String key = enginePath + "@" + String.valueOf(Files.getLastModifiedTime(engine)) + String.valueOf(profiles);
                            if (project.isDisposed() || key.equals(PropertiesComponent.getInstance(project).getValue("lab.simc.completion.v2.key"))) {
                                return;
                            }

                            String text = EngineWords.probe(engine, profiles);
                            if (project.isDisposed()) {
                                return;
                            }

                            PropertiesComponent properties = PropertiesComponent.getInstance(project);
                            properties.setValue("lab.simc.completion.v2", text);
                            properties.setValue("lab.simc.completion.v2.key", key);
                            project.putUserData(EngineWords.CACHE, (Object)null);
                        } catch (InterruptedException interrupted) {
                            Thread.currentThread().interrupt();
                        } catch (IOException failure) {
                            Logger.getInstance(EngineWords.class).debug(failure);
                        }

                    });
                }
            }
        });
    }
}
