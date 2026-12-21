package lab.simc;

import java.util.*;
import static lab.simc.WowData.*;

public class EffectTest {
    static void highlights(){
        String text="""
            PTR 12.2.0.71569

            Name             : Sinister Strike (id=1752) [Spell Family (8)]
            Affecting Spells : Example (193315 effects: #1, #2)
            Effects          :
            #1 (id=535)      : School Damage (2): physical
            #2 (id=536)      : Energize Power (30)
            #10 (id=90123)   : Dummy (3)
            Description      : Viciously strike an enemy, causing $s1 Physical damage.
            |cFFFFFFFFAwards $s2 combo $lpoint:points;.|r
            Tooltip          : $1752s1 $s10 $193315s1 $s11 $t2 $d $w1 $o2 ${$m10-4}
            """;
        var marks=SpellHighlights.marks(text);
        assert marks.stream().map(m->text.substring(m.start(),m.end())).toList().equals(List.of(
            "#1 (id=535)","#2 (id=536)","#10 (id=90123)","$s1","$s2","$1752s1","$s10","$t2","$w1","$o2","$m10")):marks;
        assert marks.get(0).color().equals(marks.get(3).color());
        assert !marks.get(0).color().equals(marks.get(1).color());
        var colors=new HashSet<Integer>();
        for(int i=1;i<=32;i++)assert colors.add(new SpellHighlights.Mark(0,1,i,"").color().getRGB());
        assert marks.get(6).id().equals("90123");
        assert SpellHighlights.marks("Description      : $s1").isEmpty();
    }
    static final String DUMP="""
        Name             : Feint (id=1966) [Spell Family (8)]
        Effects          :
        #1 (id=595)      : Apply Aura (6) | Modify AoE Damage Taken% (229)
                           Base Value: -40 | Scaled Value: -40 | Misc Value: 127
                           Modified By: Mirrors (441250 effect#1)
        #2 (id=127075)   : Apply Aura (6) | Modify Damage Taken% (87)
                           Base Value: 0 | Scaled Value: 0
        Name             : Test <spell> (id=53)
        Effects          :
        #1 (id=30)       : School Damage (2)
                           Base Value: 0 | AP Coefficient: 1.07
        """;
    static final String INC="""
        // 2 spells, wow build level 12.1.7.71586
        static spelleffect_data_t __spelleffect_data[2] = {
          { 595, 1966, 0, 6, 229, 0, 0x00000000, 0, 0, 0, 0, 0, 0, 0, 0, -40.0000, 127, 0, { 0, 0, 0, 0 }, 0, 1, 0, 0, 0, 0, 1, 0, 0, 1, 0, 0 },
          { 30, 53, 0, 2, 0, 0, 0x00000010, 0, 0, 0, 0, 1.073100, 500, 0, 0, 0, 0, 0, { 0, 0, 0, 0 }, 0, 1, 0, 0, 0, 0, 1, 0, 0, 1, 0, 0 },
        };
        """;
    public static void main(String[] args)throws Exception{
        CacheTest.empty();
        highlights();
        var live=new SpellCatalog.Context("rogue","outlaw",false);
        var ptr=new SpellCatalog.Context("rogue","outlaw",true);
        var character=SimcDocumentation.lookup("rogue=\"mainx\"",2,live);
        assert character.html().contains("href='simc-class:rogue'")&&character.html().contains("/SpellDataDump/rogue.txt'");
        assert character.html().contains("SimC documentation");
        assert SimcDocumentation.lookup("death_knight=Demo",1,ptr).html().contains("deathknight_ptr.txt");
        assert SimcDocumentation.lookup("spec=outlaw",1,live).html().indexOf("simc-class:")==-1;
        String option="  override.spell_data=effect.283619.ap_coefficient=1.3";
        for(int i=2;i<option.indexOf('=');i++){
            var hover=SimcDocumentation.lookup(option,i,ptr);
            assert hover.html().contains("/SpellDataDump/rogue_ptr.txt'")&&hover.ptr();
        }
        assert !SimcDocumentation.lookup(option,2).html().contains("simc-class:");
        var remote=new WowFetch(null,live,null,false){
            @Override String raw(String path){
                assert path.equals("SpellDataDump/rogue.txt");
                return "SimulationCraft example Live\n"+DUMP;
            }
        };
        var full=ClassDump.read("rogue",remote);
        assert !full.isWritable()&&full.getName().equals("rogue.txt");
        assert full.getContent().toString().contains("id=1966")&&full.getContent().toString().contains("id=53");
        var values=EffectCatalog.values(INC,"12.1.7.71586");
        try{EffectCatalog.values(INC,"12.2.0.71569");throw new AssertionError();}
        catch(java.io.IOException expected){}
        var data=new HashMap<String,byte[]>();
        EffectCatalog.storeAll(data,DUMP,values);
        memory.put(key(Group.SPELLS,false),data);
        var next=new HashMap<String,byte[]>();
        EffectCatalog.store(next,"rogue",DUMP.replace("-40","-35"),Map.of());
        memory.put(key(Group.SPELLS,true),next);
        var cat=EffectCatalog.get(false);
        var feint=cat.byId.get("595");
        assert cat.bySpell.get("1966").size()==2;
        assert feint.full(data).contains("127075")&&!feint.full(data).contains("Test");
        assert feint.type().equals("Modify AoE Damage Taken%");
        assert feint.fields().size()==18&&feint.fields().get("misc_value1").equals("127");
        assert feint.order().get(0).equals("base_value");
        assert cat.byId.get("127075").fields().size()==1;
        assert cat.byId.get("127075").line("period")==null;
        var damage=cat.byId.get("30");
        assert damage.order().get(0).equals("ap_coefficient");
        assert damage.fields().get("attribute").equals("16");
        assert damage.fields().get("period").equals("500");
        var supported=new HashSet<>(EffectCatalog.FIELDS.keySet());
        supported.add("class_flags");
        assert EffectFields.HELP.keySet().equals(supported);
        assert EffectFields.ORDER.size()==19&&new HashSet<>(EffectFields.ORDER).equals(supported);
        assert EffectFields.find(feint,"base_value").group()==EffectFields.Group.RELEVANT;
        assert EffectFields.find(damage,"ap_coefficient").group()==EffectFields.Group.RELEVANT;
        assert EffectFields.find(damage,"base_value").group()==EffectFields.Group.OTHER;
        assert EffectFields.find(damage,"base_value").description().contains("skips");
        assert EffectFields.find(damage,"class_flags").group()==EffectFields.Group.ADVANCED;
        assert EffectFields.find(null,"ap_coefficient").group()==EffectFields.Group.OTHER;
        for(var f:EffectFields.suggestions(damage)){
            String text="override.spell_data=effect.30."+f.name()+"=1";
            var hover=SimcDocumentation.lookup(text,text.indexOf(f.name()),live);
            assert hover.body().contains(f.description()):f.name();
        }
        javax.swing.SwingUtilities.invokeAndWait(()->{
            var item=EffectEditor.effectItem(damage);
            assert item.getLookupString().equals("30")&&item.getAllLookupStrings().contains("test_spell");
            assert EffectLookup.tip(item).contains("ap_coefficient=1.0731");
            assert EffectLookup.tip(item).contains("Test &lt;spell&gt;");
            var choices=new javax.swing.JList<>(java.util.Collections.nCopies(30,item).toArray());
            choices.setFixedCellHeight(22);
            choices.setFixedCellWidth(300);
            var pane=new com.intellij.ui.components.JBScrollPane(choices);
            pane.setSize(570,250);
            pane.setOverlappingScrollBar(true);
            pane.getVerticalScrollBar().setOpaque(false);
            pane.doLayout();
            assert pane.getViewport().getBounds().intersects(pane.getVerticalScrollBar().getBounds());
            EffectLookup.attach(choices);
            for(int width:new int[]{570,400,850}){
                pane.setSize(width,250);
                pane.doLayout();
                assert pane.getVerticalScrollBar().isVisible()&&pane.verticalScrollBarNeedsSpace();
                assert !pane.getViewport().getBounds().intersects(pane.getVerticalScrollBar().getBounds());
            }
            var rows=EffectFields.suggestions(damage).stream().map(f->
                com.intellij.codeInsight.completion.PrioritizedLookupElement.withGrouping(
                com.intellij.codeInsight.lookup.LookupElementBuilder.create(f,f.name()),f.group().rank)).toArray();
            var list=new javax.swing.JList<>(rows);
            list.setFixedCellHeight(20);
            list.setFixedCellWidth(400);
            list.setSize(400,420);
            list.setSelectedIndex(0);
            list.setToolTipText("original");
            EffectLookup.attach(list);
            for(int i=0;i<=rows.length;i++){
                var move=new java.awt.event.MouseEvent(list,java.awt.event.MouseEvent.MOUSE_MOVED,0,0,20,i*20+5,0,false);
                list.dispatchEvent(move);
                if(i==rows.length)assert list.getToolTipText().equals("original");
                else assert list.getToolTipText().contains(EffectFields.suggestions(damage).get(i).html());
            }
        });
        assert damage.line("ap_coefficient").equals("override.spell_data=effect.30.ap_coefficient=1.0731");
        assert !EffectCatalog.ready(data,"rogue");
        assert !EffectEditor.matches(feint,"feint","rogue");
        EffectCatalog.store(data,"rogue",DUMP.substring(0,DUMP.indexOf("Name             : Test")),values);
        EffectCatalog.storeAll(data,DUMP,values);
        assert EffectCatalog.ready(data,"rogue")&&EffectCatalog.full(data);
        var rogue=EffectCatalog.get(live);
        assert rogue.byId.containsKey("595")&&!rogue.byId.containsKey("30")&&!rogue.bySpell.containsKey("53");
        assert EffectCatalog.get(ptr).byId.get("595").fields().get("base_value").equals("-35");
        for(String query:List.of("","feint","595","1966")){
            assert EffectEditor.matches(rogue.byId.get("595"),query,"rogue");
            assert !EffectEditor.matches(rogue.byId.get("595"),query,"mage");
        }
        assert SpellCatalog.parseContext("# class=Rogue\nptr=1",100,false).equals(new SpellCatalog.Context("rogue","",true));
        assert SpellCatalog.parseContext("class=rogue",100,false).cls().equals("rogue");
        assert SpellCatalog.parseContext("# rogue=Example",100,false).cls().isEmpty();
        assert SpellCatalog.parseContext("override.spell_data=effect.\nrogue=Demo",15,false).cls().equals("rogue");
        assert SpellCatalog.parseContext("rogue=Demo\nmage=Other",0,false).cls().equals("rogue");
        assert SpellCatalog.parseContext("\nrogue=Demo\nmage=Other",0,false).cls().isEmpty();
        assert SpellCatalog.parseContext("override.spell_data=effect.\nrogue=Demo\nspec=outlaw",24,false).equals(live);
        assert SpellCatalog.parseContext("rogue=A\nspec=outlaw\nrogue=B\nspec=subtlety",100,false).spec().equals("subtlety");
        assert SpellCatalog.parseContext("override.spell_data=effect.\nrogue=A\nspec=outlaw\nrogue=B\nspec=subtlety",24,false).spec().isEmpty();
        String prefix="override.spell_data=effect.";
        assert SimcItems.group(prefix)==Group.SPELLS;
        assert EffectEditor.PREFIX.matcher(prefix+"fein").matches();
        assert EffectEditor.PREFIX.matcher(prefix+"595.").matches();
        assert !EffectEditor.PREFIX.matcher("#"+prefix).matches();
        String line=prefix+"595.base_value=-30";
        var doc=SimcDocumentation.lookup(line,prefix.length(),live);
        assert doc.html().contains("href='simc-spell:1966'") && !doc.html().contains("/wiki/");
        assert doc.html().contains("wowhead.com/spell=1966");
        var source=EffectEditor.spellSource(doc);
        assert source.full(data).contains("-40");
        var ptrDoc=SimcDocumentation.lookup(line,prefix.length(),ptr);
        assert EffectEditor.spellSource(ptrDoc).full(next).contains("-35");
        assert new SimcDocumentation.Doc("feint","", "1966","",false).html().contains("simc-spell:1966");
        assert new SimcDocumentation.Doc("variable","").html().contains("wiki/ActionLists#apl-variables");
        assert new SimcDocumentation.Doc("missing","","9999999","",false).html().contains("wiki/");
        assert new EffectEditor.Links().resolveLink(doc,"simc-spell:53")==null;
        assert doc.body().contains("Mirrors")&&doc.body().contains("-40")&&doc.body().contains("-30");
        assert SimcDocumentation.lookup(line,line.indexOf("base"),ptr).body().contains("-35");
        assert EffectEditor.hover(line+" # comment",line.length()+4,live)==null;
        assert EffectEditor.links("1966",false).contains("simc-copy:595/base_value");
        assert feint.line("base_value").equals(prefix+"595.base_value=-40");
        assert EffectEditor.Links.copyLine(doc,"simc-copy:595/base_value").equals(prefix+"595.base_value=-40");
        assert EffectEditor.Links.copyLine(doc,"simc-copy:30/ap_coefficient")==null;
        assert EffectEditor.Links.copyLine(doc,"simc-copy:595/base_value\nxyz")==null;
        assert EffectEditor.links("53",false).contains("ap_coefficient=1.0731");
        assert EffectEditor.hover(prefix+"30.",prefix.length(),live).body().contains("&lt;spell&gt;");
        put(data,"live.specs","rogue outlaw\nrogue subtlety\nrogue assassination\nmage frost\ndeathknight frost");
        put(data,"live-rogue.tsv","feint\t1966\t*\ta\tFeint\nbackstab\t53\tsubtlety\ta\tBackstab\n"+
            "strike\t193315\toutlaw\ts\tStrike\nhit\t111\t*\te\tHit\nunknown\t222\t*\te\tUnknown");
        EffectCatalog.store(data,"rogue",DUMP+"""
            Name             : Strike (id=193315)
            #1 (id=283619)   : School Damage (2)
            Name             : Hit (id=111)
            Triggered By     : Test (53)
            #1 (id=123456)   : School Damage (2)
            Name             : Unknown (id=222)
            #1 (id=654321)   : Dummy (3)
            """,Map.of());
        SpellCatalog.reset();
        var outlaw=EffectCatalog.get(live);
        var sub=EffectCatalog.get(new SpellCatalog.Context("rogue","subtlety",false));
        assert outlaw.bySpell.keySet().equals(Set.of("1966","193315")):outlaw.bySpell.keySet();
        assert sub.bySpell.keySet().equals(Set.of("1966","53","111")):sub.bySpell.keySet();
        assert !outlaw.byId.containsKey("123456")&&sub.byId.containsKey("123456");
        assert EffectCatalog.get(new SpellCatalog.Context("rogue","",false)).bySpell.size()==5;
        assert EffectCatalog.get(new SpellCatalog.Context("","outlaw",false))==outlaw;
        assert SpellCatalog.inferClass(new SpellCatalog.Context("","frost",false)).cls().isEmpty();
        System.out.println("Effect lookup, DBC fields, Live/PTR, full spell, hover and copy links passed");
    }
}
