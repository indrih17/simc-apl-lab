package lab.simc;

import com.intellij.openapi.application.PathManager;
import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;

final class EngineCatalog {
    record Engine(String id,String name,Path path) {
        public String toString(){return name;}
    }
    static Path location(){return Path.of(PathManager.getConfigPath(),"simc-apl-engines.xml");}
    static List<Engine> load(Path file)throws IOException{
        if(Files.notExists(file))return List.of();
        Properties props=new Properties();
        try(var in=Files.newInputStream(file)){props.loadFromXML(in);}
        List<Engine> result=new ArrayList<>();
        for(String id:props.getProperty("ids","").split(",")){
            if(id.isEmpty())continue;
            String name=props.getProperty(id+".name"),path=props.getProperty(id+".path");
            if(name==null||path==null||name.isBlank()||path.isBlank())throw new IOException("Invalid engine entry "+id);
            result.add(new Engine(id,name,Path.of(path)));
        }
        return result;
    }
    static void save(Path file,List<Engine> entries)throws IOException{
        Properties props=new Properties();
        props.setProperty("ids",String.join(",",entries.stream().map(Engine::id).toList()));
        for(Engine e:entries){
            props.setProperty(e.id()+".name",e.name());
            props.setProperty(e.id()+".path",e.path().toString());
        }
        Path tmp=Files.createTempFile(file.getParent(),"simc-engines-",".tmp");
        try{
            try(var out=Files.newOutputStream(tmp)){props.storeToXML(out,null);}
            Files.move(tmp,file,StandardCopyOption.ATOMIC_MOVE,StandardCopyOption.REPLACE_EXISTING);
        }finally{Files.deleteIfExists(tmp);}
    }
    static Engine find(List<Engine> entries,String id)throws IOException{
        Engine e=entries.stream().filter(x->x.id().equals(id)).findFirst().orElseThrow(
            ()->new IOException("The selected engine was removed. Select another engine in Edit Simulation."));
        if(!LabFiles.valid(e.path()))throw new IOException("Missing engine: "+e.path()+". Check Tools > SimulationCraft Engine.");
        return e;
    }
    static String inherited(Path root,String details)throws IOException{
        Path file=root.toRealPath().resolve(details).toRealPath();
        if(!file.startsWith(root.toRealPath()))throw new IOException("Invalid details file");
        String mode="live";
        for(String raw:Files.readAllLines(file)){
            String line=raw.replace("\uFEFF","").split("#",2)[0].strip();
            if(line.matches("(?i)ptr\\s*=\\s*[01]"))mode=line.endsWith("1")?"ptr":"live";
            else if(line.matches("(?i).*\\bptr\\s*=.*")||line.startsWith("input="))
                throw new IOException("Cannot preview dynamic settings. Check the report for the actual version.");
        }
        return mode;
    }
    static final Pattern HEADER=Pattern.compile("SimulationCraft (\\S+) for World of Warcraft (\\S+) (Live|PTR)\\b(.*)",Pattern.CASE_INSENSITIVE);
    static String probe(Path exe,String mode)throws IOException,InterruptedException{
        if(!LabFiles.valid(exe))throw new IOException("Missing engine: "+exe);
        Path dir=Files.createTempDirectory("simc-version-"),out=dir.resolve("version.txt");
        Process process=null;
        try{
            process=new ProcessBuilder(exe.toString(),"ptr="+(mode.equals("ptr")?"1":"0"),"spell_query=spell.id=1")
                .directory(dir.toFile()).redirectErrorStream(true).redirectOutput(out.toFile()).start();
            if(!process.waitFor(8,TimeUnit.SECONDS))throw new IOException("Version check timed out");
            try(var lines=Files.lines(out)){
                for(String line:lines.limit(20).toList()){
                    Matcher m=HEADER.matcher(line);
                    if(!m.find())continue;
                    if(!m.group(3).equalsIgnoreCase(mode))throw new IOException("Requested "+mode.toUpperCase(Locale.ROOT)+", engine reported "+m.group(3));
                    return "WoW "+m.group(2)+" "+m.group(3)+"  ·  SimC "+m.group(1)+m.group(4).replace("git build ","");
                }
            }
            throw new IOException("No SimC version header (exit "+process.exitValue()+")");
        }finally{
            if(process!=null&&process.isAlive())process.destroyForcibly().waitFor(2,TimeUnit.SECONDS);
            try{Files.deleteIfExists(out);Files.deleteIfExists(dir);}catch(IOException ignored){}
        }
    }
}
