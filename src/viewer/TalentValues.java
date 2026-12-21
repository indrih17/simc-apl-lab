package lab.simc;

import com.intellij.execution.RunManager;
import com.intellij.ide.trustedProjects.TrustedProjects;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.project.Project;
import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.regex.*;
import javax.swing.SwingUtilities;

/** A tooltip estimate uses the open actor, never the user's APL or report destinations. */
final class TalentValues {
    record Stats(long ap,long sp,long hp,TalentModifiers modifiers) {
        Stats(long ap,long sp,long hp){this(ap,sp,hp,null);}
    }
    static void request(Project project,TreeView.Canvas canvas,String source,int at,boolean ptr,String edited,String key){
        if(!Reports.ours(project)||!TrustedProjects.isProjectTrusted(project))return;
        var delay=new javax.swing.Timer(220,event->{
            if(!canvas.isShowing()||project.isDisposed()||!TrustedProjects.isProjectTrusted(project))return;
            var selected=RunManager.getInstance(project).getSelectedConfiguration();
            String id=selected!=null&&selected.getConfiguration() instanceof LabRun run?run.simulation.engineId():"";
            ApplicationManager.getApplication().executeOnPooledThread(()->{
                try{
                    String profile=input(source,at,ptr,edited,key);
                    if(profile==null||project.isDisposed())return;
                    Path engine=id.isBlank()?EngineSettings.defaultEngine(project):
                        EngineCatalog.find(EngineCatalog.load(EngineCatalog.location()),id).path();
                    if(engine==null||!LabFiles.valid(engine))return;
                    Stats stats=measure(engine.toAbsolutePath(),profile);
                    SwingUtilities.invokeLater(()->{
                        if(!canvas.isShowing()||project.isDisposed())return;
                        canvas.stats=stats;
                        if(canvas.tipVisible)canvas.inspect(canvas.hovered,canvas.current);
                    });
                }catch(InterruptedException ex){
                    Thread.currentThread().interrupt();
                }catch(IOException|IllegalArgumentException ex){
                    Logger.getInstance(TalentValues.class).debug("Tooltip stats unavailable",ex);
                }
            });
        });
        delay.setRepeats(false);
        if(canvas.isShowing())delay.start();
        else canvas.addHierarchyListener(e->{
            if((e.getChangeFlags()&java.awt.event.HierarchyEvent.SHOWING_CHANGED)!=0&&canvas.isShowing())delay.restart();
        });
    }
    private static final String NUMBER="\\d+(?:\\.\\d+)?";
    private static final String POWER=NUMBER+"% of (?:Attack|Spell) Power";
    private static final Pattern FORMULA=Pattern.compile("\\[[^\\[\\]]*\\]|\\("+POWER+"\\)|"+POWER+
        "|"+NUMBER+"% (?:of (?:your )?(?:maximum |max )?health|health\\b(?= over | for |\\.))");
    private static final Pattern TERM=Pattern.compile("("+NUMBER+")(?:% of (Attack|Spell) Power)?");
    private static final Pattern HEALTH=Pattern.compile("("+NUMBER+")% (?:of (?:your )?(?:maximum |max )?)?health");

    // Evaluate only complete products/quotients of numbers and power coefficients.
    // Unknown branches, game variables and incomplete expressions stay verbatim.
    static double amount(String expression,Stats stats){
        var health=HEALTH.matcher(expression);
        if(health.matches())return Double.parseDouble(health.group(1))*stats.hp/100;
        if(!expression.contains(" Power"))return 0;
        if(expression.startsWith("[")&&expression.endsWith("]"))expression=expression.substring(1,expression.length()-1);
        var term=TERM.matcher(expression);
        double value=1;
        boolean divide=false,needTerm=true;
        int depth=0,powers=0;
        for(int i=0;i<expression.length();){
            char c=expression.charAt(i);
            if(c==' '){i++;continue;}
            if(needTerm&&c=='('){depth++;i++;continue;}
            if(!needTerm&&c==')'&&depth>0){depth--;i++;continue;}
            if(!needTerm&&(c=='*'||c=='/')){
                divide=c=='/';
                // A parenthesized divisor would require a separate evaluation stack.
                if(divide&&expression.substring(i+1).stripLeading().startsWith("("))return 0;
                needTerm=true;i++;continue;
            }
            if(!needTerm||!term.region(i,expression.length()).lookingAt())return 0;
            double n=Double.parseDouble(term.group(1));
            if(term.group(2)!=null){
                if(divide||++powers>1)return 0;
                n*=("Attack".equals(term.group(2))?stats.ap:stats.sp)/100.;
            }
            value=divide?value/n:value*n;
            needTerm=false;
            i=term.end();
        }
        return !needTerm&&depth==0&&powers==1&&Double.isFinite(value)?value:0;
    }

    static String annotate(String escaped,Stats stats){
        return annotate(escaped,stats,"");
    }
    static String annotate(String escaped,Stats stats,String spell){
        if(stats==null)return escaped;
        var mods=stats.modifiers;
        var beam=mods!=null&&spell.equals("204066")?mods.beam():null;
        if(beam!=null){
            stats=new Stats(beam.ap(),stats.sp,stats.hp,mods);
            escaped=escaped.replace("* 8] over 8 sec","* "+beam.seconds()+"] over "+beam.seconds()+" sec")
                .replace("(14 * $mas)%",String.format(Locale.US,"%.2f percentage points",(beam.mastery()-mods.mastery())*100));
        }
        var match=FORMULA.matcher(escaped);
        StringBuilder out=new StringBuilder();
        int last=0,index=0;
        Set<String> used=new LinkedHashSet<>();
        Set<String> notes=new LinkedHashSet<>();
        while(match.find()){
            String formula=match.group();
            double n=amount(formula,stats);
            int part=index;
            if(formula.contains(" Power")||formula.contains("health"))index++;
            if(!(n>0&&n<1e12))continue;
            if(mods!=null&&!spell.isEmpty()){
                n*=mods.factor(spell,part,formula,escaped.substring(match.end()),notes);
                if(!Double.isFinite(n))continue;
            }
            String stat=formula.contains("Attack Power")?"AP "+stats.ap:formula.contains("Spell Power")?"SP "+stats.sp:"HP "+stats.hp;
            used.add(stat);
            out.append(escaped,last,match.start()).append("<b><font color='#ffd686'>≈")
                .append(String.format(Locale.US,"%,d",Math.round(n))).append("</font></b> ")
                .append("<font color='#acc2de'>").append(formula).append("</font>");
            last=match.end();
        }
        if(last==0)return escaped;
        if(beam!=null)used.add(String.format(Locale.US,"Beam active · Mastery %.2f%%",100*beam.mastery()));
        else if(mods!=null&&mods.guardian()&&mods.mastery()>0)
            used.add(String.format(Locale.US,"Mastery %.2f%% in stats",100*mods.mastery()));
        return out.append(escaped.substring(last)).append("<br><br><font color='#acc2de'>SimC · ")
            .append(String.join(" · ",used)).append("<br>")
            .append(notes.isEmpty()?"Base estimate":String.join(" · ",notes))
            .append("</font>").toString();
    }

    private static final Set<String> SIMPLE=Set.of("level","race","spec","role","flask","food","augmentation","potion");
    private static final Set<String> GEAR_FIELDS=Set.of("id","bonus_id","ilevel","content_tuning","crafted_stats",
        "crafting_quality","redirected_base_stats","gem_id","enchant_id","gem_bonus_id","drop_level");
    static String input(String document,int offset,boolean ptr,String edited,String key){
        if(offset<0||offset>=document.length())return null;
        Map<String,String> values=new LinkedHashMap<>();
        String cls=null;
        for(int pos=0;pos<document.length();){
            int start=pos,end=document.indexOf('\n',pos);
            if(end<0)end=document.length();
            pos=end+1;
            String[] pair=document.substring(start,end).split("#",2)[0].strip().split("=",2);
            if(pair.length!=2)continue;
            String k=pair[0].strip().toLowerCase(Locale.ROOT),v=pair[1].strip();
            String actor=k.replace("_","");
            if(WowData.CLASSES.contains(actor)||k.equals("copy")){
                if(start>offset)break;
                if(k.equals("copy")){
                    if(v.contains(","))return null;
                }else{cls=actor;values.clear();}
                continue;
            }
            if(cls==null)continue;
            if(v.startsWith("\"")&&v.endsWith("\"")&&v.length()>=2)v=v.substring(1,v.length()-1);
            if(k.equals(key)&&start<=offset&&offset<=end&&edited!=null)v=edited;
            if(SIMPLE.contains(k)){
                if(!v.matches("[a-zA-Z0-9_]{1,100}"))return null;
            }else if(k.equals("talents")){
                if(!v.matches("[A-Za-z0-9+/]{1,1024}"))return null;
            }else if(k.matches("(?:class|hero|spec|omnium)_talents|set_bonus")){
                if(!v.matches("[a-zA-Z0-9_:/=]{1,2048}"))return null;
            }else if(k.equals("temporary_enchant")){
                if(!v.matches("[a-zA-Z0-9_:/]{1,256}"))return null;
            }else if(k.matches("override\\.[a-z_]+|midnight\\.crucible_of_erratic_energies_[a-z_]+")){
                if(!v.matches("[01]"))return null;
            }else if(SimcItems.GEAR.matcher(k+"=,id=1").find()){
                if(v.isEmpty()||v.equals("none")){values.remove(k);continue;}
                var fields=new StringJoiner(",",",","");
                boolean id=false;
                for(String part:v.split(",")){
                    String[] f=part.strip().split("=",2);
                    if(f.length==1&&f[0].matches("[a-zA-Z0-9_]*"))continue;
                    if(f.length!=2||!GEAR_FIELDS.contains(f[0])||!f[1].matches("[0-9/]{1,512}"))return null;
                    fields.add(f[0]+"="+f[1]);
                    if(f[0].equals("id"))id=true;
                }
                if(!id)return null;
                v=fields.toString();
            }else continue;
            values.put(k,v);
        }
        if(cls==null||!values.containsKey("spec")||!values.containsKey("level")||!values.containsKey("talents"))return null;
        var out=new StringBuilder("ptr="+(ptr?1:0)+"\nitem_db_source=local\noptimal_raid=0\niterations=1\nthreads=1\nfixed_time=1\nmax_time=1\nvary_combat_length=0\n");
        out.append(cls).append("=TooltipActor\n");
        values.forEach((k,v)->out.append(k).append('=').append(v).append('\n'));
        if(cls.equals("druid")&&values.get("spec").equals("guardian"))out.append("actions.precombat=bear_form\n");
        if(cls.equals("druid")&&values.get("spec").equals("feral"))out.append("actions.precombat=cat_form\n");
        return out.append("actions.precombat+=/snapshot_stats\n").toString();
    }

    private static final Pattern HIT=Pattern.compile("(?m)^0\\.000 TooltipActor (mangle|moonfire_dmg|red_moon|shred) [^\\r\\n]*? ap=(\\d+) sp=(\\d+)\\b");
    static long field(String text,String pattern){
        var m=Pattern.compile(pattern,Pattern.MULTILINE).matcher(text);
        return m.find()?Long.parseLong(m.group(1)):0;
    }
    static String run(Path engine,Path dir,String input,String action)throws IOException,InterruptedException{
        Files.writeString(dir.resolve("probe.simc"),input+"actions="+action+"\noutput=stats.txt\ndebug=1\n");
        Path report=dir.resolve("stats.txt");
        Files.deleteIfExists(report);
        Path console=dir.resolve("version.txt");
        var process=new ProcessBuilder(engine.toString(),"probe.simc").directory(dir.toFile())
            .redirectError(ProcessBuilder.Redirect.DISCARD).redirectOutput(console.toFile()).start();
        try{
            if(!process.waitFor(10,TimeUnit.SECONDS)||process.exitValue()!=0||Files.size(report)>16_000_000)
                throw new IOException("SimC stat probe failed");
            try(var lines=Files.lines(console)){
                String branch=input.startsWith("ptr=1")?"PTR":"Live";
                if(lines.limit(20).map(EngineCatalog.HEADER::matcher).noneMatch(m->m.find()&&m.group(3).equalsIgnoreCase(branch)))
                    throw new IOException("SimC data branch mismatch");
            }
            return Files.readString(report);
        }finally{
            if(process.isAlive())process.destroyForcibly().waitFor(2,TimeUnit.SECONDS);
        }
    }
    static Stats measure(Path engine,String input)throws IOException,InterruptedException{
        Path dir=Files.createTempDirectory("simc-tooltip-");
        try{
            boolean bear=input.contains("\nactions.precombat=bear_form\n");
            boolean cat=input.contains("\nactions.precombat=cat_form\n");
            String text=run(engine,dir,input+"json2=snapshot.json\n",bear?"mangle":cat?"shred":"wait,sec=1");
            long hp=field(text,"^ +Core Stats: .*? health=(\\d+)");
            long ap=field(text,"^ +Attack Stats: +power=(\\d+)");
            long sp=field(text,"^ +Spell Stats: +power=(\\d+)");
            // snapshot_stats omits weapon AP and AP-derived SP on physical druids.
            if(bear||cat){
                var attack=HIT.matcher(text);
                ap=attack.find()?Long.parseLong(attack.group(2)):0;
                if(bear){
                    var spell=HIT.matcher(run(engine,dir,input,"moonfire"));
                    sp=spell.find()?Long.parseLong(spell.group(3)):0;
                }
            }
            String heal="";
            if(bear&&text.contains("talent Frenzied Regeneration (")){
                try{heal=run(engine,dir,input,"frenzied_regeneration");}
                catch(IOException ignored){ /* Retain the HP estimate if the action is unavailable. */ }
            }
            String lunar="";
            if(bear&&text.contains("talent Lunar Beam (")){
                try{
                    lunar=run(engine,dir,input+"max_time=3\noptimize_expressions=0\n",
                        "lunar_beam\nactions+=/variable,name=tipmastery,value=mastery_value\n"+
                        "actions+=/variable,name=tipmastery,op=print\nactions+=/wait,sec=1");
                }catch(IOException ignored){ /* Use the passive pre-cast values. */ }
            }
            try(var json=Files.newBufferedReader(dir.resolve("snapshot.json"))){
                var stats=com.google.gson.JsonParser.parseReader(json).getAsJsonObject()
                    .getAsJsonObject("sim").getAsJsonArray("players").get(0).getAsJsonObject()
                    .getAsJsonObject("collected_data").getAsJsonObject("buffed_stats").getAsJsonObject("stats");
                return new Stats(ap,sp,hp,TalentModifiers.parse(bear,stats,text,heal,lunar));
            }catch(IOException|RuntimeException ex){
                Logger.getInstance(TalentValues.class).debug("SimC modifiers unavailable",ex);
                return new Stats(ap,sp,hp);
            }
        }finally{
            Files.deleteIfExists(dir.resolve("probe.simc"));
            Files.deleteIfExists(dir.resolve("stats.txt"));
            Files.deleteIfExists(dir.resolve("snapshot.json"));
            Files.deleteIfExists(dir.resolve("version.txt"));
            Files.deleteIfExists(dir);
        }
    }
}
