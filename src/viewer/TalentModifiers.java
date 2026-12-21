package lab.simc;

import java.util.*;
import java.util.regex.*;
import com.google.gson.JsonObject;

/** Passive modifiers for one actor at the start of combat. No target armor, crit or debuffs. */
record TalentModifiers(boolean guardian,double damageVers,double healVers,double mastery,
                       Map<String,Double> direct,Map<String,Double> periodic,double regeneration,Beam beam){
    record Beam(long ap,int seconds,double mastery,double primary,double secondary,double healing){
        private static final Pattern PULSE=Pattern.compile(
            "(?m)^1\\.000 TooltipActor lunar_beam_(dot|tick|heal) .*? ap=(\\d+) .*? da_mul=([0-9.]+) ta_mul=([0-9.]+) ");
        static Beam read(String log){
            var pulse=PULSE.matcher(log);
            long ap=0;
            double primary=0,secondary=0,healing=0;
            while(pulse.find()){
                long power=Long.parseLong(pulse.group(2));
                if(ap!=0&&power!=ap)return null;
                ap=power;
                switch(pulse.group(1)){
                    case "dot" -> primary=Double.parseDouble(pulse.group(4));
                    case "tick" -> secondary=Double.parseDouble(pulse.group(3));
                    case "heal" -> healing=Double.parseDouble(pulse.group(3));
                }
            }
            var duration=Pattern.compile("starts Dot lunar_beam_dot .*? duration=(\\d+)\\.000").matcher(log);
            var mastery=Pattern.compile("variable=tipmastery value=([0-9.]+)").matcher(log);
            if(ap==0||primary<=0||secondary<=0||healing<=0||!duration.find()||!mastery.find())return null;
            return new Beam(ap,Integer.parseInt(duration.group(1)),Double.parseDouble(mastery.group(1)),primary,secondary,healing);
        }
    }
    private static final Pattern CHANGE=Pattern.compile(
        " modifying .+? \\((\\d+)\\) (direct_damage|periodic_damage) by .*? now=[^\\[]+\\[[^/]+/([0-9.]+)%\\]");
    private static final Pattern REGEN=Pattern.compile(
        "(?m)^0\\.000 Player 'TooltipActor' amount for Action 'frenzied_regeneration' \\(22842\\) on Player 'TooltipActor': [^\\r\\n]*? mult=([0-9.]+)");
    private static double number(JsonObject o,String key){
        return o.has(key)?o.get(key).getAsDouble():0;
    }
    static TalentModifiers parse(boolean bear,JsonObject stats,String log,String heal,String lunar){
        var da=new HashMap<String,Double>();
        var ta=new HashMap<String,Double>();
        // Each 'now' already includes the preceding talents, class aura and set bonuses.
        for(String line:log.lines().filter(l->l.contains("_damage by ")&&l.contains(" modifying ")).toList()){
            var m=CHANGE.matcher(line);
            if(m.find())(m.group(2).equals("direct_damage")?da:ta).put(m.group(1),Double.parseDouble(m.group(3))/100);
        }
        var tick=REGEN.matcher(heal);
        return new TalentModifiers(bear,number(stats,"damage_versatility"),number(stats,"heal_versatility"),
            number(stats,"mastery_value"),Map.copyOf(da),Map.copyOf(ta),tick.find()?Double.parseDouble(tick.group(1)):0,
            lunar.isEmpty()?null:Beam.read(lunar));
    }

    record Effect(String spell,boolean dot,boolean heal){}
    // Talent IDs can point to drivers. Map the individual coefficients to the
    // actual damage/heal spells, including direct hits delivered by ground pulses.
    Effect effect(String id,int index,String suffix){
        if(guardian)switch(id){
            case "428655": return new Effect("211545",false,false); // The Light of Elune
            case "424058": return new Effect("428682",false,false); // Boundless Moonlight
            case "441583": return new Effect("441605",false,false); // Ravage (bear)
            case "441809": return new Effect("451177",true,false);  // Dreadful Wound
            case "1271635":return new Effect("1271657",false,false); // Twin Claw
            case "203953": return new Effect("213709",false,false); // Brambles pulse
            case "1253461":return new Effect("1253488",false,false); // Waking Nightmare
            case "1269614":return new Effect("1308093",false,false); // Spirit's Wrath
            case "1252871":return new Effect(id,true,false); // Red Moon
            case "1250906":return new Effect("1250913",false,true); // Memory of Ysera
            case "371905": return new Effect("371982",false,true); // After the Wildfire
            case "203964": return new Effect("1253609",false,index==1); // Lunar Wrath
            case "204066": return switch(index){ // primary DoT, secondary pulses, healing
                case 0->new Effect("1270292",true,false);
                case 1->new Effect("414613",false,false);
                default->new Effect("204069",false,true);
            };
        }
        return switch(id){
            case "48438","774" -> new Effect(id,true,true);
            case "8936" -> new Effect(id,index>0,true);
            case "93402" -> new Effect("164815",index>0,false);
            case "1822" -> new Effect(index==0?id:"155722",index>0,false);
            case "1079" -> new Effect(id,true,false);
            case "441583" -> new Effect("441591",false,false);
            case "441809" -> new Effect("441812",true,false);
            default -> new Effect(id,suffix.matches("(?is)^[^.,;]{0,40}\\bover \\d+.*"),false);
        };
    }

    double factor(String id,int index,String formula,String suffix,Set<String> notes){
        if(id.equals("22842")&&guardian){
            // A real first tick includes versatility and self-healing adjustments once.
            if(regeneration>0){
                notes.add(String.format(Locale.US,"First tick ×%.4f (incl. Vers)",regeneration));
                return regeneration;
            }
            notes.add("Base HP estimate");
            return 1;
        }
        if(formula.contains("health")&&!(guardian&&id.equals("1250906"))){
            notes.add("Base HP estimate");
            return 1; // thresholds are not damage or healing
        }
        var effect=effect(id,index,suffix);
        double vers=effect.heal?healVers:damageVers;
        notes.add(String.format(Locale.US,"Vers %.2f%%",100*vers));
        double passive=(effect.dot?periodic:direct).getOrDefault(effect.spell,1.);
        if(beam!=null&&id.equals("204066")){
            passive=switch(index){case 0->beam.primary;case 1->beam.secondary;default->beam.healing;};
        }
        if(passive!=1){
            String kind=effect.heal?"Healing":effect.dot?"Periodic":"Direct";
            notes.add(String.format(Locale.US,"%s ×%.4f",kind,passive));
        }
        return (1+vers)*passive;
    }
}
