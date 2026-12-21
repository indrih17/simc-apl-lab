package lab.simc;

import java.nio.file.*;
import java.io.IOException;

public class LabFilesTest {
    interface Operation { void run() throws IOException; }
    static void rejects(Operation op) throws IOException {
        try { op.run(); throw new AssertionError("Expected failure"); }
        catch (IOException expected) {}
    }
    public static void main(String[] args) throws Exception {
        Path dir = Path.of(args[0]);
        Path project = dir.resolve("New Lab");
        LabFiles.create(project, "");
        assert Files.mismatch(Path.of("examples/Guardian/.gitignore"), project.resolve(".gitignore")) == -1;
        assert !Files.exists(project.resolve("Suite/settings.txt"));
        assert Files.readString(project.resolve("Suite/scenarios/raid.simc")).contains("5:120");
        assert Files.readString(project.resolve("Suite/scenarios/raid.simc")).contains("$(lab_targets)=1,2,3,4,5");
        for(String route:java.util.List.of("murder_row","murder_row_24","kings_rest")){
            var path=Path.of("Suite/scenarios/"+route+".simc");
            assert Files.mismatch(Path.of("examples/Guardian").resolve(path),project.resolve(path))==-1;
            assert Files.readString(project.resolve(path)).contains("raid_events+=/adds");
        }
        assert !Files.exists(project.resolve("SimCTools/simc.exe"));
        Path local = Files.createFile(project.resolve("SimCTools/simc.exe"));
        Path global = Files.createFile(dir.resolve("global.exe"));
        Path override = Files.createFile(dir.resolve("my build.exe"));
        assert LabFiles.engine(project, "", "").equals(local);
        assert LabFiles.engine(project, "", global.toString()).equals(global);
        assert LabFiles.engine(project, override.toString(), global.toString()).equals(override);
        Files.delete(override);
        rejects(() -> LabFiles.engine(project, override.toString(), global.toString()));
        var prompts = new java.util.concurrent.atomic.AtomicInteger();
        java.util.function.Supplier<Path> pick = () -> { prompts.incrementAndGet(); return global; };
        assert LabFiles.engineForRun(project, "", "", pick).equals(local);
        assert LabFiles.engineForRun(project, "", global.toString(), pick).equals(global);
        assert prompts.get() == 0;
        assert LabFiles.engineForRun(project, override.toString(), "", pick).equals(global);
        assert prompts.get() == 1;
        assert LabFiles.engineForRun(project, "", override.toString(), () -> null) == null;
        rejects(() -> LabFiles.engineForRun(project, override.toString(), "", () -> override));
        Files.delete(local);
        assert LabFiles.engineForRun(project, "", "", pick).equals(global);
        assert prompts.get() == 2;
        System.out.println("Missing engine, selection, cancellation and no-prompt checks passed");
        Path apl = project.resolve("Suite/apl.simc");
        Files.writeString(apl, "actions=auto_attack");
        rejects(() -> LabFiles.create(project, ""));
        assert Files.readString(apl).equals("actions=auto_attack");
        LabFiles.create(dir.resolve("Imported"), apl.toString());
        assert Files.mismatch(apl, dir.resolve("Imported/Suite/apl.simc")) == -1;
        Path runner = LabFiles.runner(dir);
        assert Files.mismatch(runner, Path.of("SimCTools/SuiteRun.exe")) == -1;
        assert LabFiles.runner(dir).equals(runner);
        Files.writeString(runner, "invalid");
        rejects(() -> LabFiles.runner(dir));
        System.out.println("Template, import, engine selection and runner checks passed");
    }
}
