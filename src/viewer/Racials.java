package lab.simc;

import java.util.*;
import java.util.regex.Pattern;

/** Action names from player_t::create_action, spell variants from racial_spells.inc.
 * Only the lookup keys ship with the plugin. Images and tooltips are optional. */
record Racials(String token,String race,String defaultId,Map<String,String> variants) {
    Racials(String token,String race,String id){this(token,race,id,Map.of());}
    static final Pattern LIST=Pattern.compile("(?i)^\\h*actions\\.racials?\\h*(\\+?)=\\h*(/?)([a-z0-9_]*)$");
    static final List<Racials> ALL=List.of(
        new Racials("blood_fury","Orc","20572",Map.of("shaman","33697","monk","33697",
            "mage","33702","priest","33702","warlock","33702")),
        new Racials("berserking","Troll","26297"),
        new Racials("fireblood","Dark Iron Dwarf","265221"),
        new Racials("ancestral_call","Mag'har Orc","274738"),
        new Racials("arcane_pulse","Nightborne","260364"),
        new Racials("arcane_torrent","Blood Elf","28730",Map.of("warrior","69179","paladin","155145",
            "hunter","80483","rogue","25046","priest","232633","deathknight","50613","monk","129597","demonhunter","202719")),
        new Racials("bag_of_tricks","Vulpera","312411"),
        new Racials("darkflight","Worgen","68992"),
        new Racials("gift_of_the_naaru","Draenei","28880",Map.of("paladin","59542","hunter","59543","rogue","370626",
            "priest","59544","deathknight","59545","shaman","59547","mage","59548","warlock","416250","monk","121093")),
        new Racials("haymaker","Kul Tiran","287712"),
        new Racials("lights_judgment","Lightforged Draenei","255647"),
        new Racials("rocket_barrage","Goblin","69041"),
        new Racials("shadowmeld","Night Elf","58984"),
        new Racials("stoneform","Dwarf","20594"),
        new Racials("thorn_bloom","Haranir","1237885")
    );
    static final Map<String,Racials> BY_NAME=new HashMap<>();
    static {
        for(var ability:ALL)BY_NAME.put(ability.token,ability);
        BY_NAME.put("arcane_pulse_racial",BY_NAME.get("arcane_pulse"));
    }
    static Racials action(String line){
        var m=SpellFetch.ACTION.matcher(line);
        return m.find()?BY_NAME.get(m.group(1).toLowerCase(Locale.ROOT)):null;
    }
    String id(String cls){return variants.getOrDefault(cls,defaultId);}
    SimcItems.Item item(SpellCatalog.Context context){
        return SimcItems.items(context.ptr()).getOrDefault("racial",Map.of()).get(id(context.cls()));
    }
}
