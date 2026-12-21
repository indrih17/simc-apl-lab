package lab.simc;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

final class AplCheck {
    private final List<Issue> issues = new ArrayList<>();
    private final Set vars = new HashSet();
    private final Set lists = new HashSet();
    private final Set used = new HashSet();
    private final AplWords words;
    private final Map<String, Set<String>> dictionaries = new HashMap<>();
    private static final Pattern HEAD = Pattern.compile("(?m)^[ \\t]*actions(?:\\.(\\w+))?\\s*\\+?=\\s*/?(\\w*)");
    private static final Pattern SECOND = Pattern.compile("actions(?:\\.\\w+)?\\+=/");
    private static final Pattern REF = Pattern.compile("\\b(buff|debuff|dot|cooldown|talent)\\.(\\w+)\\.(\\w+)\\b(?!\\.)");
    private static final Pattern VARIABLE = Pattern.compile("\\bvariable\\.(\\w+)");
    private static final Pattern NAME = Pattern.compile(",\\s*name\\s*=\\s*(\\w+)");
    private static final Pattern EXPR = Pattern.compile(",\\s*(if|target_if|interrupt_if|cancel_if|early_chain_if|value|value_else|condition)\\s*=\\s*");
    private static final Pattern LINE = Pattern.compile("(?m)^[ \\t]*actions[^#\\r\\n]*");
    private static final Pattern DUP = Pattern.compile("(?<![\\w.])([a-zA-Z_]\\w*(?:\\.\\w+)*(?:[!<>=]+[\\d.]+)?)([&|])\\1(?=$|[&|)])");
    private static final Pattern BAD = Pattern.compile("[&|!<>=+*/%^-]$|[&|](?=[)])|\\(\\)|[+=><*/%](?=\\))|\\.{2,}|\\.$");
    private static final Set SPECIAL = Set.of("auto_attack", "use_item", "use_items", "potion", "pool_resource", "snapshot_stats", "wait", "cancel_buff", "call_action_list", "run_action_list", "variable", "cycling_variable");

    private Set dictionary(String category) {
        return (Set)this.dictionaries.computeIfAbsent(category, (var1x) -> var1x.equals("action") ? this.words.known("classAction", "action") : this.words.known(var1x));
    }

    private AplCheck(AplWords words) {
        this.words = words;
    }

    private void index(String text, boolean definitions) {
        Matcher lines = LINE.matcher(text);

        while(lines.find()) {
            String line = lines.group();
            Matcher header = HEAD.matcher(line);
            if (header.find()) {
                if (definitions) {
                    if (header.group(1) != null) {
                        this.lists.add(header.group(1));
                    }

                    Matcher name = NAME.matcher(line);
                    if (isVar(header.group(2)) && name.find()) {
                        this.vars.add(name.group(1));
                    }
                }

                Matcher reference = VARIABLE.matcher(line);

                while(reference.find()) {
                    this.used.add(reference.group(1));
                }
            }
        }

    }

    static List<Issue> check(String text, String base, String consumers, AplWords words) {
        AplCheck checker = new AplCheck(words);
        checker.index(base, true);
        checker.index(consumers, false);
        checker.index(text, true);
        Matcher lines = LINE.matcher(text);

        while(lines.find()) {
            checker.line(lines.start(), lines.group().stripTrailing());
        }

        return checker.issues;
    }

    private static boolean isVar(String action) {
        return action.equals("variable") || action.equals("cycling_variable");
    }

    static boolean near(String left, String right) {
        if (!left.equals(right) && Math.abs(left.length() - right.length()) <= 1) {
            if (left.length() > right.length()) {
                return near(right, left);
            } else {
                int var2;
                for(var2 = 0; var2 < left.length() && left.charAt(var2) == right.charAt(var2); ++var2) {
                }

                if (left.length() < right.length()) {
                    return left.regionMatches(var2, right, var2 + 1, left.length() - var2);
                } else if (left.regionMatches(var2 + 1, right, var2 + 1, left.length() - var2 - 1)) {
                    return true;
                } else {
                    return var2 + 1 < left.length() && left.charAt(var2) == right.charAt(var2 + 1) && left.charAt(var2 + 1) == right.charAt(var2) && left.regionMatches(var2 + 2, right, var2 + 2, left.length() - var2 - 2);
                }
            }
        } else {
            return false;
        }
    }

    private static String correction(String word, Collection<String> candidates) {
        if (!candidates.contains(word) && word.length() >= 2) {
            String var2 = null;

            for(String var4 : candidates) {
                if (near(word, var4)) {
                    if (var2 != null) {
                        return null;
                    }

                    var2 = var4;
                }
            }

            return var2;
        } else {
            return null;
        }
    }

    private void mark(int offset, String text, boolean error, String message, String fix) {
        this.issues.add(new Issue(offset, offset + text.length(), error, message, fix));
    }

    private void typo(int offset, String word, String category, Set candidates) {
        if (word.length() >= 4 && !candidates.contains(word)) {
            String var5 = correction(word, candidates);
            if (var5 != null) {
                this.mark(offset, word, false, "Possible typo in " + category + ". Did you mean " + var5 + "?", var5);
            }

        }
    }

    private void line(int offset, String text) {
        Matcher header = HEAD.matcher(text);
        if (header.find() && !text.contains("$(") && !text.contains("\"")) {
            Matcher var4 = SECOND.matcher(text);
            if (var4.find(header.end())) {
                this.mark(offset + var4.start(), var4.group(), true, "Two APL lines joined together", "\n" + var4.group());
            } else {
                String action = header.group(2);
                if (action.isEmpty()) {
                    if (text.endsWith("/")) {
                        this.mark(offset + text.length() - 1, "/", true, "Expected an action after /", (String)null);
                    }

                } else {
                    if (!SPECIAL.contains(action)) {
                        this.typo(offset + header.start(2), action, "action", this.dictionary("action"));
                    }

                    Matcher name = NAME.matcher(text);
                    if (name.find()) {
                        String identifier = name.group(1);
                        if (isVar(action) && !this.used.contains(identifier) && !text.contains("op=report") && !text.contains("op=print")) {
                            this.mark(offset + name.start(1), identifier, false, "Variable is never read in this APL", (String)null);
                        }

                        if ((action.equals("call_action_list") || action.equals("run_action_list")) && !this.lists.contains(identifier) && !identifier.equals("default")) {
                            this.mark(offset + name.start(1), identifier, false, "No action list named " + identifier + " in this APL", correction(identifier, this.lists));
                        }
                    }

                    Matcher expressions = EXPR.matcher(text);

                    while(expressions.find()) {
                        int var8 = expressions.end();
                        int var9 = 0;

                        int var10;
                        for(var10 = var8; var10 < text.length(); ++var10) {
                            char var11 = text.charAt(var10);
                            if (var11 == '(') {
                                ++var9;
                            }

                            if (var11 == ')') {
                                --var9;
                            }

                            if (var11 == ',' && var9 <= 0) {
                                break;
                            }
                        }

                        String var13 = text.substring(var8, var10).stripTrailing();
                        if (var13.isEmpty()) {
                            this.mark(offset + expressions.start(1), text.substring(expressions.start(1), var8), true, "Expected an expression after " + expressions.group(1) + "=", (String)null);
                        } else {
                            this.expression(offset + var8, var13);
                        }
                    }

                }
            }
        }
    }

    private void expression(int offset, String text) {
        ArrayDeque var3 = new ArrayDeque();

        for(int var4 = 0; var4 < text.length(); ++var4) {
            char var5 = text.charAt(var4);
            if (var5 == '(') {
                var3.push(var4);
            }

            if (var5 == ')') {
                if (var3.isEmpty()) {
                    this.mark(offset + var4, ")", true, "Unexpected closing parenthesis", "");
                } else {
                    var3.pop();
                }
            }
        }

        if (!var3.isEmpty()) {
            this.mark(offset, text, true, "Missing closing parenthesis", text + ")".repeat(var3.size()));
        } else {
            if (text.startsWith("&") || text.startsWith("|") || text.startsWith(">") || text.startsWith("<") || text.startsWith("=")) {
                this.mark(offset, text.substring(0, 1), true, "Expected a left operand", (String)null);
            }

            Matcher var13 = BAD.matcher(text);

            while(var13.find()) {
                this.mark(offset + var13.start(), var13.group(), true, "Incomplete expression or unexpected operator", (String)null);
            }

            Matcher var14 = VARIABLE.matcher(text);

            while(var14.find()) {
                if (!this.vars.contains(var14.group(1))) {
                    this.mark(offset + var14.start(1), var14.group(1), false, "Variable not defined in this APL", correction(var14.group(1), this.vars));
                }
            }

            String var7;
            String var8;
            for(Matcher var6 = REF.matcher(text); var6.find(); this.typo(offset + var6.start(2), var8, var7, this.dictionary(var7))) {
                var7 = var6.group(1);
                var8 = var6.group(2);
                String var9 = var6.group(3);
                HashSet var10 = new HashSet(List.of(((String)AplWords.PROPS.get(var7)).split(" ")));
                if (!var10.contains(var9)) {
                    String var11 = correction(var9, var10);
                    boolean var12 = AplWords.PROPS.values().stream().anyMatch((var1x) -> (" " + var1x + " ").contains(" " + var9 + " "));
                    if (var11 != null || var12) {
                        this.mark(offset + var6.start(3), var9, true, "Unknown " + var7 + " property " + var9, var11);
                    }
                }
            }

            Matcher var15 = DUP.matcher(text);

            while(var15.find()) {
                int var16 = var15.start();
                int var17 = var15.end();
                if ((var16 == 0 || text.charAt(var16 - 1) == '(' || text.charAt(var16 - 1) == var15.group(2).charAt(0)) && (var17 == text.length() || text.charAt(var17) == ')' || text.charAt(var17) == var15.group(2).charAt(0))) {
                    this.mark(offset + var16, var15.group(), false, "Repeated condition", var15.group(1));
                }
            }

        }
    }

    static record Issue(int start, int end, boolean error, String message, String fix) {
    }
}
