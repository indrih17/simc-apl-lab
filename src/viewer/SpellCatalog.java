package lab.simc;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.vfs.VirtualFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.*;

final class SpellCatalog {
    static Map<String,byte[]> data(boolean ptr){return WowData.data(WowData.Group.SPELLS,ptr);}
    private static List<String> lines(String name){
        return WowData.text(data(name.startsWith("ptr")),name).lines().toList();
    }
    private static final Map<String,Set<String>> LOADED=new ConcurrentHashMap<>();
    static Set<String> loaded(Context context){
        return LOADED.computeIfAbsent(context.branch()+"-"+context.cls,key->{
            var archive=data(context.ptr);
            var names=new HashSet<>(WowData.text(archive,"loaded-"+context.cls).lines().toList());
            // Older all-class downloads recorded one index for all class tables.
            if(!context.cls.isEmpty()&&archive.containsKey(key+".tsv"))
                names.addAll(WowData.text(archive,"loaded-").lines().toList());
            // The index records requests. Check every matching ID, including in older archives.
            if(!names.isEmpty())for(String cls:context.cls.isEmpty()?WowData.CLASSES:List.of(context.cls)){
                for(String row:lines(context.branch()+"-"+cls+".tsv")){
                    String[] fields=row.split("\\t",3);
                    if(fields.length==3&&names.contains(fields[0])&&!SpellFetch.hasIcon(archive,fields[1]))
                        names.remove(fields[0]);
                }
            }
            return names;
        });
    }
    private static volatile Object generation=new Object();
    static void reset(){CACHE.clear();LOADED.clear();EffectCatalog.CACHE.clear();generation=new Object();}
    record Context(String cls, String spec, boolean ptr) {
        String branch() { return ptr ? "ptr" : "live"; }
        String label() { return (ptr ? "PTR " : "Live ") + WowData.text(data(ptr),"build"); }
    }

    private static final Pattern SETTING = Pattern.compile(
        "(?im)^[ \\t]*((?:#\\h*)?class|ptr|spec|copy|death_knight|demon_hunter|"+String.join("|", WowData.CLASSES)+")[ \\t]*=[ \\t]*([^#\\r\\n]+)");
    private record Setting(int position, String key, String value) {}
    private record Parsed(long stamp, List<Setting> settings) {}
    private static final Map<Document,Parsed> PARSED=Collections.synchronizedMap(new WeakHashMap<>());

    private static List<Setting> parse(CharSequence source) {
        List<Setting> settings = new ArrayList<>();
        Matcher m = SETTING.matcher(source);
        while (m.find()) {
            String value = m.group(2).trim().replace("\"","").toLowerCase(Locale.ROOT);
            String key=m.group(1).toLowerCase(Locale.ROOT).replace("_","");
            if(key.endsWith("class")){
                value=value.replace("_","");
                if(!WowData.CLASSES.contains(value))continue;
                key="class";
            }
            settings.add(new Setting(m.start(),key,value));
        }
        return settings;
    }

    private static List<Setting> settings(Document d) {
        if (d == null) return List.of();
        Parsed parsed = PARSED.get(d);
        if (parsed == null || parsed.stamp != d.getModificationStamp()) {
            parsed = new Parsed(d.getModificationStamp(), parse(d.getImmutableCharSequence()));
            PARSED.put(d,parsed);
        }
        return parsed.settings;
    }

    private static Document document(VirtualFile f) {
        if (f == null || f.isDirectory() || f.getLength() > 2097152) return null;
        return FileDocumentManager.getInstance().getDocument(f);
    }

    // SimC selects the DBC when it constructs the actor. A later ptr= affects subsequent actors.
    static Context parseContext(CharSequence text, int offset, boolean inheritedPtr) {
        return resolve(parse(text), offset, inheritedPtr);
    }
    private static Context resolve(List<Setting> settings, int offset, boolean inheritedPtr) {
        String cls = "", spec = "", hint = "";
        boolean ptr = inheritedPtr, actorPtr = ptr;
        for (Setting s : settings) {
            if (s.key.equals("ptr")) {
                if (s.position <= offset) ptr = s.value.equals("1") || s.value.equals("true");
            } else if (s.key.equals("class")) {
                if(s.position<=offset)hint=s.value;
            } else if (s.key.equals("spec")) {
                if (s.position <= offset || spec.isEmpty()) {
                    spec = s.value.replace(' ', '_');
                    if (spec.equals("beastmastery") || spec.equals("bm")) spec="beast_mastery";
                    if (spec.equals("mm")) spec="marksmanship";
                    if (spec.equals("resto")) spec="restoration";
                }
            } else if (s.position > offset) break;
            else if (!s.key.equals("copy")) {
                cls = s.key;
                hint = "";
                spec = "";
                actorPtr = ptr;
            }
        }
        if(cls.isEmpty()&&spec.isEmpty()){
            // Overrides can precede the actor. Only inherit an unambiguous specialization.
            spec=common(settings.stream().filter(s->s.key.equals("spec")).map(Setting::value).toList());
        }
        if(!hint.isEmpty())return new Context(hint,cls.isEmpty()||hint.equals(cls)?spec:"",cls.isEmpty()?ptr:actorPtr);
        // Global overrides are often placed before the character declaration.
        if(!cls.isEmpty())return new Context(cls,spec,actorPtr);
        String only=common(settings.stream().map(Setting::key).filter(WowData.CLASSES::contains).toList());
        return new Context(only,spec,ptr);
    }

    private static void profiles(VirtualFile folder, boolean ptr, Set<Context> contexts,List<Trinkets.Actor> equipped) {
        if (folder == null) return;
        for (VirtualFile child : folder.getChildren()) {
            if (child.isDirectory()) {
                if (!child.is(com.intellij.openapi.vfs.VFileProperty.SYMLINK)) profiles(child,ptr,contexts,equipped);
            } else if ("simc".equalsIgnoreCase(child.getExtension())) {
                var profileDoc=document(child);
                if(profileDoc==null)continue;
                Context profile = resolve(settings(profileDoc),Integer.MAX_VALUE,ptr);
                equipped.addAll(Trinkets.parse(profileDoc.getImmutableCharSequence(),ptr));
                if (!profile.cls.isEmpty()) contexts.add(profile);
            }
        }
    }

    record Shared(long stamp,long documentStamp,Object generation,boolean ptr,Set<Context> profiles,
                  Map<PlanKey,AplClasses> plans,Trinkets.Profiles trinkets){}
    record PlanKey(Context base,boolean explicit){}
    private static final Map<Document,Shared> SHARED=Collections.synchronizedMap(new WeakHashMap<>());
    static Shared shared(com.intellij.psi.PsiFile file,Document doc){
        long stamp=com.intellij.psi.util.PsiModificationTracker.getInstance(file.getProject()).getModificationCount();
        var shared=SHARED.get(doc);
        if(shared!=null&&shared.stamp==stamp&&shared.documentStamp==doc.getModificationStamp()
                &&shared.generation==generation)return shared;
        var virtual=file.getVirtualFile();
        VirtualFile suite = virtual == null ? null : virtual.getParent();
        while (suite != null && !suite.getName().equalsIgnoreCase("Suite")) suite = suite.getParent();
        boolean ptr = suite != null && resolve(settings(document(suite.findChild("details.simc"))),
            Integer.MAX_VALUE,false).ptr;
        Set<Context> profiles = new HashSet<>();
        var equipped=new ArrayList<Trinkets.Actor>();
        if(suite!=null&&suite.equals(virtual.getParent()))profiles(suite.findChild("characters"),ptr,profiles,equipped);
        shared=new Shared(stamp,doc.getModificationStamp(),generation,ptr,Set.copyOf(profiles),new ConcurrentHashMap<>(),
            new Trinkets.Profiles(Trinkets.parse(doc.getImmutableCharSequence(),ptr),equipped));
        SHARED.put(doc,shared);
        return shared;
    }

    static Context forEditor(com.intellij.psi.PsiFile file,Document doc,int offset){
        return selection(file,doc,offset).context();
    }
    record Selection(Context context,List<Context> choices){
        Selection(Context context){this(context,List.of());}
    }
    static Selection selection(com.intellij.psi.PsiFile file,Document doc,int offset){
        var shared=shared(file,doc);
        Context own=resolve(settings(doc),offset,shared.ptr);
        if(!own.cls.isEmpty())return new Selection(own);
        var profiles=shared.profiles;
        if (profiles.isEmpty()) return new Selection(inferClass(own));
        boolean explicit = settings(doc).stream().anyMatch(s -> s.position <= offset && s.key.equals("ptr"));
        String cls = common(profiles.stream().map(Context::cls).toList());
        String spec = own.spec.isEmpty() ? common(profiles.stream().map(Context::spec).toList()) : own.spec;
        boolean allPtr = profiles.stream().allMatch(Context::ptr);
        boolean allLive = profiles.stream().noneMatch(Context::ptr);
        Context base=inferClass(new Context(cls,spec,explicit || !(allPtr || allLive) ? own.ptr : allPtr));
        if(!base.cls.isEmpty()||!WowSettings.allows(WowData.Group.SPELLS))return new Selection(base);
        var plan=shared.plans.computeIfAbsent(new PlanKey(base,explicit),ignored->
            AplClasses.build(doc.getText(),profiles,base,explicit));
        return new Selection(plan.at(doc.getLineNumber(offset),base),plan.choices());
    }
    static Context inferClass(Context context){
        if(!context.cls.isEmpty()||context.spec.isEmpty())return context;
        String cls=common(lines(context.branch()+".specs").stream()
            .filter(pair->pair.endsWith(" "+context.spec)).map(pair->pair.split(" ")[0]).toList());
        return cls.isEmpty()?context:new Context(cls,context.spec,context.ptr);
    }
    static String common(List<String> values) {
        return values.stream().distinct().count()==1 ? values.get(0) : "";
    }

    record Spell(String cls, String id, String specs, String flags, String name, String description,
                 String stats, String icon) {
        boolean supports(String spec) {
            return spec.isEmpty() || specs.equals("*") || Arrays.asList(specs.split(",")).contains(spec);
        }
        int score(String domain, String spec) {
            int value = switch (flags.charAt(0)) {
                case 'a' -> 45;
                case 't' -> 38;
                case 's' -> 32;
                default -> 0;
            };
            if (!spec.isEmpty() && !specs.equals("*")) value+=12;
            if (flags.contains("h")) value-=12;
            if (!description.isEmpty()) value+=3;
            if (domain.equals("talent")) return flags.startsWith("t") ? value+100 : -1;
            if (domain.equals("dot") || domain.equals("active_dot")) {
                if (flags.contains("d")) value+=90;
            } else if (domain.equals("buff") || domain.equals("debuff")) {
                if (flags.contains("b")) value+=65;
            } else {
                if (flags.contains("p")) value-=25;
                if (flags.contains("a")) value+=15;
            }
            return value;
        }
    }
    private static final Map<String,Map<String,List<Spell>>> CACHE = new ConcurrentHashMap<>();
    static Map<String,List<Spell>> load(String cls, String branch) {
        return CACHE.computeIfAbsent(branch+"-"+cls, file -> {
            Map<String,List<Spell>> spells = new HashMap<>();
            for (String row : lines(file+".tsv")) {
                String[] f = row.split("\\t",-1);
                if(f.length!=8||!f[1].matches("[0-9]{1,9}")||f[3].isEmpty())continue;
                spells.computeIfAbsent(f[0], k -> new ArrayList<>())
                    .add(new Spell(cls,f[1],f[2],f[3],f[4],f[5],f[6],f[7]));
            }
            return spells;
        });
    }

    static Spell find(Context context, String domain, String token) {
        if (token.isEmpty()) return null;
        Spell best = null;
        int highest = -1;
        boolean ambiguous = false;
        for (String cls : WowData.CLASSES) {
            if (!context.cls.isEmpty() && !context.cls.equals(cls)) continue;
            if (!context.spec.isEmpty() && !lines(context.branch()+".specs").contains(cls+" "+context.spec)) continue;
            Map<String,List<Spell>> catalog = load(cls,context.branch());
            String key = token;
            String preferred = "";
            if (cls.equals("druid")) {
                if (token.equals("bs_inc")) key = "berserk";
                if (token.equals("swipe_bear")) key = "swipe";
                preferred = SimcDocumentation.druidId(context.spec,domain,token);
            }
            List<Spell> candidates = catalog.getOrDefault(key,List.of());
            boolean primary = candidates.stream().anyMatch(s -> !s.flags.startsWith("e"));
            boolean applicable = candidates.stream().anyMatch(s -> !s.flags.startsWith("e") && s.supports(context.spec));
            for (Spell spell : candidates) {
                if (!spell.supports(context.spec)) continue;
                if (!preferred.isEmpty() && spell.id.equals(preferred)) {
                    if (!context.cls.isEmpty()) return spell;
                } else if (primary && !applicable) continue;
                int score = spell.score(domain,context.spec);
                if (score < 0) continue;
                if (spell.id.equals(preferred)) score+=150;
                if (score>highest || score==highest && best!=null && best.cls.equals(cls)
                        && Integer.parseInt(spell.id)<Integer.parseInt(best.id)) {
                    highest=score;
                    best=spell;
                    ambiguous=false;
                } else if (score==highest && best!=null && !best.cls.equals(cls) && !best.id.equals(spell.id)) {
                    ambiguous=true;
                }
            }
        }
        return ambiguous ? null : best;
    }
}
