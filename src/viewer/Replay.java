package lab.simc;

import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.progress.*;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.ui.Messages;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.MessageDigest;
import java.util.*;
import java.util.regex.*;

final class Replay {
    private static final Pattern PROGRESS=Pattern.compile("Overall\\s+([0-9.]+)%");
    private static final Pattern HASH=Pattern.compile("(?im)^SHA256 ([0-9a-f]{64})\\s*$");
    static String recorded(Path dir)throws IOException{
        Path file=dir.resolve("engine.sha256");
        if(ReportStore.file(file))return Files.readString(file).strip();
        try(var files=Files.newDirectoryStream(dir,"*.command.txt")){
            for(Path path:files)if(ReportStore.file(path)){
                Matcher m=HASH.matcher(Files.readString(path));
                if(m.find())return m.group(1);
            }
        }
        throw new IOException("No engine fingerprint in this snapshot.");
    }
    static Path match(String hash,Collection<Path> candidates)throws Exception{
        for(Path path:candidates){
            if(!LabFiles.valid(path))continue;
            MessageDigest digest=MessageDigest.getInstance("SHA-256");
            try(var in=Files.newInputStream(path)){
                byte[] buffer=new byte[65536];
                int n;
                while((n=in.read(buffer))>0)digest.update(buffer,0,n);
            }
            if(HexFormat.of().formatHex(digest.digest()).equalsIgnoreCase(hash))return path;
        }
        throw new IOException("No matching executable. Add the original SimC build in Tools > SimulationCraft Engine. SHA-256 "+hash);
    }
    static void start(Project project,ReportStore.Run run,boolean resume){
        if(!TrustedProjects.isProjectTrusted(project))return;
        String action=resume?"Resume":"Rerun";
        new Task.Backgroundable(project,action+" · "+run.group(),true){
            String result;
            @Override public void run(ProgressIndicator indicator){
                indicator.setText("Checking saved inputs and engine…");
                Path root=Path.of(project.getBasePath());
                try(var session=RunControls.begin(project)){
                    var store=new ReportStore(root);
                    store.validate(run.dir());
                    var paths=new LinkedHashSet<Path>();
                    try{paths.add(EngineSettings.defaultEngine(project));}catch(IOException ignored){}
                    for(var entry:EngineCatalog.load(EngineCatalog.location()))paths.add(entry.path());
                    Path engine=match(recorded(run.dir()),paths);
                    Path runner=LabFiles.runner(Path.of(PathManager.getSystemPath()));
                    indicator.checkCanceled();
                    var process=new ProcessBuilder(runner.toString(),"--project",root.toString(),"--simc",engine.toString(),
                        resume?"--resume":"--rerun",run.id(),"--no-open","--control",session.signal.toString()).directory(root.toFile()).redirectErrorStream(true).start();
                    Deque<String> tail=new ArrayDeque<>();
                    try(var in=process.inputReader(StandardCharsets.UTF_8)){
                        while(true){
                            indicator.checkCanceled();
                            if(!in.ready()&&process.isAlive()){Thread.sleep(150);continue;}
                            String line=in.readLine();
                            if(line==null)break;
                            if(tail.size()==8)tail.removeFirst();
                            tail.addLast(line);
                            var progress=PROGRESS.matcher(line);
                            if(progress.find()){
                                indicator.setIndeterminate(false);
                                indicator.setFraction(Double.parseDouble(progress.group(1))/100);
                                indicator.setText(line);
                            }else if(line.startsWith("Preflight")||line.startsWith("Simulation "))indicator.setText(line);
                            else if(line.startsWith("Plan:")||line.startsWith("Resume:"))indicator.setText2(line);
                            if(line.endsWith("index.html")){
                                Path dir=Path.of(line).getParent();
                                if(dir!=null&&dir.getFileName().toString().matches(ReportStore.RUN))result=dir.getFileName().toString();
                            }
                        }
                        if(process.waitFor()!=0||result==null)throw new IOException(String.join("\n",tail));
                    }finally{
                        if(process.isAlive()){
                            var children=process.descendants().toList();
                            process.destroyForcibly();
                            children.forEach(ProcessHandle::destroyForcibly);
                        }
                    }
                }catch(com.intellij.openapi.progress.ProcessCanceledException canceled){throw canceled;}
                catch(Exception e){throw new RuntimeException(e.getMessage(),e);}
            }
            @Override public void onThrowable(Throwable e){
                RunControls.finished(project,run.group(),false);
                if(!project.isDisposed())Messages.showErrorDialog(project,String.valueOf(e.getMessage()),action+" failed");
            }
            @Override public void onSuccess(){
                RunControls.finished(project,run.group(),true);
                if(result!=null&&!project.isDisposed())Reports.open(project,result,"index");
            }
            @Override public void onFinished(){
                if(!project.isDisposed())Reports.afterRun(project);
            }
        }.queue();
    }
}
