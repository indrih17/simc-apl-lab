package lab.simc;

import java.nio.file.*;
import java.util.*;
import static lab.simc.Simc.Kind.*;

public class SimcTest {
    static void check(String text,Map<String,Simc.Kind> expected) {
        var scan=new Simc.Scan();
        var restart=new Simc.Scan();
        var missing=new HashSet<>(expected.keySet());
        int offset=0;
        for(scan.start(text);scan.getTokenType()!=null;scan.advance()){
            int start=scan.getTokenStart(),end=scan.getTokenEnd();
            if(start!=offset||end<=start)throw new AssertionError(start);
            restart.start(text,start,text.length(),scan.getState());
            if(restart.getTokenType()!=scan.getTokenType()||restart.getTokenEnd()!=end)throw new AssertionError(start);
            String word=text.substring(start,end);
            if(expected.containsKey(word)){
                missing.remove(word);
                if(scan.getTokenType()!=expected.get(word).token)throw new AssertionError(word+" "+scan.getTokenType());
            }
            offset=end;
        }
        if(!missing.isEmpty()||offset!=text.length())throw new AssertionError(missing);
    }
    public static void main(String[] args)throws Exception {
        check("actions.future_list+=/unknown_spell,if=energy>=4.5&!talent.new_passive.enabled # note\r\n",
            Map.of("actions",HEAD,"future_list",LIST,"unknown_spell",SPELL,"energy",VALUE,"4.5",NUMBER,
                "!",LOGIC,"talent",DOMAIN,"new_passive",NAME,"enabled",FIELD,"# note",COMMENT));
        check("actions=call_action_list,name=next_list\nraid_events+=/adds,count=2\nmage=\"Test #1\"\n",
            Map.of("next_list",NAME,"adds",STRING,"count",STRING,"2",NUMBER,"\"Test #1\"",QUOTED));
        check(".x\n#\nfoo=\"\n actions += /new_skill,if=(buff.new_effect.up|rage>10)",
            Map.of("if",CONDITION,"new_skill",SPELL,"new_effect",NAME,"up",FIELD,"(",LP,")",RP));
        check("actions+=/another_spell,target_if=max:target.health,if=rage>0",
            Map.of("target_if",CONDITION,"if",CONDITION,"target",DOMAIN,"health",FIELD,"another_spell",SPELL));
        check("actions.bear+=/maul,use_off_gcd=1,if=((((buff.ravage.up))))",Map.of("bear",LIST,"+",HEAD,"=",OP,"/",DELIM,"maul",SPELL,"use_off_gcd",KEY,"buff",DOMAIN,"ravage",NAME,"up",FIELD));
        check("druid=\"Example\"\nspec=guardian\niterations=1000\nhead=helm,id=123,bonus_id=11/22,enchant_id=9",
            Map.of("druid",CLASS,"\"Example\"",QUOTED,"spec",OPTION_KEY,"guardian",STRING,"iterations",OPTION_KEY,
                "head",KEY,"id",OPTION_KEY,"bonus_id",OPTION_KEY,"enchant_id",OPTION_KEY,"123",NUMBER));
        check("$(lab_targets)=1,5\nraid_events+=/adds,count=3,first=12.5",
            Map.of("$(lab_targets)",MACRO,"5",NUMBER,"raid_events",OPTION_KEY,"+",OPTION_KEY,"adds",STRING,
                "count",STRING,"first",STRING,"12.5",NUMBER));
        check("actions+=/test,target_if=min:dot.foo.remains,if=$(test)&rage>0\nprofileset.\"test\"+=talents=ABCDE",
            Map.of(":",DELIM,"$(test)",MACRO,"profileset.\"test\"+",KEY,"target_if",CONDITION));
        String nested="actions=/test,if=(((((((x)))))))";
        check(nested,Map.of("x",VALUE));
        var scan=new Simc.Scan();
        var paint=new Simc.Paint();
        var levels=List.of(LP,LP2,LP3,LP4,LP5,LP6,LP,LP,LP6,LP5,LP4,LP3,LP2,LP);
        int i=0;
        for(scan.start(nested);scan.getTokenType()!=null;scan.advance()){
            if("()".indexOf(nested.charAt(scan.getTokenStart()))<0)continue;
            if(!Arrays.equals(paint.getTokenHighlights(scan.getTokenType()),levels.get(i++).keys))
                throw new AssertionError("Bracket color "+i);
        }
        if(i!=levels.size())throw new AssertionError(i);
        for(String arg:args)try(var files=Files.walk(Path.of(arg))){
            for(Path path:files.filter(p->p.toString().endsWith(".simc")).toList()){
                check(Files.readString(path),Map.of());
                System.out.println("OK "+path.getFileName());
            }
        }
    }
}
