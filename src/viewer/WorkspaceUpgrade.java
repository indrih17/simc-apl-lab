package lab.simc;

import java.io.IOException;
import java.nio.file.*;
import java.util.regex.*;
import static java.nio.file.StandardCopyOption.*;
import static java.nio.file.StandardOpenOption.CREATE_NEW;

// Upgrade only the standard template. Custom input paths remain under user control.
final class WorkspaceUpgrade {
    private static final Pattern ENTRY = Pattern.compile("(?i)^(\\h*#?\\h*)etc(?=\\h*,?\\h*(?:#.*)?$)");
    private static final Pattern LINES = Pattern.compile("[^\\r\\n]+|\\r\\n|\\r|\\n");

    static String convert(String input) throws IOException {
        boolean array = false, viewer = false, scenarios = false;
        StringBuilder out = new StringBuilder();
        var lines = LINES.matcher(input);
        while (lines.find()) {
            String line = lines.group();
            String key = line.replace("\uFEFF", "").strip();
            if (array) {
                if (key.matches("\\]\\s*(#.*)?")) array = false;
                else line = ENTRY.matcher(line).replaceFirst("$1etc.");
            } else if (key.matches("(?i)scenarios\\s*=.*")) {
                if (scenarios) throw new IOException("Duplicate scenarios setting.");
                scenarios = true;
                array = key.matches("(?i)scenarios\\s*=\\s*\\[");
                if (!array) {
                    int split = line.indexOf('=') + 1;
                    line = line.substring(0, split) + line.substring(split)
                        .replaceAll("(?i)(^|,)(\\h*)etc(?=\\h*(?:,|$))", "$1$2etc.");
                }
            } else if (key.matches("(?i)report_viewer\\s*=.*")) viewer = true;
            out.append(line);
        }
        if (array || !scenarios) throw new IOException("Check the scenarios setting before upgrading.");
        if (!viewer) {
            String eol = input.contains("\r\n") ? "\r\n" : "\n";
            if (!input.endsWith("\n")) out.append(eol);
            out.append("report_viewer=idea").append(eol);
        }
        return out.toString();
    }

    private static String read(Path root, Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) ||
            !file.toRealPath().equals(root.toRealPath().resolve(root.relativize(file))) ||
            Files.size(file) > 1024 * 1024) throw new IOException("Cannot safely upgrade " + file);
        return Files.readString(file);
    }

    record Plan(Path root, Path marker, Path settings, String version, String before, String after) {
        Path apply() throws IOException {
            if (!equals(inspect(root))) throw new IOException("Project changed. Retry the upgrade.");
            Path backups = root.resolve("reports");
            Files.createDirectories(backups);
            if (!backups.toRealPath().equals(root.toRealPath().resolve("reports")))
                throw new IOException("Linked reports directory.");
            Path saved = Files.createTempDirectory(backups, "backup-schema-1-");
            Files.writeString(saved.resolve("settings.txt"), before, CREATE_NEW);
            Files.writeString(saved.resolve("apl-lab.marker"), version, CREATE_NEW);
            if (!before.equals(after)) replace(root, settings, before, after);
            // The marker is committed last. An interrupted upgrade is safe to repeat.
            replace(root, marker, version, version.replace("1", "2"));
            return saved;
        }
    }

    private static void replace(Path root, Path file, String old, String next) throws IOException {
        Path temp = Files.createTempFile(file.getParent(), ".lab-", ".tmp");
        try {
            Files.writeString(temp, next);
            if (!read(root, file).equals(old)) throw new IOException("File changed during upgrade. Retry.");
            Files.move(temp, file, ATOMIC_MOVE, REPLACE_EXISTING);
        } finally { Files.deleteIfExists(temp); }
    }

    static Plan inspect(Path root) throws IOException {
        Path tools = root.resolve("SimCTools");
        Path marker = tools.resolve("apl-lab.marker");
        String version = read(root, marker);
        if (version.strip().equals("2")) return null;
        if (!version.strip().equals("1")) throw new IOException("Unknown workspace format. Check for plugin updates.");
        if (Files.exists(tools.resolve("config.local.ini"), LinkOption.NOFOLLOW_LINKS)) return null;
        String config = read(root, tools.resolve("config.ini"));
        if (!Pattern.compile("(?im)^\\h*settings\\h*=\\h*Suite/settings\\.txt\\h*$").matcher(config).find()) return null;
        Path settings = root.resolve("Suite/settings.txt");
        String before = read(root, settings);
        return new Plan(root, marker, settings, version, before, convert(before));
    }
}
