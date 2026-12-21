package lab.simc;

import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.*;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.util.ui.FormBuilder;
import javax.swing.*;
import java.awt.*;
import java.io.IOException;
import java.nio.file.*;
import java.util.UUID;
import lab.simc.EngineCatalog.Engine;

final class EngineManager extends JPanel {
    private final DefaultListModel<Engine> entries=new DefaultListModel<>();
    private final JList<Engine> list=new JList<>(entries);
    private final JLabel path=new JLabel(" "),live=new JLabel(" "),ptr=new JLabel(" ");
    private final Project project;
    private int generation;
    private boolean readable;
    EngineManager(Project project){
        super(new BorderLayout(6,5));
        this.project=project;
        list.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        list.setVisibleRowCount(4);
        list.addListSelectionListener(event->{if(!event.getValueIsAdjusting())refresh();});
        add(new JBScrollPane(list),BorderLayout.CENTER);
        JPanel actions=new JPanel(new GridLayout(0,1,2,2));
        button(actions,"Add…",()->edit(null));
        button(actions,"Edit…",()->{if(list.getSelectedValue()!=null)edit(list.getSelectedValue());});
        button(actions,"Remove",()->{
            Engine e=list.getSelectedValue();
            if(e!=null&&Messages.showYesNoDialog(project,"Remove "+e.name()+" from the list? Bound simulations will require a new selection. The executable will stay on disk.",
                "Remove Engine",Messages.getQuestionIcon())==Messages.YES){
                entries.removeElement(e);
                if(!entries.isEmpty())list.setSelectedIndex(0);
            }
        });
        button(actions,"Refresh",this::refresh);
        add(actions,BorderLayout.EAST);
        JPanel info=new JPanel(new GridLayout(3,1,0,3));
        for(JLabel label:new JLabel[]{path,live,ptr}){
            label.setPreferredSize(new Dimension(710,22));
            label.putClientProperty("html.disable",true);
            info.add(label);
        }
        add(info,BorderLayout.SOUTH);
        try{
            entries.addAll(EngineCatalog.load(EngineCatalog.location()));
            readable=true;
            if(!entries.isEmpty())list.setSelectedIndex(0);
            else refresh();
        }catch(IOException ex){path.setText(ex.getMessage());}
    }
    private void button(JPanel panel,String title,Runnable run){
        JButton b=new JButton(title);
        b.addActionListener(event->run.run());
        panel.add(b);
    }
    void save()throws IOException{
        if(!readable)throw new IOException("Cannot overwrite an unreadable engine list.");
        EngineCatalog.save(EngineCatalog.location(),java.util.Collections.list(entries.elements()));
    }
    private void edit(Engine current){
        JTextField name=new JTextField(current==null?"":current.name());
        var input=EngineSettings.field(project,"exe",current==null?"":current.path().toString());
        DialogWrapper dialog=new DialogWrapper(project){
            {setTitle(current==null?"Add SimulationCraft Engine":"Edit SimulationCraft Engine");init();}
            protected JComponent createCenterPanel(){
                return FormBuilder.createFormBuilder().addLabeledComponent("Name",name)
                    .addLabeledComponent("Trusted CLI",input)
                    .addComponent(new JLabel("The selected executable will run to check Live and PTR versions.")).getPanel();
            }
            protected ValidationInfo doValidate(){
                String title=name.getText().strip(),value=input.getText().strip();
                if(title.isEmpty()||title.length()>64||title.startsWith("<"))return new ValidationInfo("Enter a name of up to 64 characters.",name);
                for(Engine other:java.util.Collections.list(entries.elements()))
                    if(other!=current&&other.name().equalsIgnoreCase(title))return new ValidationInfo("Name already in use.",name);
                if(value.isEmpty()||!EngineSettings.valid(value))return new ValidationInfo("Choose a trusted .exe file.",input);
                return null;
            }
        };
        if(!dialog.showAndGet())return;
        Engine e=new Engine(current==null?UUID.randomUUID().toString():current.id(),name.getText().strip(),Path.of(input.getText().strip()));
        if(current==null)entries.addElement(e);else entries.set(entries.indexOf(current),e);
        if(e.equals(list.getSelectedValue()))refresh();else list.setSelectedValue(e,true);
    }
    private void refresh(){
        int ticket=++generation;
        Engine e=list.getSelectedValue();
        path.setText(e==null?"Add a trusted SimC executable to use it in individual simulations.":e.path().toString());
        path.setToolTipText(path.getText());
        live.setText(" ");ptr.setText(" ");
        if(e==null)return;
        for(String mode:new String[]{"live","ptr"}){
            JLabel label=mode.equals("live")?live:ptr;
            label.setText("Checking "+mode+"…");
            ApplicationManager.getApplication().executeOnPooledThread(()->{
                String text;
                try{text=EngineCatalog.probe(e.path(),mode);}
                catch(Exception ex){text=mode.toUpperCase(java.util.Locale.ROOT)+" · "+ex.getMessage();}
                String result=text;
                SwingUtilities.invokeLater(()->{if(ticket==generation){label.setText(result);label.setToolTipText(result);}});
            });
        }
    }
}
