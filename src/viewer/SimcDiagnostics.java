package lab.simc;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.execution.process.*;
import com.intellij.lang.annotation.*;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.project.*;
import com.intellij.openapi.util.*;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.*;
import java.util.*;
import java.util.regex.*;
import java.io.*;
import java.nio.file.*;

public final class SimcDiagnostics implements Annotator,DumbAware {
    private static final Key<List<Failure>> ERRORS=Key.create("simc.failures");
    private static final Key<Object> RUN=Key.create("simc.run.token");
    record Failure(String file,String source,String token,String cause){}
    static final Pattern REASON=Pattern.compile("(?i)(?:Invalid expression|Unable to create action|Unknown action|Invalid 'if' expression:) +'([^']+)'");
    static List<Failure> read(Path report)throws IOException{
        Map<String,String> sources=new HashMap<>();
        for(String file:List.of("apl.simc","comparisons.simc")){
            Path path=report.resolve("Suite").resolve(file);
            if(Files.isRegularFile(path)&&Files.size(path)<2097152)
                sources.put(file,Files.readString(path).replace("\r",""));
        }
        Set<Failure> results=new LinkedHashSet<>();
        try(var logs=Files.newDirectoryStream(report,"*.log")){
            for(Path log:logs)try(var lines=Files.newBufferedReader(log)){
                for(int i=0;i<100;i++){
                    String line=lines.readLine();
                    if(line==null)break;
                    if(!line.contains("Error:"))continue;
                    Matcher match=REASON.matcher(line);
                    if(!match.find())continue;
                    String token=match.group(1);
                    String reason=line.substring(match.end()).replaceFirst("^[: ]+","");
                    if(reason.isBlank())reason="Invalid action or expression";
                    for(var source:sources.entrySet()){
                        String content=source.getValue();
                        int at=content.indexOf(token);
                        if(at<0||content.indexOf(token,at+1)!=-1)continue;
                        if(sources.values().stream().filter(t->t.contains(token)).count()!=1)continue;
                        results.add(new Failure(source.getKey(),content,token,reason));
                    }
                }
            }
        }
        return List.copyOf(results);
    }
    static void watch(ProcessHandler handler,Project project,Path root,Path config){
        byte[] expected;
        try{expected=Files.readAllBytes(config);}catch(IOException e){return;}
        Pattern folder=Pattern.compile("(?i)reports[\\\\/](?:[^\\\\/\\r\\n]+[\\\\/])?(\\d{8}-\\d{6}-\\d{3}-sim)\\b");
        Object token=new Object();
        project.putUserData(RUN,token);
        handler.addProcessListener(new ProcessAdapter(){
            private final StringBuffer output=new StringBuffer();
            @Override public void onTextAvailable(ProcessEvent event,Key outputType){
                if(output.length()<32768)output.append(event.getText());
            }
            @Override public void processTerminated(ProcessEvent event){
                boolean failed=event.getExitCode()!=0;
                ApplicationManager.getApplication().executeOnPooledThread(()->{
                    List<Failure> errors=List.of();
                    Matcher found=folder.matcher(output.toString());
                    if(failed&&found.find()){
                        try{
                            Path dir=new ReportStore(root).locate(found.group(1)),xml=dir.resolve("configuration.xml");
                            if(Files.size(xml)==expected.length&&Arrays.equals(expected,Files.readAllBytes(xml)))errors=read(dir);
                        }catch(IOException ignored){}
                    }
                    var result=errors;
                    ApplicationManager.getApplication().invokeLater(()->{
                        if(!project.isDisposed()&&project.getUserData(RUN)==token){
                            project.putUserData(ERRORS,result);
                            DaemonCodeAnalyzer.getInstance(project).restart();
                        }
                    });
                });
            }
        });
    }
    private static String clientText(VirtualFile dir,String name){
        VirtualFile file=dir.findChild(name);
        if(file==null||file.getLength()>2097152)return "";
        Document d=FileDocumentManager.getInstance().getDocument(file);
        return d==null?"":d.getText();
    }
    @Override public void annotate(PsiElement element,AnnotationHolder holder){
        if(!(element instanceof PsiFile file)||file.getTextLength()>2097152)return;
        String text=file.getText();
        if(!text.contains("actions"))return;
        VirtualFile vf=file.getVirtualFile();
        VirtualFile dir=vf==null?null:vf.getParent();
        Project project=file.getProject();
        String base="",consumers="";
        AplWords words=new AplWords();
        EngineWords.include(project,words);
        if(dir!=null&&dir.getName().equals("Suite")){
            if(file.getName().equals("comparisons.simc"))base=clientText(dir,"apl.simc");
            if(file.getName().equals("apl.simc"))consumers=clientText(dir,"comparisons.simc");
            words.add(base,true);
            VirtualFile chars=dir.findChild("characters");
            if(chars!=null)for(VirtualFile f:profiles(chars)){
                if(!"simc".equalsIgnoreCase(f.getExtension()))continue;
                String pair=EngineWords.profile(clientText(chars,f.getName()));
                if(pair!=null){
                    String[] parts=pair.split(":");
                    words.profile(parts[0],parts[1]);
                }
            }
        }
        List<AplCheck.Issue> issues=AplCheck.check(text,base,consumers,words);
        for(var issue:issues){
            var range=new TextRange(issue.start(),issue.end());
            var builder=holder.newAnnotation(issue.error()?HighlightSeverity.ERROR:HighlightSeverity.WARNING,issue.message()).range(range);
            if(issue.fix()!=null)builder.withFix(new Fix(range,range.substring(text),issue.fix(),file.getModificationStamp()));
            builder.create();
        }
        var errors=project.getUserData(ERRORS);
        if(errors==null||vf==null||!vf.getPath().equals(project.getBasePath()+"/Suite/"+vf.getName()))return;
        for(var error:errors)if(error.file.equals(file.getName())&&error.source.equals(text)){
            int at=text.indexOf(error.token);
            holder.newAnnotation(HighlightSeverity.ERROR,"SimC: "+error.cause).range(TextRange.from(at,error.token.length())).create();
        }
    }
    private static List<VirtualFile> profiles(VirtualFile dir){
        List<VirtualFile> files=new ArrayList<>();
        for(var f:dir.getChildren()){
            if(f.is(com.intellij.openapi.vfs.VFileProperty.SYMLINK))continue;
            if(f.isDirectory())files.addAll(profiles(f));else files.add(f);
        }
        return files;
    }
    private record Fix(TextRange range,String old,String replacement,long stamp) implements IntentionAction {
        public String getFamilyName(){return "Fix SimulationCraft APL";}
        public String getText(){
            if(replacement.isEmpty())return "Remove extra parenthesis";
            if(replacement.startsWith("\n"))return "Split action lines";
            if(replacement.startsWith(old)&&replacement.endsWith(")"))return "Close parentheses";
            return "Replace with "+replacement;
        }
        public boolean startInWriteAction(){return true;}
        public boolean isAvailable(Project p,Editor editor,PsiFile file){
            return editor!=null&&file.getModificationStamp()==stamp&&file.isWritable()&&editor.getDocument().getTextLength()>=range.getEndOffset()
                &&old.equals(editor.getDocument().getText(range));
        }
        public void invoke(Project p,Editor editor,PsiFile file){
            if(isAvailable(p,editor,file))editor.getDocument().replaceString(range.getStartOffset(),range.getEndOffset(),replacement);
        }
    }
}
