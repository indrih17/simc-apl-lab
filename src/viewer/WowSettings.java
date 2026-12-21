package lab.simc;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.options.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.ui.Messages;
import com.intellij.psi.*;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import java.util.ArrayList;
import java.util.Locale;
import javax.swing.*;
import static lab.simc.WowData.Group;

public final class WowSettings implements SearchableConfigurable {
    public static final class Lab extends SearchableConfigurable.Parent.Abstract {
        public String getId(){return "lab.simc.settings";}
        public String getDisplayName(){return "SimC APL Lab";}
        public boolean hasOwnContent(){return false;}
        protected Configurable[] buildConfigurables(){return new Configurable[]{new WowSettings()};}
    }

    record Options(boolean enabled,boolean gear,boolean consumables,boolean spells,boolean buttons,boolean automatic){
        Options(boolean enabled,boolean gear,boolean consumables,boolean spells,boolean buttons){
            this(enabled,gear,consumables,spells,buttons,true);
        }
        boolean allows(Group group){
            return enabled&&switch(group){
                case GEAR->gear;
                case CONSUMABLES->consumables;
                case SPELLS,BUFFS,RACIALS->spells;
            };
        }
        boolean showButton(Group group){return buttons&&allows(group);}
        static Options read(){
            if(ApplicationManager.getApplication()==null)return new Options(true,true,true,true,true);
            var p=PropertiesComponent.getInstance();
            return new Options(p.getBoolean(PREFIX+"enabled",true),p.getBoolean(PREFIX+"gear",true),
                p.getBoolean(PREFIX+"consumables",true),p.getBoolean(PREFIX+"spells",true),p.getBoolean(PREFIX+"buttons",true),
                p.getBoolean(PREFIX+"automatic",true));
        }
        void persist(){
            var p=PropertiesComponent.getInstance();
            p.setValue(PREFIX+"enabled",enabled,true);
            p.setValue(PREFIX+"gear",gear,true);
            p.setValue(PREFIX+"consumables",consumables,true);
            p.setValue(PREFIX+"spells",spells,true);
            p.setValue(PREFIX+"buttons",buttons,true);
            p.setValue(PREFIX+"automatic",automatic,true);
        }
    }
    private static final String PREFIX="lab.simc.wow.";
    static volatile Options current=Options.read();
    private static final java.util.Set<WowSettings> pages=java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());
    static void cacheChanged(){pages.forEach(page->{page.updateControls();page.reload();});}
    static boolean allows(Group group){return current.allows(group);}
    public String getId(){return "lab.simc.settings.wow";}
    public String getDisplayName(){return "WoW Data";}

    JPanel panel;
    JCheckBox master,gear,consumables,spells,buttons,automatic;
    JLabel size;
    JButton refresh,clear,checkNow;
    JPanel inventory;
    JLabel checkStatus;
    private int revision;
    record Entry(String branch,String name,String details,String build,String date,long bytes){}
    static Entry describe(java.nio.file.Path path,Group group,boolean ptr){
        String branch=ptr?"PTR":"Live";
        String name=switch(group){
            case SPELLS->"Spells and talents";
            case GEAR->"Equipment";
            case CONSUMABLES->"Consumables";
            case BUFFS->"Raid buffs and debuffs";
            case RACIALS->"Racial abilities";
        };
        long bytes=path.toFile().length();
        try(var zip=new java.util.zip.ZipFile(path.toFile())){
            String build=WowUpdates.stamp(zip);
            long time=java.nio.file.Files.getLastModifiedTime(path).toMillis();
            var saved=zip.getEntry("updated-at");
            if(saved!=null)try(var in=zip.getInputStream(saved)){
                time=Long.parseLong(new String(in.readNBytes(32),java.nio.charset.StandardCharsets.UTF_8));
            }
            String date=java.time.Instant.ofEpochMilli(time).atZone(java.time.ZoneId.systemDefault())
                .format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm"));
            String details="";
            if(group==Group.SPELLS){
                var classes=WowData.CLASSES.stream().filter(c->zip.getEntry(branch.toLowerCase(Locale.ROOT)+"-"+c+".tsv")!=null).toList();
                var trees=zip.stream().map(java.util.zip.ZipEntry::getName).filter(k->k.startsWith("tree-layout-"))
                    .map(k->k.substring("tree-layout-".length()).replace('-',' ').replace('_',' ').replaceAll("[^a-zA-Z0-9 ]","")).sorted().toList();
                var parts=new ArrayList<String>();
                var tips=new ArrayList<String>();
                if(!classes.isEmpty()){
                    parts.add("Spells ("+classes.size()+")");
                    tips.add("Classes — "+String.join(", ",classes));
                }
                if(!trees.isEmpty()){
                    parts.add("Talents ("+trees.size()+")");
                    tips.add("Trees — "+String.join(", ",trees));
                }else if(zip.getEntry("tree-view")!=null)parts.add("Talents");
                if(zip.getEntry("tree-omnium")!=null)parts.add("Omnium");
                if(!parts.isEmpty())name=String.join(", ",parts);
                if(!tips.isEmpty())details="<html><body width='320'>"+String.join("<br>",tips)+"</body></html>";
            }else{
                var catalog=zip.getEntry("catalog.tsv");
                if(catalog==null)throw new java.io.IOException();
                try(var in=zip.getInputStream(catalog)){
                    long rows=new String(in.readNBytes(4194304),java.nio.charset.StandardCharsets.UTF_8)
                        .lines().filter(line->!line.isBlank()).count();
                    name+=" ("+rows+")";
                }
            }
            return new Entry(branch,name,details,build.isEmpty()?"Unknown":build,date,bytes);
        }catch(java.io.IOException|IllegalArgumentException ex){
            return new Entry(branch,name,"","Unreadable","—",bytes);
        }
    }
    static java.util.List<Entry> snapshot(){
        var rows=new ArrayList<Entry>();
        for(boolean ptr:new boolean[]{false,true}){
            int before=rows.size();
            for(var group:new Group[]{Group.SPELLS,Group.GEAR,Group.CONSUMABLES,Group.BUFFS,Group.RACIALS}){
                var path=WowData.archive(WowData.key(group,ptr));
                if(java.nio.file.Files.isRegularFile(path))rows.add(describe(path,group,ptr));
            }
            if(before==rows.size())rows.add(new Entry(ptr?"PTR":"Live","Nothing downloaded","","—","—",0));
        }
        return rows;
    }
    private void row(int index,String tip,String... cells){
        for(int i=0;i<cells.length;i++){
            var label=new JLabel(cells[i]);
            if(index==0||i==0)label.setFont(label.getFont().deriveFont(Font.BOLD));
            if(i==1&&!tip.isEmpty())label.setToolTipText(tip);
            var c=new GridBagConstraints();
            c.gridx=i;c.gridy=index;c.anchor=GridBagConstraints.LINE_START;
            c.insets=JBUI.insets(3,0,3,i==3?0:16);
            inventory.add(label,c);
        }
    }
    private void display(java.util.List<Entry> entries){
        inventory.removeAll();
        row(0,"","Branch","Cached data","Build","Last updated");
        int index=1;
        String last="";
        long bytes=0;
        for(var e:entries){
            row(index++,e.details,last.equals(e.branch)?"":e.branch,e.name,e.build,e.date);
            last=e.branch;
            bytes+=e.bytes;
        }
        inventory.revalidate();
        inventory.repaint();
        size.setToolTipText(WowData.location().toString());
        size.setText("Shared cache (all projects): "+(bytes<1024?bytes+" B":String.format(Locale.ROOT,bytes<1048576?"%.1f KB":"%.2f MB",
            bytes<1048576?bytes/1024.0:bytes/1048576.0)));
        clear.setEnabled(bytes>0&&!WowUpdates.checking&&WowData.busy.isEmpty());
    }
    private void reload(){
        int ticket=++revision;
        var app=ApplicationManager.getApplication();
        if(app==null){display(snapshot());return;}
        app.executeOnPooledThread(()->{
            var entries=snapshot();
            SwingUtilities.invokeLater(()->{if(panel!=null&&ticket==revision)display(entries);});
        });
    }
    private JCheckBox check(String label,int row,boolean indent){
        var box=new JCheckBox(label);
        box.addActionListener(e->updateControls());
        add(box,row,indent);
        return box;
    }
    private void add(JComponent component,int row,boolean indent){
        var c=new GridBagConstraints();
        c.gridx=0;c.gridy=row;c.anchor=GridBagConstraints.LINE_START;c.weightx=1;
        c.insets=JBUI.insets(3,indent?24:0,3,0);
        panel.add(component,c);
    }
    @Override public JComponent createComponent(){
        panel=new JPanel(new GridBagLayout());
        master=check("Enable WoW Data integration",0,false);
        gear=check("Equipment icons and tooltips",1,true);
        consumables=check("Consumable icons and autocomplete",2,true);
        spells=check("Ability, racial, raid buff, talent and Omnium icons and tooltips",3,true);
        buttons=check("Show download buttons in editor",4,true);
        automatic=check("Update cached data when SimC publishes a new Live or PTR build",5,true);
        automatic.setToolTipText("Check on startup and every 6 hours. Only downloaded data in enabled groups is updated.");
        add(new JLabel("Changes apply to all projects. Disabling integration keeps the cache."),6,false);
        size=new JLabel("Reading shared cache…");
        inventory=new JPanel(new GridBagLayout());
        add(inventory,8,false);
        add(size,7,false);
        var actions=new JPanel(new FlowLayout(FlowLayout.LEADING,JBUI.scale(4),0));
        refresh=new JButton("Refresh cache…");
        clear=new JButton("Clear cache…");
        checkNow=new JButton("Check for updates");
        checkNow.addActionListener(e->WowUpdates.start().request(true));
        checkStatus=new JLabel();
        clear.setEnabled(false);
        actions.add(checkNow);actions.add(refresh);actions.add(clear);
        add(actions,9,false);
        add(checkStatus,10,false);
        refresh.addActionListener(e->chooseFile());
        clear.addActionListener(e->{
            if(Messages.showYesNoDialog(panel,"Clear Live and PTR data for all projects?",
                "SimC WoW Data",Messages.getQuestionIcon())==Messages.YES)WowData.clear(null);
            updateControls();
        });
        var fill=new GridBagConstraints();fill.gridy=11;fill.weighty=1;
        panel.add(Box.createVerticalGlue(),fill);
        reset();
        pages.add(this);
        return panel;
    }
    Options selected(){
        return new Options(master.isSelected(),gear.isSelected(),consumables.isSelected(),spells.isSelected(),buttons.isSelected(),automatic.isSelected());
    }
    void updateControls(){
        var o=selected();
        for(var box:new JCheckBox[]{gear,consumables,spells})box.setEnabled(o.enabled);
        boolean any=o.enabled&&(o.gear||o.consumables||o.spells);
        buttons.setEnabled(any);
        automatic.setEnabled(any);
        boolean ready=any&&!isModified()&&!WowUpdates.checking;
        refresh.setEnabled(ready);
        checkNow.setEnabled(ready);
        checkNow.setToolTipText(isModified()?"Apply changes before checking":"Check enabled, cached groups for newer Live and PTR builds");
        checkStatus.setText(WowUpdates.status);
        if(WowUpdates.checking||!WowData.busy.isEmpty())clear.setEnabled(false);
        refresh.setToolTipText(isModified()?"Apply changes before refreshing":null);
    }
    private void chooseFile(){
        var candidates=new ArrayList<PsiFile>();
        for(Project p:ProjectManager.getInstance().getOpenProjects()){
            if(p.isDisposed())continue;
            for(var vf:FileEditorManager.getInstance(p).getSelectedFiles()){
                if(!"simc".equalsIgnoreCase(vf.getExtension()))continue;
                var file=PsiManager.getInstance(p).findFile(vf);
                if(file!=null&&file.getLanguage()==Simc.LANG)candidates.add(file);
            }
        }
        if(candidates.isEmpty()){
            Messages.showInfoMessage(panel,"Select a .simc file in the editor first.","SimC WoW Data");
            return;
        }
        int index=0;
        if(candidates.size()>1){
            var paths=candidates.stream().map(f->f.getVirtualFile().getPresentableUrl()).toArray(String[]::new);
            index=Messages.showChooseDialog(candidates.get(0).getProject(),"Choose the profile or APL to refresh.","SimC WoW Data",null,paths,paths[0]);
        }
        if(index<0)return;
        var file=candidates.get(index);
        var editor=FileEditorManager.getInstance(file.getProject()).getSelectedTextEditor();
        WowData.manage(file.getProject(),file,editor==null?0:editor.getCaretModel().getOffset(),false);
    }
    @Override public void reset(){
        if(panel==null)return;
        var o=current;
        master.setSelected(o.enabled);gear.setSelected(o.gear);consumables.setSelected(o.consumables);
        spells.setSelected(o.spells);buttons.setSelected(o.buttons);
        automatic.setSelected(o.automatic);
        reload();
        updateControls();
    }
    @Override public boolean isModified(){return panel!=null&&!current.equals(selected());}
    @Override public void apply(){
        if(!isModified())return;
        var options=selected();
        options.persist();
        current=options;
        WowData.cancelDisabled();
        if(options.enabled&&options.automatic)WowUpdates.start().request();
        WowData.invalidate();
        updateControls();
    }
    @Override public void disposeUIResources(){
        pages.remove(this);
        revision++;inventory=null;checkNow=null;checkStatus=null;
        panel=null;master=gear=consumables=spells=buttons=automatic=null;size=null;refresh=clear=null;
    }
}
