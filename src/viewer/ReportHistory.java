package lab.simc;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.actionSystem.ActionManager;
import com.intellij.openapi.actionSystem.DefaultActionGroup;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.options.ShowSettingsUtil;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.treeStructure.Tree;
import java.awt.*;
import java.awt.event.*;
import java.nio.file.*;
import java.util.*;
import java.util.List;
import java.util.function.Consumer;
import javax.swing.*;
import javax.swing.tree.*;
import lab.simc.ReportStore.Run;

final class ReportHistory extends JPanel {
    private final Project project;
    private final Tree tree=new Tree();
    private final JLabel summary=new JLabel("Loading reports…");
    private final JButton refresh=new JButton("Refresh"),clean=new JButton("Clean up…");
    private ReportStore store;
    private ReportStore.Snapshot snapshot;
    private boolean working,again;
    private record Group(String name,String path,String label,int count,long bytes){
        public String toString(){return label+" ("+count+") · "+ReportStore.size(bytes);}
    }
    private record Page(Run run,String id){public String toString(){return id;}}
    ReportHistory(Project project){
        super(new BorderLayout());
        this.project=project;
        JPanel top=new JPanel(new FlowLayout(FlowLayout.LEADING,6,3));
        top.add(refresh);top.add(clean);
        JPanel controls=new JPanel(new FlowLayout(FlowLayout.LEADING,6,3));
        RunControls.add(project,controls);
        JPanel toolbar=new JPanel(new BorderLayout());
        toolbar.add(top,BorderLayout.NORTH);
        toolbar.add(controls,BorderLayout.SOUTH);
        add(toolbar,BorderLayout.NORTH);
        summary.setBorder(BorderFactory.createEmptyBorder(5,8,5,8));
        JPanel footer=new JPanel(new BorderLayout());
        footer.add(summary,BorderLayout.NORTH);
        footer.add(shortcuts(),BorderLayout.SOUTH);
        add(footer,BorderLayout.SOUTH);
        tree.setModel(new DefaultTreeModel(new DefaultMutableTreeNode()));
        tree.setRootVisible(false);tree.setShowsRootHandles(true);
        tree.getSelectionModel().setSelectionMode(TreeSelectionModel.SINGLE_TREE_SELECTION);
        tree.setCellRenderer(new DefaultTreeCellRenderer(){
            @Override public Component getTreeCellRendererComponent(JTree t,Object value,boolean selected,boolean expanded,boolean leaf,int row,boolean focus){
                super.getTreeCellRendererComponent(t,value,selected,expanded,leaf,row,focus);
                if(value instanceof DefaultMutableTreeNode node){
                    if(node.getUserObject() instanceof Run)setIcon(AllIcons.General.History);
                    if(node.getUserObject() instanceof Page)setIcon(LabIcons.REPORT);
                }
                putClientProperty("html.disable",Boolean.TRUE);
                return this;
            }
        });
        add(new JBScrollPane(tree),BorderLayout.CENTER);
        refresh.addActionListener(e->reload());
        clean.addActionListener(e->cleanup(null));
        tree.addMouseListener(new MouseAdapter(){
            public void mousePressed(MouseEvent e){popup(e);}
            public void mouseReleased(MouseEvent e){popup(e);}
            public void mouseClicked(MouseEvent e){
                if(SwingUtilities.isLeftMouseButton(e)&&e.getClickCount()==2&&tree.getPathForLocation(e.getX(),e.getY())!=null)open();
            }
        });
        bind("F2",()->{if(selected() instanceof Run r)rename(r);});
        bind("DELETE",()->{if(selected() instanceof Run r&&!r.pinned())remove(List.of(r));});
        bind("ENTER",this::open);
        bind("F5",this::reload);
        reload();
    }
    private JPanel shortcuts(){
        JPanel bar=new JPanel(new GridLayout(1,2,6,0));
        bar.setBorder(com.intellij.util.ui.JBUI.Borders.empty(0,6,6,6));
        JButton settings=new JButton("Settings",AllIcons.General.Settings);
        settings.addActionListener(e->{
            var popup=new JPopupMenu();
            menu(popup,"WoW Data and Cache…",()->ShowSettingsUtil.getInstance().editConfigurable(project,new WowSettings()));
            menu(popup,"SimulationCraft Engine…",()->EngineSettings.show(project));
            popup.addSeparator();
            var limits=popup.add("Auto cleanup…");
            limits.setEnabled(!working&&snapshot!=null&&TrustedProjects.isProjectTrusted(project));
            limits.addActionListener(event->Retention.configure(project,this,snapshot));
            popup.show(settings,0,-popup.getPreferredSize().height);
        });
        JButton simulations=new JButton("Simulation",AllIcons.General.ArrowDown);
        simulations.setHorizontalTextPosition(SwingConstants.LEADING);
        simulations.addActionListener(e->{
            var manager=ActionManager.getInstance();
            var group=new DefaultActionGroup();
            for(String id:List.of("SimcLab.NewSimulation","SimcLab.EditSimulation","SimcLab.Duplicate"))
                group.add(manager.getAction(id));
            var popup=manager.createActionPopupMenu("SimcLab.History",group);
            popup.getComponent().show(simulations,0,simulations.getHeight());
        });
        bar.add(settings);
        bar.add(simulations);
        return bar;
    }
    private void bind(String key,Runnable action){
        tree.getInputMap().put(KeyStroke.getKeyStroke(key),key);
        tree.getActionMap().put(key,new AbstractAction(){public void actionPerformed(ActionEvent e){action.run();}});
    }
    private Object selected(){
        return tree.getLastSelectedPathComponent() instanceof DefaultMutableTreeNode n?n.getUserObject():null;
    }
    private void open(){
        Object item=selected();
        if(item instanceof Run r&&r.complete())Reports.open(project,r.id(),"index");
        else if(item instanceof Page p)Reports.open(project,p.run().id(),p.id());
        else if(item instanceof Run r&&r.pages().isEmpty())folder(r);
        else if(tree.getSelectionPath()!=null)tree.expandPath(tree.getSelectionPath());
    }
    private void folder(Run r){try{Desktop.getDesktop().open(r.dir().toFile());}catch(Exception e){error(e.toString());}}
    private void menu(JPopupMenu m,String label,Runnable fn){
        m.add(label).addActionListener(e->fn.run());
    }
    private void popup(MouseEvent e){
        if(!e.isPopupTrigger()||working)return;
        TreePath path=tree.getPathForLocation(e.getX(),e.getY());
        if(path==null)return;
        tree.setSelectionPath(path);
        JPopupMenu m=new JPopupMenu();
        if(selected() instanceof Group g&&g.name()!=null){
            menu(m,"Clean up "+g.name()+"…",()->cleanup(g.name()));
        }else if(selected() instanceof Run r){
            if(r.complete()){
                menu(m,"Open report",this::open);
                menu(m,"Open in browser",()->Reports.open(project,r.id(),"index",true));
            }
            if(!snapshot.busy()&&r.total()>0&&r.id().endsWith("-sim")){
                if(!r.complete())menu(m,"Resume from snapshot",()->Replay.start(project,r,true));
                menu(m,"Rerun from snapshot",()->Replay.start(project,r,false));
            }
            menu(m,"Show in Explorer",()->folder(r));
            m.addSeparator();
            menu(m,"Rename…   F2",()->rename(r));
            menu(m,r.pinned()?"Unpin":"Pin",()->save(r,r.alias(),!r.pinned()));
            m.addSeparator();
            if(!r.pinned())menu(m,"Move to Recycle Bin…   Del",()->remove(List.of(r)));
            menu(m,"Clean up this group…",()->cleanup(r.group()));
        }else if(selected() instanceof Page p){
            menu(m,"Open result",this::open);
            menu(m,"Show in Explorer",()->folder(p.run()));
        }
        m.show(tree,e.getX(),e.getY());
    }
    private void rename(Run r){
        if(working)return;
        String s=Messages.showInputDialog(project,"Report name (leave empty to reset)","Rename Report",null,r.alias(),null);
        if(s==null)return;
        if(s.length()>120||s.chars().anyMatch(Character::isISOControl)){
            error("Use up to 120 characters on one line.");return;
        }
        save(r,s,r.pinned());
    }
    private void save(Run r,String s,boolean pin){
        change(false,s.strip(),()->{store.save(r,s,pin);return List.of(r);});
    }
    private void cleanup(String group){
        if(working||snapshot==null)return;
        JComboBox<String> mode=new JComboBox<>(new String[]{"Older completed reports","Incomplete below 70%","All unpinned completed reports"});
        JSpinner keep=new JSpinner(new SpinnerNumberModel(20,1,100000,1));
        mode.addActionListener(e->keep.setEnabled(mode.getSelectedIndex()==0));
        JPanel options=new JPanel(new GridLayout(0,1,3,4));
        options.add(new JLabel(group==null?"All configurations":"Configuration: "+group));
        options.add(mode);options.add(new JLabel("Keep newest unpinned reports per configuration"));options.add(keep);
        options.add(new JLabel("Pinned reports and known failures are excluded."));
        if(JOptionPane.showConfirmDialog(this,options,"Preview Cleanup",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION)return;
        try{keep.commitEdit();}catch(java.text.ParseException e){error("Enter a valid number.");return;}
        remove(ReportStore.candidates(snapshot.runs(),group,mode.getSelectedIndex()==0?(int)keep.getValue():0,mode.getSelectedIndex()==1));
    }
    private void remove(List<Run> runs){
        if(working||snapshot==null)return;
        if(snapshot.busy()){error("Reports are in use. Refresh after the simulation finishes.");return;}
        if(runs.isEmpty()){Messages.showInfoMessage(project,"No matching reports.","Report History");return;}
        JTextArea preview=new JTextArea(Math.min(14,runs.size()+1),50);
        preview.setEditable(false);
        for(Run r:runs)preview.append(r.group()+" · "+r+"  ["+r.id()+"]\n");
        preview.setCaretPosition(0);
        Object[] message={"Move "+runs.size()+" report folder(s) to the Recycle Bin?  "+ReportStore.size(runs.stream().mapToLong(Run::bytes).sum()),
            "Includes input snapshots, logs and all results inside each folder.",new JBScrollPane(preview)};
        if(JOptionPane.showOptionDialog(this,message,"Confirm Cleanup",JOptionPane.YES_NO_OPTION,JOptionPane.WARNING_MESSAGE,null,
            new String[]{"Move to Recycle Bin","Cancel"},"Cancel")!=0)return;
        change(true,"",()->{store.remove(runs,p->Desktop.getDesktop().moveToTrash(p.toFile()));return runs;});
    }
    private void error(String s){Messages.showErrorDialog(project,s,"Report History");}
    private void change(boolean deleted,String name,java.util.concurrent.Callable<List<Run>> task){
        if(working||!TrustedProjects.isProjectTrusted(project))return;
        background(task,changed->{Reports.syncTabs(project,changed,deleted,name);reload();},true);
    }
    void reload(){
        if(working){again=true;return;}
        if(!TrustedProjects.isProjectTrusted(project)){summary.setText("Trust this project to browse reports.");return;}
        String base=project.getBasePath();
        background(()->{
            store=new ReportStore(Path.of(base));
            return store.scan();
        },this::render,false);
    }
    private <T> void background(java.util.concurrent.Callable<T> task,Consumer<T> success,boolean recover){
        working=true;refresh.setEnabled(false);clean.setEnabled(false);
        ApplicationManager.getApplication().executeOnPooledThread(()->{
            try{
                T result=task.call();
                SwingUtilities.invokeLater(()->finish(()->success.accept(result)));
            }catch(Exception e){
                SwingUtilities.invokeLater(()->finish(()->{
                    summary.setText("Could not update reports");
                    error(e.getMessage()==null?e.toString():e.getMessage());
                    if(recover)reload();
                }));
            }
        });
    }
    private void finish(Runnable action){
        if(project.isDisposed())return;
        working=false;refresh.setEnabled(true);
        action.run();
        if(again&&!working){again=false;reload();}
    }
    private void render(ReportStore.Snapshot data){
        boolean first=snapshot==null;
        snapshot=data;
        Set<String> expanded=new HashSet<>();
        for(int i=0;i<tree.getRowCount();i++)if(tree.isExpanded(i)){
            Object x=((DefaultMutableTreeNode)tree.getPathForRow(i).getLastPathComponent()).getUserObject();
            if(x instanceof Group g)expanded.add(g.path());
        }
        Object old=selected();
        DefaultMutableTreeNode root=new DefaultMutableTreeNode(),selection=null;
        Map<String,List<Run>> groups=new LinkedHashMap<>();
        var nodes=new LinkedHashMap<String,DefaultMutableTreeNode>();
        String firstGroup=null;
        for(Run r:data.runs()){
            Path relative=store.root.relativize(r.dir().getParent());
            var parts=relative.toString().isBlank()?List.of(r.group()):java.util.stream.StreamSupport.stream(relative.spliterator(),false).map(Path::toString).toList();
            var parent=root;
            String path="";
            for(int i=0;i<parts.size();i++){
                String label=parts.get(i);
                path+="/"+label;
                var node=nodes.get(path);
                if(node==null){
                    node=new DefaultMutableTreeNode(new Group(null,path,label,0,0));
                    nodes.put(path,node);
                    parent.add(node);
                }
                var g=(Group)node.getUserObject();
                node.setUserObject(new Group(i==parts.size()-1?r.group():g.name(),path,label,g.count()+1,g.bytes()+r.bytes()));
                parent=node;
            }
            if(firstGroup==null)firstGroup=path;
            groups.computeIfAbsent(path,k->new ArrayList<>()).add(r);
        }
        for(var entry:groups.entrySet()){
            List<Run> runs=entry.getValue();
            DefaultMutableTreeNode parent=nodes.get(entry.getKey());
            runs.sort(Comparator.comparing(Run::pinned).reversed());
            for(Run r:runs){
                DefaultMutableTreeNode node=new DefaultMutableTreeNode(r);
                parent.add(node);
                if(old instanceof Run prior&&prior.id().equals(r.id()))selection=node;
                for(String id:r.pages())node.add(new DefaultMutableTreeNode(new Page(r,id)));
            }
        }
        tree.setModel(new DefaultTreeModel(root));
        for(var entry:nodes.entrySet()){
            if((first&&entry.getKey().equals(firstGroup))||expanded.contains(entry.getKey()))
                tree.expandPath(new TreePath(entry.getValue().getPath()));
        }
        if(selection!=null)tree.setSelectionPath(new TreePath(selection.getPath()));
        summary.setText(data.runs().size()+" reports · "+ReportStore.size(data.runs().stream().mapToLong(Run::bytes).sum())
            +(data.busy()?" · In use":"")+(data.skipped().isEmpty()?"":" · Skipped "+data.skipped().size()));
        summary.setToolTipText(String.join(" | ",data.skipped()));
        clean.setEnabled(!data.busy()&&!data.runs().isEmpty());
    }
}
