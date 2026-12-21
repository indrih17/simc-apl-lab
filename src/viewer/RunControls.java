package lab.simc;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import java.awt.*;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.nio.file.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.swing.*;

final class RunControls implements AutoCloseable {
    private static final ConcurrentHashMap<Project,RunControls> active=new ConcurrentHashMap<>();
    private static final Logger LOG=Logger.getInstance(RunControls.class);
    private static final String NOTIFY="lab.simc.notifyWindows";
    final Path signal;
    private final Project project;
    private volatile boolean paused;

    private RunControls(Project p)throws IOException{
        project=p;
        signal=Files.createTempDirectory("simc-control-").resolve("pause");
    }
    static RunControls begin(Project p)throws IOException{
        RunControls run=new RunControls(p);
        if(active.putIfAbsent(p,run)!=null){
            run.close();
            throw new IOException("A simulation is already running in this project.");
        }
        return run;
    }
    private synchronized void toggle(){
        if(active.get(project)!=this)return;
        try{
            if(paused)Files.deleteIfExists(signal);
            else Files.createFile(signal);
            paused=!paused;
        }catch(IOException ex){Messages.showErrorDialog(project,ex.getMessage(),"Simulation control");}
    }
    public synchronized void close(){
        active.remove(project,this);
        try{
            Files.deleteIfExists(signal);
            Files.deleteIfExists(signal.getParent());
        }catch(IOException ex){LOG.warn(ex);}
    }
    static void add(Project p,JPanel panel){
        JButton button=new JButton("Pause");
        Runnable refresh=()->{
            var run=active.get(p);
            button.setEnabled(run!=null);
            button.setText(run!=null&&run.paused?"Continue":"Pause");
        };
        button.addActionListener(e->{
            var run=active.get(p);
            if(run!=null)run.toggle();
            refresh.run();
        });
        var timer=new javax.swing.Timer(400,e->refresh.run());
        button.addHierarchyListener(e->{
            if(button.isShowing()){refresh.run();timer.start();}
            else timer.stop();
        });
        refresh.run();
        panel.add(button);
        var prefs=PropertiesComponent.getInstance(p);
        var notify=new JCheckBox("Windows notifications",prefs.getBoolean(NOTIFY,true));
        notify.addActionListener(e->prefs.setValue(NOTIFY,notify.isSelected(),true));
        panel.add(notify);
    }
    static void finished(Project project,String name,boolean ok){
        SwingUtilities.invokeLater(()->{
            if(project.isDisposed()||!PropertiesComponent.getInstance(project).getBoolean(NOTIFY,true))return;
            try{showMessage(name,ok);}catch(AWTException|RuntimeException ex){LOG.warn("Windows notification unavailable",ex);}
        });
    }
    static void showMessage(String name,boolean ok)throws AWTException{
        if(!SystemTray.isSupported())return;
        SystemTray tray=SystemTray.getSystemTray();
        BufferedImage image=new BufferedImage(32,32,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g=image.createGraphics();
        g.setColor(ok?new Color(0x148465):new Color(0xb34730));
        g.fillRoundRect(0,0,32,32,8,8);
        g.setColor(Color.WHITE);
        for(int i=0;i<3;i++)g.fillRect(6+7*i,18-6*i,5,8+6*i);
        g.dispose();
        TrayIcon icon=new TrayIcon(image,"SimC APL Lab");
        icon.setImageAutoSize(true);
        tray.add(icon);
        var cleanup=new javax.swing.Timer(15000,e->tray.remove(icon));
        cleanup.setRepeats(false);
        cleanup.start();
        icon.displayMessage("SimC APL Lab",name+(ok?" — simulation completed":" — simulation failed"),
            ok?TrayIcon.MessageType.INFO:TrayIcon.MessageType.ERROR);
    }
}
