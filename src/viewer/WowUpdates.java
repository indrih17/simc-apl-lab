package lab.simc;

import com.intellij.openapi.Disposable;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.progress.ProcessCanceledException;
import com.intellij.util.concurrency.AppExecutorUtil;
import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.regex.Pattern;
import static lab.simc.WowData.*;

/** One scheduler per IDE. Background work never reads an editor or executes a project binary. */
@Service(Service.Level.APP)
public final class WowUpdates implements Disposable {
    private static final Logger LOG=Logger.getInstance(WowUpdates.class);
    private final AtomicBoolean running=new AtomicBoolean();
    private volatile boolean disposed;
    private volatile WowFetch probe;
    private final ScheduledFuture<?> timer=AppExecutorUtil.getAppScheduledExecutorService()
        .scheduleWithFixedDelay(this::request,30,6*60*60,TimeUnit.SECONDS);

    static WowUpdates start(){return ApplicationManager.getApplication().getService(WowUpdates.class);}
    static boolean enabled(){return WowSettings.current.enabled()&&WowSettings.current.automatic();}
    private volatile Job active;
    static volatile boolean checking;
    static volatile String status="";
    static boolean permitted(boolean manual){
        return WowSettings.current.enabled()&&(manual||enabled());
    }
    void request(){request(false);}
    void request(boolean manual){
        if(disposed||!permitted(manual)||!running.compareAndSet(false,true))return;
        checking=true;
        status="Checking for updates…";
        javax.swing.SwingUtilities.invokeLater(WowSettings::cacheChanged);
        ApplicationManager.getApplication().executeOnPooledThread(()->{
            var results=new ArrayList<String>();
            try{
                for(boolean ptr:List.of(false,true)){
                    if(disposed||!permitted(manual))return;
                    String label=ptr?"PTR ":"Live ";
                    try{
                        String result=branch(ptr,manual);
                        if(!result.isEmpty())results.add(label+result);
                    }
                    catch(ProcessCanceledException ignored){results.add(label+"cancelled");}
                    catch(Exception ex){
                        results.add(label+"check failed");
                        LOG.info("WoW build check failed for "+label,ex);
                    }
                }
            }finally{
                probe=null;
                status=!permitted(manual)?"Check cancelled":results.isEmpty()?"No enabled data cached":
                    java.time.LocalTime.now().format(java.time.format.DateTimeFormatter.ofPattern("HH:mm:ss"))+
                    "   "+String.join("   ·   ",results);
                checking=false;
                running.set(false);
                if(!disposed)javax.swing.SwingUtilities.invokeLater(WowSettings::cacheChanged);
            }
        });
    }
    @Override public void dispose(){
        disposed=true;
        timer.cancel(false);
        var check=probe;
        if(check!=null)check.cancel();
        var job=active;
        if(job!=null)job.cancel();
    }
    private String branch(boolean ptr,boolean manual)throws IOException{
        var groups=new ArrayList<Group>();
        for(Group group:Group.values()){
            if(WowSettings.allows(group)&&Files.isRegularFile(archive(key(group,ptr))))groups.add(group);
        }
        if(groups.isEmpty())return "";
        int updated=0,failed=0,skipped=0;
        var context=new SpellCatalog.Context("","",ptr);
        probe=new WowFetch(null,context,null,true);
        String version=version(probe.dbc("client_data_version"),ptr);
        probe=null;
        // Pre-update archives for gear, buffs and consumables had no build stamp.
        String baseline=groups.contains(Group.SPELLS)?stamp(archive(key(Group.SPELLS,ptr))):"";
        for(Group group:groups){
            if(disposed||!permitted(manual))return "cancelled";
            if(!WowSettings.allows(group))continue;
            String name=key(group,ptr);
            Path path=location().resolve(name+".zip");
            String recorded=stamp(path);
            if(!recorded.isEmpty()&&!newer(version,recorded)){
                // Another IDE may already have upgraded the shared archive.
                var cached=memory.get(name);
                if(cached!=null&&!recorded.equals(text(cached,"build"))&&memory.remove(name,cached))invalidateLater();
                continue;
            }
            var job=new Job(group,!manual);
            job.fetch=new WowFetch(null,context,null,true);
            if(busy.putIfAbsent(name,job)!=null){skipped++;continue;}
            active=job;
            try(var channel=FileChannel.open(location().resolve(name+".lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE);
                var lock=channel.tryLock()){
                if(lock==null){skipped++;continue;}
                if(disposed)return "cancelled";
                job.check();
                if(update(path,job,version,baseline)){
                    updated++;
                    LOG.info("Updated "+name+" to "+version);
                }
            }catch(ProcessCanceledException ignored){
                if(disposed||!permitted(manual))return "cancelled";
            }catch(Exception ex){
                failed++;
                LOG.info("Retained previous "+name+" cache. Will retry at the next build check.",ex);
            }finally{
                active=null;
                busy.remove(name,job);
                invalidateLater();
            }
        }
        var counts=new ArrayList<String>();
        if(updated>0)counts.add(updated+" updated");
        if(failed>0)counts.add(failed+" failed");
        if(skipped>0)counts.add(skipped+" busy");
        return counts.isEmpty()?"up to date":String.join(", ",counts);
    }
    private void invalidateLater(){
        if(!disposed)ApplicationManager.getApplication().invokeLater(()->{
            if(!disposed)WowData.invalidate();
        });
    }
    static String stamp(Path path){
        try(var zip=new java.util.zip.ZipFile(path.toFile())){return stamp(zip);}
        catch(IOException ignored){return "";}
    }
    static String stamp(java.util.zip.ZipFile zip)throws IOException{
            var entry=zip.getEntry("build");
            if(entry==null)return "";
            try(var in=zip.getInputStream(entry)){
                String value=new String(in.readNBytes(64),java.nio.charset.StandardCharsets.UTF_8);
                return value.matches("\\d+(\\.\\d+){3}")?value:"";
            }
    }
    static String version(String source,boolean ptr)throws IOException{
        String macro=(ptr?"PTR_":"")+"CLIENT_DATA_WOW_VERSION";
        var match=Pattern.compile("(?m)^#define\\h+"+macro+"\\h+\"(\\d+\\.\\d+\\.\\d+\\.\\d+)\"").matcher(source);
        if(!match.find())throw new IOException("Missing "+macro);
        return match.group(1);
    }
    static boolean newer(String current,String previous){
        return Arrays.compare(Arrays.stream(current.split("\\.")).mapToInt(Integer::parseInt).toArray(),
            Arrays.stream(previous.split("\\.")).mapToInt(Integer::parseInt).toArray())>0;
    }
    static boolean update(Path path,Job job,String version,String baseline)throws IOException{
        var previous=read(path);
        if(previous.isEmpty())return false;
        String old=text(previous,"build");
        boolean first=old.isEmpty();
        if(first)old=baseline.isEmpty()?version:baseline;
        if(!newer(version,old)){
            if(first){
                var stamped=new HashMap<>(previous);
                put(stamped,"build",old);
                put(stamped,"updated-at",Long.toString(Files.getLastModifiedTime(path).toMillis()));
                save(path,stamped,job);
                memory.put(key(job.group,job.fetch.context.ptr()),Map.copyOf(stamped));
            }
            return false;
        }
        var fetch=job.fetch;
        job.check();
        if(job.group==Group.SPELLS){
            new SpellFetch(fetch).load("",previous);
            if(!version.equals(text(fetch.result,"build"))||!fetch.missing.isEmpty())
                throw new IOException("Incomplete or inconsistent spell data");
        }else refreshRows(fetch,previous);
        fetch.result.remove("updated-at");
        put(fetch.result,"build",version);
        job.check();
        save(path,fetch.result,job);
        memory.put(key(job.group,fetch.context.ptr()),Map.copyOf(fetch.result));
        return true;
    }
    static void refreshRows(WowFetch fetch,Map<String,byte[]> previous)throws IOException{
        // Only previously cached IDs. Retain the local simulator's variant statistics.
        var rows=new ConcurrentSkipListMap<String,String>();
        var entries=text(previous,"catalog.tsv").lines().toList();
        if(entries.isEmpty())throw new IOException("Empty item catalog");
        fetch.batch(entries,row->{
            String[] f=row.split("\\t",-1);
            if(f.length!=9)throw new IllegalArgumentException("Invalid cache row");
            try{
                var meta=fetch.wow(f[4],f[5],false);
                f[2]=meta.name();
                f[6]=meta.ptr()?"ptr":"live,ptr";
                f[7]=meta.image();
                f[8]=meta.effect();
                rows.put(f[0]+":"+f[1],String.join("\t",f));
            }catch(IOException ex){throw new java.io.UncheckedIOException(ex);}
        });
        if(rows.size()!=entries.size())throw new IOException("Incomplete item catalog");
        previous.forEach((key,value)->{if(!key.endsWith(".jpg"))fetch.result.put(key,value);});
        Trinkets.load(fetch,Trinkets.values(previous).keySet(),true);
        put(fetch.result,"catalog.tsv",String.join("\n",rows.values()));
    }
}
