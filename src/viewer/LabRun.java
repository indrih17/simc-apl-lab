package lab.simc;

import com.intellij.execution.*;
import com.intellij.execution.configurations.*;
import com.intellij.execution.process.*;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.icons.AllIcons;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.options.SettingsEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.NotNullLazyValue;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import javax.swing.*;
import org.jdom.Element;

public final class LabRun extends RunConfigurationBase<RunConfigurationOptions> {
    private boolean full;
    public static final class Type extends SimpleConfigurationType {
        public Type() {
            super("SimcAplLab", "SimC APL Lab", "Run a SimulationCraft suite",
                NotNullLazyValue.createValue(() -> AllIcons.Actions.Execute));
        }
        @Override public RunConfiguration createTemplateConfiguration(Project p) {
            return new LabRun(p, this);
        }
    }

    private LabRun(Project project, ConfigurationFactory factory) { super(project, factory, "SimC Quick"); }
    @Override public boolean excludeCompileBeforeLaunchOption() { return true; }
    @Override public void readExternal(Element element) throws com.intellij.openapi.util.InvalidDataException {
        super.readExternal(element);
        full = "full".equals(element.getAttributeValue("mode"));
    }
    @Override public void writeExternal(Element element) throws com.intellij.openapi.util.WriteExternalException {
        super.writeExternal(element);
        element.setAttribute("mode", full ? "full" : "quick");
    }

    static void install(Project project) {
        RunManager manager = RunManager.getInstance(project);
        Type type = ConfigurationTypeUtil.findConfigurationType(Type.class);
        for (boolean full : new boolean[]{true, false}) {
            String name = full ? "SimC Full" : "SimC Quick";
            var existing = manager.getAllSettings().stream().filter(s ->
                s.getConfiguration() instanceof LabRun lab && lab.full == full).findFirst();
            if (existing.isPresent()) {
                if (!full) manager.setSelectedConfiguration(existing.get());
                continue;
            }
            if (manager.findConfigurationByName(name) != null) name = "APL Lab " + (full ? "Full" : "Quick");
            if (manager.findConfigurationByName(name) != null) continue;
            RunnerAndConfigurationSettings item = manager.createConfiguration(name, type);
            ((LabRun)item.getConfiguration()).full = full;
            manager.addConfiguration(item);
            if (!full) manager.setSelectedConfiguration(item);
        }
    }

    @Override public SettingsEditor<LabRun> getConfigurationEditor() {
        return new SettingsEditor<>() {
            final JComboBox<String> mode = new JComboBox<>(new String[]{"Quick", "Full"});
            @Override protected void resetEditorFrom(LabRun c) { mode.setSelectedIndex(c.full ? 1 : 0); }
            @Override protected void applyEditorTo(LabRun c) { c.full = mode.getSelectedIndex() == 1; }
            @Override protected JComponent createEditor() {
                JPanel row = new JPanel(new java.awt.FlowLayout(java.awt.FlowLayout.LEFT));
                row.add(new JLabel("Simulation mode"));
                row.add(mode);
                JButton choose = new JButton("SimulationCraft Engine...");
                choose.addActionListener(e -> EngineSettings.show(getProject()));
                row.add(choose);
                return row;
            }
        };
    }

    private static void upgradeIfNeeded(Project project, Path root) throws IOException, RunCanceledByUserException {
        var plan = WorkspaceUpgrade.inspect(root);
        if (plan == null || plan.before().equals(plan.after())) return;
        var approved = new java.util.concurrent.atomic.AtomicBoolean();
        Runnable ask = () -> {
            if (project.isDisposed()) return;
            approved.set(com.intellij.openapi.ui.Messages.showOkCancelDialog(project,
                "Update legacy scenario entries and add report_viewer if missing?\n" +
                "A backup of settings.txt and the workspace marker will be saved under reports.\n" +
                "Your action lists, character profiles and scenarios will stay unchanged.",
                "Update APL Lab Settings", "Back Up and Update", "Cancel",
                com.intellij.openapi.ui.Messages.getQuestionIcon()) == com.intellij.openapi.ui.Messages.OK);
        };
        var app = com.intellij.openapi.application.ApplicationManager.getApplication();
        if (app.isDispatchThread()) ask.run();
        else app.invokeAndWait(ask, com.intellij.openapi.application.ModalityState.defaultModalityState());
        if (!approved.get() || project.isDisposed()) throw new RunCanceledByUserException();
        plan.apply();
        com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshNioFiles(
            java.util.List.of(plan.settings(), plan.marker()), true, false, null);
    }

    @Override public RunProfileState getState(Executor executor, ExecutionEnvironment environment) {
        Project project = getProject();
        String mode = full ? "full" : "quick";
        return new CommandLineState(environment) {
            @Override protected ProcessHandler startProcess() throws ExecutionException {
                if (!TrustedProjects.isProjectTrusted(project)) throw new ExecutionException("Trust this project before running simulations.");
                if (!Reports.ours(project)) throw new ExecutionException("Open a SimC APL Lab project.");
                try {
                    Path root = Path.of(project.getBasePath());
                    Path engine = EngineSettings.resolveForRun(project, mode);
                    upgradeIfNeeded(project, root);
                    Path runner = LabFiles.runner(Path.of(PathManager.getSystemPath()));
                    GeneralCommandLine cmd = new GeneralCommandLine(runner.toString(), mode,
                        "--project", root.toString(), "--simc", engine.toString())
                        .withWorkDirectory(root.toFile()).withCharset(StandardCharsets.UTF_8);
                    return new KillableColoredProcessHandler(cmd);
                } catch (IOException | InvalidPathException e) { throw new ExecutionException(e.getMessage(), e); }
            }
        };
    }
}
