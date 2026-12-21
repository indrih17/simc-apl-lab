package lab.simc;

import com.intellij.execution.*;
import com.intellij.execution.configurations.*;
import com.intellij.execution.process.*;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.options.SettingsEditor;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.startup.StartupActivity;
import com.intellij.openapi.util.NotNullLazyValue;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.List;
import lab.simc.ExperimentLibrary.Profile;
import lab.simc.ExperimentLibrary.Trial;
import javax.swing.*;
import org.jdom.Element;

public final class LabRun extends RunConfigurationBase<RunConfigurationOptions> {
    private static final Logger LOG = Logger.getInstance(LabRun.class);
    private static final String NEW_SIMULATION = "New Simulation…";
    private boolean creationEntry;
    String prefix="";
    String fullName(){return prefix+getName();}
    private static final com.intellij.openapi.util.Key<Object> REQUEST=com.intellij.openapi.util.Key.create("simc.group.request");
    static void organize(Project p){
        if(!Reports.ours(p)||!TrustedProjects.isProjectTrusted(p))return;
        var manager=RunManager.getInstance(p);
        var items=manager.getConfigurationSettingsList(ConfigurationTypeUtil.findConfigurationType(Type.class)).stream()
            .filter(i->i.getConfiguration() instanceof LabRun r&&!r.creationEntry).toList();
        var names=items.stream().map(i->((LabRun)i.getConfiguration()).fullName()).toList();
        Object token=new Object();
        p.putUserData(REQUEST,token);
        Path root=Path.of(p.getBasePath());
        var app=ApplicationManager.getApplication();
        app.executeOnPooledThread(()->{
            try{

                synchronized(REQUEST){
                    if(p.isDisposed()||p.getUserData(REQUEST)!=token)return;
                    Folders.organize(root,names);
                }
                app.invokeLater(()->{
                    if(p.isDisposed()||p.getUserData(REQUEST)!=token)return;
                    // Undo the previous build’s automatic shortening once, keeping manual folders.
                    for(var item:items){
                        var lab=(LabRun)item.getConfiguration();
                        if(lab.prefix.isEmpty())continue;
                        String full=lab.fullName();
                        if(manager.findConfigurationByTypeAndName(item.getType(),full)!=null)continue;
                        lab.prefix="";
                        item.setFolderName(null);
                        item.setName(full);
                        manager.addConfiguration(item);
                    }
                    Reports.history(p,false);
                });
            }catch(IOException ex){LOG.warn("Cannot group SimC runs",ex);}
        });
    }
    SimulationOptions simulation = SimulationOptions.defaults(List.of());

    public static final class Type extends SimpleConfigurationType {
        public Type() {
            super("SimcAplLab", "SimC APL Lab", "Run a SimulationCraft configuration",
                NotNullLazyValue.createValue(() -> com.intellij.icons.AllIcons.Actions.Execute));
        }
        @Override public RunConfiguration createTemplateConfiguration(Project project) {
            return new LabRun(project, this);
        }
    }

    public static final class Startup implements StartupActivity.DumbAware {
        @Override public void runActivity(Project project) {
            WowUpdates.start();
            if (!Reports.ours(project) || !TrustedProjects.isProjectTrusted(project)) return;
            ApplicationManager.getApplication().invokeLater(() -> {
                if (project.isDisposed()) return;
                var manager = RunManager.getInstance(project);
                project.getMessageBus().connect(PluginLifetime.get(project)).subscribe(RunManagerListener.TOPIC, new RunManagerListener() {
                    @Override public void runConfigurationAdded(RunnerAndConfigurationSettings item) {
                        refreshAfterChange(item);
                    }

                    @Override public void runConfigurationRemoved(RunnerAndConfigurationSettings item) {
                        refreshAfterChange(item);
                    }
                    @Override public void runConfigurationChanged(RunnerAndConfigurationSettings item,String oldId){
                        refreshAfterChange(item);
                    }

                    private void refreshAfterChange(RunnerAndConfigurationSettings item) {
                        if (!(item.getConfiguration() instanceof LabRun)) return;
                        ApplicationManager.getApplication().invokeLater(() -> {
                            if (!project.isDisposed()){refreshCreationEntry(manager);organize(project);}
                        });
                    }
                });
                refreshCreationEntry(manager);
                organize(project);
            });
        }
    }

    private LabRun(Project project, ConfigurationFactory factory) { super(project, factory, "SimC"); }
    @Override public boolean excludeCompileBeforeLaunchOption() { return true; }

    @Override public void readExternal(Element element) throws com.intellij.openapi.util.InvalidDataException {
        super.readExternal(element);
        prefix=element.getAttributeValue("labPrefix","");
        creationEntry = Boolean.parseBoolean(element.getAttributeValue("newSimulation"));
        if (creationEntry) return;
        var saved = element.getChild("simulation");
        if (saved != null) {
            try { simulation = SimulationOptions.read(saved); }
            catch (IllegalArgumentException ex) { throw new com.intellij.openapi.util.InvalidDataException(ex.getMessage()); }
            return;
        }
        String id = element.getAttributeValue("experiment");
        if (id == null || !Reports.ours(getProject()) || !TrustedProjects.isProjectTrusted(getProject())) return;
        try {
            var previous = ExperimentLibrary.load(Path.of(getProject().getBasePath())).experiments.get(id);
            if (previous != null) {
                simulation = SimulationOptions.defaults(previous.trials());
                setName(previous.name());
            }
        } catch (IOException ex) {
            LOG.warn("Could not import a saved SimC experiment", ex);
        }
    }

    @Override public void writeExternal(Element element) throws com.intellij.openapi.util.WriteExternalException {
        super.writeExternal(element);
        if(prefix.isEmpty())element.removeAttribute("labPrefix");else element.setAttribute("labPrefix",prefix);
        element.removeAttribute("mode");
        element.removeAttribute("experiment");
        element.removeChildren("simulation");
        if (creationEntry) element.setAttribute("newSimulation", "true");
        else {
            element.removeAttribute("newSimulation");
            element.addContent(simulation.toElement());
        }
    }

    static void install(Project project) {
        RunManager manager = RunManager.getInstance(project);
        Type type = ConfigurationTypeUtil.findConfigurationType(Type.class);
        if (manager.getConfigurationSettingsList(type).stream().noneMatch(item -> !((LabRun)item.getConfiguration()).creationEntry)) {
            var item = manager.createConfiguration("Guardian Example", type);
            ((LabRun)item.getConfiguration()).simulation = SimulationOptions.defaults(List.of(
                    new Trial("raid.1T", new Profile("raid_char", null)),
                    new Trial("raid.5T", new Profile("raid_char", null)),
                    new Trial("murder_row", new Profile("raid_char", null))));
            manager.addConfiguration(item);
        }
        refreshCreationEntry(manager);
    }

    private static void refreshCreationEntry(RunManager manager) {
        Type type = ConfigurationTypeUtil.findConfigurationType(Type.class);
        var configurations = manager.getConfigurationSettingsList(type);
        var selected = manager.getSelectedConfiguration();
        var saved = configurations.stream().filter(item -> !((LabRun)item.getConfiguration()).creationEntry)
            .findFirst().orElse(null);
        if (saved != null) {
            if (selected == null || selected.getConfiguration() instanceof LabRun lab && lab.creationEntry)
                manager.setSelectedConfiguration(saved);
            configurations.stream().filter(item -> ((LabRun)item.getConfiguration()).creationEntry)
                .toList().forEach(manager::removeConfiguration);
            return;
        }
        var entry = configurations.isEmpty() ? null : configurations.getFirst();
        if (entry == null) {
            entry = manager.createConfiguration(manager.suggestUniqueName(NEW_SIMULATION, type), type);
            ((LabRun)entry.getConfiguration()).creationEntry = true;
            entry.storeInLocalWorkspace();
            manager.addConfiguration(entry);
        }
        if (selected == null) manager.setSelectedConfiguration(entry);
    }

    boolean isCreationEntry() { return creationEntry; }

    @Override public SettingsEditor<LabRun> getConfigurationEditor() {
        if (!creationEntry) return new Experiments.Editor(getProject());
        return new SettingsEditor<>() {
            @Override protected void resetEditorFrom(LabRun ignored) {}
            @Override protected void applyEditorTo(LabRun ignored) {}
            @Override protected JComponent createEditor() {
                return new JLabel("Select Run or use the + button to create a named simulation.");
            }
        };
    }

    @Override public void checkConfiguration() throws RuntimeConfigurationException {
        if (!creationEntry && simulation.trials().isEmpty())
            throw new RuntimeConfigurationError("Check at least one profile and scenario in the simulation table.");
    }

    @Override public RunProfileState getState(Executor executor, ExecutionEnvironment environment) {
        Project project = getProject();
        if (creationEntry) {
            ApplicationManager.getApplication().invokeLater(() -> Experiments.createSimulation(project));
            return null;
        }
        SimulationOptions options = simulation;
        String name = fullName();
        return new CommandLineState(environment) {
            @Override protected ProcessHandler startProcess() throws ExecutionException {
                if (!TrustedProjects.isProjectTrusted(project)) throw new ExecutionException("Trust this project before running simulations.");
                if (!Reports.ours(project)) throw new ExecutionException("Open a SimC APL Lab project.");
                Path snapshot = null;
                RunControls controls=null;
                boolean running = false;
                try {
                    Path root = Path.of(project.getBasePath());
                    var selected = EngineSettings.resolve(project,options.engineId());
                    Path engine = selected.path();
                    Path runner = LabFiles.runner(Path.of(PathManager.getSystemPath()));
                    snapshot = options.snapshot(name,selected.name());
                    controls=RunControls.begin(project);
                    var session=controls;
                    var command = new GeneralCommandLine(runner.toString(), "--project", root.toString(), "--simc", engine.toString(),
                        "--configuration", snapshot.toString(),"--control",session.signal.toString()).withWorkDirectory(root.toFile()).withCharset(StandardCharsets.UTF_8);
                    var handler = new KillableColoredProcessHandler(command);
                    Path input = snapshot;
                    handler.addProcessListener(new ProcessAdapter() {
                        @Override public void processTerminated(ProcessEvent event) {
                            handler.removeProcessListener(this);
                            session.close();
                            deleteSnapshot(input);
                            if(event.getExitCode()==0||event.getExitCode()==1)
                                RunControls.finished(project,name,event.getExitCode()==0);
                        }
                    });
                    SimcDiagnostics.watch(handler, project, root, snapshot);
                    RunProgress.watch(handler,project,name);
                    EngineWords.afterRun(handler, project, root, engine);
                    running = true;
                    return handler;
                } catch (IOException | InvalidPathException ex) {
                    throw new ExecutionException(ex.getMessage(), ex);
                } finally {
                    if (!running && snapshot != null) deleteSnapshot(snapshot);
                    if (!running && controls != null) controls.close();
                }
            }
        };
    }

    private static void deleteSnapshot(Path path) {
        try { Files.deleteIfExists(path); }
        catch (IOException ex) { LOG.warn("Could not remove temporary SimC options " + path, ex); }
    }
}
