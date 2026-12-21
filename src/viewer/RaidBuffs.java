package lab.simc;

import java.awt.*;
import java.awt.geom.Path2D;
import java.awt.image.BufferedImage;
import java.util.Map;
import java.util.regex.Pattern;
import javax.swing.ImageIcon;


final class RaidBuffs {
    // SimC raid auras and target debuffs. Only the option-to-spell mapping ships with the plugin.
    static final Map<String,String> IDS=Map.of(
        "bloodlust","2825", "arcane_intellect","1459", "power_word_fortitude","21562",
        "battle_shout","6673", "mystic_touch","113746", "chaos_brand","1490",
        "skyfury","462854", "mark_of_the_wild","1126", "hunters_mark","259556");
    static final Pattern LINE=Pattern.compile("(?i)^\\h*override\\.(bleeding|"+String.join("|",IDS.keySet())+
        ")\\h*=\\h*([01]?)\\h*\\\\?\\h*(?:#.*)?$");
    static final Pattern PREFIX=Pattern.compile("(?i)^\\h*override\\.([a-z_]*)$");

    static SimcItems.Item bleeding(boolean ptr){
        return new SimcItems.Item("buff","bleeding","Bleeding","0","simc","",ptr?"ptr":"live","drop",
            "Forces the target to count as bleeding without applying damage. With the override off, actual bleeds still count.",Map.of(),ptr);
    }
    static SimcItems.Item resolve(String line,boolean ptr){
        var m=LINE.matcher(line);
        if(!m.matches())return null;
        var base=SimcItems.items(ptr).getOrDefault("buff",Map.of()).get(m.group(1).toLowerCase(java.util.Locale.ROOT));
        if(base==null)return null;
        String state=switch(m.group(2)){case "1"->"  ·  Override on";case "0"->"  ·  Override off";default->"";};
        return new SimcItems.Item("buff","override."+base.token()+"="+m.group(2),base.name()+state,"0",
            base.type(),base.id(),base.versions(),base.image(),base.effect(),Map.of(),ptr);
    }
    static ImageIcon withOffBadge(ImageIcon original,int size){
        var image=new BufferedImage(size,size,BufferedImage.TYPE_INT_ARGB);
        var g=image.createGraphics();
        try{
            g.drawImage(original.getImage(),0,0,size,size,null);
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.scale(size/16.0,size/16.0);
            g.setColor(new Color(0x291418));
            g.fillOval(8,8,8,8);
            g.setColor(new Color(0xcf303c));
            g.fillOval(9,9,6,6);
            g.setColor(Color.WHITE);
            g.fillRect(10,11,4,2);
        }finally{g.dispose();}
        return new ImageIcon(image);
    }
    static ImageIcon drop(int size){
        var image=new BufferedImage(size,size,BufferedImage.TYPE_INT_ARGB);
        var g=image.createGraphics();
        try{
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
            g.scale(size/16.0,size/16.0);
            var shape=new Path2D.Double();
            shape.moveTo(8,1);
            shape.curveTo(7,4,2.5,7,2.5,10);
            shape.curveTo(2.5,17,13.5,17,13.5,10);
            shape.curveTo(13.5,7,9,4,8,1);
            g.setPaint(new GradientPaint(6,4,new Color(0xff7967),10,15,new Color(0xb51230)));
            g.fill(shape);
            g.setColor(Color.WHITE);
            g.drawArc(5,8,5,5,160,90);
        }finally{g.dispose();}
        return new ImageIcon(image);
    }
}
