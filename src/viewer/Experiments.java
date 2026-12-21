package lab.simc;

import com.intellij.execution.RunManager;
import com.intellij.execution.RunnerAndConfigurationSettings;
import com.intellij.execution.configurations.ConfigurationTypeUtil;
import com.intellij.icons.AllIcons;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.options.ConfigurationException;
import com.intellij.openapi.options.SettingsEditor;
import com.intellij.openapi.progress.*;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.project.DumbAwareAction;
import com.intellij.openapi.ui.*;
import com.intellij.openapi.util.Disposer;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBTextArea;
import com.intellij.util.ui.FormBuilder;
import java.awt.*;
import java.awt.event.MouseEvent;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.text.ParseException;
import java.util.*;
import java.util.List;
import java.util.function.Function;
import javax.swing.*;
import javax.swing.table.AbstractTableModel;
import lab.simc.ExperimentLibrary.Build;
import lab.simc.ExperimentLibrary.Profile;
import lab.simc.ExperimentLibrary.Trial;
import lab.simc.ExperimentLibrary.Character;

public final class Experiments extends DumbAwareAction {
    public Experiments() { super("Edit Simulation", "Edit the selected SimC run configuration", AllIcons.Actions.Edit); }

    @Override public ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }
    @Override public void update(AnActionEvent event) {
        Project project = event.getProject();
        var manager = project != null && Reports.ours(project) ? RunManager.getInstanceIfCreated(project) : null;
        var selected = manager == null ? null : manager.getSelectedConfiguration();
        event.getPresentation().setEnabledAndVisible(selected != null && selected.getConfiguration() instanceof LabRun lab
            && !lab.isCreationEntry());
    }

    @Override public void actionPerformed(AnActionEvent event) {
        Project project = event.getProject();
        if (project == null) return;
        var manager = RunManager.getInstance(project);
        var selected = manager.getSelectedConfiguration();
        if (selected != null && selected.getConfiguration() instanceof LabRun lab && !lab.isCreationEntry()
                && editQuick(project, manager, selected, "Edit Simulation"))
            manager.addConfiguration(selected);
    }

    public static final class NewSimulation extends DumbAwareAction {
        public NewSimulation() { super("New Simulation…", "Create a SimC run configuration", AllIcons.General.Add); }
        @Override public ActionUpdateThread getActionUpdateThread() { return ActionUpdateThread.BGT; }
        @Override public void update(AnActionEvent event) {
            Project project = event.getProject();
            event.getPresentation().setEnabledAndVisible(project != null && Reports.ours(project) && TrustedProjects.isProjectTrusted(project));
        }
        @Override public void actionPerformed(AnActionEvent event) { createSimulation(event.getProject()); }
    }

    public static final class Duplicate extends DumbAwareAction {
        public Duplicate(){super("Copy Simulation", "Copy the selected simulation and edit its settings", AllIcons.Actions.Copy);}
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.BGT;}
        @Override public void update(AnActionEvent event){
            var project=event.getProject();
            var manager=project==null||!Reports.ours(project)?null:RunManager.getInstanceIfCreated(project);
            var active=manager==null?null:manager.getSelectedConfiguration();
            event.getPresentation().setEnabledAndVisible(active!=null&&active.getConfiguration() instanceof LabRun lab&&!lab.isCreationEntry());
        }
        @Override public void actionPerformed(AnActionEvent event){
            var project=event.getProject();
            if(project==null||!TrustedProjects.isProjectTrusted(project))return;
            var manager=RunManager.getInstance(project);
            var active=manager.getSelectedConfiguration();
            if(active==null||!(active.getConfiguration() instanceof LabRun lab))return;
            var type=ConfigurationTypeUtil.findConfigurationType(LabRun.Type.class);
            var item=manager.createConfiguration(manager.suggestUniqueName(lab.fullName()+" copy",type),type);
            ((LabRun)item.getConfiguration()).simulation=lab.simulation;
            if(editQuick(project,manager,item,"Copy Simulation")){
                manager.addConfiguration(item);
                manager.setSelectedConfiguration(item);
            }
        }
    }

    static void createSimulation(Project project) {
        if (project == null || project.isDisposed() || !Reports.ours(project) || !TrustedProjects.isProjectTrusted(project)) return;
        var manager = RunManager.getInstance(project);
        var type = ConfigurationTypeUtil.findConfigurationType(LabRun.Type.class);
        var item = manager.createConfiguration(manager.suggestUniqueName("Simulation", type), type);
        if (!editQuick(project, manager, item, "New Simulation")) return;
        manager.addConfiguration(item);
        manager.setSelectedConfiguration(item);
    }

    private static boolean editQuick(Project project, RunManager manager, RunnerAndConfigurationSettings item, String title) {
        LabRun configuration = (LabRun)item.getConfiguration();
        final class QuickDialog extends DialogWrapper {
            private final JTextField name = new JTextField(configuration.fullName(), 28);
            private String fullName(){return name.getText().strip();}
            private final Editor editor = new Editor(project);
            private SimulationOptions options;

            QuickDialog() {
                super(project);
                setTitle(title);
                setOKButtonText("Save");
                Disposer.register(getDisposable(), editor);
                init();
                editor.resetFrom(configuration);
                name.selectAll();
            }

            @Override protected String getDimensionServiceKey() { return "SimcAplLab.QuickConfiguration"; }
            @Override public JComponent getPreferredFocusedComponent() { return name; }

            @Override protected JComponent createCenterPanel() {
                var nameRow = new JPanel(new BorderLayout(8, 0));
                var label = new JLabel("Name");
                label.setLabelFor(name);
                nameRow.add(label, BorderLayout.WEST);
                nameRow.add(name, BorderLayout.CENTER);
                var content = new JPanel(new BorderLayout(0, 8));
                content.add(nameRow, BorderLayout.NORTH);
                content.add(editor.getComponent(), BorderLayout.CENTER);
                return content;
            }

            @Override protected void doOKAction() {
                String label = name.getText().strip();
                if (label.isEmpty()) {
                    setErrorText("Enter a name for this configuration.", name);
                    return;
                }
                if(manager.getConfigurationSettingsList(item.getType()).stream().anyMatch(other->other!=item&&
                    other.getConfiguration() instanceof LabRun r&&r.fullName().equalsIgnoreCase(fullName()))) {
                    setErrorText("A simulation with this name already exists.", name);
                    return;
                }
                try {
                    options = editor.readOptions();
                    if (options.trials().isEmpty())
                        throw new ConfigurationException("Check at least one profile and scenario in the simulation table.");
                } catch (ConfigurationException ex) {
                    setErrorText(ex.getMessage());
                    return;
                }
                super.doOKAction();
            }
        }
        var dialog = new QuickDialog();
        if (!dialog.showAndGet()) return false;
        if(!configuration.fullName().equals(dialog.fullName())){
            String full=dialog.fullName();
            configuration.prefix="";
            item.setName(full);
        }
        configuration.simulation = dialog.options;
        return true;
    }

    static int groupTitleAt(JTable table,Point point){
        int row=table.rowAtPoint(point),col=table.columnAtPoint(point);
        if(row<0||col<0||table.convertColumnIndexToModel(col)!=0||
            !(table.getModel() instanceof ProfileTable model)||!model.lines.get(row).header())return -1;
        var cell=table.getCellRect(row,col,false);
        if(!cell.contains(point))return -1;
        var label=(JLabel)table.prepareRenderer(table.getCellRenderer(row,col),row,col);
        var insets=label.getInsets();
        cell.setBounds(cell.x+insets.left,cell.y+insets.top,
            cell.width-insets.left-insets.right,cell.height-insets.top-insets.bottom);
        var text=new Rectangle();
        var icon=new Rectangle();
        SwingUtilities.layoutCompoundLabel(label,label.getFontMetrics(label.getFont()),label.getText(),label.getIcon(),
            label.getVerticalAlignment(),label.getHorizontalAlignment(),label.getVerticalTextPosition(),
            label.getHorizontalTextPosition(),cell,icon,text,label.getIconTextGap());
        return text.contains(point)||icon.contains(point)?row:-1;
    }

    static final class Editor extends SettingsEditor<LabRun> {
        private final Path root;
        private final Project project;
        private ExperimentLibrary library;
        private ProfileTable profiles;
        private SimulationOptions pending = SimulationOptions.defaults(List.of());
        private final JTable table = new JTable() {
            private final javax.swing.table.DefaultTableCellRenderer branch=new javax.swing.table.DefaultTableCellRenderer(){
                @Override public Component getTableCellRendererComponent(JTable t,Object value,boolean selected,boolean focus,int row,int col){
                    super.getTableCellRendererComponent(t,value,selected,focus,row,col);
                    var line=profiles.lines.get(row);
                    putClientProperty("html.disable",true);
                    setFont(t.getFont().deriveFont(line.header()?Font.BOLD:Font.PLAIN));
                    setIcon(line.header()&&col==0?UIManager.getIcon(profiles.closed.contains(line.path())?"Tree.collapsedIcon":"Tree.expandedIcon"):null);
                    setBorder(BorderFactory.createEmptyBorder(0,5+line.depth()*16,0,3));
                    if(!selected)setBackground(line.header()?t.getTableHeader().getBackground():t.getBackground());
                    return this;
                }
            };
            @Override public javax.swing.table.TableCellRenderer getCellRenderer(int row,int column){
                if(profiles!=null&&(column==0||profiles.lines.get(row).header()))return branch;
                return super.getCellRenderer(row,column);
            }
            @Override public String getToolTipText(MouseEvent event) {
                int row = rowAtPoint(event.getPoint()), column = columnAtPoint(event.getPoint());
                if (row < 0 || column<0 || profiles == null) return super.getToolTipText(event);
                Profile profile = profiles.lines.get(row).profile();
                if(profile==null)return groupTitleAt(this,event.getPoint())==row?"Expand or collapse "+profiles.lines.get(row).path():null;
                column=convertColumnIndexToModel(column);
                if (column == 0) return "Suite/characters/" + profile.character() + ".simc";
                if (column == 1 && profiles.hasCopies) return profile.variant()==null?"Original character":"copy="+profile.variant();
                if (column == profiles.allColumn()-1 && profile.build() != null) return "Suite/builds/" + profile.build() + ".simc";
                return super.getToolTipText(event);
            }
        };
        private final JSpinner iterations = new JSpinner(new SpinnerNumberModel(SimulationOptions.DEFAULT_ITERATIONS, 1, Integer.MAX_VALUE, 100));
        private final JSpinner threads = new JSpinner(new SpinnerNumberModel(1, 1, 1024, 1));
        private final JSpinner cpu=new JSpinner(new SpinnerNumberModel(100,1,100,1));
        private final JLabel forecast=new JLabel(" ");
        private final javax.swing.Timer debounce=new javax.swing.Timer(420,e->estimate());
        private int generation;
        private final JCheckBox auto = new JCheckBox("Auto", true);
        private final JCheckBox targetChart = new JCheckBox("Show DPS by target count chart", true);
        private final JComboBox<String> viewer = new ComboBox<>(new String[]{"IDEA", "Browser", "None"});
        private final EnginePicker engines;
        private final JButton characters = new JButton("Import /simc...");
        private final JComboBox<String> characterDir=new ComboBox<>(),scenarioDir=new ComboBox<>();
        private final JPanel filters=new JPanel(new FlowLayout(FlowLayout.LEADING,6,0));
        private boolean rebuilding;
        private Collection<String> scenarioFolders(Collection<String> paths){
            var all=new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            for(String path:paths)for(int i=path.indexOf('/');i>=0;i=path.indexOf('/',i+1))all.add(path.substring(0,i+1));
            return all;
        }
        static void directories(JComboBox<String> box,Collection<String> all){
            var old=box.getSelectedItem();
            box.removeAllItems();
            box.addItem("All folders");
            all.forEach(box::addItem);
            if(old instanceof String s)all.stream().filter(s::equalsIgnoreCase).findFirst().ifPresent(box::setSelectedItem);
        }
        private void filter(){
            if(rebuilding||profiles==null)return;
            if(table.isEditing())table.getCellEditor().stopCellEditing();
            String chars=characterDir.getSelectedIndex()>0?(String)characterDir.getSelectedItem():"";
            String fights=scenarioDir.getSelectedIndex()>0?(String)scenarioDir.getSelectedItem():"";
            profiles.showFolder(chars);
            profiles.visible=profiles.scenarios.stream().filter(s->s.startsWith(fights)).toList();
            table.createDefaultColumnsFromModel();
            var columns=table.getColumnModel();
            for(int i=columns.getColumnCount()-1;i>=0;i--){
                var c=columns.getColumn(i);
                if(i>profiles.allColumn()&&!profiles.visible.contains(profiles.getColumnName(i))){table.removeColumn(c);continue;}
                int width=i==0?235:i<profiles.allColumn()?150:i==profiles.allColumn()?45:
                    Math.max(90,table.getFontMetrics(table.getFont()).stringWidth(profiles.getColumnName(i))+22);
                c.setPreferredWidth(width);
            }
            filters.setVisible(characterDir.getItemCount()>1||scenarioDir.getItemCount()>1);
        }
        private final JButton sync = new JButton("Sync from Files");
        private final JButton discard = new JButton("Clear missing selections");
        private final JLabel status = new JLabel("Loading character files and scenarios…");
        private boolean disposed, resetting;

        Editor(Project project) {
            this.project = project;
            engines = new EnginePicker(project,this::updated);
            String base = project.getBasePath();
            root = base == null ? null : Path.of(base);
            table.setAutoResizeMode(JTable.AUTO_RESIZE_OFF);
            table.addMouseListener(new java.awt.event.MouseAdapter(){
                @Override public void mouseClicked(MouseEvent e){
                    if(SwingUtilities.isLeftMouseButton(e)&&e.getClickCount()==1)toggle(groupTitleAt(table,e.getPoint()));
                }
            });
            table.registerKeyboardAction(e->toggle(table.getSelectedRow()),KeyStroke.getKeyStroke("ENTER"),JComponent.WHEN_ANCESTOR_OF_FOCUSED_COMPONENT);
            filters.add(new JLabel("Characters"));filters.add(characterDir);
            filters.add(new JLabel("Scenarios"));filters.add(scenarioDir);
            filters.setVisible(false);
            characterDir.addActionListener(e->filter());
            scenarioDir.addActionListener(e->filter());
            table.setPreferredScrollableViewportSize(new Dimension(940, 365));
            characters.setEnabled(false);
            characters.addActionListener(event -> editCharacters());
            sync.setEnabled(false);
            discard.setVisible(false);
            discard.addActionListener(event->{
                profiles.load(profiles.selected());
                updated();
            });
            sync.addActionListener(event -> {
                com.intellij.openapi.fileEditor.FileDocumentManager.getInstance().saveAllDocuments();
                engines.refresh();
                loadProfiles();
            });
            iterations.addChangeListener(event -> updated());
            threads.addChangeListener(event -> updated());
            cpu.addChangeListener(e->updated());
            debounce.setRepeats(false);
            auto.addActionListener(event -> { threads.setEnabled(!auto.isSelected()); updated(); });
            viewer.addActionListener(event -> updated());
            targetChart.addActionListener(event -> updated());
            if (root == null || !Reports.ours(project) || !TrustedProjects.isProjectTrusted(project)) {
                status.setText("Open and trust a SimC APL Lab project to select profiles.");
                return;
            }
            loadProfiles();
        }

        private void loadProfiles() {
            characters.setEnabled(false);
            sync.setEnabled(false);
            status.setText("Loading character files and scenarios…");
            status.setToolTipText(null);
            new Task.Backgroundable(project, "Loading SimC Profiles", false) {
                private ExperimentLibrary loaded;
                private List<String> scenarios;
                private String error;
                @Override public void run(ProgressIndicator indicator) {
                    try {
                        loaded = ExperimentLibrary.load(root);
                        Path runner = LabFiles.runner(Path.of(PathManager.getSystemPath()));
                        Process process = new ProcessBuilder(runner.toString(), "--project", root.toString(), "--list-scenarios")
                            .redirectErrorStream(true).start();
                        String result;
                        try (var stream = process.getInputStream()) {
                            result = new String(stream.readAllBytes(), StandardCharsets.UTF_8).replaceFirst("^\uFEFF", "");
                        }
                        if (process.waitFor() != 0) throw new IOException(result.strip());
                        scenarios = result.lines().filter(line -> !line.isBlank()).toList();
                    } catch (IOException ex) {
                        error = ex.getMessage();
                    } catch (InterruptedException ex) {
                        Thread.currentThread().interrupt();
                        error = "Loading scenarios was interrupted.";
                    }
                    ApplicationManager.getApplication().invokeLater(this::showProfiles, ModalityState.any());
                }
                private void showProfiles() {
                    if (disposed || project.isDisposed()) return;
                    sync.setEnabled(true);
                    boolean canEdit = error == null || profiles != null;
                    characters.setEnabled(canEdit);
                    if (error != null) { status.setText(error); return; }
                    if (table.isEditing()) table.getCellEditor().stopCellEditing();
                    var checked = profiles == null ? pending.trials() : profiles.checkedTrials();
                    library = loaded;
                    profiles = new ProfileTable(library, scenarios);

                    table.setModel(profiles);
                    table.getTableHeader().setReorderingAllowed(false);
                    profiles.load(checked);
                    rebuilding=true;
                    directories(characterDir,profiles.groups.keySet());
                    directories(scenarioDir,scenarioFolders(scenarios));
                    rebuilding=false;
                    filter();
                    profiles.addTableModelListener(event -> updated());
                    updateCount();
                }
            }.queue();
        }

        private void toggle(int row){
            if(profiles==null||row<0||!profiles.lines.get(row).header())return;
            if(table.isEditing())table.getCellEditor().stopCellEditing();
            profiles.toggle(row);
            table.setRowSelectionInterval(row,row);
        }
        private void updateCount() {
            if (profiles == null) return;
            int count = profiles.selected().size();
            String summary = count + (count == 1 ? " simulation" : " simulations");
            var problems = new ArrayList<>(library.problems);
            if (!library.problems.isEmpty()) summary += " · Skipped files: " + library.problems.size();
            discard.setVisible(!profiles.available(profiles.checkedTrials()));
            if (discard.isVisible()) {
                summary += " · Some selections are unavailable";
                profiles.checkedTrials().stream().filter(t->!profiles.available(List.of(t)))
                    .map(Trial::key).forEach(problems::add);
            }
            status.setText(summary);
            generation++;
            debounce.stop();
            forecast.setText(count>0?"Estimating…":" ");
            if(count>0&&!disposed)debounce.restart();
            status.setToolTipText(problems.isEmpty() ? null : String.join(" · ", problems));
        }

        private void estimate(){
            if(disposed||profiles==null||!TrustedProjects.isProjectTrusted(project))return;
            int request=generation;
            SimulationOptions settings;
            try{settings=readOptions();}catch(ConfigurationException e){forecast.setText("Estimate unavailable");return;}
            ApplicationManager.getApplication().executeOnPooledThread(()->{
                String label;
                try{
                    Path runner=LabFiles.runner(Path.of(PathManager.getSystemPath()));
                    Path snapshot=settings.snapshot("Estimate");
                    try{
                        var process=new ProcessBuilder(runner.toString(),"--project",root.toString(),"--configuration",snapshot.toString(),"--estimate")
                            .redirectErrorStream(true).start();
                        try(var in=process.getInputStream()){
                            label=new String(in.readAllBytes(),StandardCharsets.UTF_8).replace("\uFEFF","").strip();
                        }
                        if(process.waitFor()!=0)label="Estimate unavailable · "+label;
                    }finally{java.nio.file.Files.deleteIfExists(snapshot);}
                }catch(Exception e){label="Estimate unavailable · "+e.getMessage();}
                String result=label;
                ApplicationManager.getApplication().invokeLater(()->{
                    if(!disposed&&request==generation){forecast.setText(result);forecast.setToolTipText(result);}
                },ModalityState.any());
            });
        }

        private void updated() {
            if (!resetting) {
                updateCount();
                fireEditorStateChanged();
            }
        }

        @Override protected void disposeEditor() { disposed = true; debounce.stop(); engines.stop(); }

        @Override protected void resetEditorFrom(LabRun configuration) {
            resetting = true;
            try {
                pending = configuration.simulation;
                engines.reset(pending);
                cpu.setValue(pending.cpuPercent());
                iterations.setValue(pending.iterations());
                auto.setSelected(pending.threads() == 0);
                threads.setValue(Math.max(1, pending.threads()));
                threads.setEnabled(!auto.isSelected());
                targetChart.setSelected(pending.targetChart());
                viewer.setSelectedIndex(switch (pending.viewer()) { case "browser" -> 1; case "none" -> 2; default -> 0; });
                if (profiles != null) profiles.load(pending.trials());
                updateCount();
            } finally { resetting = false; }
        }

        @Override protected void applyEditorTo(LabRun configuration) throws ConfigurationException {
            configuration.simulation = readOptions();
        }

        private SimulationOptions readOptions() throws ConfigurationException {
            if (table.isEditing()) table.getCellEditor().stopCellEditing();
            try {
                iterations.commitEdit();
                cpu.commitEdit();
                if (!auto.isSelected()) threads.commitEdit();
            } catch (ParseException ex) {
                throw new ConfigurationException("Enter valid iteration and thread counts.");
            }
            List<Trial> trials = profiles == null ? pending.trials() : profiles.selected();
            if (profiles != null && !profiles.available(profiles.checkedTrials()))
                throw new ConfigurationException("Restore missing profiles or scenarios and sync, or choose Clear missing selections.");
            return new SimulationOptions((int)iterations.getValue(), auto.isSelected() ? 0 : (int)threads.getValue(),
                switch (viewer.getSelectedIndex()) { case 1 -> "browser"; case 2 -> "none"; default -> "idea"; },
                pending.details(), pending.apl(), pending.variants(), trials, engines.id(), engines.mode(), (int)cpu.getValue(), targetChart.isSelected());
        }

        @Override protected JComponent createEditor() {
            var iterationRow = new JPanel(new FlowLayout(FlowLayout.LEADING, 5, 0));
            ((JSpinner.DefaultEditor)iterations.getEditor()).getTextField().setColumns(8);
            iterationRow.add(iterations);
            for (int count : new int[]{5_000, 10_000, 25_000}) {
                JButton preset = new JButton(Integer.toString(count));
                preset.addActionListener(event -> iterations.setValue(count));
                iterationRow.add(preset);
            }
            var reportRow = new JPanel(new FlowLayout(FlowLayout.LEADING, 5, 0));
            reportRow.add(viewer);
            reportRow.add(targetChart);
            targetChart.setToolTipText("Show the chart for scenarios run with multiple target counts.");
            var threadRow = new JPanel(new FlowLayout(FlowLayout.LEADING, 5, 0));
            ((JSpinner.DefaultEditor)threads.getEditor()).getTextField().setColumns(4);
            threadRow.add(auto);
            threadRow.add(threads);
            threadRow.add(new JLabel("   CPU limit (%)"));
            threadRow.add(cpu);
            cpu.setToolTipText("Share of logical processors for SimC. At least one processor remains available to the simulation.");
            forecast.putClientProperty("html.disable",true);
            forecast.setPreferredSize(new Dimension(690,22));
            var management = new JPanel(new FlowLayout(FlowLayout.LEADING, 0, 0));
            management.add(characters);
            management.add(sync);
            management.add(discard);
            return FormBuilder.createFormBuilder()
                .addLabeledComponent("Iterations", iterationRow)
                .addLabeledComponent("Threads", threadRow)
                .addLabeledComponent("Report", reportRow)
                .addLabeledComponent("Engine", engines.controls)
                .addComponentToRightColumn(engines.version)
                .addComponent(management)
                .addComponent(filters)
                .addComponentFillVertically(new JBScrollPane(table), 5)
                .addComponent(status).addComponent(forecast).getPanel();
        }
        private void editCharacters() {
            edit("Characters", library.characters.values(), Character::name, Character::export, null, null,
                (previous, label, text, spec) -> {
                    Character item = ExperimentLibrary.character(previous == null ? null : previous.id(), label, text);
                    if (previous != null && !previous.spec().equals(item.spec()))
                        throw new IllegalArgumentException("Import a separate character for a different specialization.");
                    library.writeCharacter(root, item, previous != null);
                });
        }
        private interface Save<T> { void apply(T previous, String label, String text, String spec) throws IOException; }
        private <T> void edit(String title, Collection<T> entries, Function<T,String> label, Function<T,String> content,
                              String[] specs, Function<T,String> currentSpec, Save<T> save) {
            boolean character = specs == null;
            JComboBox<Object> existing = new ComboBox<>();
            existing.addItem(character ? "Import a character" : "New build");
            entries.forEach(existing::addItem);
            JTextField displayName = new JTextField(32);
            JBTextArea export = new JBTextArea(character ? 12 : 3, 54);
            export.setLineWrap(true);
            JComboBox<String> spec = new ComboBox<>(character ? new String[0] : specs);
            if (!character && table.getSelectedRow() >= 0){
                var profile=profiles.lines.get(table.getSelectedRow()).profile();
                if(profile!=null)spec.setSelectedItem(library.characters.get(profile.character()).spec());
            }
            existing.addActionListener(event -> {
                @SuppressWarnings("unchecked") T current = existing.getSelectedIndex() == 0 ? null : (T)existing.getSelectedItem();
                displayName.setText(current == null ? "" : label.apply(current));
                export.setText(current == null ? "" : content.apply(current));
                export.setCaretPosition(0);
                if (!character) {
                    spec.setEnabled(current == null);
                    spec.setSelectedItem(current == null ? specs[0] : currentSpec.apply(current));
                }
            });
            var dialog = new DialogWrapper(project) {
                { setTitle(title); setOKButtonText("Save"); init(); }
                @Override protected JComponent createCenterPanel() {
                    var form = FormBuilder.createFormBuilder().addLabeledComponent(character ? "Character" : "Build", existing)
                        .addLabeledComponent(character ? "Name (optional)" : "Name", displayName);
                    if (!character) form.addLabeledComponent("Specialization", spec);
                    else form.addComponent(new JLabel("copy=Name or copy=Name,Parent sets the full character name. Add talents or gear below."));
                    return form.addLabeledComponent(character ? "/simc export" : "Talent string", new JBScrollPane(export), true).getPanel();
                }
                @Override protected void doOKAction() {
                    try {
                        @SuppressWarnings("unchecked") T previous = existing.getSelectedIndex() == 0 ? null : (T)existing.getSelectedItem();
                        save.apply(previous, displayName.getText(), export.getText(), (String)spec.getSelectedItem());
                        super.doOKAction();
                    } catch (IllegalArgumentException | IOException ex) {
                        setErrorText(ex.getMessage());
                    }
                }
            };
            if (dialog.showAndGet()) {
                com.intellij.openapi.vfs.LocalFileSystem.getInstance().refreshNioFiles(
                    List.of(root.resolve(character ? "Suite/characters" : "Suite/builds")), true, true, null);
                loadProfiles();
            }
        }
    }

    static final class ProfileTable extends AbstractTableModel {
        private final ExperimentLibrary library;
        private final List<String> scenarios;
        private List<String> visible;
        private final List<Profile> rows = new ArrayList<>();
        record Line(Profile profile,String label,String path,int depth){
            boolean header(){return profile==null;}
        }
        final List<Line> lines=new ArrayList<>();
        private final List<Line> tree=new ArrayList<>();
        final Map<String,Integer> groups=new LinkedHashMap<>();
        private final Set<String> closed=new HashSet<>();
        private String folder="";
        void toggle(int row){
            var line=lines.get(row);
            if(!line.header())return;
            if(!closed.add(line.path()))closed.remove(line.path());
            showFolder(folder);
        }
        void showFolder(String directory){
            // Index the complete tree, so collapsed groups are still selectable.
            int header=groups.getOrDefault(directory,-1);
            folder=header<0?"":directory;
            int rootDepth=header<0?-1:tree.get(header).depth();
            lines.clear();
            int collapsedDepth=Integer.MAX_VALUE;
            for(int i=header+1;i<tree.size();i++){
                var line=tree.get(i);
                if(line.depth()<=rootDepth)break;
                if(line.depth()>collapsedDepth)continue;
                collapsedDepth=line.header()&&closed.contains(line.path())?line.depth():Integer.MAX_VALUE;
                lines.add(new Line(line.profile(),line.label(),line.path(),line.depth()-rootDepth-1));
            }
            fireTableDataChanged();
        }
        private void rebuildTree(){
            tree.clear();
            groups.clear();
            var grouped=new LinkedHashMap<String,List<Profile>>();
            for(var p:rows)
                grouped.computeIfAbsent(p.character(),k->new ArrayList<>()).add(p);
            var names=grouped.keySet().stream().map(id->library.characters.get(id).name()).toList();
            var display=new LinkedHashMap<String,String>();
            for(var id:grouped.keySet()){
                String name=library.characters.get(id).name();
                String stem=id.substring(id.lastIndexOf('/')+1);
                if(names.stream().filter(name::equalsIgnoreCase).count()>1){
                    if(stem.regionMatches(true,0,name,0,name.length())&&stem.length()>name.length()
                        &&"_- ".indexOf(stem.charAt(name.length()))>=0)name=stem;
                    else if(!stem.equalsIgnoreCase(name))name+=" · "+stem;
                }
                display.put(id,name);
            }
            var labels=new LinkedHashMap<String,List<String>>();
            display.forEach((id,name)->{
                var parts=Folders.parts(name,display.values());
                if(display.values().stream().anyMatch(other->other.length()>name.length()&&
                    other.regionMatches(true,0,name,0,name.length())&&"_- ".indexOf(other.charAt(name.length()))>=0))
                    parts.add("Base");
                labels.put(id,parts);
            });
            append(grouped,labels,0,"");
        }
        private void append(Map<String,List<Profile>> items,Map<String,List<String>> labels,int depth,String parent){
            var branches=new TreeMap<String,Map<String,List<Profile>>>(String.CASE_INSENSITIVE_ORDER);
            for(var id:items.keySet()){
                var parts=labels.get(id);
                if(parts.size()>depth+1)branches.computeIfAbsent(parts.get(depth),k->new LinkedHashMap<>()).put(id,items.get(id));
            }
            for(var entry:branches.entrySet()){
                String path=parent+entry.getKey()+"/";
                groups.put(path,tree.size());
                tree.add(new Line(null,entry.getKey()+" ("+entry.getValue().size()+")",path,depth));
                append(entry.getValue(),labels,depth+1,path);
            }
            for(var id:items.keySet()){
                var parts=labels.get(id);
                if(parts.size()!=depth+1)continue;
                String dir=id.substring(0,id.lastIndexOf('/')+1);
                if(parent.regionMatches(true,0,dir,0,dir.length()))dir="";
                for(var p:items.get(id))tree.add(new Line(p,dir+parts.getLast(),parent,depth));
            }
        }
        private final Set<Trial> checked = new HashSet<>();
        final boolean hasCopies;
        int allColumn(){return hasCopies?3:2;}

        ProfileTable(ExperimentLibrary library, List<String> scenarios) { this.library = library; this.scenarios = visible = scenarios; hasCopies=library.characters.values().stream().anyMatch(c->!c.copies().isEmpty()); load(List.of()); }
        List<Trial> selected() {
            return scenarios.stream().flatMap(scenario -> rows.stream().map(profile -> new Trial(scenario, profile)))
                .filter(checked::contains).toList();
        }
        List<Trial> checkedTrials() { return List.copyOf(checked); }
        boolean available(List<Trial> previous) {
            return previous.stream().allMatch(trial -> scenarios.contains(trial.scenario()) && rows.contains(trial.profile()));
        }
        static String resolve(Collection<String> keys,String id){
            if(keys.contains(id))return id;
            String leaf=id.substring(id.lastIndexOf('/')+1);
            var matches=keys.stream().filter(k->k.substring(k.lastIndexOf('/')+1).equalsIgnoreCase(leaf)).toList();
            return matches.size()==1?matches.getFirst():id;
        }
        void load(List<Trial> previous) {
            checked.clear();
            for(var t:previous){
                var p=t.profile();
                checked.add(new Trial(resolve(scenarios,t.scenario()),new Profile(resolve(library.characters.keySet(),p.character()),p.build(),p.variant())));
            }
            rows.clear();
            for (Character character : library.characters.values()) {
                addRows(character,null);
                for(String copy:character.copies())addRows(character,copy);
            }
            rebuildTree();
            showFolder(folder);
        }
        private void addRows(Character character,String variant){
            rows.add(new Profile(character.id(),null,variant));
            library.builds.values().stream().filter(build->build.spec().equals(character.spec()))
                .forEach(build->rows.add(new Profile(character.id(),build.id(),variant)));
        }
        @Override public int getRowCount() { return lines.size(); }
        @Override public int getColumnCount() { return allColumn()+1+scenarios.size(); }
        @Override public String getColumnName(int col) {
            if(col==0)return "Character";
            if(hasCopies&&col==1)return "Variant";
            if(col==allColumn()-1)return "Talents";
            return col==allColumn()?"All":scenarios.get(col-allColumn()-1);
        }
        @Override public Class<?> getColumnClass(int col) { return col >= allColumn() ? Boolean.class : String.class; }
        @Override public boolean isCellEditable(int row, int col) { return !lines.get(row).header()&&col >= allColumn(); }
        @Override public Object getValueAt(int row, int col) {
            var line=lines.get(row);
            if(col==0)return line.label();
            Profile profile=line.profile();
            if(profile==null)return null;
            if(hasCopies&&col==1)return profile.variant()==null?"Base":profile.variant();
            return switch (hasCopies&&col>1?col-1:col) {
                case 1 -> profile.build() == null ? (profile.variant()==null?"Original talents":"As defined in copy") : library.builds.get(profile.build()).name();
                case 2 -> !visible.isEmpty() && visible.stream().allMatch(scenario -> checked.contains(new Trial(scenario, profile)));
                default -> checked.contains(new Trial(scenarios.get(col - allColumn()-1), profile));
            };
        }
        @Override public void setValueAt(Object value, int row, int col) {
            Profile profile = lines.get(row).profile();
            if(profile==null)return;
            for (String scenario : col == allColumn() ? visible : List.of(scenarios.get(col - allColumn()-1))) {
                Trial trial = new Trial(scenario, profile);
                if (Boolean.TRUE.equals(value)) checked.add(trial);
                else checked.remove(trial);
            }
            fireTableRowsUpdated(row, row);
        }
    }
}
