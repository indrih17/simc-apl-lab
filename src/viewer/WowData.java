package lab.simc;

import com.intellij.codeInsight.daemon.DaemonCodeAnalyzer;
import com.intellij.icons.AllIcons;
import com.intellij.ide.impl.TrustedProjects;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.application.PathManager;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.progress.*;
import com.intellij.openapi.project.*;
import com.intellij.openapi.ui.Messages;
import com.intellij.psi.PsiFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.zip.*;
import javax.swing.Icon;

/** No network or process work in the editor read action. A group is replaced only after a successful download. */
public final class WowData extends AnAction implements DumbAware {
    enum Group {
        CONSUMABLES("all consumables"), GEAR("gear in this file"), SPELLS("spells and talents"),
        BUFFS("raid buffs and debuffs"), RACIALS("racial abilities");
        final String label;
        Group(String label){this.label=label;}
    }
    static final List<String> CLASSES=List.of("warrior","paladin","hunter","rogue","priest","deathknight",
        "shaman","mage","warlock","monk","druid","demonhunter","evoker");
    static final Map<String,Map<String,byte[]>> memory=new ConcurrentHashMap<>();
    static final Map<String,Job> busy=new ConcurrentHashMap<>();
    static final class Job {
        final Group group;
        volatile boolean canceled;
        volatile WowFetch fetch;
        final boolean automatic;
        Job(Group group){this(group,false);}
        Job(Group group,boolean automatic){this.group=group;this.automatic=automatic;}
        boolean enabled(){return WowSettings.allows(group)&&(!automatic||WowSettings.current.automatic());}
        void cancel(){
            canceled=true;
            var active=fetch;
            if(active!=null)active.cancel();
        }
        void check(){
            if(canceled||!enabled())throw new ProcessCanceledException();
        }
    }
    static void cancelDisabled(){
        for(Job job:busy.values())if(!job.enabled())job.cancel();
    }
    static Path location(){
        String base=System.getenv("LOCALAPPDATA");
        if(base==null||base.isBlank())base=Path.of(System.getProperty("user.home"),".cache").toString();
        return Path.of(base,"SimC-APL-Lab","wow-v1");
    }
    // Import each old IDE-local archive once. A cleared shared cache must stay empty.
    static Path archive(String key){
        return archive(location(),Path.of(PathManager.getSystemPath(),"simc-apl-lab","wow-v1"),key);
    }
    static Path archive(Path shared,Path legacy,String key){
        Path target=shared.resolve(key+".zip"),old=legacy.resolve(key+".zip");
        if(Files.exists(target)||Files.exists(shared.resolve("cleared"))||!Files.isRegularFile(old))return target;
        try{
            Files.createDirectories(shared);
            Path tmp=Files.createTempFile(shared,"import-",".tmp");
            try{
                Files.copy(old,tmp,StandardCopyOption.REPLACE_EXISTING);
                Files.move(tmp,target);
            }finally{Files.deleteIfExists(tmp);}
        }catch(IOException ex){if(!Files.exists(target))return old;}
        return target;
    }
    static String key(Group group,boolean ptr){return (ptr?"ptr-":"live-")+group.name().toLowerCase(Locale.ROOT);}
    static Map<String,byte[]> data(Group group,boolean ptr){
        if(!WowSettings.allows(group))return Map.of();
        return memory.computeIfAbsent(key(group,ptr),k->read(archive(k)));
    }
    static Map<String,byte[]> read(Path path){
        if(!Files.isRegularFile(path))return Map.of();
        var out=new HashMap<String,byte[]>();
        try(var in=new ZipInputStream(new BufferedInputStream(Files.newInputStream(path)))){
            int budget=48*1024*1024;
            for(ZipEntry e;(e=in.getNextEntry())!=null;){
                byte[] bytes=in.readNBytes(4194305);
                if(bytes.length>4194304||(budget-=bytes.length)<0||out.size()>12000)return Map.of();
                out.put(e.getName(),bytes);
            }
        }catch(IOException|IllegalArgumentException ex){return Map.of();}
        return Map.copyOf(out);
    }
    static void save(Path path,Map<String,byte[]> data)throws IOException{
        save(path,data,null);
    }
    static void save(Path path,Map<String,byte[]> data,Job job)throws IOException{
        Files.createDirectories(path.getParent());
        Path tmp=Files.createTempFile(path.getParent(),"wow-",".tmp");
        try{
            try(var zip=new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(tmp)))){
                for(var entry:data.entrySet()){
                    zip.putNextEntry(new ZipEntry(entry.getKey()));
                    zip.write(entry.getValue());
                    zip.closeEntry();
                }
            }
            if(job!=null)job.check();
            Files.move(tmp,path,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
    static String text(Map<String,byte[]> data,String name){
        byte[] bytes=data.get(name);
        return bytes==null?"":new String(bytes,StandardCharsets.UTF_8);
    }
    static void put(Map<String,byte[]> data,String name,String text){
        data.put(name,text.getBytes(StandardCharsets.UTF_8));
    }
    static void invalidate(){
        SimcItems.reset();
        SpellCatalog.reset();
        SimcDocumentation.reset();
        WowSettings.cacheChanged();
        for(Project p:ProjectManager.getInstance().getOpenProjects())
            if(!p.isDisposed())DaemonCodeAnalyzer.getInstance(p).restart();
    }
    static boolean loading(Group group,boolean ptr){return busy.containsKey(key(group,ptr));}
    static Icon button(Group group,boolean ptr){return loading(group,ptr)?AllIcons.Actions.Refresh:AllIcons.Actions.Download;}
    static String hint(Group group,boolean ptr){
        return (loading(group,ptr)?"Loading ":"Download ")+group.label+" · "+(ptr?"PTR":"Live")+
            " · SimulationCraft / Wowhead";
    }
    static String scope(String source,int offset){
        int at=Math.min(offset,source.length());
        int start=source.lastIndexOf('\n',at-1)+1,end=source.indexOf('\n',at);
        String line=source.substring(start,end<0?source.length():end);
        if(TalentCatalog.LINE.matcher(line).find())return line;
        return source.lines().filter(s->!TalentCatalog.LINE.matcher(s).find())
            .collect(java.util.stream.Collectors.joining("\n"));
    }
    static void start(PsiFile file,Group group,int offset,boolean refresh){
        start(file,group,offset,refresh,false);
    }
    private static void start(PsiFile file,Group group,int offset,boolean refresh,boolean wholeGroup){
        if(!WowSettings.allows(group)||!refresh&&!WowSettings.current.buttons()||!file.isValid())return;
        var project=file.getProject();
        Document doc=file.getViewProvider().getDocument();
        if(doc==null)return;
        int at=Math.min(offset,doc.getTextLength());
        var selection=SpellCatalog.selection(file,doc,at);
        var selected=selection.context();
        String input=group==Group.SPELLS&&!wholeGroup?scope(doc.getText(),at):doc.getText();
        if(group==Group.GEAR&&UseItem.parse(doc.getCharsSequence().subSequence(
                doc.getLineStartOffset(doc.getLineNumber(at)),doc.getLineEndOffset(doc.getLineNumber(at))))!=null&&!wholeGroup){
            // A gutter download in an APL should not run gear simulations for unrelated actors.
            var named=new StringBuilder();
            for(int i=0;i<doc.getLineCount();i++){
                int start=doc.getLineStartOffset(i);
                var row=doc.getImmutableCharSequence().subSequence(start,doc.getLineEndOffset(i));
                if(UseItem.parse(row)!=null&&SpellCatalog.forEditor(file,doc,start).ptr()==selected.ptr())
                    named.append(row).append('\n');
            }
            input=named.toString();
        }
        if(group==Group.SPELLS&&SpellFetch.ACTION.matcher(input).find()){
            if(selected.cls().isEmpty()&&!selection.choices().isEmpty()){
                var options=new ArrayList<String>();
                for(var c:selection.choices())options.add(c.cls()+" ("+c.branch()+")");
                options.add("Cancel");
                int answer=Messages.showDialog(project,"Choose a class for this spell download.",
                    "SimC Spell Data",options.toArray(String[]::new),options.size()-1,Messages.getQuestionIcon());
                if(answer<0||answer>=selection.choices().size())return;
                selected=selection.choices().get(answer);
            }
            if(!selected.cls().isEmpty()){
                var filtered=new StringBuilder();
                for(int i=0;i<doc.getLineCount();i++){
                    int start=doc.getLineStartOffset(i);
                    String row=doc.getImmutableCharSequence().subSequence(start,doc.getLineEndOffset(i)).toString();
                    if(!wholeGroup&&TalentCatalog.LINE.matcher(row).find())continue;
                    var owner=SpellCatalog.forEditor(file,doc,start);
                    if(owner.cls().isEmpty()||owner.cls().equals(selected.cls())&&owner.ptr()==selected.ptr())
                        filtered.append(row).append('\n');
                }
                input=filtered.toString();
            }
        }
        var slots=new HashSet<Trinkets.Slot>();
        if(group==Group.GEAR){
            for(int i=0;i<doc.getLineCount();i++){
                int start=doc.getLineStartOffset(i);
                var row=doc.getImmutableCharSequence().subSequence(start,doc.getLineEndOffset(i));
                if(UseItem.parse(row)==null)continue;
                var owner=SpellCatalog.forEditor(file,doc,start);
                if(owner.ptr()!=selected.ptr())continue;
                for(var actor:Trinkets.actors(file,doc,start,owner))slots.addAll(actor.slots().values());
            }
        }
        var context=selected;
        boolean ptr=context.ptr();
        String key=key(group,ptr);
        var job=new Job(group);
        if(busy.putIfAbsent(key,job)!=null)return;
        WowSettings.cacheChanged();
        String source=input;
        boolean trusted=TrustedProjects.isTrusted(project);
        DaemonCodeAnalyzer.getInstance(project).restart();
        new Task.Backgroundable(project,"SimC · "+group.label+" · "+context.branch(),true){
            String warning="";
            @Override public void run(ProgressIndicator indicator){
                try{
                    job.check();
                    Path engine=null;
                    if(trusted&&(group==Group.GEAR||group==Group.CONSUMABLES)&&project.getBasePath()!=null){
                        try{engine=EngineSettings.defaultEngine(project);}catch(IOException ignored){}
                    }
                    var fetch=new WowFetch(indicator,context,engine,refresh);
                    fetch.profileSlots.addAll(slots);
                    job.fetch=fetch;
                    job.check();
                    Files.createDirectories(location());
                    try(var channel=java.nio.channels.FileChannel.open(location().resolve(key+".lock"),
                            StandardOpenOption.CREATE,StandardOpenOption.WRITE);var lock=channel.tryLock()){
                        if(lock==null)throw new IOException("Another IDE is updating this cache. Retry when it finishes.");
                        // Another IDE instance may have added entries since this project was opened.
                        var previous=read(archive(key));
                        var next=fetch.download(group,source,previous);
                        if(group!=Group.SPELLS&&!next.containsKey("build")&&WowUpdates.enabled()){
                            try{
                                put(next,"build",WowUpdates.version(fetch.dbc("client_data_version"),ptr));
                            }catch(IOException ignored){ /* Establish the baseline at the next successful check. */ }
                        }
                        indicator.checkCanceled();
                        next.remove("updated-at");
                        save(location().resolve(key+".zip"),next,job);
                        memory.put(key,Map.copyOf(next));
                    }
                    warning=fetch.warning();
                }catch(ProcessCanceledException e){throw e;}
                catch(Exception e){warning="Download failed. Previous data retained.\n"+e.getMessage();}
            }
            @Override public void onFinished(){
                busy.remove(key,job);
                invalidate();
                if(!job.canceled&&!project.isDisposed()&&!warning.isBlank())Messages.showWarningDialog(project,warning,"SimC WoW Data");
            }
        }.queue();
    }

    @Override public void actionPerformed(AnActionEvent event){
        var project=event.getProject();
        if(project==null)return;
        var file=event.getData(CommonDataKeys.PSI_FILE);
        var editor=event.getData(CommonDataKeys.EDITOR);
        manage(project,file,editor==null?0:editor.getCaretModel().getOffset(),true);
    }
    static void manage(Project project,PsiFile file,int offset,boolean includeClear){
        boolean simc=file!=null&&file.getLanguage()==Simc.LANG;
        var groups=Arrays.stream(Group.values()).filter(g->simc&&WowSettings.allows(g)).toList();
        var actions=new ArrayList<String>();
        for(Group group:groups)actions.add("Refresh "+group.label);
        if(includeClear)actions.add("Clear cache");
        actions.add("Cancel");
        String prompt=groups.isEmpty()?"Clear cached WoW data for all projects?":"Choose data to refresh for "+file.getName()+".";
        int answer=Messages.showDialog(project,prompt,"SimC WoW Data",actions.toArray(String[]::new),
            actions.size()-1,Messages.getQuestionIcon());
        if(answer<0||answer==actions.size()-1)return;
        if(answer<groups.size())start(file,groups.get(answer),offset,true,true);
        else if(includeClear)clear(project);
    }
    static void clear(Project project){
        if(!busy.isEmpty()){Messages.showInfoMessage(project,"Wait for active downloads to finish.","SimC WoW Data");return;}
        try{
            Files.createDirectories(location());
            Files.writeString(location().resolve("cleared"),"");
            for(Group group:Group.values())for(boolean ptr:new boolean[]{false,true})
                Files.deleteIfExists(location().resolve(key(group,ptr)+".zip"));
        }catch(IOException ex){Messages.showErrorDialog(project,ex.getMessage(),"SimC WoW Data");}
        finally{memory.clear();invalidate();}
    }
}
