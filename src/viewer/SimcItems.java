package lab.simc;

import com.intellij.codeInsight.AutoPopupController;
import com.intellij.codeInsight.completion.*;
import com.intellij.codeInsight.daemon.*;
import com.intellij.codeInsight.editorActions.TypedHandlerDelegate;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.codeInsight.lookup.AutoCompletionPolicy;
import com.intellij.ide.BrowserUtil;
import com.intellij.lang.documentation.AbstractDocumentationProvider;
import com.intellij.openapi.editor.*;
import com.intellij.openapi.editor.markup.GutterIconRenderer;
import com.intellij.openapi.project.*;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.openapi.util.text.StringUtil;
import com.intellij.psi.*;
import com.intellij.psi.impl.FakePsiElement;
import com.intellij.ui.awt.RelativePoint;
import com.intellij.ui.components.ActionLink;
import com.intellij.util.ui.JBUI;
import java.awt.BorderLayout;
import java.awt.event.ActionListener;
import java.awt.event.MouseEvent;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.*;
import static lab.simc.WowData.Group.*;
import javax.swing.*;

public final class SimcItems extends CompletionContributor implements DumbAware {
    static final Pattern OPTION=Pattern.compile("(?i)^\\h*(potion|potions|food|flask|augmentation|temporary_enchant)\\h*=\\h*(.*)$");
    static final Pattern GEAR=Pattern.compile("(?i)^\\h*(head|neck|shoulders?|back|chest|shirt|tabard|wrists?|hands|waist|legs|feet|finger[12]|trinket[12]|main_hand|off_hand|ranged)\\h*=\\h*(?:[^,#]*,)*?\\h*id\\h*=\\h*(\\d+)\\h*(?:,|#|$)");
    static final Pattern PTR=Pattern.compile("(?im)^\\h*ptr\\h*=\\h*([01])\\h*(?:#.*)?$");
    static final Pattern WEAPON=Pattern.compile("(?i)(main_hand|off_hand):([a-z0-9_]*)");
    static final Pattern TOKEN=Pattern.compile("[a-zA-Z0-9_]*");
    static final Map<Boolean,Map<String,Map<String,Item>>> ITEMS=new ConcurrentHashMap<>();
    static Map<String,Map<String,Item>> items(boolean ptr){return ITEMS.computeIfAbsent(ptr,SimcItems::load);}
    static void reset(){ITEMS.clear();ICONS.clear();Gear.VARIANTS.clear();}
    static final Map<String,Icon> ICONS=new ConcurrentHashMap<>();

    record Item(String kind,String token,String name,String rank,String type,String id,String versions,String image,String effect,Map<String,String> stats,boolean ptr){
        String label(){
            return name+(rank.equals("0")?"":"  ·  Rank "+rank)+(versions.equals("ptr")?"  ·  PTR":"");
        }
        WowData.Group group(){
            return switch(kind){case "gear"->WowData.Group.GEAR;case "buff"->BUFFS;case "spell"->SPELLS;default->CONSUMABLES;};
        }
        String url(){
            if(type.equals("simc"))return "";
            return "https://www.wowhead.com/"+(versions.equals("ptr")?"ptr-2/":"")+type+"="+id;
        }
        String html(){
            return "<html><body width='340'><b>"+StringUtil.escapeXmlEntities(label())+"</b>"+
                (effect.isEmpty()?"":"<p>"+StringUtil.escapeXmlEntities(effect)+"</p>")+
                (type.equals("simc")?"<br>SimulationCraft":"<br>Wowhead · "+type+" #"+id)+"</body></html>";
        }
        Icon icon(){return icon(16);}
        Icon icon(int pixels){
            int size=JBUI.scale(pixels);
            boolean off=kind.equals("buff")&&token.endsWith("=0")&&pixels==16;
            return ICONS.computeIfAbsent(ptr+":"+kind+":"+image+"@"+size+":"+off,key->{
                ImageIcon original=originalIcon(size);
                if(original==null||!off)return original;
                return RaidBuffs.withOffBadge(original,size);
            });
        }
        ImageIcon originalIcon(int size){
                if(type.equals("simc"))return RaidBuffs.drop(size);
                byte[] resource=WowData.data(group(),ptr).get(image+".jpg");
                if(resource==null)return null;
                return new ImageIcon(new ImageIcon(resource).getImage().getScaledInstance(size,size,java.awt.Image.SCALE_SMOOTH));
        }
    }

    static final class Gear {
        static final Set<String> FIELDS=Set.of("id","bonus_id","ilevel","content_tuning","crafted_stats",
            "crafting_quality","redirected_base_stats");
        static final Map<Boolean,Map<String,Map<String,String>>> VARIANTS=new ConcurrentHashMap<>();
        static Map<String,Map<String,String>> read(boolean ptr){
            var result=new HashMap<String,Map<String,String>>();
            for(String line:WowData.text(WowData.data(WowData.Group.GEAR,ptr),"stats.tsv").lines().toList()){
                String[] row=line.split("\\t");
                if(row.length!=2)continue;
                var values=new LinkedHashMap<String,String>();
                for(String pair:row[1].split(",")){
                    if(!pair.matches("[a-z_]+=[0-9]+"))continue;
                    String[] kv=pair.split("=");
                    values.put(kv[0],kv[1]);
                }
                result.put(row[0],Collections.unmodifiableMap(values));
            }
            return result;
        }
        static String key(String line){
            var fields=new ArrayList<String>();
            String options=line.substring(line.indexOf('=')+1).split("#",2)[0];
            for(String part:options.split(",")){
                String[] kv=part.split("=",2);
                if(kv.length!=2)continue;
                String key=kv[0].strip().toLowerCase(Locale.ROOT),value=kv[1].strip();
                if(key.equals("stats")||key.equals("ilvl"))return "";
                if(!FIELDS.contains(key))continue;
                if(value.length()>512||!value.matches("[0-9]+(?:/[0-9]+)*"))return "";
                if(key.equals("bonus_id")){
                    String[] ids=value.split("/",-1);
                    Arrays.sort(ids);
                    value=String.join("/",ids);
                }
                fields.add(key+"="+value);
            }
            Collections.sort(fields);
            return String.join(",",fields);
        }
        static Item resolve(Item base,String line){
            if(base==null)return null;
            var stats=VARIANTS.computeIfAbsent(base.ptr,Gear::read).get(key(line));
            if(stats==null)return base;
            return new Item(base.kind,base.token,base.name,base.rank,base.type,base.id,base.versions,base.image,base.effect,stats,base.ptr);
        }
        static String name(String stat){
            return switch(stat){
                case "crit_rating" -> "Critical Strike";
                case "speed_rating" -> "Speed";
                default -> StringUtil.capitalize(stat.replace("_rating",""));
            };
        }
    }

    static Map<String,Map<String,Item>> load(boolean ptr){
        var result=new LinkedHashMap<String,Map<String,Item>>();
        for(var group:List.of(CONSUMABLES,WowData.Group.GEAR,BUFFS)){
            for(String line:WowData.text(WowData.data(group,ptr),"catalog.tsv").lines().toList()){
                String[] r=line.split("\\t",-1);
                if(r.length!=9||!r[5].matches("[0-9]+")||!Set.of("item","spell").contains(r[4]))continue;
                var item=new Item(r[0],r[1],r[2],r[3],r[4],r[5],r[6],r[7],r[8],Map.of(),ptr);
                if(group==BUFFS&&(!item.kind.equals("buff")||!item.id.equals(RaidBuffs.IDS.get(item.token))
                        ||!WowData.data(group,ptr).containsKey(item.image+".jpg")))continue;
                result.computeIfAbsent(item.kind,k->new LinkedHashMap<>()).put(item.token,item);
            }
        }
        if(result.containsKey("buff"))result.get("buff").put("bleeding",RaidBuffs.bleeding(ptr));
        return result;
    }

    record Context(String kind,String prefix,String hand,boolean typo){}
    static Context context(String before){
        Matcher m=OPTION.matcher(before);
        if(!m.matches())return null;
        String kind=m.group(1).toLowerCase(Locale.ROOT),value=m.group(2);
        if(kind.equals("temporary_enchant")){
            if(value.contains("#"))return null;
            value=value.substring(value.lastIndexOf('/')+1);
            Matcher hand=WEAPON.matcher(value);
            if(hand.matches())return new Context(kind,hand.group(2),"",false);
            if(!TOKEN.matcher(value).matches())return null;
            return new Context(kind,value,value.startsWith("off")||before.contains("main_hand:")?"off_hand:":"main_hand:",false);
        }
        if(!TOKEN.matcher(value).matches())return null;
        boolean typo=kind.equals("potions");
        return new Context(typo?"potion":kind,value,"",typo);
    }

    static Item resolve(String line,boolean ptr){
        var category=group(line);
        if(category==null||!WowSettings.allows(category))return null;
        if(category==BUFFS)return RaidBuffs.resolve(line,ptr);
        Matcher gear=GEAR.matcher(line);
        if(gear.find())return Gear.resolve(items(ptr).getOrDefault("gear",Map.of()).get(gear.group(2)),line);
        if(!OPTION.matcher(line).matches())return null;
        String first=line.split("[#,/]",2)[0];
        Context c=context(first.stripTrailing());
        if(c==null||c.typo||!c.hand.isEmpty()||c.prefix.isEmpty())return null;
        var options=items(ptr).getOrDefault(c.kind,Map.of());
        String token=c.prefix.toLowerCase(Locale.ROOT);
        Item exact=options.get(token);
        return exact!=null?exact:options.get(token+"_1");
    }

    static Boolean ptr(CharSequence text){
        Matcher matcher=PTR.matcher(text);
        return matcher.find()?matcher.group(1).equals("1"):null;
    }
    @Override public void fillCompletionVariants(CompletionParameters params,CompletionResultSet result){
        String before=SimcCompletion.before(params.getEditor(),params.getOffset());
        var prefix=RaidBuffs.PREFIX.matcher(before);
        if(WowSettings.allows(BUFFS)&&(prefix.matches()||before.endsWith("=")&&RaidBuffs.LINE.matcher(before).matches())){
            boolean ptr=SpellCatalog.forEditor(params.getOriginalFile(),params.getEditor().getDocument(),params.getOffset()).ptr();
            if(prefix.matches()){
                var matches=result.withPrefixMatcher(prefix.group(1));
                for(Item item:items(ptr).getOrDefault("buff",Map.of()).values()){
                    matches.addElement(LookupElementBuilder.create(item,item.token)
                        .withIcon(item.icon()).withTypeText(item.name,true).withCaseSensitivity(false)
                        .withAutoCompletionPolicy(AutoCompletionPolicy.NEVER_AUTOCOMPLETE));
                }
            }else{
                for(String digit:List.of("1","0")){
                    Item item=resolve(before+digit,ptr);
                    if(item==null)return;
                    result.withPrefixMatcher("").addElement(LookupElementBuilder.create(item,digit).withIcon(item.icon())
                        .withTypeText(item.name,true).withAutoCompletionPolicy(AutoCompletionPolicy.NEVER_AUTOCOMPLETE));
                }
                result.stopHere();
            }
            return;
        }
        if(!WowSettings.allows(CONSUMABLES))return;
        Context c=context(before);
        if(c==null)return;
        var matches=result.withPrefixMatcher(c.prefix);
        boolean ptr=SpellCatalog.forEditor(params.getOriginalFile(),params.getEditor().getDocument(),params.getOffset()).ptr();
        for(Item item:items(ptr).getOrDefault(c.kind,Map.of()).values()){
            if(!item.versions.contains(ptr?"ptr":"live"))continue;
            var entry=LookupElementBuilder.create(item,c.hand+item.token)
                .withLookupString(item.token).withLookupString(item.name).withIcon(item.icon())
                .withTypeText(item.label(),true).withCaseSensitivity(false)
                .withInsertHandler((ctx,element)->{
                    Document doc=ctx.getDocument();
                    int tail=ctx.getTailOffset(),end=tail;
                    CharSequence text=doc.getCharsSequence();
                    while(end<text.length()&&(Character.isLetterOrDigit(text.charAt(end))||text.charAt(end)=='_'))end++;
                    if(end>tail)doc.deleteString(tail,end);
                    if(c.typo){
                        int start=doc.getLineStartOffset(doc.getLineNumber(ctx.getStartOffset()));
                        Matcher m=OPTION.matcher(doc.getCharsSequence().subSequence(start,ctx.getTailOffset()));
                        if(m.matches()&&"potions".equalsIgnoreCase(m.group(1)))
                            doc.deleteString(start+m.end(1)-1,start+m.end(1));
                    }
                });
            matches.addElement(entry.withAutoCompletionPolicy(AutoCompletionPolicy.NEVER_AUTOCOMPLETE));
        }
        result.stopHere();
    }

    public static final class Popup extends TypedHandlerDelegate {
        @Override public Result checkAutoPopup(char ch,Project project,Editor editor,PsiFile file){
            if(WowSettings.allows(BUFFS)&&(ch=='.'||ch=='=')&&file.getLanguage()==Simc.LANG){
                String before=SimcCompletion.before(editor,editor.getCaretModel().getOffset());
                if(RaidBuffs.PREFIX.matcher(before).matches()||RaidBuffs.LINE.matcher(before).matches()){
                    AutoPopupController.getInstance(project).scheduleAutoPopup(editor);
                    return Result.STOP;
                }
            }
            if(WowSettings.allows(CONSUMABLES)&&ch==':'&&file.getLanguage()==Simc.LANG&&context(SimcCompletion.before(editor,editor.getCaretModel().getOffset()))!=null){
                AutoPopupController.getInstance(project).scheduleAutoPopup(editor);
                return Result.STOP;
            }
            return Result.CONTINUE;
        }
    }

    static final class ItemCard extends JPanel {
        final ActionLink link;
        final JButton open=new JButton("Open on Wowhead");

        ItemCard(Item item,java.util.function.Consumer<String> browse){
            super(new BorderLayout(0,JBUI.scale(10)));
            setBorder(JBUI.Borders.empty(12,14));
            JPanel header=new JPanel(new BorderLayout(JBUI.scale(12),0));
            header.add(new JLabel(item.icon(48)),BorderLayout.LINE_START);
            JLabel title=new JLabel(item.label());
            title.setFont(title.getFont().deriveFont(java.awt.Font.BOLD));
            var caption=new JPanel(new java.awt.GridLayout(2,1));
            caption.add(title);
            String level=item.stats.getOrDefault("ilvl","0");
            String details=item.kind.equals("gear")?
                (level.equals("0")?"":"Item Level "+level+"  ·  ")+"Item #"+item.id:
                item.token+(item.type.equals("simc")?"  ·  SimulationCraft":"  ·  "+item.type+" #"+item.id);
            caption.add(new JLabel(details));
            header.add(caption,BorderLayout.CENTER);
            add(header,BorderLayout.NORTH);
            if(item.stats.size()>1){
                var body=new JPanel(new BorderLayout(0,JBUI.scale(6)));
                var rows=new JPanel(new java.awt.GridLayout(0,1,0,JBUI.scale(3)));
                item.stats.forEach((key,value)->{
                    if(key.equals("ilvl"))return;
                    var row=new JPanel(new BorderLayout());
                    row.add(new JLabel(Gear.name(key)),BorderLayout.LINE_START);
                    var amount=new JLabel("+"+value);
                    amount.setFont(title.getFont());
                    row.add(amount,BorderLayout.LINE_END);
                    rows.add(row);
                });
                body.add(rows,BorderLayout.CENTER);
                var note=new JLabel("Guardian · PTR · Without gems or enchants");
                note.setFont(note.getFont().deriveFont(note.getFont().getSize2D()*0.9f));
                body.add(note,BorderLayout.SOUTH);
                add(body,BorderLayout.CENTER);
            }else if(!item.effect.isBlank()){
                add(new JLabel("<html><body width='320'>"+StringUtil.escapeXmlEntities(item.effect)+"</body></html>"),BorderLayout.CENTER);
            }else if(item.kind.equals("gear")){
                add(new JLabel(item.stats.isEmpty()?"No saved stats for this variant":"No attributes"),BorderLayout.CENTER);
            }

            String url=item.url();
            if(url.isEmpty()){link=null;return;}
            ActionListener navigate=event->browse.accept(url);
            link=new ActionLink(url,navigate);
            open.addActionListener(navigate);
            JPanel footer=new JPanel(new BorderLayout(0,JBUI.scale(8)));
            footer.add(link,BorderLayout.NORTH);
            footer.add(open,BorderLayout.LINE_END);
            add(footer,BorderLayout.SOUTH);
        }

        static void showAt(MouseEvent event,Item item){
            var card=new ItemCard(item,BrowserUtil::browse);
            var popup=JBPopupFactory.getInstance().createComponentPopupBuilder(card,card.link==null?card:card.link)
                .setFocusable(true).setRequestFocus(true).setCancelKeyEnabled(true)
                .setCancelOnClickOutside(true).createPopup();
            var point=event.getPoint();
            point.translate(JBUI.scale(12),JBUI.scale(8));
            popup.show(new RelativePoint(event.getComponent(),point));
        }
    }

    static WowData.Group group(String line){
        if(RaidBuffs.LINE.matcher(line).matches())return BUFFS;
        if(GEAR.matcher(line).find())return WowData.Group.GEAR;
        if(OPTION.matcher(line).matches())return CONSUMABLES;
        if(SpellFetch.ACTION.matcher(line).find()||TalentCatalog.LINE.matcher(line).find())return SPELLS;
        return null;
    }
    public static final class Markers implements LineMarkerProvider,DumbAware {
        @Override public LineMarkerInfo<?> getLineMarkerInfo(PsiElement element){
            if(!WowSettings.current.enabled())return null;
            if(element.getFirstChild()!=null||element instanceof PsiWhiteSpace)return null;
            Document doc=element.getContainingFile().getViewProvider().getDocument();
            if(doc==null)return null;
            int at=element.getTextRange().getStartOffset(),line=doc.getLineNumber(at);
            CharSequence text=doc.getCharsSequence();
            int start=doc.getLineStartOffset(line);
            while(start<at&&Character.isWhitespace(text.charAt(start)))start++;
            if(start!=at)return null;
            String source=text.subSequence(start,doc.getLineEndOffset(line)).toString();
            var group=group(source);
            if(group==null||!WowSettings.allows(group))return null;
            PsiFile file=element.getContainingFile();
            var context=SpellCatalog.forEditor(file,doc,at);
            boolean ptr=context.ptr();
            Item item;
            if(group==SPELLS&&TalentCatalog.LINE.matcher(source).find()){
                boolean treeLine=TalentTree.treeLine(source);
                // A missing Wowhead icon should not block inspection of a downloaded tree.
                var tree=treeLine?TalentTree.forLine(source,context):null;
                if(!treeLine&&TalentCatalog.ready(source,context))return null;
                if(!WowData.loading(group,ptr)&&tree!=null&&!tree.nodes().isEmpty()
                        &&TalentTree.loaded(tree,SpellCatalog.data(ptr))){
                    String hint=tree.omnium()?"Inspect Omnium runes":"Inspect talent trees";
                    return new LineMarkerInfo<>(element,element.getTextRange(),TreeView.marker(),e->hint,
                        (event,e)->{
                            if(WowSettings.allows(group))TreeView.show(event,tree,
                                canvas->TalentValues.request(e.getProject(),canvas,doc.getText(),e.getTextOffset(),ptr,null,""),
                                ()->TalentEditor.open(e,doc,source,tree),
                                ()->WowData.start(e.getContainingFile(),group,e.getTextOffset(),true));
                        },GutterIconRenderer.Alignment.CENTER,()->hint);
                }
                item=null;
            }else if(group==SPELLS&&SpellFetch.ready(source,context)){
                Matcher action=SpellFetch.ACTION.matcher(source);
                if(!action.find())return null;
                String token=action.group(1).toLowerCase(Locale.ROOT);
                var spell=SpellCatalog.find(context,"action",token);
                if(spell==null||spell.icon().isBlank())return null;
                item=new Item("spell",token,spell.name(),"0","spell",spell.id(),ptr?"ptr":"live",
                    spell.icon(),(spell.description()+" "+spell.stats()).strip(),Map.of(),ptr);
            }else item=group==SPELLS?null:resolve(source,ptr);
            if(group==CONSUMABLES&&item==null&&!items(ptr).getOrDefault("potion",Map.of()).isEmpty()
                    &&!WowData.data(group,ptr).containsKey("incomplete"))return null;
            if(item==null||item.icon()==null||WowData.loading(group,ptr)||
                group==WowData.Group.GEAR&&item.stats.isEmpty()&&!Gear.key(source).isBlank()
                    &&!WowData.text(WowData.data(group,ptr),"attempted.txt").lines().anyMatch(Gear.key(source)::equals)){
                if(!WowSettings.current.showButton(group))return null;
                String hint=WowData.hint(group,ptr);
                return new LineMarkerInfo<>(element,element.getTextRange(),WowData.button(group,ptr),e->hint,
                    (event,e)->WowData.start(e.getContainingFile(),group,e.getTextOffset(),false),
                    GutterIconRenderer.Alignment.CENTER,()->hint);
            }
            return new LineMarkerInfo<>(element,element.getTextRange(),item.icon(),e->item.html(),
                (event,e)->{if(WowSettings.allows(group))ItemCard.showAt(event,item);},GutterIconRenderer.Alignment.CENTER,item::label);
        }
    }

    static final class Hint extends FakePsiElement {
        final PsiElement parent;
        final Item item;
        Hint(PsiElement parent,Item item){this.parent=parent;this.item=item;}
        @Override public PsiElement getParent(){return parent;}
        @Override public String getName(){return item.name;}
    }
    public static final class Docs extends AbstractDocumentationProvider {
        @Override public PsiElement getDocumentationElementForLookupItem(PsiManager manager,Object object,PsiElement context){
            return object instanceof Item item&&WowSettings.allows(item.group())&&context!=null?new Hint(context,item):null;
        }
        @Override public String generateDoc(PsiElement element,PsiElement original){
            return element instanceof Hint hint&&WowSettings.allows(hint.item.group())?hint.item.html():null;
        }
    }
}
