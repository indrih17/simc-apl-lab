package lab.simc;

import com.intellij.icons.AllIcons;
import com.intellij.ide.util.projectWizard.WizardContext;
import com.intellij.ide.wizard.*;
import com.intellij.openapi.application.*;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.module.EmptyModuleType;
import com.intellij.openapi.module.ModuleManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ModuleRootModificationUtil;
import com.intellij.openapi.ui.*;
import com.intellij.openapi.vfs.*;
import com.intellij.ui.dsl.builder.Panel;
import kotlin.Unit;
import javax.swing.*;
import java.io.IOException;
import java.nio.file.*;

public final class LabWizard implements GeneratorNewProjectWizard {
    @Override public String getId() { return "SimcAplLab"; }
    @Override public String getName() { return "SimC APL Lab"; }
    @Override public Icon getIcon() { return AllIcons.Actions.Execute; }
    @Override public String getDescription() { return "Edit and compare SimulationCraft action lists on Windows."; }
    @Override public boolean isEnabled() { return com.intellij.openapi.util.SystemInfo.isWindows; }
    @Override public NewProjectWizardStep createStep(WizardContext context) {
        return new NewProjectWizardChainStep<>(new RootNewProjectWizardStep(context))
            .nextStep(NewProjectWizardBaseStep::new).nextStep(GitNewProjectWizardStep::new).nextStep(Step::new);
    }

    private static final class Step extends AbstractNewProjectWizardStep {
        private final String global = EngineSettings.global();
        private final TextFieldWithBrowseButton engine = EngineSettings.field(null, "exe",
            global.isBlank() ? LabFiles.suggest() : global);
        private final JCheckBox shared = new JCheckBox("Use as default for all projects", global.isBlank());
        private final TextFieldWithBrowseButton apl = EngineSettings.field(null, "simc", "");

        Step(GitNewProjectWizardStep parent) { super(parent); }

        @Override public void setupUI(Panel panel) {
            panel.row("SimulationCraft CLI", row -> {
                row.cell(engine).errorOnApply("Select an existing .exe or leave blank for later.",
                    f -> !EngineSettings.valid(f.getText().trim()));
                return Unit.INSTANCE;
            });
            panel.row("", row -> { row.cell(shared); row.cell(EngineSettings.downloadLink()); return Unit.INSTANCE; });
            panel.row("Import APL (optional)", row -> {
                row.cell(apl).errorOnApply("Select an existing .simc action list.", f -> {
                    String path = f.getText().trim();
                    try { return !path.isBlank() && (!path.endsWith(".simc") || !Files.isRegularFile(Path.of(path))); }
                    catch (InvalidPathException e) { return true; }
                });
                return Unit.INSTANCE;
            });
            panel.row("", row -> {
                row.cell(new JLabel("Starts with Guardian Druid profiles. Import actions only, without gear or character data."));
                return Unit.INSTANCE;
            });
        }

        @Override public void setupProject(Project project) {
            if (!getContext().isCreatingNewProject()) {
                Messages.showErrorDialog("Use File > New > Project to create a separate APL Lab.", "SimC APL Lab");
                return;
            }
            Path root = NewProjectWizardBaseData.getBaseData(this).getProjectPath().toAbsolutePath().normalize();
            try {
                LabFiles.create(root, apl.getText().trim());
                String selected = engine.getText().trim();
                if (!selected.isEmpty() && (shared.isSelected() || !selected.equals(global)))
                    EngineSettings.save(project, selected, shared.isSelected());
                VirtualFile dir = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(root);
                if (dir == null) throw new IOException("Cannot locate " + root);
                dir.refresh(false, true);
                WriteAction.run(() -> {
                    var module = ModuleManager.getInstance(project).newModule(
                        root.resolve(".idea/SimcAplLab.iml"), EmptyModuleType.getInstance().getId());
                    ModuleRootModificationUtil.addContentRoot(module, dir);
                });
                LabRun.install(project);
                ApplicationManager.getApplication().invokeLater(() -> {
                    if (project.isDisposed()) return;
                    VirtualFile file = dir.findFileByRelativePath("Suite/apl.simc");
                    if (file != null) FileEditorManager.getInstance(project).openFile(file, true);
                }, project.getDisposed());
            } catch (IOException e) {
                Messages.showErrorDialog(e.getMessage(), "Cannot Create SimC APL Lab");
            }
        }
    }
}
