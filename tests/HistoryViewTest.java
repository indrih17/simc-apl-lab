package lab.simc;

import java.nio.file.*;

public final class HistoryViewTest {
    public static void main(String[] args) throws Exception {
        String old = """
            <title>APL Lab &#183; Raid</title><script id="data" type="application/json">{"id":"20261222-015001-396-sim",
            "name":"Test","iterations":100,"metrics":["dps"],"scenarios":[
            {"id":"a","scenario":"raid.1T","actors":[{"name":"Main","values":{"dps":{"mean":100}}}]},
            {"id":"b","scenario":"raid.2T","actors":[{"name":"Main","values":{"dps":{"mean":200}}}]}]}</script>
            """;
        String html = HistoryView.render(old);
        assert html.contains("data-gain") && html.contains("data-all disabled");
        assert html.contains("<title>APL Lab &#183; Raid</title>");
        assert html.contains(old.substring(old.indexOf("<script"),old.indexOf("</script>")));
        assert !html.contains("@@DATA@@");
        String disabled = old.replace("\"iterations\"", "\"targetChart\":false,\"iterations\"");
        assert HistoryView.render(disabled).equals(disabled);
        assert HistoryView.render("other").equals("other");
        String bad = old.replace("\"actors\"", "\"missing\"");
        assert HistoryView.render(bad).equals(bad);
        Path dir = Files.createTempDirectory(Path.of(args[0]),"report & links ");
        Path index = Files.writeString(dir.resolve("index.html"),old);
        Path view = HistoryView.browserCopy(index,html);
        assert Files.readString(view).contains("<base href=\"" + dir.toUri().toASCIIString().replace("&","&amp;") + "\">");
        assert Files.readString(index).equals(old);
        Files.delete(index);
        Files.delete(dir);
        System.out.println("History template, disabled charts, fallback and browser links passed");
    }
}
