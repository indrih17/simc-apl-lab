package lab.simc;

import java.io.IOException;
import java.util.*;
import java.util.regex.*;
import static lab.simc.WowData.*;

/** Resolve named use_item actions independently of which items the current actor wears. */
final class UseItem {
    private static final Pattern NAME=Pattern.compile("(?i),\\h*name\\h*=\\h*\"?([a-z0-9_]*)(?=\"?\\h*(?:,|#|\\\\|$))");
    private static final Pattern ITEM=Pattern.compile("^  \\{ \"([^\"]+)\", (\\d{1,9}), (?:[^,]+, ){8}(\\d+),");
    record Ref(String token,int start,int end){}
    static Ref parse(CharSequence line){
        var action=SpellFetch.ACTION.matcher(line);
        if(!action.find()||!action.group(1).equalsIgnoreCase("use_item"))return null;
        int end=action.end();
        while(end<line.length()&&line.charAt(end)!='#')end++;
        var name=NAME.matcher(line).region(action.end(),end);
        return name.find()?new Ref(name.group(1).toLowerCase(Locale.ROOT),name.start(1),name.end(1)):null;
    }
    static String prefix(String before){
        var ref=parse(before);
        return ref!=null&&ref.end==before.length()?ref.token:null;
    }
    static Map<String,String> aliases(Map<String,byte[]> data){
        var ids=new TreeMap<String,String>();
        for(String row:text(data,"use-items.tsv").lines().toList()){
            String[] pair=row.split("\t");
            if(pair.length==2&&pair[0].matches("[a-z0-9_]+")&&pair[1].matches("\\d{1,9}"))ids.put(pair[0],pair[1]);
        }
        return ids;
    }
    static void index(Map<String,Map<String,SimcItems.Item>> items,boolean ptr){
        var gear=items.get("gear");
        if(gear==null)return;
        var named=new TreeMap<String,SimcItems.Item>();
        for(var item:gear.values())named.put(WowFetch.token(item.name()),item);
        aliases(data(Group.GEAR,ptr)).forEach((name,id)->{
            if(gear.containsKey(id))named.put(name,gear.get(id));
        });
        items.put("use_item",named);
    }
    static SimcItems.Item find(String token,boolean ptr){
        return SimcItems.items(ptr).getOrDefault("use_item",Map.of()).get(token);
    }
    // item_data.inc is shared with the consumables downloader. Keep only the requested names.
    static Map<String,String> match(String dump,Set<String> wanted){
        var ids=new HashMap<String,String>();
        var trinkets=new HashSet<String>();
        var m=ITEM.matcher("");
        for(String row:(Iterable<String>)dump.lines()::iterator){
            if(!m.reset(row).find()||m.group(3).equals("0"))continue;
            String name=WowFetch.token(m.group(1));
            if(!wanted.contains(name))continue;
            if(m.group(3).equals("12"))trinkets.add(name);
            else if(trinkets.contains(name))continue;
            ids.put(name,m.group(2));
        }
        return ids;
    }
    static Set<String> requested(WowFetch fetch,String source,Map<String,String> rows)throws IOException{
        var wanted=new LinkedHashSet<String>();
        source.lines().map(UseItem::parse).filter(Objects::nonNull).map(Ref::token).filter(t->!t.isEmpty()).forEach(wanted::add);
        if(wanted.isEmpty())return Set.of();
        if(wanted.size()>500)throw new IOException("Too many named items");
        var ids=aliases(fetch.result);
        for(String row:rows.values()){
            String[] f=row.split("\t",-1);
            if(f[0].equals("gear")&&wanted.contains(WowFetch.token(f[2])))ids.putIfAbsent(WowFetch.token(f[2]),f[5]);
        }
        var unknown=new HashSet<>(wanted);
        unknown.removeAll(ids.keySet());
        if(!unknown.isEmpty())ids.putAll(match(fetch.dbc("item_data"),unknown));
        var selected=new LinkedHashSet<String>();
        for(String token:wanted){
            String id=ids.get(token);
            if(id==null){fetch.unknownItems.add(token);continue;}
            selected.add(id);
        }
        put(fetch.result,"use-items.tsv",String.join("\n",ids.entrySet().stream().map(e->e.getKey()+"\t"+e.getValue()).toList()));
        return selected;
    }
}
