package lab.simc;

import java.nio.file.*;
import java.io.IOException;

public class UpgradeTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory("APL upgrades ");
        LabFiles.create(root, "");
        Path marker = root.resolve("SimCTools/apl-lab.marker");
        Path settings = root.resolve("Suite/settings.txt");
        Path apl = root.resolve("Suite/apl.simc");
        assert WorkspaceUpgrade.inspect(root) == null;
        Files.writeString(marker, "1\r\n");
        String legacy = "\uFEFF# etc, keep\r\nscenarios=[\r\n    raid,\r\n # etc, # keep\r\n]\r\nthreads=6";
        Files.writeString(settings, legacy);
        Files.writeString(apl, "actions=custom");
        var plan = WorkspaceUpgrade.inspect(root);
        assert plan.after().equals(legacy.replace("etc, #", "etc., #") + "\r\nreport_viewer=idea\r\n");
        Files.writeString(settings, legacy+"0");
        try { plan.apply(); throw new AssertionError("Stale plan applied"); } catch (IOException expected) {}
        assert Files.readString(settings).equals(legacy+"0");
        Files.writeString(settings, legacy);
        Path backup = WorkspaceUpgrade.inspect(root).apply();
        assert Files.readString(backup.resolve("settings.txt")).equals(legacy);
        assert Files.readString(backup.resolve("apl-lab.marker")).equals("1\r\n");
        assert Files.readString(settings).equals(plan.after());
        assert Files.readString(apl).equals("actions=custom");
        assert WorkspaceUpgrade.inspect(root) == null;
        String flat = "scenarios=raid, etc,M+\nreport_viewer=browser\n";
        assert WorkspaceUpgrade.convert(flat).equals(flat.replace("etc,", "etc.,"));
        String active = "scenarios=[\n etc, # auto\n]\nreport_viewer=none\n";
        assert WorkspaceUpgrade.convert(active).equals(active.replace("etc,", "etc.,"));
        assert WorkspaceUpgrade.convert(plan.after()).equals(plan.after());
        Files.writeString(marker, "1");
        Files.writeString(root.resolve("SimCTools/config.local.ini"), "private");
        assert WorkspaceUpgrade.inspect(root) == null;
        Files.writeString(marker, "99");
        try { WorkspaceUpgrade.inspect(root); throw new AssertionError("Unknown schema accepted"); } catch (IOException expected) {}
        System.out.println("Workspace upgrade, backup, stale edit, idempotency and custom path checks passed");
    }
}
