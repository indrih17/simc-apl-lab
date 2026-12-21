package lab.simc;

import java.util.*;
import java.util.regex.Pattern;
import lab.simc.SpellCatalog.Context;

/** Match shared APLs against the class tables already present on disk. */
record AplClasses(Map<Integer,Context> lines,List<Context> choices) {
    private static final Pattern COPY=Pattern.compile("(?i)^\\h*copy\\h*=");
    private static final Set<String> COMMON=Set.of("auto_attack","call_action_list","run_action_list",
        "variable","pool_resource","wait","use_item","use_items","potion","snapshot_stats");

    Context at(int line,Context fallback){return lines.getOrDefault(line,fallback);}

    static List<Context> choices(Set<Context> profiles,Context base,boolean explicitPtr){
        var result=new ArrayList<Context>();
        for(String cls:profiles.stream().map(Context::cls).distinct().sorted().toList()){
            var group=profiles.stream().filter(p->p.cls().equals(cls)).toList();
            if(!base.spec().isEmpty()&&group.stream().noneMatch(p->p.spec().equals(base.spec())))continue;
            boolean ptr=explicitPtr||group.stream().map(Context::ptr).distinct().count()>1
                ?base.ptr():group.getFirst().ptr();
            String spec=base.spec().isEmpty()?SpellCatalog.common(group.stream().map(Context::spec).toList()):base.spec();
            result.add(new Context(cls,spec,ptr));
        }
        return result;
    }

    static AplClasses build(String source,Set<Context> profiles,Context base,boolean explicitPtr){
        var choices=choices(profiles,base,explicitPtr);
        var owners=new HashMap<String,Context>();
        var ambiguous=new HashSet<String>();
        boolean complete=true;
        for(var c:choices){
            var table=SpellCatalog.load(c.cls(),c.branch());
            if(table.isEmpty())complete=false;
            for(String token:table.keySet())if(owners.putIfAbsent(token,c)!=null)ambiguous.add(token);
        }
        owners.keySet().removeAll(ambiguous);
        owners.keySet().removeAll(COMMON);
        owners.keySet().removeAll(Racials.BY_NAME.keySet());
        var lines=new HashMap<Integer,Context>();
        var shared=new ArrayList<Integer>();
        var block=new HashSet<Context>();
        String[] rows=source.split("\n",-1);
        for(int i=0;i<=rows.length;i++){
            if(i==rows.length||COPY.matcher(rows[i]).find()){
                // Only inherit a class for shared actions if the entire block agrees.
                for(int line:shared){
                    if(block.size()==1)lines.put(line,block.iterator().next());
                    else{
                        String row=rows[line];
                        var ready=choices.stream().filter(c->SpellFetch.ready(row,c)).toList();
                        if(ready.size()==1)lines.put(line,ready.getFirst());
                    }
                }
                block.clear();
                shared.clear();
                continue;
            }
            var action=SpellFetch.ACTION.matcher(rows[i]);
            if(!action.find())continue;
            String token=action.group(1).toLowerCase(Locale.ROOT);
            Context owner=owners.get(token);
            if(owner==null){
                var refs=new HashSet<Context>();
                for(String name:SpellFetch.tokens(rows[i]))if(owners.containsKey(name))refs.add(owners.get(name));
                if(refs.size()==1)owner=refs.iterator().next();
                else if(refs.isEmpty()&&(complete||COMMON.contains(token)||Racials.BY_NAME.containsKey(token)||ambiguous.contains(token)))shared.add(i);
            }
            if(owner!=null){
                lines.put(i,owner);
                block.add(owner);
            }
        }
        return new AplClasses(lines,choices);
    }
}
