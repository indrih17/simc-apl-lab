package lab.simc;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import static lab.simc.WowData.*;

public class WowUpdatesTest {
    static final String OLD="12.2.0.71569",NEXT="12.2.0.71600";
    static class Update extends CacheTest.Fake {
        final List<String> tables=new ArrayList<>();
        Update(){super(true);}
        @Override String dbc(String name){
            tables.add(name);
            return switch(name){
                case "sc_specialization_data"->"  DRUID_GUARDIAN = 104,";
                case "trait_data"->"// Player trait definitions, wow build "+NEXT+"\n"+
                    TalentTest.row(6,7,5,1,107,"Old Rune",0,2)+TalentTest.row(6,8,6,1,108,"New Rune",0,2);
                default->throw new AssertionError(name);
            };
        }
    }
    static Job job(Group group,WowFetch fetch){
        Job job=new Job(group,true);
        job.fetch=fetch;
        return job;
    }
    public static void main(String[] args)throws Exception{
        CacheTest.empty();
        String header="#define PTR_CLIENT_DATA_WOW_VERSION \""+NEXT+"\"";
        assert WowUpdates.version(header,true).equals(NEXT);
        assert WowUpdates.version(header.replace("PTR_",""),false).equals(NEXT);
        try{WowUpdates.version(header,false);throw new AssertionError();}
        catch(IOException expected){}
        assert WowUpdates.newer("12.10.0.1","12.9.9.99999");
        var dir=Path.of(args[0]);
        var file=dir.resolve("update.zip");
        var fake=new Update();
        assert !WowUpdates.update(file,job(Group.SPELLS,fake),NEXT,OLD)&&!Files.exists(file);
        var previous=new HashMap<String,byte[]>();
        put(previous,"build",OLD);
        put(previous,TalentCatalog.SPECS,"104 druid guardian");
        put(previous,TalentCatalog.TREES,TalentTest.row(6,7,5,1,105,"Old Rune",0,2));
        put(previous,"105.talent","Previous");
        put(previous,"105.icon","105");
        put(previous,"tree-omnium","1");
        save(file,previous);
        var original=Files.readAllBytes(file);
        assert !WowUpdates.update(file,job(Group.SPELLS,fake),OLD,OLD);
        assert !WowUpdates.update(file,job(Group.SPELLS,fake),"12.1.0.1",OLD);
        assert fake.tables.isEmpty()&&fake.requests.isEmpty();
        assert Arrays.equals(original,Files.readAllBytes(file));
        var broken=new Update();broken.offline=true;
        try{WowUpdates.update(file,job(Group.SPELLS,broken),NEXT,OLD);throw new AssertionError();}
        catch(IOException expected){assert Arrays.equals(original,Files.readAllBytes(file));}
        assert WowUpdates.update(file,job(Group.SPELLS,fake),NEXT,OLD);
        var current=read(file);
        assert fake.requests.equals(Set.of("107")):fake.requests;
        assert current.containsKey("107.talent")&&!current.containsKey("105.talent")&&!current.containsKey("108.icon");
        assert current.containsKey("tree-omnium")&&text(current,"build").equals(NEXT);
        assert data(Group.SPELLS,false).isEmpty();
        assert !WowUpdates.update(file,job(Group.SPELLS,new Update()),NEXT,OLD);
        for(Group group:List.of(Group.BUFFS,Group.CONSUMABLES,Group.GEAR)){
            var items=new HashMap<String,byte[]>();
            put(items,"catalog.tsv","gear\t24\tName\t0\titem\t24\tptr\told\tdescription");
            put(items,"stats.tsv","id=24\tarmor=10");
            save(file,items);
            var before=WowSettings.describe(file,group,true);
            assert before.build().equals("Unknown")&&before.name().endsWith("(1)");
            var update=new Update();
            assert !WowUpdates.update(file,job(group,update),OLD,OLD);
            var after=WowSettings.describe(file,group,true);
            assert after.build().equals(OLD)&&after.date().equals(before.date());
            assert update.requests.isEmpty()&&text(read(file),"build").equals(OLD);
            assert WowUpdates.update(file,job(group,update),NEXT,OLD);
            assert !read(file).containsKey("updated-at");
            assert WowSettings.describe(file,group,true).build().equals(NEXT);
            assert update.requests.equals(Set.of("24"))&&update.tables.isEmpty();
            assert text(read(file),"stats.tsv").equals("id=24\tarmor=10");
            assert text(read(file),"catalog.tsv").contains("Demo 24");
        }
        var options=WowSettings.current;
        WowSettings.current=new WowSettings.Options(true,true,true,true,true,false);
        assert !WowUpdates.enabled()&&!job(Group.GEAR,new Update()).enabled();
        assert new Job(Group.GEAR).enabled();
        assert WowUpdates.permitted(true)&&!WowUpdates.permitted(false);
        WowSettings.current=new WowSettings.Options(false,true,true,true,true,false);
        assert !WowUpdates.permitted(true);
        var catalog=new HashMap<String,byte[]>();
        for(String key:List.of("live-druid.tsv","tree-layout-druid-guardian","tree-omnium","layout-mage-fire"))put(catalog,key,"1");
        put(catalog,"build",NEXT);
        save(file,catalog);
        var info=WowSettings.describe(file,Group.SPELLS,false);
        assert info.name().equals("Spells (1), Talents (1), Omnium")&&info.branch().equals("Live");
        assert info.details().contains("druid guardian")&&!info.details().contains("mage");
        WowSettings.current=options;
        System.out.println("Build changes, cached-only refresh, rollback, branches and opt-out passed");
    }
}
