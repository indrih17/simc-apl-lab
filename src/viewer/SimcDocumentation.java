package lab.simc;

import com.intellij.model.Pointer;
import com.intellij.openapi.project.DumbAware;
import com.intellij.platform.backend.documentation.*;
import com.intellij.platform.backend.presentation.TargetPresentation;
import com.intellij.psi.PsiFile;
import java.awt.image.BufferedImage;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import javax.imageio.ImageIO;
import javax.swing.ImageIcon;
import static lab.simc.Simc.Kind.*;

public final class SimcDocumentation implements DocumentationTargetProvider, DumbAware {
    @Override public List<Doc> documentationTargets(PsiFile file, int offset) {
        if (file.getFileType() != Simc.Type.INSTANCE) return List.of();
        var document = file.getViewProvider().getDocument();
        if (document == null || offset < 0 || offset >= document.getTextLength()) return List.of();
        int line = document.getLineNumber(offset), start = document.getLineStartOffset(line);
        var text = document.getImmutableCharSequence().subSequence(start, document.getLineEndOffset(line));
        var use=WowSettings.allows(WowData.Group.GEAR)?UseItem.parse(text):null;
        var ctx=WowSettings.allows(WowData.Group.SPELLS)||use!=null?SpellCatalog.forEditor(file,document,offset):
            new SpellCatalog.Context("","",false);
        var actors=use==null?List.<Trinkets.Actor>of():Trinkets.actors(file,document,offset,ctx);
        Doc doc=lookup(text,offset-start,ctx,actors);
        return doc == null ? List.of() : List.of(new Doc(doc.title(),doc.body(),doc.id(),doc.iconKey(),doc.ptr(),file.getProject()));
    }

    private static final String WIKI = "https://github.com/simulationcraft/simc/wiki/";
    private static final String EXPRESSIONS = "Action-List-Conditional-Expressions";
    private static final Map<String,BufferedImage> ICONS = new ConcurrentHashMap<>();
    static void reset(){ICONS.clear();TalentCatalog.reset();TreeView.reset();}
    private static byte[] imageBytes(String key,boolean ptr){
        if(key.startsWith("item:"))return WowData.data(WowData.Group.GEAR,ptr).get(key.substring(5)+".jpg");
        if(key.startsWith("racial:"))return WowData.data(WowData.Group.RACIALS,ptr).get(key.substring(7)+".jpg");
        return SpellCatalog.data(ptr).get(key+".jpg");
    }
    static BufferedImage icon(String id,boolean ptr){
        return ICONS.computeIfAbsent(ptr+":"+id,key->{
            byte[] jpg=imageBytes(id,ptr);
            if(jpg==null)return null;
            try{return ImageIO.read(new ByteArrayInputStream(jpg));}
            catch(IOException e){return null;}
        });
    }

    private static String reference(String path) {
        String option=OptionHelp.reference(path);
        if(option!=null)return option;
        String root = path.split("\\.")[0];
        if (path.contains("cooldown.")) return EXPRESSIONS + "#cooldowns";
        return switch (root) {
            case "actions", "if" -> "ActionLists#actions-modifiers";
            case "call_action_list", "run_action_list" -> "ActionLists#" + root;
            case "target_if", "cycle_targets", "min", "max" -> "ActionLists#selecting-the-target";
            case "line_cd" -> "ActionLists#time-based-usages";
            case "use_off_gcd" -> "ActionLists#non-standard-timing";
            case "variable", "value" -> "ActionLists#apl-variables";
            case "potion", "use_item", "use_items" -> "ActionLists#consumables";
            case "dot", "active_dot", "refreshable", "ticking", "tick_time", "ticks_remain" -> EXPRESSIONS + "#dots";
            case "buff", "debuff" -> EXPRESSIONS + "#buffs-and-debuffs";
            case "cooldown" -> EXPRESSIONS + "#cooldowns";
            case "action", "prev_gcd", "spell_targets" -> EXPRESSIONS + "#actions";
            case "target" -> EXPRESSIONS + "#targets-properties";
            case "trinket" -> EXPRESSIONS + "#trinket-procs";
            case "raid_event" -> EXPRESSIONS + "#raid-events";
            case "set_bonus" -> EXPRESSIONS + "#set-bonuses";
            case "health", "energy", "rage", "combo_points" -> EXPRESSIONS + "#resource-expressions";
            case "talent" -> EXPRESSIONS + "#character-properties";
            default -> EXPRESSIONS;
        };
    }

    record Doc(String title, String body, String id, String iconKey, boolean ptr,
               com.intellij.openapi.project.Project project) implements DocumentationTarget {

        Doc(String title,String body,String id,String iconKey,boolean ptr){this(title,body,id,iconKey,ptr,null);}
        Doc(String title, String body) { this(title, body, "", "", false); }
        public Pointer<Doc> createPointer() { return Pointer.hardPointer(this); }
        public TargetPresentation computePresentation() {
            var builder = TargetPresentation.builder(title);
            if(OptionHelp.labTitle(title))builder.icon(LabIcons.LOGO);
            if (!iconKey.isEmpty() && icon(iconKey,ptr) != null) builder.icon(new ImageIcon(icon(iconKey,ptr)));
            return builder.presentation();
        }
        String html() {
            if(OptionHelp.labTitle(title))return "<div class='definition'><code><b>"+title+
                "</b></code></div><div class='content'>"+body+"</div>";
            byte[] jpg=iconKey.isEmpty()?null:imageBytes(iconKey,ptr);
            String image = jpg==null || icon(iconKey,ptr)==null ? ""
                : "<img src='data:image/jpeg;base64,"+Base64.getEncoder().encodeToString(jpg)
                    +"' width='28' height='28' valign='middle'>&nbsp;";
            boolean gear=iconKey.startsWith("item:");
            String base = "https://www.wowhead.com/" + (ptr ? "ptr-2/" : "") + (gear?"item=":"spell=");
            String wowhead = id.isEmpty() ? "" : "<a href='" + base + id
                + "'>Wowhead #" + id + "</a>&nbsp; &middot; &nbsp;";
            if (id.equals("50334") && title.contains(".bs_inc"))
                wowhead = "<a href='" + base + "50334'>Berserk</a> / "
                    + "<a href='" + base + "102558'>Incarnation</a> &middot; ";
            String link = gear?"<a href='"+WIKI+reference("use_item")+"'>SimC documentation</a>":
                EffectEditor.spellSource(this) != null
                ? "<a href='simc-spell:" + id + "'>SimC SpellData</a>"
                : "<a href='" + WIKI + (title.endsWith("talents") ? "Characters#talents" : !id.isEmpty() && !title.contains(".") && !title.equals("refreshable") ? "ActionLists#spells" : reference(title)) + "'>SimC documentation</a>";
            return "<div class='definition'>" + image + "<code><b>" + title + "</b></code></div>"
                + "<div class='content'>" + body + "<p>" + wowhead
                + link + "</p></div>";
        }
        public DocumentationResult computeDocumentation() {
            return DocumentationResult.documentation(html());
        }
    }

    static String druidId(String spec, String domain, String token) {
        if (spec.equals("feral")) {
            return switch (token) {
                case "thrash" -> domain.equals("dot") ? "405233" : "106830";
                case "ravage" -> domain.equals("talent") ? "441583" : domain.equals("buff") ? "441585" : "441591";
                case "berserk", "bs_inc" -> domain.equals("talent") ? "343223" : "106951";
                case "moonfire" -> "155625";
                default -> "";
            };
        }
        if (!spec.isEmpty() && !spec.equals("guardian")) return "";
        if (token.equals("bs_inc")) return "50334";
        // Resolve ambiguous forms and same-name auras only within the downloaded candidates.
        return switch(token){
            case "thrash" -> domain.equals("dot")?"192090":"77758";
            case "moonfire" -> domain.equals("dot")?"164812":"8921";
            case "ravage" -> domain.equals("talent")?"441583":domain.equals("buff")?"441602":"441605";
            case "galactic_guardian" -> domain.equals("buff")?"213708":"203964";
            case "rake" -> domain.equals("dot")?"155722":"1822";
            case "swipe_bear" -> "213771";
            case "berserk" -> "50334";
            default -> "";
        };
    }

    static String escape(String text) {
        return text.replace("&","&amp;").replace("<","&lt;").replace(">","&gt;");
    }

    private static Doc documented(String path, String body, String action, SpellCatalog.Context context, boolean describe) {
        String[] parts = path.split("\\.");
        String domain = parts[0], spell = domain;
        if (parts.length > 1 && SPELL_DOMAINS.contains(domain)) spell = parts[1];
        else if (Set.of("refreshable", "ticking", "tick_time", "ticks_remain").contains(domain)) {
            domain = "dot";
            spell = action;
        } else if (!describe) return new Doc(path,body);
        if(!WowSettings.allows(WowData.Group.SPELLS))return describe?null:new Doc(path,body);
        var racial=Racials.BY_NAME.get(spell);
        if(racial!=null&&describe&&!domain.equals("talent")){
            var item=racial.item(context);
            String summary=TERMS.getOrDefault(spell,racial.race()+" racial ability.");
            if(item==null)return new Doc(path,escape(summary));
            String detail=item.effect().isBlank()?summary:item.effect();
            return new Doc(path,"<b>"+escape(item.name())+"</b> &middot; "+escape(racial.race())+
                "<p>"+escape(detail)+"</p>",item.id(),"racial:"+item.image(),context.ptr());
        }
        var match = SpellCatalog.find(context,domain,spell);
        if (match == null) return body==null || body.isEmpty() ? null : new Doc(path,body);
        String spec = context.spec().isEmpty() ? match.specs() : context.spec();
        String label = match.cls() + (spec.equals("*") ? "" : " / " + spec.replace('_',' '));
        String header = "<b>" + escape(match.name()) + "</b> (#"+match.id()+") &middot; " + escape(label) + " &middot; " + context.label();
        if (describe) {
            String description = match.description();
            if(domain.equals("talent")){
                var catalog=TalentCatalog.get(context.ptr());
                if(catalog!=null)description=catalog.forSpec(description,context);
            }
            body = header + (description.isEmpty() ? "" : "<p>"+escape(description)+"</p>");
            if (!match.stats().isEmpty()) body += "<p><small>"+escape(match.stats())+"</small></p>";
        } else body += "<p>" + header + "</p>";
        return new Doc(path,body+EffectEditor.links(match.id(),context.ptr()),match.id(),match.icon(),context.ptr());
    }

    // Wowhead expands conditional text for its default core rune and leaves item scaling as a formula.
    // Neither choice nor item level is known from a single rune entry.
    static String runeText(String value){
        return value.replaceAll("(?i)Core Rune \\((?:Void\\s*-\\s*Touched Orbs|Unleashed Fire)\\)","Core Rune")
            .replaceAll("\\[[0-9 .()+*/-]+\\]\\s*", "")
            .replaceFirst("^Core Rune Your ", "Your ");
    }

    static String talentDescription(TalentCatalog.Trait trait,SpellCatalog.Context context){
        String desc=WowData.text(SpellCatalog.data(context.ptr()),trait.spell()+".talent");
        if(desc.isBlank()){
            var spell=SpellCatalog.find(context,"talent",WowFetch.token(trait.name()));
            if(spell!=null&&spell.id().equals(trait.spell()))desc=spell.description();
        }
        var catalog=TalentCatalog.get(context.ptr());
        return catalog==null?desc:catalog.forSpec(desc,context);
    }

    private static Doc talents(java.util.regex.Matcher m,int offset,SpellCatalog.Context context){
        if(!WowSettings.allows(WowData.Group.SPELLS)||offset<m.start(1)||offset>=m.end(2))return null;
        String key=TalentCatalog.key(m), value=TalentCatalog.value(m);
        if(offset>=m.end(1)&&offset<m.start(2))return null;
        if(offset>=m.start(2)+value.length())return null;
        boolean omnium=key.equals("omnium_talents");
        var catalog=TalentCatalog.get(context.ptr());
        if(catalog==null)return new Doc(key,"Download spell and talent data for "+(context.ptr()?"PTR":"Live")
            +" using the gutter button or the WoW Data settings.");
        var data=SpellCatalog.data(context.ptr());
        try{
            String title=escape(context.label());
            List<TalentCatalog.Pick> picks;
            if(key.equals("talents")){
                var build=catalog.decode(value,context);
                title="<b>"+escape(build.profile().replace('_',' '))+"</b>"
                    +(build.hero().isEmpty()?"":" &middot; "+escape(build.hero()))+" &middot; "+title;
                picks=build.picks();
            }else if(offset>=m.start(2)){
                int at=offset-m.start(2);
                if(value.charAt(at)=='/'||Character.isWhitespace(value.charAt(at)))return null;
                int end=value.indexOf('/',at);
                String part=value.substring(value.lastIndexOf('/',at)+1,end<0?value.length():end).strip();
                if(part.equalsIgnoreCase("all")||part.equalsIgnoreCase("default"))
                    return new Doc(key,part.equalsIgnoreCase("all")?"Enable all talents in this tree.":"Use SimC's default talents for this tree.");
                var selected=catalog.picks(key,part,context);
                if(selected.isEmpty())return new Doc(key,"No matching "+(omnium?"Omnium rune":"talent")+" in "+title+".");
                var pick=selected.get(0);
                var t=pick.trait();
                String desc=omnium?runeText(WowData.text(data,t.spell()+".talent")):talentDescription(t,context);
                String rank=omnium?"SimC ignores the rank suffix for Omnium.":pick.rank()==0?"Disabled":"Rank "+pick.rank()+" / "+t.max();
                String body="<b>"+escape(t.name())+"</b> &middot; "+title
                    +"<p>Entry "+t.entry()+" &middot; "+rank+"</p>"
                    +(desc.isBlank()?"":"<p>"+escape(desc)+"</p>");
                if(omnium)body+="<p>"+TreeView.preview(catalog,key,value,context,data)+"</p>";
                return new Doc(key,body,t.spell(),WowData.text(data,t.spell()+".icon"),context.ptr());
            }else picks=catalog.picks(key,value,context);
            if((omnium||key.equals("talents"))&&!picks.isEmpty()){
                String preview=TreeView.preview(catalog,key,value,context,data);
                if(!preview.isEmpty())return new Doc(key,title+"<p>"+preview+"</p><small>Click the tree icon in the gutter to inspect nodes.</small>","","",context.ptr());
            }
            var body=new StringBuilder(title);

            String[] labels={"","Class","Specialization","Hero","","","Omnium"};
            for(int tree:new int[]{1,2,3,6}){
                var group=picks.stream().filter(p->p.trait().tree()==tree).toList();
                if(group.isEmpty())continue;
                body.append("<p><b>").append(labels[tree]).append(" (").append(group.size()).append(")</b><br>");
                var links=new StringJoiner(" &middot; ");
                for(var pick:group){
                    var t=pick.trait();
                    String rank=tree==6||t.max()==1&&pick.rank()==1?"":" "+pick.rank()+"/"+t.max();
                    links.add("<a href='https://www.wowhead.com/"+(context.ptr()?"ptr-2/":"")
                        +"spell="+t.spell()+"'>"+escape(t.name())+rank+"</a>");
                }
                body.append(links).append("</p>");
            }
            if(picks.isEmpty())body.append("<p>No talents selected.</p>");
            return new Doc(key,body.toString(),"","",context.ptr());
        }catch(NumberFormatException e){return new Doc(key,"Expected a numeric rank after the colon.");}
        catch(IllegalArgumentException e){return new Doc(key,escape(e.getMessage()));}
    }

    static Doc lookup(CharSequence line, int offset) {
        return lookup(line,offset,new SpellCatalog.Context("","",false));
    }
    static Doc lookup(CharSequence line, int offset, SpellCatalog.Context context) {
        return lookup(line,offset,context,List.of());
    }
    static Doc lookup(CharSequence line,int offset,SpellCatalog.Context context,List<Trinkets.Actor> actors){
        if(WowSettings.allows(WowData.Group.GEAR)){
            var use=UseItem.parse(line);
            if(use!=null&&offset>=use.start()&&offset<use.end()){
                var item=UseItem.find(use.token(),context.ptr());
                if(item!=null){
                    item=Trinkets.view(item,actors).item();
                    String effect=item.effect().isBlank()?"Refresh equipment to load the on-use effect.":"Use: "+escape(item.effect()).replace("\n","<br>");
                    return new Doc(escape(item.name()),effect,item.id(),"item:"+item.image(),context.ptr());
                }
                return new Doc(use.token(),"Equipped item selected for its on-use effect. Download equipment data to inspect it.");
            }
        }
        var override=EffectEditor.OPTION.matcher(line);
        if(override.find()){
            if(offset>=override.start(1)&&offset<override.end(1))
                return ClassDump.help(OptionHelp.lookup(line,override.start(1)),context);
            if(WowSettings.allows(WowData.Group.SPELLS))return EffectEditor.hover(line,offset,context);
        }
        var match=TalentCatalog.LINE.matcher(line);
        if(match.find())return talents(match,offset,context);
        Doc option=OptionHelp.lookup(line,offset);
        if(option!=null)return ClassDump.help(option,context);
        var scan = new Simc.Scan();
        String action = "", parameter = "";
        for (scan.start(line); scan.getTokenType() != null; scan.advance()) {
            var kind = scan.getTokenType();
            int start = scan.getTokenStart(), end = scan.getTokenEnd();
            if (start > offset) return null;
            if (kind == SPELL.token) action = scan.getTokenText().toLowerCase(Locale.ROOT);
            if (kind == KEY.token) parameter = scan.getTokenText().toLowerCase(Locale.ROOT);
            if (offset >= end) continue;
            if (kind == COMMENT.token || kind == QUOTED.token) return null;
            String word = scan.getTokenText().toLowerCase(Locale.ROOT);
            if (!identifier(word)) return null;
            if ((kind == VALUE.token || kind == NAME.token) && (parameter.equals("name") || parameter.equals("slots"))) {
                String help=switch(action){
                    case "call_action_list","run_action_list" -> "Name of the action list checked by this entry.";
                    case "use_item" -> "Equipped item selected for its on-use effect.";
                    case "use_items" -> "Equipment slot checked for an available on-use effect.";
                    case "variable" -> "APL variable name. Read its value with <code>variable."+word+"</code>.";
                    default -> null;
                };
                if(help!=null)return new Doc(word,help);
                return null;
            }
            if(kind==STRING.token || kind==LIST.token)return null;
            int left = start, right = end;
            while (left > 0 && part(line.charAt(left-1))) left--;
            while (right < line.length() && part(line.charAt(right))) right++;
            String path = line.subSequence(left, right).toString().toLowerCase(Locale.ROOT);
            String prefix = path.substring(0, start-left);
            String domain = prefix.isEmpty() ? "" : prefix.substring(0, prefix.length()-1);
            domain = domain.substring(domain.lastIndexOf('.')+1);
            if (kind == SPELL.token || SPELL_DOMAINS.contains(domain)) {
                Doc spellDoc = documented(path,domain.isEmpty() ? "" : TERMS.get(domain),action,context,true);
                if (spellDoc != null) return spellDoc;
            }
            if (domain.equals("variable")) return new Doc(path, "Current value of the APL variable <code>" + word + "</code>.");
            if (kind == NAME.token && prefix.isEmpty())return null;
            boolean cd = prefix.contains("cooldown.");
            String body = switch (word) {
                case "refreshable" -> {
                    String effect = prefix.isEmpty() ? action : domain;
                    String label = identifier(effect) ? "<code>" + effect + "</code>" : "the current action";
                    yield "Can you refresh the periodic effect of " + label + " on this target?"
                        + "<p>Returns 1 if the effect is missing. For Pandemic, it also returns 1 when the remaining time is at most 30% of the new application’s duration. For a 15-second DoT, that means 4.5 seconds or less.</p>"
                        + "<p>For Duration, at most one tick may remain. Extend and Rolling always return 1. Clip and None return 0 while the effect is active.</p>";
                }
                case "up" -> cd ? "The ability is off cooldown." : "The effect or event is active.";
                case "adds","pull" -> domain.equals("raid_event") ? "Encounter event for "+(word.equals("adds")?"additional enemies.":"a dungeon pack.") : null;
                case "dungeonroute" -> domain.equals("fight_style") ? "Returns 1 for the DungeonRoute fight style." : null;
                case "liquid_luster" -> domain.equals("potion") ? "Checks whether the selected potion is Liquid Luster." : null;
                case "down" -> cd ? "The ability is on cooldown." : "The effect or event is inactive.";
                case "remains" -> cd ? "Seconds until the ability is ready. Returns 0 if it is already off cooldown."
                    : prefix.contains("raid_event.") ? "Seconds until the encounter event ends."
                    : "Seconds remaining on the effect.";
                case "duration" -> cd ? "Cooldown duration in seconds." : "Full duration in seconds.";
                case "stack", "stacks" -> "Current number of stacks. Returns 0 if the effect is inactive.";
                case "max_stack", "max_stacks" -> "Maximum number of stacks.";
                case "max" -> prefix.isEmpty() ? "In target_if, selects the target with the highest expression value." : "Maximum resource capacity.";
                case "enabled" -> prefix.contains("talent.") ? "Returns 1 if you selected this talent, otherwise 0." : TERMS.get(word);
                default -> TERMS.get(word);
            };
            return body == null ? null : documented(path, body, action, context, false);
        }
        return null;
    }

    private static boolean part(char c) {
        return c == '.' || c == '_' || Character.isLetterOrDigit(c);
    }
    private static boolean identifier(String text) {
        return !text.isEmpty() && text.chars().allMatch(c -> c == '_' || Character.isLetterOrDigit(c));
    }
    private static final Set<String> SPELL_DOMAINS = Set.of("dot","buff","debuff","talent","action","cooldown","active_dot");
    private static final Map<String,String> TERMS = glossary("""
        actions Action priority list. SimC checks entries from top to bottom and executes the first available action.
        if Allows the action when the expression evaluates to a nonzero value.
        target_if Selects the first target that meets the condition. Use min: or max: to select the lowest or highest value. SimC then checks if against that target.
        min In target_if, selects the target with the lowest expression value.
        cycle_targets Checks targets in turn until it finds one eligible for the action.
        line_cd Minimum time in seconds between executions of this APL entry.
        use_off_gcd Allows SimC to check an off-GCD action during the global cooldown.
        wait Delay the next action list evaluation for the specified time.
        sec Wait duration in seconds. Can be an expression.
        max_rage Require enough Rage to pay the base cost plus the maximum extra Rage for Killing Blow.
        slots Restrict use_items to the listed equipment slots.
        retarget Re-evaluate the current target using the target selection rules on this line.
        fight_style Check the active encounter preset.
        hero_tree Check which hero talent tree is active.
        elunes_chosen Returns 1 if the Elune's Chosen hero tree is active.
        has_cooldown Check whether the trinket has a cooldown.
        has_stat Check whether the trinket provides the specified stat.
        any_dps Match any offensive stat on the trinket.
        midnight_season_2_4pc Check whether the Midnight Season 2 four-piece bonus is active.
        pause_action Target action pause timer. Its remaining cooldown indicates how long the pause lasts.
        call_action_list Checks the named action list. If no action is available, continues with the next entry in the calling list.
        run_action_list Switches to the named action list. If no action is available, SimC waits until the next evaluation.
        variable Sets an APL variable. Specify its name and value, then read it with variable.name.
        name Identifies the object referenced by this action.
        value Expression used to calculate the value.
        dot Periodic effect on the target being evaluated.
        active_dot Number of active instances of this periodic effect.
        buff Effect on your character.
        debuff Effect on the target.
        talent Character talent. Use enabled to check whether it is selected and rank to check points invested.
        cooldown Ability cooldown. Cooldown checks ignore resource costs and target requirements.
        action Properties of the specified action.
        ticking Returns 1 while the periodic effect is active, otherwise 0.
        ticks_remain Number of ticks remaining on the periodic effect.
        tick_time Seconds between ticks.
        rank Current talent rank. Returns 0 if you have no points in this talent.
        ready Returns 1 if the ability is off cooldown or has at least one charge available.
        charges Number of available charges.
        charges_fractional Available charges plus progress toward the next charge.
        full_recharge_time Seconds until all charges are available.
        active_enemies Current number of active enemies.
        spell_targets Number of targets the specified ability can hit.
        target Target currently being evaluated.
        time Seconds since combat began.
        time_to_die Estimated seconds until death.
        fight_remains Estimated seconds left in the fight.
        gcd Your global cooldown.
        rage Current Rage.
        energy Current Energy.
        combo_points Current combo points.
        health Current health.
        pct Current value as a percentage of the maximum, from 0 to 100.
        deficit Amount needed to reach the resource cap.
        raid_event Encounter event. Use adds for additional enemies and pull for a pack on a dungeon route.
        in Seconds until the next event.
        set_bonus Checks whether the specified set bonus is active.
        trinket Properties of the trinket in the specified slot.
        prev_gcd Checks a previous action that triggered the global cooldown. Index 1 refers to the most recent one.
        auto_attack Starts auto-attacking.
        ancestral_call Mag'har Orc racial ability. Temporarily increases a random secondary stat.
        berserking Troll racial ability. Temporarily increases Haste.
        blood_fury Orc racial ability. Temporarily increases attack power or spell power.
        fireblood Dark Iron Dwarf racial ability. Removes harmful effects and temporarily increases the primary stat.
        snapshot_stats Records character stats for the report.
        use_item Activates the specified item.
        use_items Checks equipped items for available on-use effects.
        potion Uses the selected potion.
        """);

    static Map<String,String> glossary(String rows) {
        var entries = new HashMap<String,String>();
        rows.lines().forEach(row -> {
            int space = row.indexOf(' ');
            entries.put(row.substring(0,space), row.substring(space+1));
        });
        return Map.copyOf(entries);
    }

}
