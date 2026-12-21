package lab.simc;

import java.io.*;
import java.nio.file.*;
import java.security.*;
import java.util.*;
import static java.nio.file.StandardOpenOption.CREATE_NEW;

final class LabFiles {
    static Path engine(Path project, String override, String global) throws IOException {
        String value = override.isBlank() ? global : override;
        Path file = value.isBlank() ? project.resolve("SimCTools/simc.exe") : Path.of(value);
        if (!valid(file)) throw new IOException("Select a SimulationCraft executable in Tools > SimulationCraft Engine. Missing: " + file);
        return file;
    }

    static Path engineForRun(Path project, String override, String global,
                             java.util.function.Supplier<Path> prompt) throws IOException {
        try {
            return engine(project, override, global);
        } catch (IOException | InvalidPathException missing) {
            Path chosen = prompt.get();
            if (chosen != null && !valid(chosen)) throw new IOException("SimulationCraft is no longer available at " + chosen);
            return chosen;
        }
    }

    static boolean valid(Path path) {
        return path.isAbsolute() && path.toString().toLowerCase(Locale.ROOT).endsWith(".exe") && Files.isRegularFile(path);
    }

    // Only suggest external binaries. Never run one from PATH without user confirmation.
    static String suggest() {
        List<String> candidates = new ArrayList<>();
        candidates.add(System.getenv("SIMC_EXE"));
        for (String dir : System.getenv().getOrDefault("PATH", "").split(";")) {
            if (!dir.isBlank()) candidates.add(dir + "\\simc.exe");
        }
        for (String key : List.of("ProgramFiles", "ProgramFiles(x86)", "LOCALAPPDATA")) {
            String dir = System.getenv(key);
            if (dir != null) candidates.add(dir + "\\SimulationCraft\\simc.exe");
        }
        for (String candidate : candidates) {
            if (candidate == null) continue;
            try { if (valid(Path.of(candidate))) return candidate; }
            catch (InvalidPathException ignored) {}
        }
        return "";
    }

    private static byte[] resource(String name) throws IOException {
        try (InputStream stream = LabFiles.class.getResourceAsStream("/lab/assets/" + name)) {
            if (stream == null) throw new IOException("Missing plugin resource: " + name);
            return stream.readAllBytes();
        }
    }

    static synchronized Path runner(Path system) throws IOException {
        byte[] binary = resource("SuiteRun.exe");
        String hash;
        try { hash = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(binary)); }
        catch (NoSuchAlgorithmException e) { throw new AssertionError(e); }
        Path dir = Files.createDirectories(system.resolve("simc-apl-lab").resolve(hash));
        Path file = dir.resolve("SuiteRun.exe");
        if (!Files.exists(file)) {
            Path tmp = Files.createTempFile(dir, "runner", ".tmp");
            try {
                Files.write(tmp, binary);
                try { Files.move(tmp, file); } catch (FileAlreadyExistsException ignored) {}
            } finally { Files.deleteIfExists(tmp); }
        }
        if (Files.size(file) != binary.length || !Arrays.equals(binary, Files.readAllBytes(file)))
            throw new IOException("Unexpected cached runner. Remove " + file + " and retry.");
        return file;
    }

    static void create(Path root, String apl) throws IOException {
        Map<Path, byte[]> files = new LinkedHashMap<>();
        for (String name : new String(resource("template.txt"), java.nio.charset.StandardCharsets.UTF_8).lines().toList()) {
            Path target = root.resolve(name).normalize();
            if (!target.startsWith(root) || Files.exists(target, LinkOption.NOFOLLOW_LINKS))
                throw new IOException("Choose a new project folder. Cannot create " + target);
            for (Path dir = target.getParent(); !dir.equals(root); dir = dir.getParent())
                if (Files.isSymbolicLink(dir) || (Files.exists(dir) && !dir.toRealPath().startsWith(root.toRealPath())))
                    throw new IOException("Linked project directory: " + dir);
            files.put(target, name.equals("Suite/apl.simc") && !apl.isBlank()
                ? Files.readAllBytes(Path.of(apl)) : resource("template/" + (name.equals(".gitignore") ? "guardian-ignore.txt" : name)));
        }
        List<Path> created = new ArrayList<>();
        try {
            for (var entry : files.entrySet()) {
                Files.createDirectories(entry.getKey().getParent());
                try (OutputStream out = Files.newOutputStream(entry.getKey(), CREATE_NEW)) {
                    created.add(entry.getKey());
                    out.write(entry.getValue());
                }
            }
        } catch (IOException failure) {
            for (Path file : created) try { Files.deleteIfExists(file); } catch (IOException e) { failure.addSuppressed(e); }
            throw failure;
        }
    }
}
