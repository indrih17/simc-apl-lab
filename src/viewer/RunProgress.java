package lab.simc;

import com.intellij.execution.process.*;
import com.intellij.openapi.progress.*;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.regex.Pattern;

final class RunProgress extends ProcessAdapter {
    private static final Pattern OVERALL=Pattern.compile("^Overall\\s+([0-9.]+)%\\s*\\|\\s*(.*)$");
    private final CountDownLatch done=new CountDownLatch(1);
    private final StringBuilder pending=new StringBuilder();
    private double fraction=-1;
    private String text="Preparing simulation…",details="";
    synchronized void line(String line){
        var match=OVERALL.matcher(line);
        if(match.matches()){
            try{fraction=Math.max(fraction,Math.min(1,Double.parseDouble(match.group(1))/100));}
            catch(NumberFormatException ignored){return;}
            text="Overall "+match.group(1)+"%";
            details=match.group(2);
        }else if(line.startsWith("Preflight")||line.startsWith("Simulation paused")||line.startsWith("Simulation resumed")){
            text=line;
        }else if(line.startsWith("Plan:"))details=line;
    }
    @Override public synchronized void onTextAvailable(ProcessEvent event,Key outputType){
        pending.append(event.getText());
        int start=0;
        for(int i=0;i<pending.length();i++)if(pending.charAt(i)=='\n'||pending.charAt(i)=='\r'){
            line(pending.substring(start,i));start=i+1;
        }
        if(start>0)pending.delete(0,start);
        if(pending.length()>16384)pending.delete(0,pending.length()-8192);
    }
    @Override public synchronized void processTerminated(ProcessEvent event){
        if(!pending.isEmpty())line(pending.toString());
        event.getProcessHandler().removeProcessListener(this);
        done.countDown();
    }
    private synchronized void update(ProgressIndicator indicator){
        indicator.setIndeterminate(fraction<0);
        if(fraction>=0)indicator.setFraction(fraction);
        indicator.setText(text);
        indicator.setText2(details);
    }
    static void watch(ProcessHandler handler,Project project,String name){
        var state=new RunProgress();
        handler.addProcessListener(state);
        new Task.Backgroundable(project,"SimC · "+name,false){
            @Override public void run(ProgressIndicator indicator){
                try{
                    while(!project.isDisposed()){
                        state.update(indicator);
                        if(state.done.await(200,TimeUnit.MILLISECONDS)||handler.isProcessTerminated())break;
                    }
                    state.update(indicator);
                }catch(InterruptedException ex){Thread.currentThread().interrupt();}
            }
        }.queue();
    }
}
