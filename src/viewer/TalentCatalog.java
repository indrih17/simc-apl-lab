package lab.simc;

import java.util.*;
import java.util.regex.*;
import static lab.simc.WowData.*;

/** SimulationCraft player.cpp generate_tree_nodes / parse_traits_hash (loadout format 2). */
final class TalentCatalog {
    static final Pattern LINE = Pattern.compile("(?im)^\\h*((?:class_|spec_|hero_|omnium_)?talents)\\h*\\+?=\\h*\"?([^\"#\\r\\n]*)");
    static final String TREES="talent-trees.inc", SPECS="talent-specs";
    private static final Pattern HERO=Pattern.compile("(?m)^  \\{\\s*(\\d+), \"([^\"]+)\",\\s*\\d+ \\},");
    static final String ALPHABET="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
    private static final List<String> KEYS=List.of("","class_talents","spec_talents","hero_talents","selection","","omnium_talents");
    record Trait(int tree,String cls,int entry,int node,int max,String spell,String name,
                 Set<String> specs,int subtree,int type,int row,int col) {}
    record Pick(Trait trait,int rank) {}
    record Loadout(String profile,List<Pick> picks,String hero) {}
    Map<String,Trait> heroChoices(String profile){
        var choices=new LinkedHashMap<String,Trait>();
        for(Trait t:traits)if(t.tree==4&&t.type==3&&t.specs.contains(profile)&&heroes.containsKey(t.subtree))
            choices.put(heroes.get(t.subtree),t);
        return choices;
    }
    final Map<String,String> specs=new HashMap<>();
    private final Map<String,Pattern> specHeadings=new HashMap<>();
    final Map<Integer,String> heroes=new HashMap<>();
    final Map<String,TreeMap<Integer,List<Trait>>> nodes=new HashMap<>();
    final List<Trait> traits=new ArrayList<>();

    private record Cached(byte[] source,TalentCatalog catalog) {}
    private static final Map<Boolean,Cached> cache=new HashMap<>();
    static synchronized TalentCatalog get(boolean ptr){
        var data=SpellCatalog.data(ptr);
        byte[] source=data.get(TREES);
        if(source==null)return null;
        var hit=cache.get(ptr);
        if(hit==null||hit.source!=source){
            hit=new Cached(source,new TalentCatalog(data));
            cache.put(ptr,hit);
        }
        return hit.catalog;
    }
    static synchronized void reset(){cache.clear();}

    TalentCatalog(Map<String,byte[]> data){
        text(data,SPECS).lines().forEach(line->{
            String[] p=line.split(" ",2);
            if(p.length==2)specs.put(p[0],p[1]);
        });
        var names=new HashMap<String,List<String>>();
        for(String profile:specs.values()){
            String[] parts=profile.split(" ",2);
            if(parts.length==2)names.computeIfAbsent(parts[0],k->new ArrayList<>()).add(Pattern.quote(TreeView.title(parts[1])));
        }
        names.forEach((cls,labels)->{
            String one="(?:"+String.join("|",labels)+")";
            specHeadings.put(cls,Pattern.compile("(?<!\\S)("+one+"(?:,\\s*"+one+")*)\\s+(?=[A-Z(\\[]|damage increased)"));
        });
        String raw=text(data,TREES);
        var hero=HERO.matcher(raw);
        while(hero.find())heroes.put(Integer.parseInt(hero.group(1)),hero.group(2));
        for(String line:raw.split("\n")){
            if(!line.startsWith("  {")||!line.contains("\""))continue;
            String[] parts=line.split("\"",3);
            if(parts.length!=3)continue;
            int[] f=SpellFetch.NUMBER.matcher(parts[0]).results().mapToInt(m->Integer.parseInt(m.group())).toArray();
            if(f.length!=13||f[0]<1||f[0]>6||f[1]>CLASSES.size())continue;
            String cls=f[1]==0?"":CLASSES.get(f[1]-1);
            String[] groups=parts[2].split("}",3);
            if(groups.length!=3)continue;
            var allowed=new HashSet<String>();
            SpellFetch.NUMBER.matcher(groups[0]).results().map(MatchResult::group)
                .filter(specs::containsKey).forEach(n->allowed.add(specs.get(n)));
            var tail=SpellFetch.NUMBER.matcher(groups[2]).results().mapToInt(m->Integer.parseInt(m.group())).toArray();
            if(tail.length!=2)continue;
            Trait t=new Trait(f[0],cls,f[2],f[3],f[4],""+f[7],parts[1],allowed,tail[0],tail[1],f[10],f[11]);
            traits.add(t);
            if(!cls.isEmpty())nodes.computeIfAbsent(cls,k->new TreeMap<>())
                .computeIfAbsent(t.node,k->new ArrayList<>()).add(t);
        }
    }

    // Cached Wowhead text has lost its HTML section breaks. A list can end without
    // punctuation (Ravage), where the next section repeats the opening words.
    String forSpec(String value,SpellCatalog.Context context){
        Pattern pattern=specHeadings.get(context.cls());
        if(pattern==null||context.spec().isEmpty()||value.isBlank())return value;
        var matcher=pattern.matcher(value);
        if(!matcher.lookingAt())return value;
        int firstSpace=value.indexOf(' ',matcher.end());
        int secondSpace=firstSpace<0?-1:value.indexOf(' ',firstSpace+1);
        String opening=secondSpace<0?null:value.substring(matcher.end(),secondSpace+1);
        var sections=new ArrayList<MatchResult>();
        sections.add(matcher.toMatchResult());
        while(matcher.find()){
            int before=matcher.start()-1;
            while(before>=0&&Character.isWhitespace(value.charAt(before)))before--;
            if(before>=0&&(".!?".indexOf(value.charAt(before))>=0||
                    opening!=null&&value.startsWith(opening,matcher.end())))sections.add(matcher.toMatchResult());
        }
        String spec=TreeView.title(context.spec());
        var seen=new HashSet<String>();
        var result=new StringJoiner(" ");
        for(int i=0;i<sections.size();i++){
            var heading=sections.get(i);
            var labels=Arrays.asList(heading.group(1).split(",\\s*"));
            seen.addAll(labels);
            if(!labels.contains(spec))continue;
            int end=i+1<sections.size()?sections.get(i+1).start():value.length();
            String body=value.substring(heading.end(),end).strip();
            if(!body.isEmpty())result.add(Character.isLowerCase(body.charAt(0))?spec+" "+body:body);
        }
        return seen.size()>1&&result.length()>0?result.toString():value;
    }

    static class Bits {
        final String value;
        int pos;
        Bits(String value){
            this.value=value;
            if(value.length()>4096||!value.chars().allMatch(c->ALPHABET.indexOf(c)>=0))
                throw new IllegalArgumentException("Invalid import string.");
        }
        int read(int count){
            if(pos+count>value.length()*6)throw new IllegalArgumentException("Incomplete import string.");
            int result=0;
            for(int i=0;i<count;i++,pos++)
                result|=((ALPHABET.indexOf(value.charAt(pos/6))>>(pos%6))&1)<<i;
            return result;
        }
    }
    Loadout decode(String value,SpellCatalog.Context context){
        Bits bits=new Bits(value);
        if(bits.read(8)!=2)throw new IllegalArgumentException("Unsupported talent import version.");
        String profile=specs.get(""+bits.read(16));
        if(profile==null)throw new IllegalArgumentException("Unknown specialization.");
        String[] parts=profile.split(" ",2);
        if(!context.cls().isEmpty()&&!context.cls().equals(parts[0]) ||
            !context.spec().isEmpty()&&!context.spec().equals(parts[1]))
            throw new IllegalArgumentException("This import belongs to "+profile+". Check the character and specialization.");
        bits.pos+=128;
        var tree=nodes.get(parts[0]);
        if(tree==null)throw new IllegalArgumentException("Class data unavailable.");
        List<Pick> picks=new ArrayList<>();
        int selectedHero=0;
        for(var node:tree.values()){
            if(bits.read(1)==0)continue;
            Trait t=node.get(0);
            int max=t.type==1?node.stream().mapToInt(Trait::max).sum():t.max;
            int rank=1;
            if(bits.read(1)!=0){
                rank=max;
                if(bits.read(1)!=0){
                    rank=bits.read(6);
                    if(rank<=0||rank>=max||t.type!=1&&node.size()>1)throw invalid();
                }
                if(bits.read(1)!=0){
                    int index=bits.read(2);
                    if(index>=node.size()||t.type!=2&&t.type!=3)throw invalid();
                    t=node.get(index);
                }
            }
            if(t.tree!=3&&!t.specs.isEmpty()&&!t.specs.contains(profile))throw invalid();
            if(t.tree==4)selectedHero=t.subtree;
            else if(t.type==1){
                for(Trait step:node){
                    int points=Math.min(rank,step.max);
                    if(points>0)picks.add(new Pick(step,points));
                    rank-=points;
                }
            }else picks.add(new Pick(t,rank));
        }
        // Some official exports include a full extra zero character after the last node.
        while(bits.pos<value.length()*6)if(bits.read(1)!=0)throw invalid();
        // SimC also serializes granted nodes in inactive hero trees.
        int active=selectedHero;
        if(active!=0)picks.removeIf(p->p.trait.tree==3&&p.trait.subtree!=active);
        return new Loadout(profile,List.copyOf(picks),heroes.getOrDefault(active,""));
    }
    private static IllegalArgumentException invalid(){
        return new IllegalArgumentException("This string does not match the selected talent tree. Check Live/PTR and the game build.");
    }

    Trait find(String key,String token,SpellCatalog.Context context){
        int tree=KEYS.indexOf(key);
        for(Trait t:traits){
            if(t.tree!=tree)continue;
            if(tree!=6){
                if(!context.cls().isEmpty()&&!context.cls().equals(t.cls))continue;
                if(!context.spec().isEmpty()&&!t.specs.isEmpty()&&!t.specs.contains(t.cls+" "+context.spec()))continue;
            }
            if(token.equals(""+t.entry)||tree!=6&&token.equals("s"+t.spell)||WowFetch.token(t.name).equals(token))return t;
        }
        return null;
    }
    static String key(Matcher m){return m.group(1).toLowerCase(Locale.ROOT);}
    static String value(Matcher m){return m.group(2).strip();}
    List<Pick> picks(String key,String value,SpellCatalog.Context context){
        if(key.equals("talents"))return decode(value,context).picks;
        List<Pick> picks=new ArrayList<>();
        for(String part:value.split("/")){
            String[] split=part.strip().toLowerCase(Locale.ROOT).split(":",2);
            Trait trait=find(key,split[0],context);
            if(trait!=null){
                int rank=trait.tree==6||split.length==1?1:Integer.parseInt(split[1]);
                picks.add(new Pick(trait,rank));
            }
        }
        return picks;
    }
    static boolean ready(String line,SpellCatalog.Context context){
        var c=get(context.ptr());
        if(c==null)return false;
        var m=LINE.matcher(line);
        if(!m.find())return false;
        try{
            var data=SpellCatalog.data(context.ptr());
            return c.picks(key(m),value(m),context).stream().allMatch(p->p.trait.spell.equals("0")||
                data.containsKey(p.trait.spell+".talent")&&SpellFetch.hasIcon(data,p.trait.spell));
        }catch(IllegalArgumentException ex){return true;}
    }
    static void collect(Map<String,byte[]> data,String source,SpellCatalog.Context context,Set<String> ids){
        var catalog=new TalentCatalog(data);
        var m=LINE.matcher(source);
        while(m.find()){
            try{
                for(var pick:catalog.picks(key(m),value(m),context))
                    if(!pick.trait.spell.equals("0"))ids.add(pick.trait.spell);
            }catch(IllegalArgumentException ignored){ /* Invalid imports still get an explanatory hover. */ }
        }
    }
}
