package lab.simc;

import com.google.gson.JsonParser;
import com.intellij.openapi.editor.Document;
import com.intellij.psi.PsiFile;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.regex.*;
import static lab.simc.WowData.*;

/** Character names and slot ownership stay in the document. Only numeric item variants are shared. */
final class Trinkets {
    static final String FILE="trinket-effects.tsv";
    static final Pattern ROW=Pattern.compile("(?im)^\\h*(ptr|spec|copy|potion|trinket[12]|death_knight|demon_hunter|"+
        String.join("|",CLASSES)+")\\h*=\\h*([^#\\r\\n]*)");
    static final Pattern QUERY=Pattern.compile("(\\d{1,9})(?:\\?ilvl=([1-9]\\d{0,3})|\\?bonus=\\d{1,9}(?::\\d{1,9}){0,60})?");
    static final Pattern LEVEL=Pattern.compile("<!--ilvl-->(\\d{1,4})\\b");
    record Slot(String id,String level,String bonus){
        String query(){
            if(!level.isEmpty())return id+"?ilvl="+level;
            if(!bonus.isEmpty())return id+"?bonus="+bonus.replace('/',':');
            return id;
        }
    }
    // sharedFrom is null for a concrete actor, empty for an unnamed Suite parent.
    record Actor(int start,String name,String cls,String spec,boolean ptr,String potion,Map<String,Slot> slots,
                 String sharedFrom){}
    static Slot slot(String line){
        var m=SimcItems.GEAR.matcher(line);
        if(!m.find()||!m.group(1).toLowerCase(Locale.ROOT).startsWith("trinket"))return null;
        String key=SimcItems.Gear.key(line.replaceAll("(?i)\\bilvl\\h*=","ilevel="));
        if(key.isEmpty())return null;
        String level="",bonus="";
        for(String field:key.split(",")){
            if(field.startsWith("ilevel="))level=field.substring(7);
            if(field.startsWith("bonus_id="))bonus=field.substring(9);
        }
        var slot=new Slot(m.group(2),level,bonus);
        return QUERY.matcher(slot.query()).matches()?slot:null;
    }
    static List<Actor> parse(CharSequence source,boolean ptr){
        var actors=new ArrayList<Actor>();
        var m=ROW.matcher(source);
        Actor current=null;
        while(m.find()){
            String key=m.group(1).toLowerCase(Locale.ROOT).replace("_","");
            String value=m.group(2).replace("\"","").replace("\\","").strip();
            if(key.equals("ptr")){ptr=value.equals("1")||value.equalsIgnoreCase("true");continue;}
            if(CLASSES.contains(key)||key.equals("copy")){
                if(key.equals("copy")){
                    int comma=value.indexOf(',');
                    var parent=current;
                    String from=comma<0?"":value.substring(comma+1).strip();
                    if(comma>=0){
                        value=value.substring(0,comma).strip();
                        parent=actors.stream().filter(a->a.name.equals(from)).findFirst().orElse(null);
                    }
                    current=parent==null?new Actor(m.start(),value,"","",ptr,"",new HashMap<>(),from):
                        new Actor(m.start(),value,parent.cls,parent.spec,parent.ptr,parent.potion,new HashMap<>(parent.slots),parent.sharedFrom);
                }else current=new Actor(m.start(),value,key,"",ptr,"",new HashMap<>(),null);
                actors.add(current);
            }else if(current!=null){
                if(key.equals("spec")||key.equals("potion")){
                    value=value.toLowerCase(Locale.ROOT);
                    current=new Actor(current.start,current.name,current.cls,key.equals("spec")?value:current.spec,
                        current.ptr,key.equals("potion")?value:current.potion,current.slots,current.sharedFrom);
                    actors.set(actors.size()-1,current);
                }else{
                    var slot=slot(m.group());
                    if(slot==null&&current.sharedFrom==null)current.slots.remove(key);
                    else current.slots.put(key,slot);
                }
            }
        }
        return actors;
    }
    record Profiles(List<Actor> local,List<Actor> shared){
        List<Actor> at(int offset,SpellCatalog.Context ctx){
            for(var a:local.reversed())if(a.start<=offset){
                if(a.sharedFrom==null)return a.ptr==ctx.ptr()?List.of(a):List.of();
                if(shared.isEmpty())return a.ptr==ctx.ptr()?List.of(concrete(a,a)):List.of();
                return matching(shared,ctx).stream()
                    .filter(parent->a.sharedFrom.isEmpty()||a.sharedFrom.equals(parent.name))
                    .map(parent->concrete(a,parent)).toList();
            }
            return matching(local.isEmpty()?shared:local,ctx);
        }
        private static List<Actor> matching(List<Actor> actors,SpellCatalog.Context ctx){
            return actors.stream().filter(a->a.ptr==ctx.ptr()
                &&(ctx.cls().isEmpty()||ctx.cls().equals(a.cls))
                &&(ctx.spec().isEmpty()||a.spec.isEmpty()||ctx.spec().equals(a.spec))).toList();
        }
        private static Actor concrete(Actor copy,Actor parent){
            var slots=new HashMap<>(parent.slots);
            slots.putAll(copy.slots);
            slots.values().removeIf(Objects::isNull);
            return new Actor(copy.start,parent.name,parent.cls,copy.spec.isEmpty()?parent.spec:copy.spec,
                parent.ptr,copy.potion.isEmpty()?parent.potion:copy.potion,slots,null);
        }
    }
    static List<Actor> actors(PsiFile file,Document doc,int at,SpellCatalog.Context ctx){
        return SpellCatalog.shared(file,doc).trinkets().at(at,ctx);
    }
    record Value(String level,String effect){}
    static Map<String,Value> values(Map<String,byte[]> data){
        var values=new TreeMap<String,Value>();
        for(String row:text(data,FILE).lines().toList()){
            String[] f=row.split("\t",3);
            if(f.length==3&&QUERY.matcher(f[0]).matches()&&f[1].matches("[1-9]\\d{0,3}"))values.put(f[0],new Value(f[1],f[2]));
        }
        return values;
    }
    static Value fetch(WowFetch fetch,String query)throws IOException{
        var request=QUERY.matcher(query);
        if(!request.matches())throw new IOException("Invalid item query");
        String url="https://nether.wowhead.com/"+(fetch.context.ptr()?"ptr-2/":"")+"tooltip/item/"+query;
        var json=JsonParser.parseString(new String(fetch.get(url,512000),StandardCharsets.UTF_8)).getAsJsonObject();
        if(!json.has("tooltip")||!json.get("tooltip").isJsonPrimitive())throw new IOException("Missing item tooltip");
        String html=json.get("tooltip").getAsString();
        var level=LEVEL.matcher(html);
        String effect=WowFetch.tip(html,"item");
        if(!level.find()||effect.isBlank()||request.group(2)!=null&&!request.group(2).equals(level.group(1)))
            throw new IOException("Missing or mismatched item level or effect");
        return new Value(level.group(1),effect);
    }
    static void load(WowFetch fetch,Set<String> queries,boolean automatic)throws IOException{
        if(queries.isEmpty())return;
        var values=values(fetch.result);
        for(String query:queries){
            if(!automatic&&!fetch.refresh&&values.containsKey(query))continue;
            fetch.status("Trinket · "+query);
            try{values.put(query,fetch(fetch,query));}
            catch(IOException|com.google.gson.JsonParseException ex){
                if(automatic)throw new IOException("Trinket update failed",ex);
                fetch.missing.add(query);
            }
        }
        put(fetch.result,FILE,String.join("\n",values.entrySet().stream().map(e->
            e.getKey()+"\t"+e.getValue().level+"\t"+e.getValue().effect).toList()));
    }
    record View(SimcItems.Item item,boolean missing){}
    static View view(SimcItems.Item item,List<Actor> actors){
        var byValue=new TreeMap<String,Set<String>>();
        var values=values(data(Group.GEAR,item.ptr()));
        boolean missing=false;
        for(var actor:actors)for(var slot:actor.slots.values()){
            if(!slot.id.equals(item.id()))continue;
            var value=values.get(slot.query());
            if(value==null)missing=true;
            String label=value==null?(slot.level.isEmpty()?"Item level unknown":"ilvl "+slot.level)+" — load profile values":
                "ilvl "+value.level+" — "+value.effect;
            byValue.computeIfAbsent(label,k->new TreeSet<>()).add(actor.name);
        }
        String effect;
        if(byValue.isEmpty())effect=item.effect().isBlank()?"":"Base tooltip — "+item.effect();
        else{
            var lines=new ArrayList<String>();
            byValue.forEach((value,names)->lines.add(String.join(", ",names)+" · "+value));
            effect=String.join("\n\n",lines);
        }
        return new View(new SimcItems.Item(item.kind(),item.token(),item.name(),item.rank(),item.type(),
            item.id(),item.versions(),item.image(),effect,item.stats(),item.ptr()),missing);
    }
}
