package lab.simc;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.*;
import java.math.BigDecimal;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.*;
import static lab.simc.WowData.*;

/** Build the effect index while downloading, never while typing. */
final class EffectCatalog {
    // spelleffect_data_t in SimC's generated sc_spell_data[_ptr].inc.
    // The four class flag words occupy columns 18..21.
    static final Map<String,Integer> FIELDS=new LinkedHashMap<>();
    static {
        String[] names={"","","","","sub_type","scaling_class","attribute","coefficient","delta","bonus",
            "sp_coefficient","ap_coefficient","period","radius","max_radius","base_value","misc_value1",
            "misc_value2","","","","","","chain_multiplier","points_per_combo_points","points_per_level",
            "","chain_target"};
        for(int i=0;i<names.length;i++)if(!names[i].isEmpty())FIELDS.put(names[i],i);
    }
    static final Pattern EFFECT=Pattern.compile("(?m)^#(\\d+) +\\(id=(\\d+)\\) *: *(.*)$");
    static final Pattern MOD=Pattern.compile("(?m)^ +Modified By: (.*)$");
    static final Pattern NUMBER=Pattern.compile("-?(?:\\d+(?:\\.\\d*)?|\\.\\d+)(?:[eE][+-]?\\d+)?");
    static final Pattern SEP=Pattern.compile("[{},\\s]+");
    static final Pattern DUMP_VALUE=Pattern.compile("(Base Value|AP Coefficient|SP Coefficient): ("+NUMBER+")");
    static String key(String cls){return "effects-v1-"+cls;}
    static boolean full(Map<String,byte[]> data){return data.containsKey(key("all0"));}
    static boolean ready(Map<String,byte[]> data,String cls){
        return cls.isEmpty()?full(data):data.containsKey(key(cls))&&data.containsKey(key(cls)+".gz");
    }
    static void storeAll(Map<String,byte[]> out,String dump,Map<String,String[]> values)throws IOException{
        // Keep entries below the archive reader's 4 MiB limit. Navigation inflates only one chunk.
        out.keySet().removeIf(k->k.startsWith(key("all")));
        var headers=SpellFetch.HEADER.matcher(dump);
        int start=0,chunk=0,count=0;
        while(headers.find()){
            if(++count<=800)continue;
            store(out,"all"+chunk++,dump.substring(start,headers.start()),values);
            start=headers.start();
            count=1;
        }
        if(count==0)throw new IOException("Empty spell dump");
        store(out,"all"+chunk,dump.substring(start),values);
    }
    static Map<String,String[]> values(String inc,String build)throws IOException{
        var lines=inc.lines().iterator();
        if(!lines.hasNext()||!lines.next().strip().endsWith("build level "+build))
            throw new IOException("Effect and spell builds differ");
        while(lines.hasNext()&&!lines.next().startsWith("static spelleffect_data_t ")){}
        Map<String,String[]> result=new HashMap<>();
        while(lines.hasNext()){
            String line=lines.next().strip();
            if(line.startsWith("};"))break;
            if(!line.startsWith("{"))continue;
            String[] row=SEP.split(line.substring(1).strip());
            if(row.length!=34)throw new IOException("Unexpected SimC effect layout: "+row.length);
            result.put(row[0],row);
        }
        if(result.isEmpty())throw new IOException("No SimC effect values");
        return result;
    }
    static String decimal(String s){
        return s.startsWith("0x")?Long.toString(Long.parseLong(s.substring(2),16)):
            new BigDecimal(s).stripTrailingZeros().toPlainString();
    }
    static void store(Map<String,byte[]> out,String cls,String dump,Map<String,String[]> values)throws IOException{
        var headers=SpellFetch.HEADER.matcher(dump).results().toList();
        var rows=new StringBuilder();
        for(int i=0;i<headers.size();i++){
            var h=headers.get(i);
            int end=i+1<headers.size()?headers.get(i+1).start():dump.length();
            String block=dump.substring(h.start(),end);
            var effects=EFFECT.matcher(block).results().toList();
            for(int j=0;j<effects.size();j++){
                var m=effects.get(j);
                String id=m.group(2);
                if(id.equals("0"))continue;
                String body=block.substring(m.end(),j+1<effects.size()?effects.get(j+1).start():block.length());
                var mod=MOD.matcher(body);
                String title=m.group(3).replaceFirst("^Apply Aura \\(6\\) \\| ","").replaceFirst(" \\(\\d+\\)","");
                String[] row=values.get(id);
                var fields=new StringJoiner(",");
                if(row!=null&&row[1].equals(h.group(2))&&Integer.parseInt(row[2])+1==Integer.parseInt(m.group(1))){
                    for(int col:FIELDS.values())fields.add(decimal(row[col]));
                }else{
                    // The dump omits fields. Never infer zero for an absent value.
                    var known=new HashMap<String,String>();
                    var v=DUMP_VALUE.matcher(body);
                    while(v.find())known.put(v.group(1).toLowerCase(Locale.ROOT).replace(' ','_'),v.group(2));
                    for(String field:FIELDS.keySet())fields.add(known.getOrDefault(field,""));
                }
                rows.append(String.join("\t",id,h.group(2),m.group(1),WowFetch.clean(h.group(1)),
                    WowFetch.clean(title),mod.find()?WowFetch.clean(mod.group(1)):"",fields.toString(),
                    Integer.toString(h.start()),Integer.toString(end))).append('\n');
            }
        }
        put(out,key(cls),rows.toString());
        byte[] raw=dump.getBytes(StandardCharsets.UTF_8);
        if(raw.length>4194304)throw new IOException("Spell dump chunk too large");
        var bytes=new ByteArrayOutputStream();
        try(var gz=new GZIPOutputStream(bytes)){gz.write(raw);}
        out.put(key(cls)+".gz",bytes.toByteArray());
    }
    record Effect(String id,String spell,String number,String name,String type,String modified,
                  String values,String cls,int start,int end,String token){
        Map<String,String> fields(){
            String[] parts=values.split(",",-1);
            var fields=new LinkedHashMap<String,String>();
            int i=0;
            for(String field:FIELDS.keySet()){
                if(i<parts.length&&NUMBER.matcher(parts[i]).matches())fields.put(field,parts[i]);
                i++;
            }
            return fields;
        }
        String full(Map<String,byte[]> data){
            byte[] bytes=data.get(key(cls)+".gz");
            if(bytes==null)return "";
            try(var gz=new GZIPInputStream(new ByteArrayInputStream(bytes))){
                String dump=new String(gz.readNBytes(4194304),StandardCharsets.UTF_8);
                return start>=0&&start<end&&end<=dump.length()?dump.substring(start,end).strip():"";
            }catch(IOException ex){return "";}
        }
        String label(){return name+" #"+number+" · "+type;}
        String line(String field){
            String value=fields().get(field);
            return value==null?null:"override.spell_data=effect."+id+"."+field+"="+value;
        }
        List<String> order(){
            var known=fields();
            var order=new LinkedHashSet<String>();
            for(String f:List.of("ap_coefficient","sp_coefficient","base_value","coefficient","period","points_per_combo_points"))
                if(known.containsKey(f)&&!known.get(f).equals("0"))order.add(f);
            order.add("base_value");
            order.addAll(known.keySet());
            order.addAll(FIELDS.keySet());
            order.add("class_flags");
            return List.copyOf(order);
        }
    }
    final Map<String,Effect> byId=new LinkedHashMap<>();
    final Map<String,List<Effect>> bySpell=new HashMap<>();
    EffectCatalog(Map<String,byte[]> data){this(data,"");}
    private EffectCatalog(Map<String,byte[]> data,String scope){
        List<String> sources=new ArrayList<>();
        if(!scope.isEmpty())sources.add(scope);
        else if(full(data)){
            for(int i=0;data.containsKey(key("all"+i));i++)sources.add("all"+i);
        }else sources.addAll(CLASSES);
        for(String cls:sources)text(data,key(cls)).lines().forEach(line->{
            String[] p=line.split("\t",-1);
            if(p.length!=9||!p[0].matches("\\d+")||!p[1].matches("\\d+")||!p[2].matches("\\d+"))return;
            try{
                var e=new Effect(p[0],p[1],p[2],p[3],p[4],p[5],p[6],cls,Integer.parseInt(p[7]),Integer.parseInt(p[8]),WowFetch.token(p[3]));
                if(byId.putIfAbsent(e.id,e)==null)bySpell.computeIfAbsent(e.spell,k->new ArrayList<>()).add(e);
            }catch(NumberFormatException ignored){}
        });
    }
    private static final Pattern TRIGGERS=Pattern.compile("(?m)^Triggered By +: (.*)$");
    private static final Pattern PARENT=Pattern.compile("\\((\\d+)\\)");

    // Explicit class, specialization and talent definitions outrank the dump's generic
    // Class field. Secondary hits often have only a Triggered By link or a shared name.
    private EffectCatalog(EffectCatalog source,Map<String,byte[]> data,SpellCatalog.Context ctx){
        var direct=new HashMap<String,Set<String>>();
        var names=new HashMap<String,Set<String>>();
        for(String row:text(data,ctx.branch()+"-"+ctx.cls()+".tsv").split("\n")){
            String[] f=row.split("\t",5);
            if(f.length<5)continue;
            // A bare "Class: Rogue" on an unlisted effect is not proof it is shared.
            if(f[3].startsWith("e")&&f[2].equals("*"))continue;
            var specs=Arrays.asList(f[2].split(","));
            direct.computeIfAbsent(f[1],k->new HashSet<>()).addAll(specs);
            names.computeIfAbsent(f[0],k->new HashSet<>()).addAll(specs);
        }
        var parents=new HashMap<String,Set<String>>();
        byte[] bytes=data.get(key(ctx.cls())+".gz");
        if(bytes!=null)try(var gz=new GZIPInputStream(new ByteArrayInputStream(bytes))){
            var dump=new String(gz.readNBytes(4194304),StandardCharsets.UTF_8);
            for(var effects:source.bySpell.values()){
                var e=effects.getFirst();
                if(direct.containsKey(e.spell)||e.start<0||e.start>=e.end||e.end>dump.length())continue;
                var trigger=TRIGGERS.matcher(dump).region(e.start,e.end);
                while(trigger.find()){
                    var ids=PARENT.matcher(trigger.group(1));
                    while(ids.find())parents.computeIfAbsent(e.spell,k->new HashSet<>()).add(ids.group(1));
                }
            }
        }catch(IOException ignored){ /* Retain the indexed spell and talent restrictions. */ }
        var allowed=new HashSet<String>();
        for(var effects:source.bySpell.values()){
            var e=effects.getFirst();
            var specs=direct.get(e.spell);
            if(specs==null&&parents.containsKey(e.spell))continue;
            if(specs==null)specs=names.get(e.token);
            if(specs!=null&&(specs.contains("*")||specs.contains(ctx.spec())))
                allowed.add(e.spell);
        }
        // Union all reachable sources. Cycles without an eligible root stay excluded.
        boolean changed;
        do{
            changed=false;
            for(var link:parents.entrySet()){
                if(!allowed.contains(link.getKey())&&!Collections.disjoint(allowed,link.getValue()))
                    changed|=allowed.add(link.getKey());
            }
        }while(changed);
        for(var e:source.byId.values())if(allowed.contains(e.spell)){
            byId.put(e.id,e);
            bySpell.computeIfAbsent(e.spell,k->new ArrayList<>()).add(e);
        }
    }
    static final Map<String,EffectCatalog> CACHE=new ConcurrentHashMap<>();
    static EffectCatalog get(boolean ptr){
        return get(new SpellCatalog.Context("","",ptr));
    }
    static EffectCatalog get(SpellCatalog.Context context){
        var ctx=SpellCatalog.inferClass(context);
        String key=ctx.branch()+":"+ctx.cls();
        var data=SpellCatalog.data(ctx.ptr());
        var source=CACHE.computeIfAbsent(key,k->new EffectCatalog(data,ctx.cls()));
        if(ctx.cls().isEmpty()||ctx.spec().isEmpty()||!data.containsKey(ctx.branch()+"-"+ctx.cls()+".tsv")
            ||text(data,ctx.branch()+".specs").lines().noneMatch(s->s.equals(ctx.cls()+" "+ctx.spec())))return source;
        return CACHE.computeIfAbsent(key+":"+ctx.spec(),k->new EffectCatalog(source,data,ctx));
    }
}
