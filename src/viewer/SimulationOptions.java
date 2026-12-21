package lab.simc;

import java.io.IOException;
import java.nio.file.*;
import java.util.*;
import lab.simc.ExperimentLibrary.Trial;
import org.jdom.Element;

record SimulationOptions(int iterations, int threads, String viewer,
                         String details, String apl, String variants, List<Trial> trials,
                         String engineId, String gameData, int cpuPercent, boolean targetChart) {
    SimulationOptions(int iterations,int threads,String viewer,String details,String apl,String variants,List<Trial> trials,String engineId,String gameData){
        this(iterations,threads,viewer,details,apl,variants,trials,engineId,gameData,100,true);
    }
    SimulationOptions(int iterations,int threads,String viewer,String details,String apl,String variants,List<Trial> trials) {
        this(iterations,threads,viewer,details,apl,variants,trials,"","inherit");
    }
    static final String DETAILS = "Suite/details.simc";
    static final String APL = "Suite/apl.simc";
    static final String VARIANTS = "Suite/comparisons.simc";
    static final int DEFAULT_ITERATIONS = 5_000;

    SimulationOptions {
        trials = List.copyOf(trials);
        if(cpuPercent<1||cpuPercent>100)throw new IllegalArgumentException("Invalid CPU budget");
        if (!Set.of("inherit","live","ptr").contains(gameData)) throw new IllegalArgumentException("Invalid game data selection");
    }

    static SimulationOptions defaults(List<Trial> trials) {
        return new SimulationOptions(DEFAULT_ITERATIONS, 0, "idea", DETAILS, APL, VARIANTS, trials);
    }

    String threadText() { return threads == 0 ? "auto" : Integer.toString(threads); }

    static SimulationOptions read(Element element) {
        var defaults = defaults(List.of());
        int iterations = integer(element.getAttributeValue("iterations"), DEFAULT_ITERATIONS, 1, Integer.MAX_VALUE);
        int threads = integer(element.getAttributeValue("threads"), 0, 0, 1024);
        var trials = element.getChildren("trial").stream().map(child -> Trial.parse(child.getText())).toList();
        return new SimulationOptions(iterations, threads, element.getAttributeValue("viewer", defaults.viewer),
            element.getAttributeValue("details", DETAILS),
            element.getAttributeValue("apl", APL), element.getAttributeValue("variants", VARIANTS), trials,
            element.getAttributeValue("engineId",""),element.getAttributeValue("gameData","inherit"),integer(element.getAttributeValue("cpuPercent"),100,1,100),
            !"false".equalsIgnoreCase(element.getAttributeValue("targetChart")));
    }

    private static int integer(String value, int fallback, int min, int max) {
        try {
            int n = Integer.parseInt(value);
            return n >= min && n <= max ? n : fallback;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    Element toElement() {
        var element = new Element("simulation").setAttribute("iterations", Integer.toString(iterations))
            .setAttribute("threads", threadText()).setAttribute("viewer", viewer)
            .setAttribute("details", details).setAttribute("apl", apl).setAttribute("variants", variants);
        if(!targetChart)element.setAttribute("targetChart","false");
        if(cpuPercent!=100)element.setAttribute("cpuPercent",Integer.toString(cpuPercent));
        if (!engineId.isEmpty()) element.setAttribute("engineId",engineId);
        if (!gameData.equals("inherit")) element.setAttribute("gameData",gameData);
        trials.forEach(trial -> element.addContent(new Element("trial").setText(trial.key())));
        return element;
    }

    Path snapshot(String name) throws IOException {
        return snapshot(name,"");
    }
    Path snapshot(String name,String engineName) throws IOException {
        var properties = new Properties();
        properties.setProperty("game_data",gameData);
        properties.setProperty("cpu_percent",Integer.toString(cpuPercent));
        if (!engineId.isEmpty()) properties.setProperty("engine_id",engineId);
        if (!engineName.isBlank()) properties.setProperty("engine_name",engineName);
        properties.setProperty("name", name);
        properties.setProperty("iterations", Integer.toString(iterations));
        properties.setProperty("threads", threadText());
        properties.setProperty("report_viewer", viewer);
        properties.setProperty("target_chart", Boolean.toString(targetChart));
        properties.setProperty("details", details);
        properties.setProperty("apl", apl);
        properties.setProperty("comparison_file", variants);
        properties.setProperty("matrix", String.join(",", trials.stream().map(Trial::key).toList()));
        Path path = Files.createTempFile("simc-configuration-", ".xml");
        try {
            try (var out = Files.newOutputStream(path)) { properties.storeToXML(out, null); }
            return path;
        } catch (IOException ex) {
            Files.deleteIfExists(path);
            throw ex;
        }
    }
}
