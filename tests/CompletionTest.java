package lab.simc;

public final class CompletionTest {
    public static void main(String[] args) {
        assert "druid:guardian".equals(EngineWords.profile("druid=Demo\nspec=guardian\n"));
        var words = new AplWords();
        words.profile("druid", "guardian");
        var options = words.suggest("actions+=/mang");
        assert options.prefix().equals("mang") && options.values().contains("mangle");
        assert words.suggest("# actions+=/mang") == null;
        words.add("actions.burst+=/mangle", true);
        assert words.suggest("actions+=/call_action_list,name=bu").values().contains("burst");
        var issues = AplCheck.check("actions+=/mangle,if=(rage>30&rage>30)", "", "", words);
        assert issues.stream().anyMatch(issue -> "rage>30".equals(issue.fix())) : issues;
    }
}
