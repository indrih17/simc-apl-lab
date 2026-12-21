package lab.simc;

import java.nio.file.*;
import java.util.List;
import java.util.Properties;
import lab.simc.ExperimentLibrary.Profile;
import lab.simc.ExperimentLibrary.Trial;

public final class SimulationOptionsTest {
    public static void main(String[] args) throws Exception {
        var first = SimulationOptions.defaults(List.of(new Trial("raid.1T", new Profile("raid_char", null))));
        var second = new SimulationOptions(1_000, 3, "browser", SimulationOptions.DETAILS,
            "examples/Frost/apl.simc", "examples/Frost/comparisons.simc",
            List.of(new Trial("M+", new Profile("mplus_char", "alt"))));
        var bound = new SimulationOptions(100,2,"idea",first.details(),first.apl(),first.variants(),first.trials(),"choice","ptr",50,false);
        assert first.targetChart() && SimulationOptions.read(first.toElement()).targetChart();
        assert SimulationOptions.read(bound.toElement()).equals(bound);
        assert first.engineId().isEmpty() && first.gameData().equals("inherit");
        Path root=Files.createTempDirectory("simc-engine-test");
        Path list=root.resolve("engines.xml");
        Path exe=Files.createFile(root.resolve("test.exe"));
        var entry=new EngineCatalog.Engine("choice","Проверка & тест",exe);
        EngineCatalog.save(list,List.of(entry));
        assert EngineCatalog.find(EngineCatalog.load(list),bound.engineId()).equals(entry);
        try{EngineCatalog.find(EngineCatalog.load(list),"missing");throw new AssertionError();}
        catch(java.io.IOException expected){}
        var snap=bound.snapshot("test",entry.name());
        Properties props=new Properties();
        try(var in=Files.newInputStream(snap)){props.loadFromXML(in);}
        assert props.getProperty("game_data").equals("ptr")&&props.getProperty("engine_id").equals("choice");
        assert props.getProperty("engine_name").equals(entry.name());
        assert props.getProperty("target_chart").equals("false");
        assert props.getProperty("cpu_percent").equals("50")&&first.cpuPercent()==100;
        String hash=java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest());
        assert Replay.match(hash,List.of(exe)).equals(exe);
        try{Replay.match("different",List.of(exe));throw new AssertionError();}
        catch(java.io.IOException expected){}
        Files.writeString(root.resolve("test.simc"),"#ptr=0\nptr=1 # active");
        assert EngineCatalog.inherited(root,"test.simc").equals("ptr");
        Files.delete(exe);
        try{EngineCatalog.find(EngineCatalog.load(list),"choice");throw new AssertionError();}
        catch(java.io.IOException expected){}
        assert first.threadText().equals("auto");
        assert SimulationOptions.read(first.toElement()).equals(first);
        assert SimulationOptions.read(second.toElement()).equals(second);
        assert SimulationOptions.read(second.toElement().setAttribute("comparisons", "false")).equals(second);
        assert first.iterations() == 5_000 && second.iterations() == 1_000;
        Path snapshot = second.snapshot("Guardian & Frost");
        try {
            Properties data = new Properties();
            try (var in = Files.newInputStream(snapshot)) { data.loadFromXML(in); }
            assert data.getProperty("threads").equals("3");
            assert data.getProperty("target_chart").equals("true");
            assert data.getProperty("report_viewer").equals("browser");
            assert data.getProperty("matrix").equals("M+=mplus_char:alt");
            assert data.getProperty("name").equals("Guardian & Frost");
        } finally { Files.deleteIfExists(snapshot); }
        System.out.println("Independent native configurations, auto threads and CLI snapshot passed");
    }
}
