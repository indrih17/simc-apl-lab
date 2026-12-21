package lab.simc;

import java.util.*;
import java.awt.event.MouseEvent;
import static lab.simc.WowData.*;

public class TalentTest {
    private static byte[] sampleIcon() throws java.io.IOException {
        var bytes = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(16, 16, java.awt.image.BufferedImage.TYPE_INT_RGB), "jpg", bytes);
        return bytes.toByteArray();
    }
    static void mouse(java.awt.Component c,int type,int x,int y,int button){
        c.dispatchEvent(new MouseEvent(c,type,System.currentTimeMillis(),0,x,y,0,false,button));
    }
    static String loadout(){return loadout("");}
    static String loadout(String suffix){
        String abc="ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/";
        // Format 2, Guardian, no tree hash. Full rank, choice 1, hero selection, two tiered ranks.
        String bits="01000000"+"0001011000000000"+"0".repeat(128)+"1100"+"110110"+"110100"+"1110100000"+suffix;
        StringBuilder result=new StringBuilder();
        for(int i=0;i<bits.length();i+=6){
            int index=0;
            for(int j=0;j<6&&i+j<bits.length();j++)if(bits.charAt(i+j)=='1')index+=1<<j;
            result.append(abc.charAt(index));
        }
        return result.toString();
    }

    static String row(int tree,int entry,int node,int max,int spell,String name,int hero,int type){
        return "  { "+tree+", "+(tree==6?0:11)+", "+entry+", "+node+", "+max+", 0, 0, "+spell+
            ", 0, 0, "+(tree==6?1:node)+", 1, 100, \""+name+"\", { 0, 0, 0, 0 }, { 0, 0, 0, 0 }, "+hero+", "+type+" },\n";
    }

    static void estimates(){
        var stats=new TalentValues.Stats(5253,5043,2482195);
        String light="[3000 / 1000 * 2 * (18.34% of Spell Power)]";
        String rendered=TalentValues.annotate(light,stats);
        assert rendered.contains("≈5,549")&&rendered.contains(light)&&rendered.contains("SP 5043");
        assert TalentValues.annotate("(750% of Attack Power)",stats).contains("≈39,398");
        assert TalentValues.annotate("24% health over 3 sec.",stats).contains("≈595,727");
        assert TalentValues.annotate("10% of your maximum health",stats).contains("≈248,220");
        for(String raw:List.of("below 40% health, cast","[20% of Attack Power / $var]","[10% of Spell Power / 0]","[25% of Attack Power / 50% of Spell Power]"))
            assert TalentValues.annotate(raw,stats).equals(raw):raw;
        assert TalentValues.annotate(light,new TalentValues.Stats(0,0,1)).equals(light);
        String src="druid=One\nlevel=90\nspec=guardian\ntalents=AAAA\nmain_hand=,id=5,bonus_id=2/3\n"+
            "input=other.simc\noutput=test.txt\nactions=thrash\ncopy=Two\ntalents=BBBB\ncopy=Three\ntalents=CCCC";
        String probe=TalentValues.input(src,src.indexOf("BBBB"),true,"DDDD","talents");
        assert probe.startsWith("ptr=1\n")&&probe.contains("talents=DDDD\n")&&probe.contains("main_hand=,id=5,bonus_id=2/3");
        for(String forbidden:List.of("AAAA","BBBB","CCCC","test.txt","other.simc","thrash","copy="))
            assert !probe.contains(forbidden):probe;
        assert TalentValues.input(src.replace("id=5","id=5 output=foo"),src.indexOf("AAAA"),true,null,"")==null;
        assert TalentValues.input(src,src.indexOf("AAAA"),false,null,"").startsWith("ptr=0\n");
    }

    public static void main(String[] args)throws Exception{
        estimates();
        // The guard records the write context when the dialog opens, before Apply is clicked.
        var guard=new com.intellij.openapi.application.TransactionGuardImpl();
        var modal=new com.intellij.openapi.application.impl.ModalityStateEx(Collections.singletonList(new Object()));
        TreeView.scheduleEditor(()->guard.enteredModality(modal),(task,state)->
            javax.swing.SwingUtilities.invokeLater(guard.wrapLaterInvocation(task,state)));
        javax.swing.SwingUtilities.invokeAndWait(()->{});
        assert guard.isWriteSafeModality(modal):"Write-unsafe context in TalentEditor";
        CacheTest.empty();
        var context=new SpellCatalog.Context("druid","guardian",true);
        var data=new HashMap<String,byte[]>();
        put(data,"build","test");
        put(data,TalentCatalog.SPECS,"102 druid balance\n103 druid feral\n104 druid guardian\n105 druid restoration\n253 hunter beast_mastery\n254 hunter marksmanship");
        put(data,TalentCatalog.TREES,
            row(1,1,1,2,100,"Demo Class",0,0)+row(2,2,2,1,101,"First Choice",0,2)+
            row(2,3,2,1,102,"Second Choice",0,2)+row(4,4,3,1,0,"0",21,3)+
            row(2,5,4,1,103,"Tier One",0,1)+row(2,6,4,2,104,"Tier Two",0,1)+
            row(6,7,5,1,105,"Rune One",0,2)+row(6,8,6,1,106,"Rune Two",0,2)+
            "  { 21, \"Demo Hero\", 11 },\n");
        memory.put(key(Group.SPELLS,true),data);
        var catalog=TalentCatalog.get(true);
        String light="Balance Moonfire generates 15 Astral Power. Guardian Moonfire generates 18 Rage.";
        var balance=new SpellCatalog.Context("druid","balance",true);
        assert catalog.forSpec(light,context).equals("Moonfire generates 18 Rage.");
        assert catalog.forSpec(light,balance).equals("Moonfire generates 15 Astral Power.");
        assert catalog.forSpec("Feral Your auto-attacks deal damage in an arc Guardian Your auto-attacks empower Maul.",context)
            .equals("Your auto-attacks empower Maul.");
        assert catalog.forSpec("Guardian Cast Feral Frenzy. Feral Cast Mangle.",context).equals("Cast Feral Frenzy.");
        assert catalog.forSpec(light,new SpellCatalog.Context("druid","",true)).equals(light);
        assert catalog.forSpec("Guardian Free Moonfires from Galactic Guardian generate Rage. Balance Gain Astral Power.",context)
            .equals("Free Moonfires from Galactic Guardian generate Rage.");
        assert catalog.forSpec("Balance, Feral Cast a spell. Guardian, Restoration Cast another.",context).equals("Cast another.");
        assert catalog.forSpec("Beast Mastery Your pet attacks. Marksmanship You shoot.",new SpellCatalog.Context("hunter","beast_mastery",false))
            .equals("Your pet attacks.");
        String incarnation="Incarnation: Guardian of Ursoc increases Arcane damage.";
        assert catalog.forSpec(incarnation,context).equals(incarnation);
        String line="talents="+loadout();
        assert SimcItems.group(line)==Group.SPELLS;
        assert SimcItems.group("# "+line)==null;
        var doc=SimcDocumentation.lookup(line,10,context);
        assert doc.body().contains("Demo Hero")&&doc.body().contains("data:image/png;base64,");
        var decoded=TalentCatalog.get(true).decode(loadout(),context);
        assert decoded.picks().stream().map(p->p.trait().entry()+":"+p.rank()).toList()
            .equals(List.of("1:2","3:1","5:1","6:1"));
        assert SimcDocumentation.lookup("talents=CgG",8,context).body().contains("Incomplete");
        assert SimcDocumentation.lookup(line,0,new SpellCatalog.Context("mage","fire",true)).body().contains("specialization");
        String rune="omnium_talents=7:1/rune_two:1 # comment";
        assert !TalentCatalog.ready(rune,context);
        assert SimcItems.group(rune)==Group.SPELLS;
        var ids=new TreeSet<String>();
        TalentCatalog.collect(data,line+"\n"+rune,context,ids);
        assert ids.equals(Set.of("100","102","103","104","105","106")) : ids;
        for(String id:ids){
            put(data,id+".talent","Effect <"+id+">");
            put(data,id+".icon","demo");
        }
        data.put("demo.jpg",sampleIcon());
        assert TalentCatalog.ready(rune,context);
        doc=SimcDocumentation.lookup(rune,0,context);
        assert doc.body().contains("data:image/png;base64,")&&doc.computeDocumentation()!=null;
        var omnium=TalentTree.forLine(rune,context);
        assert omnium.omnium()&&omnium.nodes().size()==2;
        assert omnium.nodes().stream().allMatch(n->n.rank()==1);
        var preview=new TreeView(omnium,false);
        assert preview.spots.size()==2;
        assert preview.spots.get(0).x()!=preview.spots.get(1).x();
        TalentTree.layouts(data,TalentCatalog.get(true),"""
            [{"specId":104,"classNodes":[{"id":1,"entries":[{"id":1}],"posX":600,"posY":600,"next":[2]}],
              "specNodes":[{"id":2,"entries":[{"id":3}],"posX":600,"posY":1200,"next":[4]},
                           {"id":4,"entries":[{"id":5}],"posX":600,"posY":1800,"next":[]}]}]
            """);
        var tree=TalentTree.forLine(line,context);
        assert tree.layout();
        assert tree.nodes().stream().anyMatch(n->n.trait().entry()==3&&n.pos().next().contains(4));
        put(data,"rules-layout-druid-guardian","""
            {"pointLevels":{"class":[10,12],"spec":[11,13,15,17],"hero":[]},
             "classNodes":[{"id":1,"entries":[{"id":1}],"maxRanks":2,"prev":[]}],
             "specNodes":[{"id":2,"entries":[{"id":2},{"id":3}],"maxRanks":1,"prev":[],"requiresNode":1},
                          {"id":4,"entries":[{"id":5},{"id":6}],"maxRanks":3,"prev":[2],"reqPoints":1}],
             "heroNodes":[]}
            """);
        var draft=new TalentDraft(tree,loadout(),90);
        assert draft.spent(2)==3&&draft.budget[2]==4;
        var choice=draft.nodes.get(2);
        assert choice.choice()&&!draft.nodes.get(4).choice();
        var choicesView=new TreeView(draft.view(),true,draft);
        put(data,"102.talent",light);
        assert choicesView.description(choice.trait()).equals("Moonfire generates 18 Rage.");
        assert SimcDocumentation.lookup("spec_talents=3:1",13,context).body().contains("18 Rage");
        assert !SimcDocumentation.lookup("spec_talents=3:1",13,context).body().contains("Astral Power");
        assert text(data,"102.talent").equals(light);
        put(data,"102.talent","Effect <102>");
        var picker=choicesView.new Canvas(new javax.swing.JButton(),1);
        picker.setSize(picker.getPreferredSize());
        assert !picker.tipVisible;
        var normal=choicesView.spots.stream().filter(s->!s.node().choice()).findFirst().orElseThrow();
        mouse(picker,MouseEvent.MOUSE_MOVED,normal.x(),normal.y(),0);
        assert picker.tipVisible&&picker.getBounds().contains(picker.tipBounds());
        assert !picker.tipBounds().contains(normal.x(),normal.y());
        mouse(picker,MouseEvent.MOUSE_MOVED,0,0,0);
        assert !picker.tipVisible;
        picker.choose=draft::choose;
        var anchor=choicesView.spots.stream().filter(s->s.node().choice()).findFirst().orElseThrow();
        mouse(picker,MouseEvent.MOUSE_MOVED,anchor.x()+20,anchor.y(),0);
        var menu=picker.flyout;
        assert menu.getComponentCount()==2;
        var left=(javax.swing.JButton)menu.getComponent(0);
        var right=(javax.swing.JButton)menu.getComponent(1);
        assert left.getX()<right.getX()&&left.getY()==right.getY();
        mouse(picker,MouseEvent.MOUSE_EXITED,anchor.x(),anchor.y(),0);
        mouse(left,MouseEvent.MOUSE_ENTERED,10,10,0);
        assert picker.current.equals(choice.options().get(0));
        assert picker.tipVisible&&!picker.tipBounds().intersects(menu.getBounds());
        assert !picker.detail.getText().contains(">Selected<");
        mouse(left,MouseEvent.MOUSE_EXITED,left.getWidth()+2,10,0);
        assert picker.flyout==menu;
        mouse(right,MouseEvent.MOUSE_ENTERED,10,10,0);
        String selected=picker.detail.getText();
        mouse(right,MouseEvent.MOUSE_EXITED,right.getWidth()+3,10,0);
        assert picker.flyout==null&&!picker.tipVisible;
        assert left.getToolTipText()==null&&right.getToolTipText()==null;
        assert selected.matches("(?s).*<font color='#(16714a|71edab)'><b>Selected</b></font>.*"):selected;
        assert draft.history.isEmpty();
        mouse(picker,MouseEvent.MOUSE_MOVED,anchor.x(),anchor.y(),0);
        boolean[] refunded={false};
        picker.edit=(node,remove)->refunded[0]=remove&&node.equals(anchor.node());
        mouse(picker.flyout.getComponent(1),MouseEvent.MOUSE_CLICKED,10,10,MouseEvent.BUTTON3);
        assert refunded[0]&&picker.flyout==null;
        mouse(picker,MouseEvent.MOUSE_MOVED,anchor.x(),anchor.y(),0);
        ((javax.swing.JButton)picker.flyout.getComponent(1)).doClick(0);
        assert draft.history.isEmpty();
        mouse(picker,MouseEvent.MOUSE_MOVED,anchor.x(),anchor.y(),0);
        ((javax.swing.JButton)picker.flyout.getComponent(0)).doClick(0);
        assert picker.flyout==null;
        assert draft.spent(2)==3&&draft.rank(4)==2&&draft.history.size()==1;
        var changed=TalentCatalog.get(true).decode(draft.export(),context);
        assert changed.picks().stream().anyMatch(p->p.trait().entry()==2);
        assert changed.hero().equals(decoded.hero());
        draft.undo();
        draft.edit(choice,true);
        var empty=draft.view().nodes().stream().filter(n->n.trait().node()==2).findFirst().orElseThrow();
        assert empty.rank()==0;
        draft.choose(empty,empty.options().get(1));
        assert draft.chosen.get(2).trait().entry()==3&&draft.spent(2)==1;
        draft.undo();
        draft.undo();
        assert draft.edit(draft.nodes.get(1),true).contains("2 also reset");
        assert draft.spent(2)==0&&draft.blocked(4).contains("Spend 1");
        assert TalentCatalog.get(true).decode(draft.export(),context).picks().size()==1;
        draft.undo();
        assert draft.export().equals(loadout());
        draft.edit(draft.nodes.get(4),false);
        assert draft.spent(2)==4&&TalentCatalog.get(true).decode(draft.export(),context).picks().get(3).rank()==2;
        var runes=new TalentDraft(omnium,"7:1/rune_two:1",90);
        runes.edit(omnium.nodes().get(0),true);
        assert runes.export().equals("8:1");
        runes.undo();
        assert runes.export().equals("7:1/rune_two:1");
        assert TalentEditor.level("druid=one\nlevel=85\ncopy=two,one\n")==85;
        assert SimcDocumentation.lookup(rune,rune.indexOf('/'),context)==null;
        assert SimcDocumentation.lookup(rune,rune.indexOf('#'),context)==null;
        assert SimcDocumentation.lookup(rune,rune.indexOf('7'),context).id().equals("105");
        doc=SimcDocumentation.lookup(rune,rune.lastIndexOf('1'),context);
        assert doc.id().equals("106")&&doc.html().contains("Effect &lt;106&gt;")&&doc.html().contains("<img");
        assert SimcDocumentation.lookup("class_talents=demo_class:2",15,context).id().equals("100");
        assert SimcDocumentation.lookup("spec_talents=s102:1",15,context).id().equals("102");
        assert SimcDocumentation.lookup("spec_talents=3:0",15,context).body().contains("Disabled");
        assert SimcDocumentation.lookup(rune,0,new SpellCatalog.Context("druid","guardian",false)).body().contains("Download");
        assert WowFetch.tip("<table><table></table>Folio</table><div class=\"q\">Rune effect</div>","spell").equals("Rune effect");
        put(data,TalentCatalog.TREES,text(data,TalentCatalog.TREES)
            .replace("\"0\", { 0,","\"0\", { 104,")+
            row(4,9,3,1,0,"0",22,3).replace("\"0\", { 0,","\"0\", { 104,")+
            row(3,10,7,1,107,"Original root",21,0)+row(3,11,8,1,108,"New root",22,0)+
            row(3,12,9,1,109,"New child",22,0)+"  { 22, \"Other Hero\", 11 },\n");
        put(data,"rules-layout-druid-guardian",text(data,"rules-layout-druid-guardian")
            .replace("\"hero\":[]","\"hero\":[71]").replace("\"heroNodes\":[]","""
            "heroNodes":[{"id":7,"entries":[{"id":10}],"maxRanks":1,"prev":[],"freeNode":true},
                         {"id":8,"entries":[{"id":11}],"maxRanks":1,"prev":[],"freeNode":true,"requiresNode":2},
                         {"id":9,"entries":[{"id":12}],"maxRanks":1,"prev":[8]}]
            """));
        String original=loadout("1000");
        var editor=new TalentDraft(TalentTree.forLine("talents="+original,context),original,90);
        assert editor.heroes.size()==2;
        var view=new TreeView(editor.view(),true,editor);
        var canvas=view.new Canvas(new javax.swing.JButton(),1);
        canvas.heroChoices(editor::switchHero);
        assert canvas.getComponentCount()==2;
        var first=(javax.swing.JButton)canvas.getComponent(0);
        var second=(javax.swing.JButton)canvas.getComponent(1);
        for(double scale:new double[]{0.5,1,1.5}){
            canvas.setSize((int)(view.width*scale),(int)(view.height*scale));
            canvas.doLayout();
            assert !first.getBounds().intersects(second.getBounds());
            assert second.getY()+second.getHeight()<(view.spots.stream().filter(s->s.node().trait().tree()==3)
                .mapToInt(s->s.y()-s.r()).min().orElseThrow())*scale;
        }
        assert first.isSelected()!=second.isSelected();
        (first.isSelected()?first:second).doClick(0);
        assert editor.history.isEmpty();
        (first.isSelected()?second:first).doClick(0);
        assert editor.rank(8)==1&&editor.rank(7)==0&&editor.spent(3)==0;
        editor.edit(editor.nodes.get(9),false);
        String other=editor.export();
        var switched=editor.catalog.decode(other,context);
        assert switched.hero().equals("Other Hero")&&editor.spent(3)==1;
        assert switched.picks().stream().noneMatch(p->p.trait().subtree()==21);
        editor.switchHero("Demo Hero");
        assert editor.export().equals(original);
        editor.switchHero("Other Hero");
        assert editor.export().equals(other);
        editor.edit(editor.nodes.get(2),true);
        assert editor.heroLock().startsWith("Requires")&&editor.rank(9)==0;
        editor.undo();
        assert editor.export().equals(other);
        while(!editor.history.isEmpty())editor.undo();
        assert editor.export().equals(original);
        System.out.println("Talent import, ranks, choices, hero switches, Omnium and branch isolation passed");
    }
}
