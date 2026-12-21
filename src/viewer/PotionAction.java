package lab.simc;

import java.util.*;
import java.util.regex.*;

/** Only evaluate static potion choices. Buffs, cooldowns and encounter state belong to SimC. */
final class PotionAction {
    private static final Pattern IF=Pattern.compile("(?i),\\h*if\\h*=\\h*([^,#]*)");
    private static final Pattern TEST=Pattern.compile("potion\\.([a-z0-9_]+)(?:(=|!=|==)([01]))?");
    static boolean action(String line){
        var m=SpellFetch.ACTION.matcher(line);
        return m.find()&&m.group(1).equalsIgnoreCase("potion");
    }
    static boolean matches(String potion,String name){
        if(potion.equalsIgnoreCase(name))return true;
        int n=potion.length();
        return n>2&&potion.charAt(n-2)=='_'&&Character.isDigit(potion.charAt(n-1))
            &&potion.substring(0,n-2).equalsIgnoreCase(name);
    }
    private enum Gate { YES, NO, COMBAT, UNKNOWN }
    // A combat-only conjunct cannot change which potion the action refers to.
    private static Gate gate(String expr,String potion,int depth){
        if(depth>32||expr.isEmpty())return Gate.UNKNOWN;
        int level=0,close=-1;
        var and=new ArrayList<Integer>();
        var or=new ArrayList<Integer>();
        for(int i=0;i<expr.length();i++){
            char ch=expr.charAt(i);
            if(ch=='(')level++;
            else if(ch==')'){
                if(--level<0)return Gate.UNKNOWN;
                if(level==0&&close<0)close=i;
            }else if(level==0&&ch=='&')and.add(i);
            else if(level==0&&ch=='|')or.add(i);
        }
        if(level!=0)return Gate.UNKNOWN;
        if(!and.isEmpty()||!or.isEmpty()){
            boolean any=!or.isEmpty();
            var cuts=any?or:and;
            cuts.add(expr.length());
            int start=0;
            var parts=EnumSet.noneOf(Gate.class);
            for(int end:cuts){
                parts.add(gate(expr.substring(start,end),potion,depth+1));
                start=end+1;
            }
            if(parts.contains(Gate.UNKNOWN))return Gate.UNKNOWN;
            if(parts.size()==1)return parts.iterator().next();
            if(any)return parts.contains(Gate.YES)?Gate.YES:Gate.UNKNOWN;
            return parts.contains(Gate.NO)?Gate.NO:Gate.YES;
        }
        if(expr.startsWith("(")&&close==expr.length()-1)return gate(expr.substring(1,close),potion,depth+1);
        if(expr.equals("0"))return Gate.NO;
        if(expr.equals("1"))return Gate.YES;
        if(!expr.contains("potion."))return Gate.COMBAT;
        if(expr.startsWith("!")){
            // Negating a mixed combat expression cannot be resolved from the profile.
            if(expr.contains("&")||expr.contains("|"))return Gate.UNKNOWN;
            return switch(gate(expr.substring(1),potion,depth+1)){
                case YES->Gate.NO;
                case NO->Gate.YES;
                default->Gate.UNKNOWN;
            };
        }
        var test=TEST.matcher(expr);
        if(!test.matches())return Gate.UNKNOWN;
        boolean pass=matches(potion,test.group(1));
        if(test.group(2)!=null&&("!=".equals(test.group(2))^"0".equals(test.group(3))))pass=!pass;
        return pass?Gate.YES:Gate.NO;
    }
    record Choice(String token,Set<String> names){
        SimcItems.Item item(boolean ptr){
            var base=SimcItems.resolve("potion="+token,ptr);
            if(base==null)return null;
            String detail="Potion match: "+String.join(", ",names)+"\nCombat conditions are evaluated during simulation.";
            return new SimcItems.Item(base.kind(),base.token(),base.name(),base.rank(),base.type(),base.id(),
                base.versions(),base.image(),detail+"\n\n"+base.effect(),base.stats(),ptr);
        }
    }
    static Choice select(String line,List<Trinkets.Actor> actors){
        if(!action(line))return null;
        var m=IF.matcher(line.split("#",2)[0]);
        String expr=m.find()?m.group(1).toLowerCase(Locale.ROOT).replaceAll("\\h+",""):"1";
        if(expr.length()>4096)return null;
        var names=new TreeSet<String>();
        String selected=null;
        for(var actor:actors){
            String token=actor.potion();
            if(token.equals("disabled")||token.equals("none")||!token.matches("[a-z0-9_]+"))continue;
            var result=gate(expr,token,0);
            if(result!=Gate.YES&&result!=Gate.COMBAT)continue;
            if(selected!=null&&!selected.equals(token))return null;
            selected=token;
            names.add(actor.name());
        }
        return selected==null?null:new Choice(selected,names);
    }
}
