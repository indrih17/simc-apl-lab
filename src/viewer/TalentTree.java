package lab.simc;

import com.google.gson.JsonParser;
import java.io.*;
import java.util.*;
import static lab.simc.WowData.*;
import static lab.simc.TalentCatalog.*;

/** SimC supplies identities and ranks. Raidbots supplies paths and spending constraints. */
final class TalentTree {
    record Position(int x,int y,List<Integer> next) {}
    record Node(Trait trait,List<Trait> options,int rank,int max,Position pos) {
        boolean choice(){return trait.type()==2&&trait.tree()!=6&&options.size()>1;}
    }
    record Tree(String profile,String hero,boolean ptr,boolean omnium,List<Node> nodes,boolean layout) {}
    static String layoutKey(String profile){return "layout-"+profile.replace(' ','-');}
    static String treeKey(Tree tree){return tree.omnium()?"tree-omnium":"tree-"+layoutKey(tree.profile());}
    static boolean loaded(Tree tree,Map<String,byte[]> data){
        if(data.containsKey(treeKey(tree)))return true;
        // A legacy tree-view flag alone says nothing about a different spec or Omnium.
        return tree.layout()&&data.containsKey("tree-view")&&tree.nodes().stream().allMatch(n->
            n.options().stream().allMatch(t->t.spell().equals("0")||
                data.containsKey(t.spell()+".talent")&&SpellFetch.hasIcon(data,t.spell())));
    }

    // Raidbots returns one file for all specs. Keep only the fields read by the editor.
    static String compactRules(com.google.gson.JsonObject spec){
        var sections=List.of("classNodes","specNodes","heroNodes");
        spec.keySet().removeIf(k->!k.equals("pointLevels")&&!sections.contains(k));
        var fields=Set.of("id","maxRanks","prev","entries","rankLevels","freeNode","freeLevel","requiresNode","reqPoints");
        for(String section:sections){
            if(!spec.has(section))continue;
            for(var item:spec.getAsJsonArray(section)){
                var node=item.getAsJsonObject();
                node.keySet().removeIf(k->!fields.contains(k)&&!(k.equals("name")&&!node.has("maxRanks")));
                for(var entry:node.getAsJsonArray("entries")){
                    var e=entry.getAsJsonObject();
                    e.keySet().removeIf(k->!k.equals("id")&&!k.equals("type"));
                }
            }
        }
        return spec.toString();
    }

    static void layouts(Map<String,byte[]> out,TalentCatalog catalog,String json){
        for(var value:JsonParser.parseString(json).getAsJsonArray()){
            var spec=value.getAsJsonObject();
            String profile=catalog.specs.get(spec.get("specId").getAsString());
            if(profile==null)continue;
            String rules="rules-"+layoutKey(profile);
            out.remove(rules);
            StringBuilder rows=new StringBuilder();
            for(String section:List.of("classNodes","specNodes","heroNodes")){
                if(!spec.has(section))continue;
                for(var item:spec.getAsJsonArray(section)){
                    var node=item.getAsJsonObject();
                    int id=node.get("id").getAsInt();
                    var known=catalog.nodes.get(profile.split(" ")[0]).get(id);
                    if(known==null)continue;
                    boolean matches=false;
                    for(var entry:node.getAsJsonArray("entries")){
                        if(!entry.getAsJsonObject().has("id"))continue;
                        int key=entry.getAsJsonObject().get("id").getAsInt();
                        if(known.stream().anyMatch(t->t.entry()==key)){matches=true;break;}
                    }
                    if(!matches)continue;
                    rows.append(id).append(' ').append(node.get("posX").getAsInt()).append(' ').append(node.get("posY").getAsInt());
                    if(node.has("next"))for(var edge:node.getAsJsonArray("next"))rows.append(' ').append(edge.getAsInt());
                    rows.append('\n');
                }
            }
            if(!rows.isEmpty())put(out,layoutKey(profile),rows.toString());
            if(spec.has("pointLevels")&&spec.has("fullNodeOrder"))put(out,rules,compactRules(spec));
        }
    }

    static void prepare(WowFetch fetch,String source,Set<String> ids){
        var catalog=new TalentCatalog(fetch.result);
        var m=LINE.matcher(source);
        boolean attempted=false;
        while(m.find()){
            String key=key(m);
            if(!key.equals("talents")&&!key.equals("omnium_talents"))continue;
            try{
                if(key.equals("talents")&&!attempted){
                    String profile=catalog.decode(value(m),fetch.context).profile();
                    if(fetch.refresh||!fetch.result.containsKey("rules-"+layoutKey(profile))){
                        attempted=true;
                        fetch.status("Raidbots · Talent tree connections");
                        try{
                            String url="https://www.raidbots.com/static/data/"+fetch.context.branch()+"/talents.json";
                            layouts(fetch.result,catalog,new String(fetch.get(url,12000000),java.nio.charset.StandardCharsets.UTF_8));
                        }catch(com.intellij.openapi.progress.ProcessCanceledException ex){throw ex;}
                        catch(IOException|RuntimeException ex){fetch.layoutMissing=true;}
                    }
                }
                var tree=build(catalog,key,value(m),fetch.context,fetch.result);
                put(fetch.result,treeKey(tree),"1");
                for(Node n:tree.nodes)for(Trait t:n.options)if(!t.spell().equals("0"))ids.add(t.spell());
                if(!tree.omnium()){
                    var branches=catalog.heroChoices(tree.profile()).values();
                    for(Trait t:catalog.traits)if(t.tree()==3&&!t.spell().equals("0")
                        &&branches.stream().anyMatch(b->b.subtree()==t.subtree()&&b.cls().equals(t.cls())))ids.add(t.spell());
                }
            }catch(IllegalArgumentException ignored){ /* Invalid imports retain their text diagnostics. */ }
        }
    }

    static Tree build(TalentCatalog c,String key,String value,SpellCatalog.Context context,Map<String,byte[]> data){
        boolean omnium=key.equals("omnium_talents");
        var build=omnium?new Loadout("",c.picks(key,value,context),""):c.decode(value,context);
        return build(c,build,context,data,omnium);
    }
    static Tree build(TalentCatalog c,Loadout build,SpellCatalog.Context context,Map<String,byte[]> data,boolean omnium){
        var positions=new HashMap<Integer,Position>();
        for(String row:text(data,layoutKey(build.profile())).lines().toList()){
            int[] p=Arrays.stream(row.split(" ")).mapToInt(Integer::parseInt).toArray();
            positions.put(p[0],new Position(p[1],p[2],Arrays.stream(p,3,p.length).boxed().toList()));
        }
        Map<Integer,Integer> ranks=new HashMap<>();
        Set<Integer> hero=new HashSet<>();
        var selector=c.heroChoices(build.profile()).get(build.hero());
        if(selector!=null)hero.add(selector.subtree());
        for(Pick pick:build.picks()){
            var t=pick.trait();
            ranks.put(t.entry(),pick.rank());
            if(t.tree()==3&&selector==null)hero.add(t.subtree());
        }
        var groups=new LinkedHashMap<Integer,List<Trait>>();
        for(Trait t:c.traits){
            if(omnium){
                if(t.tree()!=6)continue;
            }else{
                if(t.tree()<1||t.tree()>3||t.max()==0||t.spell().equals("0")&&t.name().equals("0")||!build.profile().startsWith(t.cls()+" "))continue;
                // SimC is_hero_trait_available checks the selector because per-entry spec lists can be incomplete.
                if(!t.specs().isEmpty()&&!t.specs().contains(build.profile())&&!ranks.containsKey(t.entry())
                    &&(t.tree()!=3||!positions.containsKey(t.node())))continue;
                if(t.tree()==3&&!hero.contains(t.subtree()))continue;
            }
            groups.computeIfAbsent(omnium?t.entry():t.node(),n->new ArrayList<>()).add(t);
        }
        // SimC can contain two versions of the same slot (e.g. Starfire on Druid).
        // Prefer the selected one, then the node present in the layout for this spec.
        Map<String,List<Trait>> slots=new LinkedHashMap<>();
        for(var group:groups.values()){
            Trait first=group.get(0);
            String slot=omnium?""+first.entry():first.tree()+"/"+first.row()+"/"+first.col();
            var old=slots.get(slot);
            if(old==null||group.stream().anyMatch(a->ranks.containsKey(a.entry()))||
               old.stream().noneMatch(a->ranks.containsKey(a.entry()))&&positions.containsKey(first.node()))slots.put(slot,group);
        }
        Set<Integer> incomplete=new HashSet<>();
        for(var group:slots.values())if(!positions.containsKey(group.get(0).node()))incomplete.add(group.get(0).tree());
        List<Node> nodes=new ArrayList<>();
        for(var group:slots.values()){
            Trait t=group.stream().filter(a->ranks.containsKey(a.entry())).findFirst().orElse(group.get(0));
            int rank=group.stream().mapToInt(a->ranks.getOrDefault(a.entry(),0)).sum();
            int max=t.type()==1?group.stream().mapToInt(Trait::max).sum():t.max();
            Position pos=positions.get(t.node());
            if(incomplete.contains(t.tree())){
                // SimC uses a 1-based grid. Hero rows may have a half-step center.
                int col=t.col();
                if(t.tree()==3)col=col<3?col*2:col>3?col*2-2:5;
                pos=new Position(col*(t.tree()==3?300:600),600*t.row(),pos==null?List.of():pos.next());
            }
            nodes.add(new Node(t,List.copyOf(group),rank,max,pos));
        }
        return new Tree(build.profile(),build.hero(),context.ptr(),omnium,List.copyOf(nodes),omnium||!positions.isEmpty());
    }
    static boolean treeLine(String source){
        var m=LINE.matcher(source);
        return m.find()&&Set.of("talents","omnium_talents").contains(key(m));
    }
    static Tree forLine(String source,SpellCatalog.Context context){
        var m=LINE.matcher(source);
        var cat=TalentCatalog.get(context.ptr());
        if(cat==null||!m.find())return null;
        try{return build(cat,key(m),value(m),context,SpellCatalog.data(context.ptr()));}
        catch(IllegalArgumentException ex){return null;}
    }
}
