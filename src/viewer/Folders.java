package lab.simc;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import static java.nio.file.LinkOption.NOFOLLOW_LINKS;

final class Folders {
    static final String GROUP=".apl-lab-group", PREFIX=".apl-lab-prefix";
    private static String key(String s){return s.toLowerCase(Locale.ROOT);}
    private static String[] words(String s){return s.strip().split("[\\s_-]+");}
    static List<String> parts(String name,Collection<String> names){
        String[] tokens=words(name);
        int shared=0;
        for(String other:names){
            if(name.equalsIgnoreCase(other))continue;
            String[] b=words(other);
            int i=0;
            while(i<tokens.length-1&&i<b.length&&tokens[i].equalsIgnoreCase(b[i]))i++;
            shared=Math.max(shared,i);
        }
        var result=new ArrayList<String>();
        for(int i=0;i<shared;i++){
            String word=tokens[i];
            result.add(word.matches("(?i)s[0-9]+")?word.toUpperCase(Locale.ROOT):key(word));
        }
        result.add(name.replaceFirst("^(?:[^\\s_-]+[\\s_-]+){"+shared+"}",""));
        return result;
    }
    private static String segment(String value){
        String s=value.replaceAll("[<>:\"/\\\\|?*\\p{Cntrl}]","_").strip().replaceFirst("[. ]+$","");
        if(s.length()>48)s=s.substring(0,Character.isHighSurrogate(s.charAt(47))?47:48).replaceFirst("[. ]+$","");
        if(s.isEmpty())return "Simulation";
        if(s.matches("(?i)(?:con|prn|aux|nul|com[0-9¹²³]|lpt[0-9¹²³]) *(?:\\..*)?|\\.git|"+ReportStore.RUN))s="_"+s;
        return s;
    }
    private static void inventory(Path parent,Map<String,Path> found)throws IOException{
        try(var dirs=Files.list(parent)){
            for(Path d:dirs.toList()){
                if(d.getFileName().toString().matches(ReportStore.RUN)||!ReportStore.managed(d))continue;
                Path marker=d.resolve(GROUP);
                if(ReportStore.file(marker)){
                    String name=Files.readString(marker);
                    if(found.putIfAbsent(name,d)!=null)throw new IOException("Duplicate group "+name);
                }
                inventory(d,found);
            }
        }
    }
    // Move a complete group directory in one rename. Never move an individual snapshot.
    static Map<String,List<String>> organize(Path project,Collection<String> configs)throws IOException{
        var store=new ReportStore(project);
        Files.createDirectories(store.root);
        try(var lock=store.guard()){
            var existing=new TreeMap<String,Path>(String.CASE_INSENSITIVE_ORDER);
            inventory(store.root,existing);
            var names=new TreeSet<String>(String.CASE_INSENSITIVE_ORDER);
            names.addAll(existing.keySet());
            names.addAll(configs);
            var result=new TreeMap<String,List<String>>(String.CASE_INSENSITIVE_ORDER);
            for(String name:names.stream().sorted(Comparator.comparingInt(s->words(s).length)).toList()){
                var parts=parts(name,names);
                result.put(name,parts);
                Path parent=store.root;
                for(int i=0;i<parts.size();i++){
                    String label=segment(parts.get(i));
                    boolean leaf=i==parts.size()-1;
                    Path old=leaf?existing.get(name):null;
                    String logical=String.join(" ",parts.subList(0,i+1));
                    Path dest=null;
                    for(int suffix=1;suffix<=1000;suffix++){
                        Path d=parent.resolve(label+(suffix==1?"":" ("+suffix+")"));
                        if(!Files.exists(d,NOFOLLOW_LINKS)||d.equals(old)){dest=d;break;}
                        if(!ReportStore.managed(d))continue;
                        if(leaf&&old!=null)continue;
                        Path marker=d.resolve(ReportStore.file(d.resolve(GROUP))?GROUP:PREFIX);
                        if(String.join(" ",words(Files.readString(marker))).equalsIgnoreCase(logical)){dest=d;break;}
                    }
                    if(dest==null)throw new IOException("Folder name conflict: "+name);
                    if(old!=null&&!old.equals(dest)){
                        if(dest.startsWith(old))throw new IOException("Invalid group move: "+old);
                        Files.move(old,dest);
                        for(var entry:existing.entrySet())if(entry.getValue().startsWith(old))
                            entry.setValue(dest.resolve(old.relativize(entry.getValue())));
                    }else if(!Files.exists(dest,NOFOLLOW_LINKS)){
                        Files.createDirectory(dest);
                        Files.writeString(dest.resolve(leaf?GROUP:PREFIX),leaf?name:logical,StandardOpenOption.CREATE_NEW);
                    }else if(leaf&&!ReportStore.file(dest.resolve(GROUP))){
                        Files.writeString(dest.resolve(GROUP),name,StandardOpenOption.CREATE_NEW);
                    }
                    parent=dest;
                }
            }
            return result;
        }
    }
}
