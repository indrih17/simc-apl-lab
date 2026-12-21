package lab.simc;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import lab.simc.EngineCatalog.Engine;
import javax.swing.*;
import java.awt.*;
import java.nio.file.*;
import java.io.IOException;
import java.util.List;

final class EnginePicker {
    final JPanel controls=new JPanel(new FlowLayout(FlowLayout.LEADING,5,0));
    final JLabel version=new JLabel(" ");
    private final JComboBox<Engine> engines=new JComboBox<>();
    private final JComboBox<String> data=new JComboBox<>(new String[]{"From details file","Live","PTR"});
    private final Project project;
    private List<Engine> catalog=List.of();
    private int generation;
    private String details=SimulationOptions.DETAILS;
    private boolean loading;
    EnginePicker(Project p,Runnable changed){
        project=p;
        engines.setPrototypeDisplayValue(new Engine("","WildGuardian Extend       ",null));
        controls.add(engines);
        JButton manage=new JButton("Manage…"),check=new JButton("Check version");
        controls.add(manage);controls.add(new JLabel("Game data"));controls.add(data);controls.add(check);
        version.putClientProperty("html.disable",true);
        version.setPreferredSize(new Dimension(690,24));
        engines.addActionListener(event->{if(!loading){refresh();changed.run();}});
        data.addActionListener(event->{if(!loading){refresh();changed.run();}});
        manage.addActionListener(event->{
            String selected=id();
            EngineSettings.show(project);
            populate(selected);
            refresh();
        });
        check.addActionListener(event->preview(true));
    }
    void reset(SimulationOptions options){
        details=options.details();
        populate(options.engineId());
        loading=true;
        data.setSelectedIndex(switch(options.gameData()){case "live"->1;case "ptr"->2;default->0;});
        loading=false;
        refresh();
    }
    private void populate(String selected){
        loading=true;
        try{
            engines.removeAllItems();
            engines.addItem(new Engine("","Project default",null));
            try{catalog=EngineCatalog.load(EngineCatalog.location());}
            catch(IOException ex){catalog=List.of();}
            for(Engine entry:catalog)engines.addItem(entry);
            if(!selected.isEmpty()){
                Engine target=catalog.stream().filter(e->e.id().equals(selected)).findFirst().orElse(null);
                if(target==null){target=new Engine(selected,"Missing engine",null);engines.addItem(target);}
                engines.setSelectedItem(target);
            }
        }finally{loading=false;}
    }
    String id(){return engines.getSelectedItem() instanceof Engine e?e.id():"";}
    String mode(){return switch(data.getSelectedIndex()){case 1->"live";case 2->"ptr";default->"inherit";};}
    void stop(){generation++;}
    void refresh(){preview(false);}
    private void preview(boolean explicit){
        int ticket=++generation;
        if(!TrustedProjects.isProjectTrusted(project)||project.getBasePath()==null)return;
        String id=id(),mode=mode(),file=details;
        List<Engine> entries=catalog;
        Path root=Path.of(project.getBasePath());
        version.setText("Checking version…");
        ApplicationManager.getApplication().executeOnPooledThread(()->{
            String result,tip="";
            try{
                Path path=id.isEmpty()?EngineSettings.defaultEngine(project):EngineCatalog.find(entries,id).path();
                tip=path.toString();
                if(!explicit&&entries.stream().noneMatch(e->e.path().equals(path)))
                    result="Click Check version to run "+path;
                else result=EngineCatalog.probe(path,mode.equals("inherit")?EngineCatalog.inherited(root,file):mode);
            }catch(Exception ex){result="Version unavailable · "+ex.getMessage();}
            String label=result,tooltip=tip;
            SwingUtilities.invokeLater(()->{
                if(ticket==generation&&!project.isDisposed()){
                    version.setText(label);version.setToolTipText(label+"  "+tooltip);
                    engines.setToolTipText(tooltip);
                }
            });
        });
    }
}
