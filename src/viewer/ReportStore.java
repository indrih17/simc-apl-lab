package lab.simc;

import java.io.*;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

final class ReportStore {
    static final String RUN="[0-9]{8}-[0-9]{6}-[0-9]{3}-(?:quick|full|sim)";
    static final String PAGE="[-a-zA-Z0-9_+]{1,63}(?:\\.[-a-zA-Z0-9_+]{1,63}){0,2}";
    record Run(Path dir,String group,String alias,boolean pinned,String state,int total,List<String> pages,long bytes) {
        String id(){return dir.getFileName().toString();}
        boolean complete(){return state.equals("Completed");}
        boolean low(){return state.equals("Incomplete") && total>0 && pages.size()*10L<total*7L;}
        String stamp(){
            String s=id();
            return s.substring(6,8)+"."+s.substring(4,6)+"."+s.substring(0,4)+" "+s.substring(9,11)+":"+s.substring(11,13)+":"+s.substring(13,15);
        }
        public String toString(){
            return (pinned?"[Pinned] ":"")+stamp()+(alias.isBlank()?"":" — "+alias)
                +(complete()?"":" · "+state+" "+pages.size()+"/"+(total>0?total:"?"))+" · "+size(bytes);
        }
    }
    static String size(long n){return String.format(Locale.ROOT,"%.1f %s",n>=1073741824?n/1073741824.0:n/1048576.0,n>=1073741824?"GB":"MB");}
    final Path root;
    ReportStore(Path project)throws IOException {
        root=project.toRealPath().resolve("reports");
        if(Files.exists(root,NOFOLLOW_LINKS))checkDir(root);
    }
    static void checkDir(Path p)throws IOException{
        if(!Files.isDirectory(p,NOFOLLOW_LINKS)||!p.toRealPath().equals(p)) throw new IOException("Unexpected report path: "+p);
    }
    static boolean file(Path p){return Files.isRegularFile(p,NOFOLLOW_LINKS);}
    static boolean output(Path p)throws IOException{return file(p)&&Files.size(p)>0;}
    static Properties properties(Path p)throws IOException{
        Properties a=new Properties();
        if(Files.exists(p,NOFOLLOW_LINKS)){
            if(!file(p)||Files.size(p)>4194304)throw new IOException("Invalid report metadata: "+p);
            try(InputStream in=Files.newInputStream(p)){a.loadFromXML(in);}
        }
        return a;
    }
    boolean group(Path dir)throws IOException{
        if(!dir.startsWith(root)||dir.equals(root))return false;
        for(Path p=dir;!p.equals(root);p=p.getParent())if(!managed(p))return false;
        return file(dir.resolve(".apl-lab-group"));
    }
    static boolean managed(Path dir)throws IOException{
        if(!Files.isDirectory(dir,NOFOLLOW_LINKS))return false;
        checkDir(dir);
        return file(dir.resolve(".apl-lab-group"))||file(dir.resolve(".apl-lab-prefix"));
    }
    void validate(Path d)throws IOException{
        if(!d.getFileName().toString().matches(RUN)||(!root.equals(d.getParent())&&!group(d.getParent())))throw new IOException("Invalid run directory");
        checkDir(d);
    }
    List<Path> directories(List<String> skipped)throws IOException{
        List<Path> list=new ArrayList<>();
        collect(root,list,skipped);
        list.sort(Comparator.comparing(Path::getFileName).reversed());
        return list;
    }
    private void collect(Path parent,List<Path> list,List<String> skipped)throws IOException{
        try(var files=Files.list(parent)){
            for(Path d:files.toList())try{
                if(d.getFileName().toString().matches(RUN))list.add(d);
                else if(managed(d))collect(d,list,skipped);
            }catch(IOException ex){skipped.add(d.getFileName()+": "+ex.getMessage());}
        }
    }
    Path locate(String id)throws IOException{
        Path found=null;
        for(Path dir:directories(new ArrayList<>())){
            if(id!=null&&!id.equals(dir.getFileName().toString()))continue;
            validate(dir);
            if(id==null){if(output(dir.resolve("index.html")))return dir;continue;}
            if(found!=null)throw new IOException("Ambiguous report ID "+id);
            found=dir;
        }
        if(found==null)throw new IOException("Report not found");
        return found;
    }
    Run read(Path d,boolean busy)throws IOException{
        validate(d);
        Properties config=properties(d.resolve("configuration.xml")), meta=properties(d.resolve("report-info.xml"));
        String matrix=config.getProperty("matrix","");
        int total=matrix.isBlank()?0:matrix.split(",").length;
        boolean complete=output(d.resolve("index.html")),failed=file(d.resolve("run.failed"));
        List<String> pages=new ArrayList<>();
        Path plan=d.resolve("run.plan");
        if(!complete){
            boolean marked=file(plan);
            List<String> ids;
            if(marked){
                ids=Files.readAllLines(plan);
                total=ids.size();
            }else try(var files=Files.list(d)){
                ids=files.map(f->f.getFileName().toString()).filter(n->n.endsWith(".command.txt"))
                    .map(n->n.substring(0,n.length()-12)).sorted().toList();
            }
            for(String id:ids)if(id.matches(PAGE)){
                failed|=file(d.resolve(id+".failed"));
                if((!marked||file(d.resolve(id+".done")))&&output(d.resolve(id+".json"))&&output(d.resolve(id+".html")))pages.add(id);
            }
        }
        String state=complete?"Completed":failed?"Failed":busy?"Unfinished":total>0&&pages.size()*10L>=total*7L?"Partial":"Incomplete";
        long bytes=0;
        try(var files=Files.walk(d)){
            for(Path p:(Iterable<Path>)files::iterator){
                BasicFileAttributes a=Files.readAttributes(p,BasicFileAttributes.class,NOFOLLOW_LINKS);
                if(a.isSymbolicLink()||a.isOther())throw new IOException("Linked report entry: "+p);
                if(a.isRegularFile())bytes+=a.size();
            }
        }
        return new Run(d,config.getProperty("name",d.getFileName().toString().substring(20)),
            meta.getProperty("name",""),Boolean.parseBoolean(meta.getProperty("pinned")),state,total,List.copyOf(pages),bytes);
    }
    record Snapshot(List<Run> runs,boolean busy,List<String> skipped){}
    Snapshot scan()throws IOException {
        if(Files.notExists(root))return new Snapshot(List.of(),false,List.of());
        checkDir(root);
        boolean busy=false;
        if(Files.exists(root.resolve("run.lock")))try(var ignored=FileChannel.open(root.resolve("run.lock"),StandardOpenOption.WRITE,NOFOLLOW_LINKS)){}
        catch(IOException e){busy=true;}
        List<Run> runs=new ArrayList<>();
        List<String> skipped=new ArrayList<>();
        for(Path d:directories(skipped))
            try{runs.add(read(d,busy));}catch(IOException e){skipped.add(d.getFileName()+": "+e.getMessage());}
        return new Snapshot(List.copyOf(runs),busy,skipped);
    }
    FileChannel guard()throws IOException {
        checkDir(root);
        try{return FileChannel.open(root.resolve("run.lock"),StandardOpenOption.CREATE,StandardOpenOption.WRITE,NOFOLLOW_LINKS,com.sun.nio.file.ExtendedOpenOption.NOSHARE_WRITE);}
        catch(IOException ex){throw new IOException("Cannot lock reports. Wait for the simulation to finish and refresh.",ex);}
    }
    private void verify(Run r)throws IOException{
        if(!read(r.dir(),false).equals(r))throw new IOException("Report changed. Refresh first: "+r.id());
    }
    synchronized void save(Run r,String name,boolean pin)throws IOException{
        try(var ignored=guard()){
            verify(r);
            Properties props=new Properties();
            props.setProperty("name",name.strip());
            props.setProperty("pinned",Boolean.toString(pin));
            Path tmp=Files.createTempFile(r.dir(),"report-info-",".tmp");
            try{
                try(var out=Files.newOutputStream(tmp)){props.storeToXML(out,null);}
                Files.move(tmp,r.dir().resolve("report-info.xml"),StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
            }finally{Files.deleteIfExists(tmp);}
        }
    }
    interface Trash {boolean move(Path p)throws IOException;}
    synchronized void remove(List<Run> runs,Trash trash)throws IOException {
        try(var ignored=guard()){
            for(Run r:runs){
                if(r.pinned())throw new IOException("Unpin first: "+r.id());
                verify(r);
            }
            for(Run r:runs)if(!trash.move(r.dir()))throw new IOException("Could not recycle "+r.id()+". Check the Recycle Bin for earlier items.");
        }
    }
    static List<Run> candidates(List<Run> runs,String group,int keep,boolean low){
        Map<String,Integer> ranks=new HashMap<>();
        return runs.stream().filter(r->!r.pinned()&&(group==null||group.equals(r.group())))
            .filter(r->low?r.low():r.complete()&&ranks.merge(r.group(),1,Integer::sum)>keep).toList();
    }
}
