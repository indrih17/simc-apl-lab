package lab.simc;

import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

final class HistoryView {
    private static final String DATA = "<script id=\"data\" type=\"application/json\">";
    private static final String TEMPLATE = template();

    private static String template() {
        try (var stream = HistoryView.class.getResourceAsStream("/lab/assets/report.html")) {
            return stream == null ? null : new String(stream.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            return null;
        }
    }

    static String render(String saved) {
        if (TEMPLATE == null) return saved;
        int marker = saved.indexOf(DATA);
        if (marker < 0) return saved;
        int start = marker + DATA.length(), end = saved.indexOf("</script>", start);
        if (end < 0) return saved;
        String json = saved.substring(start,end);
        try {
            var report = JsonParser.parseString(json).getAsJsonObject();
            if (report.has("targetChart") && !report.get("targetChart").getAsBoolean()) return saved;
            if (!report.get("id").getAsString().matches(ReportStore.RUN)
                    || !report.get("name").isJsonPrimitive() || !report.get("metrics").isJsonArray()) return saved;
            var scenarios = report.getAsJsonArray("scenarios");
            if (scenarios.size() == 0) return saved;
            // Target counts and charts shipped together. Preserve manually exported
            // table-only copies from before the explicit targetChart flag.
            if (!report.has("targetChart") && scenarios.get(0).getAsJsonObject().has("targets")
                    && !saved.contains("function sweeps(")) return saved;
            for (var item : scenarios) {
                var scenario = item.getAsJsonObject();
                var actors = scenario.getAsJsonArray("actors");
                if (!scenario.has("id") || actors.size() == 0) return saved;
                for (var actor : actors)
                    if (!actor.getAsJsonObject().get("values").isJsonObject()) return saved;
            }
            int titleStart = saved.indexOf("<title>"), titleEnd = saved.indexOf("</title>");
            String title = titleStart >= 0 && titleEnd >= titleStart + 7
                    ? saved.substring(titleStart + 7, titleEnd).replace("<", "&lt;")
                    : "APL Lab " + report.get("id").getAsString();
            return TEMPLATE.replace("@@TITLE@@", title.replace("@", "&#64;")).replace("@@DATA@@", json.replace("<","\\u003c"));
        } catch (RuntimeException incompatible) {
            return saved;
        }
    }

    static Path browserCopy(Path index, String html) throws IOException {
        String base = index.getParent().toUri().toASCIIString().replace("&", "&amp;");
        Path copy = Files.createTempFile("apl-lab-", ".html");
        copy.toFile().deleteOnExit();
        return Files.writeString(copy, html.replace("<title>", "<base href=\"" + base + "\"><title>"));
    }
}
