package lab.simc;

import com.google.gson.*;
import java.util.*;
import static lab.simc.TalentCatalog.*;
import static lab.simc.TalentTree.*;

/** One isolated edit session. Node identities, not screen positions, drive every decision. */
final class TalentDraft {
    record Rule(int gate,int requires,List<Integer> parents,boolean free,int cap) {}
    final Map<Integer,Rule> rules=new HashMap<>();
    final Map<Integer,Node> nodes=new LinkedHashMap<>();
    final Map<Integer,Pick> chosen=new LinkedHashMap<>();
    record State(Tree tree,Map<Integer,Pick> picks,Map<String,List<Pick>> saved) {}
    final Deque<State> history=new ArrayDeque<>();
    final Map<String,List<Pick>> saved=new HashMap<>();
    final Map<String,Trait> heroes;
    final JsonObject spec;
    Tree active;
    final int[] budget=new int[7];
    final Set<Integer> readOnly=new HashSet<>();
    final Tree original;
    final String source;
    final TalentCatalog catalog;
    final SpellCatalog.Context context;
    final int level;
    static int num(JsonObject o,String key){return o.has(key)?o.get(key).getAsInt():0;}
    static void check(boolean valid){
        if(!valid)throw new IllegalArgumentException("Tree rules do not match this build. Refresh data or check Live/PTR.");
    }
    TalentDraft(Tree tree,String value,int level){
        original=tree;
        active=tree;
        source=value;
        catalog=TalentCatalog.get(tree.ptr());
        heroes=catalog.heroChoices(tree.profile());
        String[] parts=tree.profile().split(" ");
        context=new SpellCatalog.Context(parts[0],tree.omnium()?"":parts[1],tree.ptr());
        for(Node n:tree.nodes()){
            int id=n.trait().node();
            nodes.put(id,n);
            if(n.rank()>0)check(chosen.put(id,new Pick(n.trait(),n.rank()))==null);
        }
        if(tree.omnium()){
            spec=null;
            this.level=level;
            check(chosen.size()==value.split("/",-1).length);
            budget[6]=nodes.size();
            return;
        }
        String json=WowData.text(SpellCatalog.data(tree.ptr()),"rules-"+layoutKey(tree.profile()));
        if(json.isBlank())throw new IllegalArgumentException("Use Refresh data to download talent rules.");
        spec=JsonParser.parseString(json).getAsJsonObject();
        JsonObject levels=spec.getAsJsonObject("pointLevels");
        if(level==0)for(String name:List.of("class","spec","hero"))
            for(var cost:levels.getAsJsonArray(name))level=Math.max(level,cost.getAsInt());
        this.level=level;
        loadRules(tree);
        for(int k=1;k<=3;k++)if(!readOnly.contains(k))check(spent(k)<=budget[k]);
        for(int id:rules.keySet())if(!readOnly.contains(nodes.get(id).trait().tree())&&rules.get(id).free()&&blocked(id).isEmpty())check(rank(id)>0);
        for(var p:chosen.values()){
            if(readOnly.contains(p.trait().tree()))continue;
            int id=p.trait().node();
            check(p.rank()<=rules.get(id).cap());
            if(!blocked(id).isEmpty())throw new IllegalArgumentException("The selected build conflicts with the downloaded rules for "+
                p.trait().name()+". "+blocked(id)+". Check Live/PTR and refresh data.");
        }
        check(catalog.decode(value,context).picks().stream().allMatch(p->chosen.containsKey(p.trait().node())));
    }
    private void loadRules(Tree tree){
        rules.clear();
        nodes.clear();
        readOnly.clear();
        Arrays.fill(budget,0);
        for(Node n:tree.nodes())nodes.put(n.trait().node(),n);
        var levels=spec.getAsJsonObject("pointLevels");
        int kind=0;
        for(String name:List.of("class","spec","hero")){
            kind++;
            for(var cost:levels.getAsJsonArray(name))if(cost.getAsInt()<=level)budget[kind]++;
            for(var item:spec.getAsJsonArray(name+"Nodes")){
                var row=item.getAsJsonObject();
                int id=num(row,"id");
                if(!row.has("maxRanks")&&row.get("name").getAsString().isBlank())continue;
                Node node=nodes.get(id);
                if(node==null&&kind==3)continue;
                if(kind<3&&(node==null||node.trait().tree()!=kind||num(row,"maxRanks")!=node.max())){
                    readOnly.add(kind);
                    continue;
                }
                check(node!=null&&node.trait().tree()==kind&&num(row,"maxRanks")==node.max());
                var entries=new HashSet<Integer>();
                for(var entry:row.getAsJsonArray("entries"))if(entry.getAsJsonObject().has("id"))entries.add(num(entry.getAsJsonObject(),"id"));
                // A PTR choice may gain or lose an alternative. Keep the SimC entries and
                // use the node-level gates only if the two catalogs share an entry.
                if(kind==3)check(node.options().stream().anyMatch(t->entries.contains(t.entry())));
                else if(!entries.equals(node.options().stream().map(Trait::entry).collect(java.util.stream.Collectors.toSet())))
                    readOnly.add(kind);
                var parents=new ArrayList<Integer>();
                for(var parent:row.getAsJsonArray("prev"))parents.add(parent.getAsInt());
                int cap=node.max();
                if(row.has("rankLevels")){
                    cap=0;
                    for(var r:row.getAsJsonArray("rankLevels")){
                        var step=r.getAsJsonObject();
                        if(num(step,"level")<=level)cap=Math.max(cap,num(step,"maxRanks"));
                    }
                }
                boolean free=row.has("freeNode")&&row.get("freeNode").getAsBoolean();
                if(num(row,"freeLevel")>level)cap=0;
                int requires=num(row,"requiresNode");
                // Shared hero nodes can reference a prerequisite exclusive to the other spec.
                if(requires!=0&&!nodes.containsKey(requires)){
                    var target=catalog.nodes.get(context.cls()).get(requires);
                    if(target!=null&&target.stream().allMatch(t->!t.specs().isEmpty()&&!t.specs().contains(tree.profile())))
                        requires=0;
                }
                rules.put(id,new Rule(num(row,"reqPoints"),requires,parents,free,cap));
            }
        }
        for(var n:nodes.values()){
            var rule=rules.get(n.trait().node());
            if(rule==null||!nodes.keySet().containsAll(rule.parents())||rule.requires()!=0&&!nodes.containsKey(rule.requires())){
                check(n.trait().tree()!=3);
                readOnly.add(n.trait().tree());
            }
        }
    }
    String heroLock(){
        for(var n:nodes.values())if(n.trait().tree()==3&&rules.get(n.trait().node()).free())
            return blocked(n.trait().node());
        return "";
    }
    void switchHero(String name){
        if(name.equals(active.hero()))return;
        check(heroes.containsKey(name)&&budget[3]>0);
        var target=TalentTree.build(catalog,new Loadout(original.profile(),List.of(),name),context,
            SpellCatalog.data(context.ptr()),false);
        var combined=new ArrayList<Node>();
        for(var n:original.nodes())if(n.trait().tree()!=3)combined.add(n);
        for(var n:target.nodes())if(n.trait().tree()==3)combined.add(n);
        var next=new Tree(original.profile(),name,original.ptr(),false,List.copyOf(combined),target.layout());
        history.push(new State(active,new LinkedHashMap<>(chosen),Map.copyOf(saved)));
        try{
            loadRules(next);
            check(nodes.values().stream().anyMatch(n->n.trait().tree()==3&&rules.get(n.trait().node()).free()));
            saved.put(active.hero(),chosen.values().stream().filter(p->p.trait().tree()==3).toList());
            chosen.values().removeIf(p->p.trait().tree()==3);
            for(Pick p:saved.getOrDefault(name,List.of()))chosen.put(p.trait().node(),p);
            active=next;
            reconcile(true);
        }catch(IllegalArgumentException ex){
            active=next;
            undo();
            throw ex;
        }
    }
    int rank(int id){var pick=chosen.get(id);return pick==null?0:pick.rank();}
    boolean full(int id){return rank(id)>=nodes.get(id).max();}
    int spent(int tree){return points(tree,Integer.MAX_VALUE);}
    int points(int tree,int gate){
        int sum=0;
        for(var pick:chosen.values()){
            if(pick.trait().tree()!=tree)continue;
            Rule rule=rules.get(pick.trait().node());
            if(rule==null||!rule.free()&&rule.gate()<gate)sum+=pick.rank();
        }
        return sum;
    }
    String blocked(int id){
        Rule r=rules.get(id);
        if(r==null)return "";
        if(r.cap()==0)return "Locked at level "+level;
        if(r.requires()!=0&&!full(r.requires()))return "Requires "+nodes.get(r.requires()).trait().name();
        if(r.free())return "";
        int paid=points(nodes.get(id).trait().tree(),r.gate());
        if(paid<r.gate())return "Spend "+(r.gate()-paid)+" more points above this gate";
        if(!r.parents().isEmpty()&&r.parents().stream().noneMatch(this::full))
            return "Max out "+String.join(" or ",r.parents().stream().map(i->nodes.get(i).trait().name()).toList());
        return "";
    }
    String reason(Node n){
        if(original.omnium())return "";
        if(readOnly.contains(n.trait().tree()))return "Read-only: tree rules differ from SimC";
        int id=n.trait().node();
        String lock=blocked(id);
        if(!lock.isEmpty())return lock;
        Rule r=rules.get(id);
        if(r.free())return "Granted";
        if(rank(id)>=r.cap())return r.cap()<n.max()?"Next rank locked at level "+level:"Maximum rank";
        int k=n.trait().tree();
        return spent(k)>=budget[k]?"No points left":"";
    }
    String edit(Node n,boolean remove){
        return edit(n,remove,n.trait());
    }
    String choose(Node n,Trait option){
        check(n.choice()&&n.options().contains(option)&&option.node()==n.trait().node());
        return edit(n,false,option);
    }
    private String edit(Node n,boolean remove,Trait t){
        if(readOnly.contains(t.tree()))return reason(n);
        int id=t.node(),rank=rank(id);
        var before=new LinkedHashMap<>(chosen);
        if(remove){
            if(rank==0||original.omnium()&&n.rank()==0)return "Not selected";
            if(!original.omnium()&&rules.get(id).free())return "Granted talent";
            if(rank==1)chosen.remove(id);else chosen.put(id,new Pick(t,rank-1));
        }else if(original.omnium()){
            chosen.put(id,new Pick(t,1));
        }else if(rank>0&&n.choice()){
            // Replace the entry in place, keeping downstream prerequisites satisfied.
            chosen.put(id,new Pick(t,rank));
        }else{
            String reason=reason(n);
            if(!reason.isEmpty())return reason;
            chosen.put(id,new Pick(t,rank+1));
        }
        if(before.equals(chosen))return "Already selected";
        history.push(new State(active,before,Map.copyOf(saved)));
        if(!original.omnium())reconcile(false);
        var lost=before.keySet().stream().filter(i->i!=id&&!chosen.containsKey(i))
            .map(i->before.get(i).trait().name()).toList();
        return lost.isEmpty()?"":lost.size()+" also reset: "+String.join(", ",lost);
    }
    void reconcile(boolean heroOnly){
        // Re-evaluate the whole graph after each wave, including cross-tree prerequisites.
        boolean changed;
        do{
            changed=false;
            for(int id:nodes.keySet()){
                int kind=nodes.get(id).trait().tree();
                if(readOnly.contains(kind)||heroOnly&&kind!=3)continue;
                if(chosen.containsKey(id)&&!blocked(id).isEmpty()){
                    chosen.remove(id);
                    changed=true;
                }
            }
        }while(changed);
        for(var entry:rules.entrySet()){
            int id=entry.getKey();
            int kind=nodes.get(id).trait().tree();
            if(readOnly.contains(kind)||heroOnly&&kind!=3)continue;
            if(entry.getValue().free()&&blocked(id).isEmpty())
                chosen.putIfAbsent(id,new Pick(nodes.get(id).trait(),1));
        }
    }
    void undo(){
        if(history.isEmpty())return;
        var state=history.pop();
        if(active!=state.tree())loadRules(state.tree());
        active=state.tree();
        chosen.clear();chosen.putAll(state.picks());
        saved.clear();saved.putAll(state.saved());
    }
    Tree view(){
        List<Node> result=new ArrayList<>();
        for(Node n:active.nodes()){
            Trait t=n.trait();
            Pick p=chosen.get(t.node());
            if(original.omnium()&&p!=null&&p.trait()!=t)p=null;
            result.add(new Node(p==null?t:p.trait(),n.options(),p==null?0:p.rank(),n.max(),n.pos()));
        }
        return new Tree(original.profile(),active.hero(),original.ptr(),original.omnium(),result,true);
    }
    static void bits(StringBuilder out,int value,int count){
        for(int i=0;i<count;i++)out.append((value>>i)&1);
    }
    String export(){
        boolean switched=!active.hero().equals(original.hero());
        if(history.isEmpty()||!switched&&history.getLast().picks().equals(chosen))return source;
        if(original.omnium())return String.join("/",chosen.values().stream().map(p->p.trait().entry()+":1").toList());
        if(!heroLock().isEmpty())throw new IllegalArgumentException(heroLock());
        var selector=heroes.get(active.hero());
        // Preserve the header and unrelated hidden nodes. A switch replaces the selector
        // and removes purchased ranks from the previous branch.
        Bits in=new Bits(source);
        var output=new StringBuilder();
        for(int i=0;i<152;i++)bits(output,in.read(1),1);
        for(var group:catalog.nodes.get(context.cls()).values()){
            int id=group.get(0).node(),start=in.pos;
            if(in.read(1)!=0&&in.read(1)!=0){
                if(in.read(1)!=0)in.read(6);
                if(in.read(1)!=0)in.read(2);
            }
            if(switched&&selector.node()==id){
                int index=group.indexOf(selector);
                check(index>=0&&index<4);
                output.append("1101");
                bits(output,index,2);
                continue;
            }
            if(switched&&group.get(0).tree()==3&&!nodes.containsKey(id)&&in.pos-start>2){
                output.append('0');
                continue;
            }
            boolean unchangedBase=group.get(0).tree()<=2&&Objects.equals(history.getLast().picks().get(id),chosen.get(id));
            if(!nodes.containsKey(id)||unchangedBase||readOnly.contains(group.get(0).tree())){
                int end=in.pos;
                in.pos=start;
                while(in.pos<end)bits(output,in.read(1),1);
                continue;
            }
            Pick p=chosen.get(id);
            if(p==null){output.append('0');continue;}
            if(rules.get(id).free()){output.append("10");continue;}
            output.append("11");
            if(p.rank()==nodes.get(id).max())output.append('0');
            else{output.append('1');bits(output,p.rank(),6);}
            if(p.trait().type()==2){
                int index=group.indexOf(p.trait());
                check(index>=0&&index<4);
                output.append('1');bits(output,index,2);
            }
            else output.append('0');
        }
        while(output.length()%6!=0)output.append('0');
        StringBuilder hash=new StringBuilder();
        for(int i=0;i<output.length();i+=6){
            int digit=0;
            for(int j=0;j<6;j++)digit|=(output.charAt(i+j)-'0')<<j;
            hash.append(ALPHABET.charAt(digit));
        }
        var actual=new HashMap<Integer,Integer>();
        var decoded=catalog.decode(hash.toString(),context);
        check(decoded.hero().equals(active.hero()));
        for(Pick p:decoded.picks()){
            check(chosen.containsKey(p.trait().node()));
            check(p.trait().type()==1||p.trait().equals(chosen.get(p.trait().node()).trait()));
            actual.merge(p.trait().node(),p.rank(),Integer::sum);
        }
        check(actual.size()==chosen.size()&&actual.entrySet().stream().allMatch(e->rank(e.getKey())==e.getValue()));
        return hash.toString();
    }
}
