package lab.simc;

import java.io.*;
import java.util.*;
import java.util.regex.*;
import static lab.simc.WowData.*;

/** Convert the current class dump into the same lookup rows as GenerateSpells.py.
 * Only spell IDs referenced by the open APL need Wowhead icons. */
final class SpellFetch {
    static final Pattern ACTION=Pattern.compile("(?im)^\\h*actions(?:\\.\\w+)?\\h*\\+?=\\h*/?([a-z0-9_]+)");
    static final Pattern REF=Pattern.compile("(?i)\\b(dot|buff|debuff|talent|action|cooldown|active_dot|prev_gcd|spell_targets)\\.(?:\\d+\\.)?([a-z0-9_]+)");
    static final Pattern HEADER=Pattern.compile("(?m)^Name +: (.+?) \\((?:desc=.*?\\()?id=(\\d+)\\)(.*)$");
    static final Pattern FIELD=Pattern.compile("(?m)^([A-Za-z ]+?) +: *(.*)$");
    static final Pattern SPEC=Pattern.compile("(?m)^  (\\w+)\\s+= (\\d+)");
    static final Pattern NUMBER=Pattern.compile("\\d+");
    final WowFetch fetch;
    final Map<String,String> specs=new TreeMap<>();
    final Map<String,Map<String,Set<String>>> definitions=new TreeMap<>();
    final String branch;
    String build="";
    SpellFetch(WowFetch fetch){this.fetch=fetch;branch=fetch.context.branch();}

    static Set<String> tokens(String text){
        var names=new TreeSet<String>();
        for(String line:text.split("\n")){
            line=line.split("#",2)[0].toLowerCase(Locale.ROOT);
            var m=ACTION.matcher(line);
            if(m.find())names.add(m.group(1));
            m=REF.matcher(line);
            while(m.find())names.add(m.group(2));
        }
        if(names.contains("bs_inc"))names.add("berserk");
        if(names.contains("swipe_bear"))names.add("swipe");
        return names;
    }
    static boolean ready(String source,SpellCatalog.Context context){
        var stored=SpellCatalog.loaded(context);
        return !stored.isEmpty()&&stored.containsAll(tokens(source));
    }
    static boolean hasIcon(Map<String,byte[]> data,String id){
        if(data.containsKey(id+".retry"))return false;
        String icon=text(data,id+".icon");
        byte[] image=data.get(icon+".jpg");
        return !icon.isBlank()&&image!=null&&image.length>0;
    }
    static String normalize(String s){return s.toLowerCase(Locale.ROOT).replace("death_knight","deathknight")
        .replace("demon_hunter","demonhunter").replace("death knight","deathknight").replace("demon hunter","demonhunter");}
    void parseSpecs(String text){
        var m=SPEC.matcher(text);
        while(m.find()){
            String[] pair=normalize(m.group(1)).split("_",2);
            if(pair.length==2&&CLASSES.contains(pair[0]))specs.put(m.group(2),pair[0]+" "+pair[1]);
        }
    }
    void definitions(String text,String kind){
        for(String line:text.split("\n")){
            if(!line.startsWith("  {")||!line.contains("\""))continue;
            String[] split=line.split("\"",3);
            if(split.length!=3)continue;
            var fields=NUMBER.matcher(split[0]).results().map(MatchResult::group).toList();
            boolean trait=kind.equals("t");
            if(trait?(fields.size()!=13||!Set.of("1","2","3").contains(fields.get(0))):fields.size()!=4)continue;
            int cid=Integer.parseInt(fields.get(trait?1:0));
            if(cid<1||cid>CLASSES.size())continue;
            String cls=CLASSES.get(cid-1),id=fields.get(trait?7:2);
            var choices=trait?NUMBER.matcher(split[2].split("}",2)[0]).results().map(MatchResult::group).toList():List.of(fields.get(1));
            var defs=definitions.computeIfAbsent(cls,k->new HashMap<>());
            var allowed=defs.computeIfAbsent(id+"\t"+WowFetch.token(split[1])+"\t"+kind,k->new TreeSet<>());
            for(String choice:choices){
                var spec=specs.getOrDefault(choice,"");
                if(spec.startsWith(cls+" "))allowed.add(spec.substring(cls.length()+1));
            }
        }
    }
    record Block(String name,String header,String text,Map<String,String> fields){}
    static String description(Block b,Map<String,Block> blocks){
        String text=b.fields.getOrDefault("Description",b.fields.getOrDefault("Tooltip",""));
        for(int i=0;i<3&&text.startsWith("$@spelldesc");i++){
            var ref=blocks.get(text.substring(11).strip());
            if(ref==null)break;
            text=ref.fields.getOrDefault("Description","");
        }
        text=Pattern.compile("\\$\\?[^\\[]+\\[([^\\[\\]]*)\\]\\[([^\\[\\]]*)\\]").matcher(text)
            .replaceAll(m->Matcher.quoteReplacement(m.group(2).length()<20?m.group(2):""));
        text=Pattern.compile("\\$(\\d+)([du])\\b").matcher(text).replaceAll(m->{
            var ref=blocks.get(m.group(1));
            String field=m.group(2).equals("d")?"Duration":"Stacks";
            return Matcher.quoteReplacement(ref==null?"…":ref.fields.getOrDefault(field,"…").replace(" maximum",""));
        });
        text=text.split("\\$\\?|\\$@|\\|c[0-9a-fA-F]{8}",2)[0].replaceAll("\\$d\\b",Matcher.quoteReplacement(b.fields.getOrDefault("Duration","…")))
            .replaceAll("\\$\\{[^{}]+\\}(?:\\.\\d+)?|\\$<[^>]+>|\\$\\d*[a-zA-Z]+\\d*","…").strip();
        if(text.endsWith("…")||text.matches(".*[$@{}<>|\\[\\]].*")||text.length()<10)return "";
        return text.length()>450?text.substring(0,445)+"…":text;
    }
    List<String[]> parse(String cls,String dump)throws IOException{
        var version=Pattern.compile("World of Warcraft ([\\d.]+) (Live|PTR)").matcher(dump.lines().findFirst().orElse(""));
        if(!version.find()||!version.group(2).equalsIgnoreCase(branch))throw new IOException("Unexpected spell dump for "+cls);
        if(!build.isEmpty()&&!version.group(1).equals(build))throw new IOException("Mixed spell versions. Retry later.");
        build=version.group(1);
        var blocks=new TreeMap<String,Block>();
        var headers=HEADER.matcher(dump).results().toList();
        for(int i=0;i<headers.size();i++){
            var h=headers.get(i);
            String body=dump.substring(h.end(),i+1<headers.size()?headers.get(i+1).start():dump.length());
            var fields=new HashMap<String,String>();
            var m=FIELD.matcher(body);
            while(m.find())fields.putIfAbsent(m.group(1).strip(),m.group(2).strip());
            blocks.put(h.group(2),new Block(h.group(1),h.group(3),body,fields));
        }
        var defs=definitions.getOrDefault(cls,new HashMap<>());
        var main=new HashSet<String>();
        for(String key:defs.keySet())main.add(key.split("\t")[0]);
        for(var e:blocks.entrySet()){
            String id=e.getKey();
            if(main.contains(id))continue;
            Block block=e.getValue();
            Set<String> allowed=new TreeSet<>();
            for(String flag:normalize(block.fields.getOrDefault("Class","")).split(", ")){
                if(flag.endsWith(cls)){
                    String spec=flag.substring(0,flag.length()-cls.length()).strip();
                    allowed.add(spec.isEmpty()?"*":WowFetch.token(spec));
                }
            }
            if(allowed.isEmpty())continue;
            String spec=switch(id){
                case "120517"->"holy";case "120644"->"shadow";
                case "441591","441585"->"feral";case "441605","441602"->"guardian";default->"";
            };
            defs.put(id+"\t"+WowFetch.token(block.name)+"\te",spec.isEmpty()?allowed:Set.of(spec));
        }
        List<String[]> rows=new ArrayList<>();
        for(var e:new TreeMap<>(defs).entrySet()){
            String[] key=e.getKey().split("\t");
            var b=blocks.get(key[0]);
            if(b==null||key[1].isEmpty())continue;
            String flags=key[2];
            if(b.text.contains("Periodic Damage")||b.text.contains("Periodic Heal")||b.text.contains("Periodic Leech"))flags+="d";
            if(b.header.contains("Passive"))flags+="p";
            if(b.fields.containsKey("GCD")||b.fields.containsKey("Cast Time")||b.fields.containsKey("Resource"))flags+="a";
            if(b.fields.containsKey("Duration"))flags+="b";
            if(b.header.contains("Hidden"))flags+="h";
            List<String> stats=new ArrayList<>();
            for(String label:List.of("School","Duration","Cooldown","Cast Time","Stacks")){
                String value=b.fields.getOrDefault(label,"");
                if(!Set.of("","Aura (infinite)","None","0 seconds").contains(value))stats.add(label+": "+value);
            }
            rows.add(new String[]{key[1],key[0],e.getValue().isEmpty()?"*":String.join(",",e.getValue()),flags,
                WowFetch.clean(b.name),WowFetch.clean(description(b,blocks)),WowFetch.clean(String.join(" · ",stats)),""});
        }
        if(rows.isEmpty())throw new IOException("No spells found for "+cls);
        return rows;
    }
    void load(String source)throws IOException{
        load(source,null);
    }
    // A build update has no project or document. Replay only the scope stored in the archive.
    void load(String source,Map<String,byte[]> previous)throws IOException{
        var out=fetch.result;
        var needed=tokens(source);
        boolean talents=TalentCatalog.LINE.matcher(source).find();
        var classes=previous!=null?CLASSES.stream().filter(c->previous.containsKey(branch+"-"+c+".tsv")).toList():
            fetch.context.cls().isEmpty()?CLASSES:List.of(fetch.context.cls());
        boolean overrides=EffectEditor.OPTION.matcher(source).find();
        boolean talentOnly=previous!=null?classes.isEmpty():talents&&needed.isEmpty()&&!overrides;
        var tables=new TreeMap<String,List<String[]>>();
        boolean cachedTrees=!fetch.refresh&&out.containsKey("build")&&out.containsKey(TalentCatalog.TREES)
            &&out.containsKey(TalentCatalog.SPECS);
        if(talentOnly){
            // Imports carry their own spec ID. Never fetch class dumps to decode them.
            if(!cachedTrees){
                parseSpecs(fetch.dbc("sc_specialization_data"));
                String traits=fetch.dbc("trait_data");
                var header=Pattern.compile("wow build ([0-9.]+)",Pattern.CASE_INSENSITIVE)
                    .matcher(traits.lines().findFirst().orElse(""));
                if(!header.find()||specs.isEmpty())throw new IOException("Unexpected talent data");
                build=header.group(1);
                storeTrees(traits);
            }
        }else if(!fetch.refresh&&out.containsKey("build")&&(!talents||cachedTrees)
            &&(!overrides||EffectCatalog.ready(out,fetch.context.cls()))
            &&classes.stream().allMatch(c->out.containsKey(branch+"-"+c+".tsv"))){
            for(String cls:classes)tables.put(cls,text(out,branch+"-"+cls+".tsv").lines()
                .map(row->row.split("\\t",-1)).filter(row->row.length==8).toList());
        }else{
            if(cachedTrees)specs.putAll(new TalentCatalog(out).specs);
            else parseSpecs(fetch.dbc("sc_specialization_data"));
            definitions(fetch.dbc("class_spells"),"a");
            definitions(fetch.dbc("specialization_spells"),"s");
            String traits=cachedTrees?text(out,TalentCatalog.TREES):fetch.dbc("trait_data");
            definitions(traits,"t");
            if(specs.isEmpty()||definitions.isEmpty())throw new IOException("No class definitions");
            var dumps=new LinkedHashMap<String,String>();
            for(String cls:classes){
                if(!CLASSES.contains(cls))throw new IOException("Unknown class");
                String dump=fetch.raw("SpellDataDump/"+cls+fetch.suffix+".txt");
                dumps.put(cls,dump);
                var rows=parse(cls,dump);
                tables.put(cls,rows);
            }
            if(cachedTrees&&!build.equals(text(out,"build"))){
                // The upstream build advanced since the talent download. Rebuild consistently.
                advanceBuild();
                new SpellFetch(fetch).load(source);
                return;
            }
            if(!traits.lines().findFirst().orElse("").contains(build))throw new IOException("Talent and spell builds differ. Retry later.");
            storeTrees(traits);
            Map<String,String[]> values;
            try{values=EffectCatalog.values(fetch.dbc("sc_spell_data"),build);}
            catch(IOException ex){
                fetch.check();
                fetch.partialEffects=true;
                values=Map.of();
            }
            if((overrides&&fetch.context.cls().isEmpty())||(previous!=null&&EffectCatalog.full(previous))
                ||(fetch.refresh&&fetch.context.cls().isEmpty()&&EffectCatalog.full(out))){
                String all=fetch.raw("SpellDataDump/allspells"+fetch.suffix+".txt");
                if(!all.lines().findFirst().orElse("").contains(build+" "+(fetch.context.ptr()?"PTR":"Live")))
                    throw new IOException("Effect dump build mismatch");
                EffectCatalog.storeAll(out,all,values);
            }
            // A spell may be shared by multiple classes. Keep the actual class dump indexes.
            for(var dump:dumps.entrySet()){
                fetch.check();
                EffectCatalog.store(out,dump.getKey(),dump.getValue(),values);
            }
        }
        var ids=new TreeSet<String>();
        var talentIds=new TreeSet<String>();
        if(previous!=null){
            for(String key:previous.keySet()){
                if(key.startsWith("loaded-")||key.startsWith("tree-"))out.put(key,previous.get(key));
                if(key.matches("[0-9]+\\.talent"))talentIds.add(key.substring(0,key.indexOf('.')));
            }
            if(!talentIds.isEmpty()){
                var now=new TalentCatalog(out);
                var replacements=new HashMap<Integer,String>();
                for(var t:now.traits)replacements.put(t.entry(),t.spell());
                var old=new TalentCatalog(previous);
                var renewed=new TreeSet<String>();
                for(var t:old.traits)if(talentIds.contains(t.spell())){
                    String replacement=replacements.get(t.entry());
                    if(replacement!=null&&!replacement.equals("0"))renewed.add(replacement);
                }
                talentIds.clear();
                talentIds.addAll(renewed);
                if(previous.keySet().stream().anyMatch(k->k.startsWith("layout-"))){
                    String url="https://www.raidbots.com/static/data/"+branch+"/talents.json";
                    TalentTree.layouts(out,now,new String(fetch.get(url,12000000),java.nio.charset.StandardCharsets.UTF_8));
                    for(String k:previous.keySet())if(k.startsWith("rules-layout-")&&!out.containsKey(k))
                        throw new IOException("Incomplete talent layout");
                }
            }
            for(var table:tables.entrySet()){
                var tokens=new HashSet<>(text(previous,"loaded-"+table.getKey()).lines().toList());
                tokens.addAll(text(previous,"loaded-").lines().toList());
                for(var row:table.getValue())if(tokens.contains(row[0]))ids.add(row[1]);
            }
        }
        if(talents){
            TalentCatalog.collect(out,source,fetch.context,talentIds);
            TalentTree.prepare(fetch,source,talentIds);
        }
        ids.addAll(talentIds);
        for(var rows:tables.values())for(var row:rows)
            if(needed.contains(row[0]))ids.add(row[1]);
        if(ids.size()>(previous==null?1000:12000))throw new IOException("Too many spells in one file");
        fetch.batch(ids,id->{
            if(!fetch.refresh&&hasIcon(out,id)&&(!talentIds.contains(id)||out.containsKey(id+".talent")))return;
            try{
                var meta=fetch.wow("spell",id,true);
                put(out,id+".icon",meta.image());
                out.remove(id+".retry");
                if(talentIds.contains(id))put(out,id+".talent",meta.ptr()==fetch.context.ptr()?meta.effect():"");
            }catch(com.intellij.openapi.progress.ProcessCanceledException e){throw e;}
            catch(Exception e){
                fetch.missing.add(id);
                put(out,id+".retry","1");
            }
        });
        for(var table:tables.entrySet()){
            StringBuilder tsv=new StringBuilder();
            for(String[] row:table.getValue()){
                row[7]=text(out,row[1]+".icon");
                tsv.append(String.join("\t",row)).append('\n');
            }
            put(out,branch+"-"+table.getKey()+".tsv",tsv.toString());
        }
        if(talentOnly||previous!=null)return;
        String index="loaded-"+fetch.context.cls();
        needed.addAll(text(out,index).lines().toList());
        put(out,index,String.join("\n",needed));
    }
    private void advanceBuild()throws IOException{
        var out=fetch.result;
        if(out.isEmpty()||build.equals(text(out,"build")))return;
        String old=text(out,"build");
        var existing=Map.copyOf(out);
        out.clear();
        if(WowUpdates.enabled()&&!old.isEmpty()){
            if(!WowUpdates.newer(build,old))throw new IOException("Older SimC build received");
            // A manual download can encounter a new build before the scheduled check.
            new SpellFetch(fetch).load("",existing);
            if(!build.equals(text(out,"build"))||!fetch.missing.isEmpty())
                throw new IOException("Incomplete upgrade of saved spells");
        }
    }
    private void storeTrees(String traits)throws IOException{
        var out=fetch.result;
        advanceBuild();
        put(out,TalentCatalog.TREES,traits);
        put(out,TalentCatalog.SPECS,String.join("\n",specs.entrySet().stream().map(e->e.getKey()+" "+e.getValue()).toList()));
        put(out,"build",build);
        put(out,branch+".specs",String.join("\n",specs.values()));
    }
}
