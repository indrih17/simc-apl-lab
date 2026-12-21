package lab.simc;

import com.google.gson.JsonParser;
import com.intellij.openapi.progress.*;
import java.io.*;
import java.net.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.*;
import java.util.regex.*;
import java.util.stream.Collectors;
import javax.imageio.ImageIO;
import static lab.simc.WowData.*;

class WowFetch {
    static final String RAW="https://raw.githubusercontent.com/simulationcraft/simc/midnight/";
    final ProgressIndicator progress;
    final SpellCatalog.Context context;
    final Path engine;
    final boolean refresh;
    final String suffix;
    final Map<String,byte[]> result=new ConcurrentHashMap<>();
    final Set<String> missing=ConcurrentHashMap.newKeySet();
    final Set<String> refreshed=ConcurrentHashMap.newKeySet();
    final Set<Trinkets.Slot> profileSlots=new HashSet<>();
    final Set<String> unknownItems=new TreeSet<>();
    final Set<String> noStats=ConcurrentHashMap.newKeySet();
    WowFetch(ProgressIndicator progress,SpellCatalog.Context context,Path engine,boolean refresh){
        this.progress=progress;this.context=context;
        this.engine=engine!=null&&Files.isRegularFile(engine)?engine:null;
        this.refresh=refresh;
        suffix=context.ptr()?"_ptr":"";
    }
    final Set<HttpURLConnection> connections=ConcurrentHashMap.newKeySet();
    final Set<Process> processes=ConcurrentHashMap.newKeySet();
    volatile boolean stopped;
    void cancel(){
        stopped=true;
        if(progress!=null)progress.cancel();
        for(Process process:processes)process.destroyForcibly();
        for(var conn:connections)CompletableFuture.runAsync(conn::disconnect);
    }
    void check(){
        if(stopped)throw new ProcessCanceledException();
        if(progress!=null)progress.checkCanceled();
    }
    void status(String text){
        check();
        if(progress!=null){progress.checkCanceled();progress.setText(text);}
    }
    boolean layoutMissing,partialEffects;
    String warning(){
        var messages=new ArrayList<String>();
        if(partialEffects)messages.add("Only SpellDataDump values available. Refresh spells to retry loading raw effect values.");
        if(layoutMissing)messages.add("Talent connections unavailable. Showing SimC node positions.");
        if(!missing.isEmpty())messages.add(missing.size()+" Wowhead entries unavailable. Use Tools > SimC WoW Data to retry.");
        if(!unknownItems.isEmpty())messages.add("No SimC item match for "+String.join(", ",unknownItems.stream().limit(5).toList()));
        if(!noStats.isEmpty())messages.add("No local stats for "+noStats.size()+" variants. Check the trusted SimulationCraft engine and Live/PTR settings.");
        return String.join("\n",messages);
    }
    byte[] get(String url,int limit)throws IOException{
        check();
        var conn=(HttpURLConnection)URI.create(url).toURL().openConnection();
        conn.setConnectTimeout(10000);conn.setReadTimeout(30000);conn.setInstanceFollowRedirects(false);
        conn.setRequestProperty("User-Agent","SimC-APL-Lab/1.3");
        conn.setRequestProperty("Accept-Encoding","gzip");
        connections.add(conn);
        try{
            check();
            int code=conn.getResponseCode();
            if(code==404)throw new FileNotFoundException(url);
            if(code!=200)throw new IOException(conn.getURL().getHost()+" HTTP "+code);
            try(InputStream raw=conn.getInputStream();
                InputStream in="gzip".equalsIgnoreCase(conn.getContentEncoding())?new java.util.zip.GZIPInputStream(raw):raw){
                byte[] bytes=in.readNBytes(limit+1);
                if(bytes.length>limit)throw new IOException("Data exceeds size limit");
                return bytes;
            }
        }finally{connections.remove(conn);conn.disconnect();}
    }
    String raw(String path)throws IOException{
        status("SimulationCraft · "+path);
        return new String(get(RAW+path,48000000),StandardCharsets.UTF_8).replace("\r","");
    }
    String dbc(String name)throws IOException{return raw("engine/dbc/generated/"+name+suffix+".inc");}
    static String clean(String s){return s.replaceAll("\\s+"," ").strip();}
    static String token(String name){return name.toLowerCase(Locale.ROOT).replace(' ','_').replaceAll("[^a-z0-9_]","");}
    static String tip(String html,String type){
        var use=Pattern.compile("(?s)<!--useEffect:0:\\d+-->(.*?)<!--useEffect:\\d+-->").matcher(html);
        if(use.find())html=use.group(1);
        else if(type.equals("spell")&&html.contains("</table>")){
            var effect=Pattern.compile("(?is)<div class=\"q\">(.*?)</div>").matcher(html);
            html=effect.find()?effect.group(1):html.split("</table>",3)[1].replaceFirst("^.*?requirements.*?</span>","");
        }
        else return "";
        String text=clean(html.replaceAll("<br[^>]*>"," ").replaceAll("<[^>]+>","").replace("&nbsp;"," ")
            .replace("&#39;","'").replace("&quot;","\"").replace("&amp;","&"));
        return text.substring(0,Math.min(text.length(),1200));
    }
    record Meta(String name,String image,String effect,boolean ptr){}
    Meta wow(String type,String id,boolean spell)throws IOException{
        if(!id.matches("[0-9]{1,9}"))throw new IOException("Invalid ID");
        String url="https://nether.wowhead.com/";
        boolean ptr=context.ptr();
        String path="tooltip/"+type+"/"+id;
        byte[] response;
        try{response=get(url+(ptr?"ptr-2/":"")+path,512000);}
        catch(FileNotFoundException e){
            if(!ptr)throw e;
            ptr=false;response=get(url+path,512000);
        }
        var obj=JsonParser.parseString(new String(response,StandardCharsets.UTF_8)).getAsJsonObject();
        String image=obj.get("icon").getAsString().toLowerCase(Locale.ROOT);
        if(!image.matches("[a-z0-9_-]{1,160}"))throw new IOException("Invalid icon");
        String key=image+".jpg";
        if(!result.containsKey(key)||refresh&&refreshed.add(key)){
            byte[] jpg=get("https://wow.zamimg.com/images/wow/icons/"+(spell?"medium/":"large/")+key,128000);
            if(jpg.length<4||jpg[0]!=(byte)255||jpg[1]!=(byte)216)throw new IOException("Invalid JPEG");
            try(var in=ImageIO.createImageInputStream(new ByteArrayInputStream(jpg))){
                var reader=ImageIO.getImageReadersByFormatName("JPEG").next();
                try{
                    reader.setInput(in);
                    if(reader.getWidth(0)>256||reader.getHeight(0)>256||reader.read(0)==null)throw new IOException("Invalid dimensions");
                }finally{reader.dispose();}
            }
            result.put(key,jpg);
        }
        return new Meta(clean(obj.get("name").getAsString()),image,tip(obj.get("tooltip").getAsString(),type),ptr);
    }

    <T> void batch(Collection<T> jobs,java.util.function.Consumer<T> action)throws IOException{
        var pool=Executors.newFixedThreadPool(4);
        try{
            List<Future<?>> work=new ArrayList<>();
            for(T job:jobs)work.add(pool.submit(()->{check();action.accept(job);}));
            int n=0;
            for(var job:work){
                status("Wowhead · "+(++n)+" / "+jobs.size());
                job.get();
            }
        }catch(InterruptedException e){Thread.currentThread().interrupt();throw new ProcessCanceledException();}
        catch(ExecutionException e){
            if(e.getCause() instanceof ProcessCanceledException p)throw p;
            throw new IOException(e.getCause());
        }finally{pool.shutdownNow();}
    }

    record Entry(String kind,String token,String name,String rank,String type,String id){}
    static List<Entry> consumables(String items,String enchants){
        List<Entry> out=new ArrayList<>();
        Pattern item=Pattern.compile("  \\{ \"([^\"]+)\", (\\d+), (.*) \\},?");
        for(String line:(Iterable<String>)items.lines()::iterator){
            if(!line.startsWith("  { \""))continue;
            Matcher m=item.matcher(line);
            if(!m.matches()||Integer.parseInt(m.group(2))<241000)continue;
            String[] fields=m.group(3).split(", ");
            if(fields.length<20||!fields[9].equals("0"))continue;
            String name=m.group(1),rank=fields[fields.length-1];
            String kind=switch(fields[10]){
                case "1"->"potion";case "3"->"flask";case "5"->"food";
                case "8"->name.endsWith(" Augment Rune")?"augmentation":"";
                default->"";
            };
            if(kind.isEmpty()||!rank.matches("\\d")||name.startsWith("Official G.G.R."))continue;
            String key=kind.equals("augmentation")?name.replace(" Augment Rune","").replace('-',' '):name;
            out.add(new Entry(kind,token(key)+(rank.equals("0")?"":"_"+rank),name,rank,"item",m.group(2)));
        }
        Matcher m=Pattern.compile("\\{\\s*\\d+,\\s*(\\d+),\\s*([1-9]\\d{6,}),\\s*\"([a-z0-9_]+)\"").matcher(enchants);
        while(m.find())out.add(new Entry("temporary_enchant",m.group(3)+(m.group(1).equals("0")?"":"_"+m.group(1)),m.group(3),m.group(1),"spell",m.group(2)));
        return out;
    }
    record Variant(String slot,String key,String id){}
    static Set<Variant> gear(String source){
        Set<Variant> out=new LinkedHashSet<>();
        source.lines().forEach(line->{
            Matcher m=SimcItems.GEAR.matcher(line);
            if(!m.find()||m.group(2).length()>9)return;
            String key=SimcItems.Gear.key(line);
            out.add(new Variant(m.group(1).toLowerCase(Locale.ROOT),key,m.group(2)));
        });
        return out;
    }
    // Never pass profile text, file names or arbitrary options to the simulator.
    String simulate(String option,boolean save)throws IOException{
        if(engine==null)return "";
        Path temp=Files.createTempDirectory("simc-item-");
        Path file=temp.resolve("stats.simc");
        try{
            List<String> args=new ArrayList<>(List.of(engine.toAbsolutePath().toString(),"ptr="+(context.ptr()?1:0),
                "item_db_source=local","druid=Gear","level=90","spec=guardian","role=tank",
                "temporary_enchant=disabled","iterations=1","max_time=5","fixed_time=1","threads=1",option));
            if(save)args.add("save=stats.simc");
            check();
            Process run=new ProcessBuilder(args).directory(temp.toFile()).redirectErrorStream(true)
                .redirectOutput(ProcessBuilder.Redirect.DISCARD).start();
            processes.add(run);
            try{
                check();
                if(!run.waitFor(12,TimeUnit.SECONDS))throw new IOException("SimC timeout");
                if(run.exitValue()!=0)return "";
                return save?Files.readString(file):"ok";
            }catch(InterruptedException ex){Thread.currentThread().interrupt();throw new ProcessCanceledException();}
            finally{processes.remove(run);if(run.isAlive())run.destroyForcibly();}
        }finally{Files.deleteIfExists(file);Files.deleteIfExists(temp);}
    }
    String stats(Variant variant)throws IOException{
        if(variant.key.isBlank()||engine==null)return "";
        var text=simulate(variant.slot+"=,"+variant.key,true);
        var m=Pattern.compile("(?m)^# gear_(\\w+)=(\\d+)(?:\\.\\d+)?\\s*$").matcher(text);
        List<String> fields=new ArrayList<>();
        while(m.find())fields.add(m.group(1)+"="+m.group(2));
        return String.join(",",fields);
    }
    Map<String,byte[]> download(Group group,String source,Map<String,byte[]> previous)throws IOException{
        result.putAll(previous);
        if(group==Group.SPELLS){new SpellFetch(this).load(source);return result;}
        var rows=new ConcurrentSkipListMap<String,String>();
        for(String row:text(previous,"catalog.tsv").lines().toList()){
            String[] f=row.split("\t",-1);
            if(f.length==9)rows.put(f[0]+":"+f[1],row);
        }
        var work=new LinkedHashMap<String,Entry>();
        var retryItems=new HashSet<String>();
        var activeItems=new HashSet<String>();
        if(group==Group.BUFFS||group==Group.RACIALS){
            if(group==Group.BUFFS)
                RaidBuffs.IDS.forEach((token,id)->work.put("buff:"+token,new Entry("buff",token,"","0","spell",id)));
            else for(var ability:Racials.ALL){
                // Keep variants downloaded for other characters, including on manual refresh.
                var ids=new HashSet<>(ability.variants().values());
                ids.add(ability.defaultId());
                for(String id:ids)if(id.equals(ability.id(context.cls()))||rows.containsKey("racial:"+id))
                    work.put("racial:"+id,new Entry("racial",id,"","0","spell",id));
            }
            rows.entrySet().removeIf(row->{
                String[] fields=row.getValue().split("\t",-1);
                var entry=work.get(row.getKey());
                return entry==null||!entry.id.equals(fields[5])||!previous.containsKey(fields[7]+".jpg");
            });
        }else if(group==Group.GEAR){
            var variants=gear(source);
            activeItems.addAll(UseItem.requested(this,source,rows));
            for(String id:activeItems){
                work.put("gear:"+id,new Entry("gear",id,"","0","item",id));
                String row=rows.get("gear:"+id);
                if(row!=null){
                    String[] f=row.split("\t",-1);
                    if(f[8].isBlank()||!result.containsKey(f[7]+".jpg"))retryItems.add(id);
                }
            }
            if(variants.isEmpty()&&work.isEmpty())throw new IOException(unknownItems.isEmpty()?"No gear IDs or named items in this file.":warning());
            if(variants.size()>500)throw new IOException("More than 500 gear variants in this file.");
            var stats=new TreeMap<String,String>();
            text(previous,"stats.tsv").lines().forEach(line->{
                String[] pair=line.split("\t",2);if(pair.length==2)stats.put(pair[0],pair[1]);
            });
            for(var v:variants){
                status("Gear · "+v.id);
                if(refresh||!stats.containsKey(v.key)){
                    String value="";
                    try{value=stats(v);}catch(IOException ignored){}
                    if(!value.isEmpty())stats.put(v.key,value);else noStats.add(v.id);
                }
                work.put("gear:"+v.id,new Entry("gear",v.id,"","0","item",v.id));
            }
            Set<String> attempted=new TreeSet<>(text(previous,"attempted.txt").lines().toList());
            variants.forEach(v->attempted.add(v.key));
            put(result,"attempted.txt",String.join("\n",attempted));
            put(result,"stats.tsv",stats.entrySet().stream().map(e->e.getKey()+"\t"+e.getValue()).collect(Collectors.joining("\n")));
        }else{
            for(var entry:consumables(dbc("item_data"),dbc("temporary_enchant"))){
                if(!entry.token.matches("[a-z0-9_]+"))continue;
                work.put(entry.kind+":"+entry.token,entry);
            }
            if(work.isEmpty()||work.size()>800)throw new IOException("Unexpected SimC item data");
            rows.keySet().retainAll(work.keySet());
        }
        var todo=work.entrySet().stream().filter(e->refresh||retryItems.contains(e.getValue().id)||!rows.containsKey(e.getKey())).toList();
        batch(todo,job->{
            Entry e=job.getValue();
            try{
                if(group==Group.CONSUMABLES&&engine!=null&&!e.kind.equals("temporary_enchant")
                    &&simulate(e.kind+"="+e.token,false).isEmpty()){
                    rows.remove(job.getKey());return;
                }
                var meta=wow(e.type,e.id,false);
                rows.put(job.getKey(),String.join("\t",e.kind,e.token,meta.name,e.rank,e.type,e.id,
                    meta.ptr?"ptr":"live,ptr",meta.image,meta.effect));
            }catch(ProcessCanceledException cancel){throw cancel;}
            catch(Exception ex){missing.add(e.id);}
        });
        if(rows.isEmpty()||!todo.isEmpty()&&missing.size()==todo.size())throw new IOException("No matching Wowhead data. Check connection and Live/PTR.");
        if(missing.isEmpty())result.remove("incomplete");else put(result,"incomplete","1");
        if(group==Group.GEAR){
            var queries=new TreeSet<String>();
            for(var slot:profileSlots)if(activeItems.contains(slot.id())&&rows.containsKey("gear:"+slot.id()))
                queries.add(slot.query());
            var equipped=source.lines().map(Trinkets::slot).filter(Objects::nonNull).toList();
            for(var slot:equipped){
                String row=rows.get("gear:"+slot.id());
                if(row!=null&&(activeItems.contains(slot.id())||!row.endsWith("\t")))queries.add(slot.query());
            }
            if(queries.size()>500)throw new IOException("Too many trinket variants");
            Trinkets.load(this,queries,false);
        }
        put(result,"catalog.tsv",String.join("\n",rows.values()));
        var used=rows.values().stream().map(row->row.split("\t",-1)[7]+".jpg").collect(Collectors.toSet());
        result.keySet().removeIf(k->k.endsWith(".jpg")&&!used.contains(k));
        return result;
    }
}
