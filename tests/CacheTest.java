package lab.simc;

import java.nio.file.*;
import java.util.*;
import static lab.simc.WowData.*;

public class CacheTest {
    static class Fake extends WowFetch {
        final Set<String> requests=java.util.concurrent.ConcurrentHashMap.newKeySet();
        boolean offline;
        String failedId="";
        Fake(boolean refresh){super(null,new SpellCatalog.Context("druid","guardian",true),null,refresh);}
        @Override Meta wow(String type,String id,boolean spell)throws java.io.IOException{
            requests.add(id);
            if(offline||id.equals(failedId))throw new java.io.IOException("offline");
            result.put(id+".jpg",new byte[]{1,2});
            return new Meta("Demo "+id,id,"",true);
        }
        @Override String stats(Variant variant){return "ilvl=300";}
        @Override byte[] get(String url,int limit){throw new AssertionError(url);}
    }
    static void empty(){
        for(boolean ptr:List.of(false,true))for(Group group:Group.values())
            memory.put(key(group,ptr),Map.of());
        SimcItems.reset();SpellCatalog.reset();SimcDocumentation.reset();
    }
    public static void main(String[] args)throws Exception{
        empty();
        assert CacheTest.class.getResource("/lab/items/catalog.tsv")==null;
        assert CacheTest.class.getResource("/lab/spells/builds.txt")==null;
        assert SimcItems.items(true).isEmpty();
        assert SimcItems.group("override.bleeding=0")==Group.BUFFS;
        assert SimcItems.group("# override.bloodlust=1")==null;
        assert SimcItems.group("override.allow_food=0")==null;
        assert SimcItems.resolve("override.bleeding=1",true)==null;
        var buffs=new Fake(false);
        buffs.failedId="1459";
        var firstBuffs=buffs.download(Group.BUFFS,"override.bloodlust=1",Map.of());
        assert buffs.requests.size()==9&&firstBuffs.containsKey("incomplete");
        memory.put(key(Group.BUFFS,true),firstBuffs);
        SimcItems.reset();
        assert SimcItems.resolve("override.arcane_intellect=0",true)==null;
        assert SimcItems.resolve(" override.bloodlust=1\\",true).url().endsWith("spell=2825");
        assert SimcItems.resolve("override.bleeding=0",true).url().isEmpty();
        var off=SimcItems.resolve("override.bleeding=0",true);
        var on=SimcItems.resolve("override.bleeding=1",true);
        assert off.icon()!=on.icon()&&off.icon(48)==on.icon(48);
        var marked=(java.awt.image.BufferedImage)((javax.swing.ImageIcon)off.icon()).getImage();
        int size=marked.getWidth();
        var normal=(java.awt.image.BufferedImage)((javax.swing.ImageIcon)on.icon()).getImage();
        assert marked.getRGB(size/2,size/2)==normal.getRGB(size/2,size/2);
        assert marked.getRGB(size*3/4,size*3/4)==java.awt.Color.WHITE.getRGB();
        var retryBuffs=new Fake(false);
        var allBuffs=retryBuffs.download(Group.BUFFS,"",firstBuffs);
        assert retryBuffs.requests.equals(Set.of("1459"))&&!allBuffs.containsKey("incomplete");
        memory.put(key(Group.BUFFS,true),allBuffs);
        SimcItems.reset();
        assert SimcItems.items(true).get("buff").size()==10;
        assert SimcItems.resolve("override.arcane_intellect = 0 # off",true).label().contains("Override off");
        assert SimcItems.resolve("override.arcane_intellect=1",false)==null;
        empty();
        assert SimcItems.group("food=")==Group.CONSUMABLES;
        assert SimcItems.group("potions=abc")==Group.CONSUMABLES;
        assert SimcItems.group("temporary_enchant=main_hand:example")==Group.CONSUMABLES;
        assert SimcItems.group("head=,id=999999")==Group.GEAR;
        assert SimcItems.group("actions.bear+=/thrash")==Group.SPELLS;
        assert SimcItems.group("# potion=x")==null;
        assert SimcItems.group("# head=,id=44")==null;
        assert !SpellFetch.ready("actions+=/thrash",new SpellCatalog.Context("druid","guardian",false));
        assert SpellCatalog.parseContext("druid=Demo\nspec=guardian",200,true).cls().equals("druid");
        assert SpellCatalog.find(new SpellCatalog.Context("druid","guardian",true),"action","thrash")==null;
        assert SimcDocumentation.lookup("actions+=/thrash,if=dot.thrash.refreshable",36)!=null;
        String gear="head=,id=999999,bonus_id=2/1,gem_id=70\nneck=item,id=45\n# back=,id=23\npotion=abc";
        assert WowFetch.gear(gear).size()==2;
        assert WowFetch.gear(gear).iterator().next().key().equals("bonus_id=1/2,id=999999");
        assert SimcItems.Gear.key("head=,id=42,bonus_id=3 output=x").isEmpty();
        var first=new Fake(false);
        var snapshot=first.download(Group.GEAR,gear+"\nhead=,id=999999,bonus_id=1/2",Map.of());
        assert first.requests.equals(Set.of("999999","45"));
        var second=new Fake(false);
        second.download(Group.GEAR,gear+"\nback=,id=321",snapshot);
        assert second.requests.equals(Set.of("321"));
        var retry=new Fake(true);
        retry.offline=true;
        try{retry.download(Group.GEAR,gear,snapshot);throw new AssertionError();}
        catch(java.io.IOException expected){assert text(snapshot,"catalog.tsv").contains("Demo 45");}
        assert retry.requests.equals(first.requests);
        var spellData=new HashMap<String,byte[]>();
        put(spellData,"build","demo");
        put(spellData,"ptr-druid.tsv","thrash\t77758\t*\ta\tThrash\t\t\t\nmangle\t33917\t*\ta\tMangle\t\t\t");
        var fetchSpells=new Fake(false);
        var cached=fetchSpells.download(Group.SPELLS,"actions+=/thrash",spellData);
        assert fetchSpells.requests.equals(Set.of("77758"));
        var extend=new Fake(false);
        extend.download(Group.SPELLS,"actions+=/thrash\nactions+=/mangle",cached);
        assert extend.requests.equals(Set.of("33917"));
        String mixed="actions+=/thrash\nactions+=/mangle\nactions+=/thrash,if=buff.mangle.up";
        var partial=new Fake(false);
        partial.failedId="33917";
        var incomplete=partial.download(Group.SPELLS,mixed,spellData);
        var archive=Path.of(args[0],"partial.zip");
        save(archive,incomplete);
        var restored=read(archive);
        memory.put(key(Group.SPELLS,true),restored);
        SpellCatalog.reset();
        assert SpellFetch.ready("actions+=/thrash",partial.context);
        assert !SpellFetch.ready("actions+=/mangle",partial.context):"Missing icon marked ready";
        assert !SpellFetch.ready("actions+=/thrash,if=buff.mangle.up",partial.context);
        var recover=new Fake(false);
        var complete=recover.download(Group.SPELLS,mixed,restored);
        assert recover.requests.equals(Set.of("33917")):recover.requests;
        memory.put(key(Group.SPELLS,true),complete);
        SpellCatalog.reset();
        assert SpellFetch.ready(mixed,recover.context);
        var oldCache=new HashMap<>(complete);
        oldCache.remove("33917.jpg");
        memory.put(key(Group.SPELLS,true),oldCache);
        SpellCatalog.reset();
        assert !SpellFetch.ready(mixed,recover.context);
        var restoreImage=new Fake(false);
        restoreImage.download(Group.SPELLS,mixed,oldCache);
        assert restoreImage.requests.equals(Set.of("33917"));
        var stale=new HashMap<>(complete);
        put(stale,"33917.retry","1");
        memory.put(key(Group.SPELLS,true),stale);
        SpellCatalog.reset();
        assert !SpellFetch.ready(mixed,recover.context);
        var repeated=new Fake(false);
        var fixed=repeated.download(Group.SPELLS,mixed,stale);
        assert repeated.requests.equals(Set.of("33917"))&&!fixed.containsKey("33917.retry");
        memory.put(key(Group.SPELLS,true),Map.of());
        SpellCatalog.reset();
        var dir=Path.of(args[0]);
        Path old=dir.resolve("legacy"), shared=dir.resolve("shared");
        String imports="talents="+TalentTest.loadout()+"\nomnium_talents=7:1\nactions+=/thrash\n";
        assert scope(imports,0).equals("talents="+TalentTest.loadout());
        assert scope(imports,imports.indexOf("omnium")).equals("omnium_talents=7:1");
        assert scope(imports,imports.indexOf("actions")).equals("actions+=/thrash");
        var trees=new Fake(false){
            @Override String dbc(String name){
                return switch(name){
                    case "sc_specialization_data"->"  DRUID_GUARDIAN = 104,";
                    case "trait_data"->"// Player trait definitions, wow build 12.2.0.71569\n"+
                        TalentTest.row(6,7,5,1,105,"Rune One",0,2);
                    default->throw new AssertionError("Unexpected table "+name);
                };
            }
        };
        var runes=trees.download(Group.SPELLS,scope(imports,imports.indexOf("omnium")),Map.of());
        assert trees.requests.equals(Set.of("105"))&&!runes.containsKey("ptr-druid.tsv");
        assert runes.containsKey("tree-omnium")&&!runes.containsKey("tree-layout-druid-guardian");
        save(old.resolve("ptr-spells.zip"),runes);
        Path migrated=archive(shared,old,"ptr-spells");
        assert migrated.equals(shared.resolve("ptr-spells.zip"))&&Files.isRegularFile(migrated);
        var secondProject=new Fake(false);
        secondProject.download(Group.SPELLS,"omnium_talents=7:1",read(archive(shared,old,"ptr-spells")));
        assert secondProject.requests.isEmpty();
        assert read(archive(shared,old,"live-spells")).isEmpty();
        Files.writeString(shared.resolve("cleared"),"");
        Files.delete(migrated);
        assert read(archive(shared,old,"ptr-spells")).isEmpty();
        var file=dir.resolve("gear.zip");
        var data=new HashMap<String,byte[]>();
        put(data,"catalog.tsv","gear\t999999\tDemo\t0\titem\t999999\tptr\timage\t");
        save(file,data);
        memory.put(key(Group.GEAR,true),read(file));
        SimcItems.reset();
        assert SimcItems.resolve("head=,id=999999",true).name().equals("Demo");
        assert SimcItems.resolve("head=,id=999999",false)==null;
        assert SimcItems.resolve("food=demo",true)==null;
        assert data(Group.SPELLS,true).isEmpty();
        save(file,Map.of());
        assert read(file).isEmpty();
        Files.writeString(file,"bad zip");
        assert read(file).isEmpty();
        System.out.println("Empty cache, groups, branch isolation, numeric options and disk round trip passed");
    }
}
