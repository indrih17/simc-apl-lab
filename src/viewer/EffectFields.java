package lab.simc;

import java.util.*;
import lab.simc.EffectCatalog.Effect;
import static lab.simc.SimcDocumentation.escape;

/** Field suggestions describe DBC data. Class-specific action code can override the default parser. */
final class EffectFields {
    enum Group {
        RELEVANT("Relevant",3), OTHER("Other",2), ADVANCED("Advanced",1);
        final String label;
        final int rank;
        Group(String label,int rank){this.label=label;this.rank=rank;}
    }
    static final Map<String,String> HELP=Map.ofEntries(
        Map.entry("ap_coefficient","Multiplier for attack power. 1.345 means 134.5% of AP before other modifiers."),
        Map.entry("sp_coefficient","Multiplier for spell power. 0.5 means 50% of SP before other modifiers."),
        Map.entry("base_value","Raw amount before scaling. The effect determines the units. For a percentage, -40 can mean a 40% reduction."),
        Map.entry("delta","Random spread of direct amounts. 0.05 allows ±2.5% when average_range=0. With average_range=1 this roll is skipped."),
        Map.entry("period","Time between ticks in milliseconds before haste or other modifiers. 1000 means one second."),
        Map.entry("coefficient","Multiplier for the value from SimC's scaling tables. The scaling class and level determine the input."),
        Map.entry("scaling_class","Selects the scaling table used for level or item scaling. Zero disables class scaling."),
        Map.entry("bonus","Reserved scaling multiplier. SimC accepts this field but marks it unused."),
        Map.entry("points_per_combo_points","Extra effect amount per combo point when the action uses this field."),
        Map.entry("points_per_level","Amount added per level above the spell's base level, subject to level limits."),
        Map.entry("radius","Minimum radius in yards. The standard damage parser reads max_radius for the area."),
        Map.entry("max_radius","Maximum radius in yards. Used by the standard damage parser for the area of effect."),
        Map.entry("chain_multiplier","Multiplier applied from one chained target to the next when chaining is enabled. 0.7 keeps 70% per jump."),
        Map.entry("chain_target","Target count for a chained effect. A class action can set its own target cap."),
        Map.entry("misc_value1","First effect-specific integer. It can identify a resource, school mask or another parameter. Check the full spell entry."),
        Map.entry("misc_value2","Second effect-specific integer. Its meaning depends on the effect type and subtype."),
        Map.entry("sub_type","Numeric aura subtype. It tells SimC which kind of modifier an aura applies."),
        Map.entry("attribute","Effect attribute bitmask. The number replaces the entire mask, including flags you leave out."),
        Map.entry("class_flags","Changes one spell family flag by bit index. Use 1 to set bit 1 or -1 to clear it. Zero sets bit 0.")
    );
    static final Set<String> STRUCTURAL=Set.of("scaling_class","bonus","sub_type","attribute","class_flags","misc_value1","misc_value2");
    static final List<String> ORDER=List.of("ap_coefficient","sp_coefficient","base_value","period","delta",
        "coefficient","points_per_combo_points","points_per_level","max_radius","radius","chain_multiplier",
        "chain_target","scaling_class","sub_type","misc_value1","misc_value2","attribute","class_flags","bonus");

    record Field(String name,Group group,String value,String description,String effect){
        String html(){
            return "<b>"+name+"</b> · "+group.label+(value.isEmpty()?"":" · "+escape(value))
                +(effect.isEmpty()?"":"<br>"+escape(effect))+"<p>"+escape(description)+"</p>";
        }
    }
    static boolean active(Map<String,String> values,String key){
        return values.containsKey(key)&&Double.parseDouble(values.get(key))!=0;
    }
    static List<Field> suggestions(Effect effect){
        var values=effect==null?Map.<String,String>of():effect.fields();
        String type=effect==null?"":effect.type().toLowerCase(Locale.ROOT);
        boolean direct=type.startsWith("school damage")||type.equals("heal")||type.startsWith("health leech");
        boolean tick=type.startsWith("periodic damage")||type.startsWith("periodic heal")||type.startsWith("periodic leech");
        boolean power=active(values,"ap_coefficient")||active(values,"sp_coefficient");
        boolean skipBase=(direct||tick)&&power;
        boolean chain=active(values,"chain_target")||active(values,"chain_multiplier")&&Double.parseDouble(values.get("chain_multiplier"))!=1;
        var fields=new ArrayList<Field>(ORDER.size());
        for(String name:ORDER){
            String value=values.getOrDefault(name,"");
            String description=HELP.get(name);
            boolean relevant=switch(name){
                case "base_value" -> !skipBase&&(active(values,name)||((direct||tick||type.startsWith("modify ")||type.startsWith("energize"))&&!active(values,"coefficient")&&!value.isEmpty()));
                case "delta" -> direct&&active(values,name);
                case "period" -> tick||type.startsWith("periodic ")||active(values,name)&&type.contains("every ");
                case "chain_multiplier","chain_target" -> chain;
                case "coefficient","points_per_level" -> !skipBase&&active(values,name);
                case "radius" -> !active(values,"max_radius")&&active(values,name);
                default -> active(values,name);
            };
            Group group=STRUCTURAL.contains(name)?Group.ADVANCED:relevant?Group.RELEVANT:Group.OTHER;
            if(name.equals("base_value")&&skipBase)
                description+=" The standard SimC damage and healing parser skips this amount while an AP or SP coefficient is active.";
            if(name.equals("period")&&!value.isEmpty())value+=" ms";
            fields.add(new Field(name,group,value,description,effect==null?"":effect.label()));
        }
        fields.sort(Comparator.comparing(Field::group));
        return fields;
    }
    static Field find(Effect effect,String name){
        if(!HELP.containsKey(name))return null;
        return suggestions(effect).stream().filter(f->f.name.equals(name)).findFirst().orElse(null);
    }
}
