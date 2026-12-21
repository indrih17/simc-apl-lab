package lab.simc;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.fileChooser.FileChooserDescriptorFactory;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.*;
import com.intellij.ui.components.JBLabel;
import com.intellij.util.ui.FormBuilder;
import javax.swing.*;
import java.nio.file.*;
import java.io.IOException;

public final class EngineSettings extends AnAction {
    private static final String DEFAULT = "lab.simc.engine.default";
    private static String key(Project project) { return "lab.simc.engine.project." + project.getLocationHash(); }
    private static PropertiesComponent store() { return PropertiesComponent.getInstance(); }
    static String global() { return store().getValue(DEFAULT, ""); }
    static void save(Project project, String value, boolean shared) {
        store().setValue(shared ? DEFAULT : key(project), value, "");
    }
    static JComponent downloadLink() {
        var link = new com.intellij.ui.components.ActionLink("Download SimulationCraft for Windows");
        link.addActionListener(e -> com.intellij.ide.BrowserUtil.browse("https://www.simulationcraft.org/download.html"));
        link.setToolTipText("Open the official SimulationCraft downloads page in your browser");
        return link;
    }

    static Path defaultEngine(Project project)throws IOException {
        return LabFiles.engine(Path.of(project.getBasePath()),store().getValue(key(project),""),global());
    }
    static EngineCatalog.Engine resolve(Project project,String id)throws IOException,com.intellij.execution.RunCanceledByUserException {
        if(!id.isEmpty())return EngineCatalog.find(EngineCatalog.load(EngineCatalog.location()),id);
        Path path=resolveForRun(project);
        try{
            for(var e:EngineCatalog.load(EngineCatalog.location()))if(e.path().equals(path))return e;
        }catch(IOException ignored){}
        return new EngineCatalog.Engine("",path.getFileName().toString(),path);
    }
    static Path resolveForRun(Project project) throws IOException, com.intellij.execution.RunCanceledByUserException {
        String local = store().getValue(key(project), "");
        String shared = global();
        Path engine = LabFiles.engineForRun(Path.of(project.getBasePath()), local, shared,
            () -> prompt(project, local, shared));
        if (engine == null) throw new com.intellij.execution.RunCanceledByUserException();
        return engine;
    }

    private static Path prompt(Project project, String local, String shared) {
        String previous = local.isBlank() ? shared : local;
        String candidate = LabFiles.suggest();
        var result = new java.util.concurrent.atomic.AtomicReference<Path>();
        Runnable ask = () -> {
            if (project.isDisposed()) return;
            DialogWrapper dialog = new DialogWrapper(project) {
                final TextFieldWithBrowseButton input = field(project, "exe", candidate);
                final JCheckBox useDefault = new JCheckBox("Use as default for all projects", local.isBlank());
                {
                    setTitle("Choose SimulationCraft Engine");
                    setOKButtonText("Run");
                    init();
                }
                @Override protected JComponent createCenterPanel() {
                    var form = FormBuilder.createFormBuilder()
                        .addComponent(new JBLabel("SimulationCraft was not found. Choose a trusted CLI executable."));
                    if (!previous.isBlank()) {
                        var old = new JTextField(previous, 40);
                        old.setEditable(false);
                        old.setCaretPosition(previous.length());
                        form.addLabeledComponent("Missing file", old);
                    }
                    form.addLabeledComponent("SimulationCraft CLI", input);
                    if (local.isBlank()) form.addComponentToRightColumn(useDefault);
                    else form.addComponent(new JBLabel("This selection replaces the engine override for this project only."));
                    return form.addComponent(downloadLink())
                        .addComponent(new JBLabel("Extract the Windows nightly archive, then select simc.exe in the extracted folder."))
                        .getPanel();
                }
                @Override protected ValidationInfo doValidate() {
                    String value = input.getText().trim();
                    return value.isEmpty() || !valid(value) ? new ValidationInfo("Choose an existing .exe file.", input) : null;
                }
                @Override protected void doOKAction() {
                    if (project.isDisposed()) { doCancelAction(); return; }
                    Path selected = Path.of(input.getText().trim());
                    save(project, selected.toString(), local.isBlank() && useDefault.isSelected());
                    result.set(selected);
                    super.doOKAction();
                }
            };
            dialog.showAndGet();
        };
        var app = com.intellij.openapi.application.ApplicationManager.getApplication();
        if (app.isDispatchThread()) ask.run();
        else app.invokeAndWait(ask, com.intellij.openapi.application.ModalityState.defaultModalityState());
        return result.get();
    }
    static TextFieldWithBrowseButton field(Project p, String extension, String value) {
        TextFieldWithBrowseButton field = new TextFieldWithBrowseButton();
        field.addBrowseFolderListener(p, FileChooserDescriptorFactory.createSingleFileDescriptor(extension));
        field.getTextField().setColumns(40);
        field.setText(value);
        return field;
    }
    static boolean valid(String text) {
        try { return text.isBlank() || LabFiles.valid(Path.of(text)); }
        catch (InvalidPathException e) { return false; }
    }

    @Override public ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }
    @Override public void update(AnActionEvent event) { event.getPresentation().setEnabledAndVisible(event.getProject() != null); }
    @Override public void actionPerformed(AnActionEvent event) { show(event.getProject()); }

    static void show(Project project) {
        DialogWrapper dialog = new DialogWrapper(project) {
            final TextFieldWithBrowseButton shared = field(project, "exe", global());
            final TextFieldWithBrowseButton local = field(project, "exe", store().getValue(key(project), ""));
            final EngineManager manager = new EngineManager(project);
            { setTitle("SimulationCraft Engines"); init(); }
            @Override protected JComponent createCenterPanel() {
                JButton detect = new JButton("Find simc.exe");
                detect.addActionListener(e -> {
                    String candidate = LabFiles.suggest();
                    if (!candidate.isBlank()) shared.setText(candidate);
                    else Messages.showInfoMessage(project, "Browse to your SimulationCraft CLI executable.", "No Installation Found");
                });
                return FormBuilder.createFormBuilder()
                    .addComponent(new JBLabel("Named engines for individual simulations"))
                    .addComponent(manager)
                    .addSeparator()
                    .addLabeledComponent("Default for all projects", shared)
                    .addComponentToRightColumn(detect)
                    .addComponentToRightColumn(downloadLink())
                    .addLabeledComponent("This project only", local)
                    .addComponent(new JBLabel("Project path takes priority. Leave both blank to use SimCTools/simc.exe."))
                    .addComponent(new JBLabel("Applies to SimC APL Lab run configurations. Choose a trusted CLI build."))
                    .getPanel();
            }
            @Override protected ValidationInfo doValidate() {
                for (var input : new TextFieldWithBrowseButton[]{local, shared})
                    if (!valid(input.getText().trim())) return new ValidationInfo("Choose an existing .exe or clear the field.", input);
                return null;
            }
            @Override protected void doOKAction() {
                try { manager.save(); } catch(IOException ex){setErrorText(ex.getMessage());return;}
                save(project, shared.getText().trim(), true);
                save(project, local.getText().trim(), false);
                if (Reports.ours(project) && com.intellij.execution.RunManager.getInstance(project)
                        .getAllSettings().stream().noneMatch(s -> s.getConfiguration() instanceof LabRun))
                    LabRun.install(project);
                super.doOKAction();
            }
        };
        dialog.show();
    }
}
