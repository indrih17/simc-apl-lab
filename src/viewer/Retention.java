package lab.simc;

import com.intellij.ide.util.PropertiesComponent;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import java.awt.*;
import java.nio.file.*;
import java.time.*;
import java.time.format.DateTimeFormatter;
import java.util.*;
import java.util.List;
import javax.swing.*;
import lab.simc.ReportStore.Run;

record Retention(int keep,int days,int gib,boolean incomplete) {
    private static String key(Project project){return "lab.simc.retention."+project.getLocationHash();}
    static Retention read(Project project){
        String[] parts=PropertiesComponent.getInstance().getValue(key(project),"0,0,0,false").split(",");
        try{return new Retention(Integer.parseInt(parts[0]),Integer.parseInt(parts[1]),Integer.parseInt(parts[2]),Boolean.parseBoolean(parts[3]));}
        catch(RuntimeException e){return new Retention(0,0,0,false);}
    }
    boolean enabled(){return keep>0||days>0||gib>0||incomplete;}
    List<Run> candidates(List<Run> runs,LocalDateTime now){
        String cutoff=days>0?now.minusDays(days).format(DateTimeFormatter.ofPattern("yyyyMMdd-HHmmss")):"";
        Map<String,Integer> ranks=new HashMap<>();
        long size=runs.stream().mapToLong(Run::bytes).sum();
        List<Run> remove=new ArrayList<>(),eligible=new ArrayList<>();
        boolean latest=true;
        for(Run r:runs){
            boolean protect=latest&&r.complete();
            if(r.complete())latest=false;
            if(r.pinned())continue;
            if(!r.complete()){
                if(incomplete&&r.low()&&ReportStore.file(r.dir().resolve("run.plan"))){
                    remove.add(r);size-=r.bytes();
                }
                continue;
            }
            int rank=ranks.merge(r.group(),1,Integer::sum);
            if(protect)continue;
            if((keep>0&&rank>keep)||r.id().compareTo(cutoff)<0){
                remove.add(r);size-=r.bytes();
            }else eligible.add(r);
        }
        Collections.reverse(eligible);
        for(Run r:eligible){
            if(gib<=0||size<=gib*1073741824L)break;
            remove.add(r);size-=r.bytes();
        }
        return remove;
    }
    static void configure(Project p,JComponent parent,ReportStore.Snapshot snapshot){
        if(!TrustedProjects.isProjectTrusted(p))return;
        var current=read(p);
        var count=new JSpinner(new SpinnerNumberModel(current.keep,0,100000,1));
        var age=new JSpinner(new SpinnerNumberModel(current.days,0,36500,1));
        var space=new JSpinner(new SpinnerNumberModel(current.gib,0,100000,1));
        var partial=new JCheckBox("Recycle unfinished runs below 70% with a recorded plan",current.incomplete);
        var form=new JPanel(new GridLayout(0,2,8,6));
        form.add(new JLabel("Keep per configuration"));form.add(count);
        form.add(new JLabel("Maximum age (days)"));form.add(age);
        form.add(new JLabel("History size limit (GiB)"));form.add(space);
        Object[] body={"After each run, move matching reports to the Recycle Bin.","Zero disables a limit. The size limit applies across all groups.",form,partial,
            "Pinned reports, known failures, partial runs at 70% or more","and the newest completed report are protected."};
        if(JOptionPane.showConfirmDialog(parent,body,"Automatic Cleanup",JOptionPane.OK_CANCEL_OPTION,JOptionPane.PLAIN_MESSAGE)!=JOptionPane.OK_OPTION)return;
        try{count.commitEdit();age.commitEdit();space.commitEdit();}catch(java.text.ParseException e){Messages.showErrorDialog(p,"Invalid limit.","Automatic Cleanup");return;}
        var rule=new Retention((int)count.getValue(),(int)age.getValue(),(int)space.getValue(),partial.isSelected());
        if(rule.enabled()){
            var matches=rule.candidates(snapshot.runs(),LocalDateTime.now());
            String msg="Currently matches "+matches.size()+" reports ("+ReportStore.size(matches.stream().mapToLong(Run::bytes).sum())+").\nEnable automatic cleanup starting with the next run?";
            if(Messages.showYesNoDialog(p,msg,"Automatic Cleanup",Messages.getWarningIcon())!=Messages.YES)return;
        }
        PropertiesComponent.getInstance().setValue(key(p),rule.keep+","+rule.days+","+rule.gib+","+rule.incomplete);
    }
    static void apply(Project p,Runnable refresh){
        var rule=read(p);
        if(!rule.enabled()||!TrustedProjects.isProjectTrusted(p)){refresh.run();return;}
        String root=p.getBasePath();
        ApplicationManager.getApplication().executeOnPooledThread(()->{
            List<Run> removed=new ArrayList<>();
            try{
                var store=new ReportStore(Path.of(root));
                var snapshot=store.scan();
                if(!snapshot.busy()){
                    var matches=rule.candidates(snapshot.runs(),LocalDateTime.now());
                    if(!matches.isEmpty())store.remove(matches,path->{
                        boolean moved=Desktop.getDesktop().moveToTrash(path.toFile());
                        if(moved)removed.add(matches.get(removed.size()));
                        return moved;
                    });
                }
            }catch(Exception e){
                ApplicationManager.getApplication().invokeLater(()->{if(!p.isDisposed())Messages.showErrorDialog(p,String.valueOf(e.getMessage()),"Automatic Cleanup");});
            }finally{
                ApplicationManager.getApplication().invokeLater(()->{
                    if(!p.isDisposed()){Reports.syncTabs(p,removed,true,"");refresh.run();}
                });
            }
        });
    }
}
