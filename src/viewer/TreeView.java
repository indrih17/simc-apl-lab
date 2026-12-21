package lab.simc;

import com.intellij.ide.BrowserUtil;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.application.ModalityState;
import com.intellij.openapi.ui.popup.JBPopupFactory;
import com.intellij.ui.awt.RelativePoint;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import java.awt.event.*;
import java.awt.geom.*;
import java.awt.image.BufferedImage;
import java.io.*;
import java.util.*;
import java.util.List;
import javax.imageio.ImageIO;
import javax.swing.*;
import static lab.simc.TalentTree.*;
import static lab.simc.TalentCatalog.Trait;
import static lab.simc.WowData.text;

final class TreeView {
    static final Color BG=new Color(0x0d0e15), PANEL=new Color(0x171b26), GOLD=new Color(0xffd686),
        INK=new Color(0xeceff5), SOFT=new Color(0xa6b7cd);
    record Spot(Node node,int x,int y,int r,boolean square){}
    final Set<Integer> abilities=new HashSet<>();
    final Tree tree;
    final int width,height;
    final List<Spot> spots=new ArrayList<>();
    final Map<String,byte[]> data;
    final BufferedImage image;
    final Graphics2D g;
    final boolean wide;
    final TalentDraft draft;
    TreeView(Tree tree,boolean wide){
        this(tree,wide,null);
    }
    TreeView(Tree tree,boolean wide,TalentDraft draft){
        this.draft=draft;
        this.tree=tree;
        this.wide=wide;
        width=tree.omnium()?(wide?660:464):(wide?1020:464);
        height=tree.omnium()?(wide?508:392):(wide?530:470);
        data=SpellCatalog.data(tree.ptr());
        String json=text(data,"rules-"+layoutKey(tree.profile()));
        if(!tree.omnium()&&!json.isEmpty())try{
            var spec=com.google.gson.JsonParser.parseString(json).getAsJsonObject();
            for(String section:List.of("classNodes","specNodes","heroNodes")){
                if(!spec.has(section))continue;
                for(var node:spec.getAsJsonArray(section))for(var value:node.getAsJsonObject().getAsJsonArray("entries")){
                    var entry=value.getAsJsonObject();
                    if(entry.has("id")&&entry.has("type")&&entry.get("type").getAsString().equals("active"))
                        abilities.add(entry.get("id").getAsInt());
                }
            }
        }catch(com.google.gson.JsonParseException|IllegalStateException ignored){
            // Older caches can still display the tree without active/passive metadata.
            abilities.clear();
        }
        image=new BufferedImage(width*2,height*2,BufferedImage.TYPE_INT_RGB);
        g=image.createGraphics();
        g.scale(2,2);
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BICUBIC);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING,RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        g.setPaint(new GradientPaint(0,0,new Color(0x10121a),width,height,BG));
        g.fillRect(0,0,width,height);
        if(tree.omnium())runes();
        else if(wide){
            section(1,10,10,375,510);
            section(3,395,10,230,510);
            section(2,635,10,375,510);
        }else{
            section(1,4,4,226,307);
            section(2,234,4,226,307);
            section(3,4,315,456,151);
        }
        for(var spot:spots)paintNode(spot);
        g.dispose();
    }
    void label(String value,int x,int y,int size,Color color,boolean center){
        g.setFont(new Font("Dialog",Font.BOLD,size));
        g.setColor(color);
        g.drawString(value,x-(center?g.getFontMetrics().stringWidth(value)/2:0),y);
    }
    static String title(String name){
        var parts=name.replace('_',' ').split(" ");
        for(int i=0;i<parts.length;i++)if(!parts[i].isEmpty())
            parts[i]=Character.toUpperCase(parts[i].charAt(0))+parts[i].substring(1);
        return String.join(" ",parts);
    }
    void card(int x,int y,int w,int h){
        g.setPaint(new GradientPaint(x,y,PANEL,x,y+h,BG));
        g.fillRoundRect(x,y,w,h,14,14);
        g.setColor(new Color(0x282e3a));
        g.drawRoundRect(x,y,w,h,14,14);
    }
    boolean canSwitchHero(){
        return wide&&!tree.omnium()&&draft!=null&&draft.heroes.size()>1&&draft.budget[3]>0;
    }
    Rectangle heroHeader;
    void section(int kind,int x,int y,int w,int h){
        var nodes=tree.nodes().stream().filter(n->n.trait().tree()==kind).toList();
        boolean picker=kind==3&&canSwitchHero();
        if(nodes.isEmpty()&&!picker)return;
        if(picker)heroHeader=new Rectangle(x+10,y+39,w-20,78);
        card(x,y,w,h);
        String[] parts=tree.profile().split(" ");
        String name=picker?"Hero Talents":kind==3?tree.hero():title(parts[kind-1]);
        int selected=(int)nodes.stream().filter(n->n.rank()>0).count();
        boolean low=kind==3&&!wide;
        if(low){
            label("HERO TALENTS",x+20,y+48,10,SOFT,false);
            label(name,x+20,y+73,15,GOLD,false);
            label(selected+" / "+nodes.size()+" nodes",x+20,y+96,11,SOFT,false);
        }else{
            label(name,x+12,y+(wide?27:19),wide?16:12,GOLD,false);
            int spent=draft==null?selected:draft.spent(kind),total=draft==null?nodes.size():draft.budget[kind];
            label(draft!=null&&draft.readOnly.contains(kind)?"Locked":spent+"/"+total,x+w-(wide?34:27),y+(wide?27:19),wide?13:10,
                draft==null?SOFT:spent<total?GOLD:new Color(0x71edab),true);
        }
        int minX=nodes.stream().mapToInt(n->n.pos().x()).min().orElse(0);
        int maxX=nodes.stream().mapToInt(n->n.pos().x()).max().orElse(0);
        int minY=nodes.stream().mapToInt(n->n.pos().y()).min().orElse(0);
        int maxY=nodes.stream().mapToInt(n->n.pos().y()).max().orElse(0);
        int centerX=x+(low?315:w/2),top=low?18:wide?63:43;
        int available=low?185:w-(wide?52:38);
        double dx=available/(double)Math.max(1,maxX-minX);
        int range=h-top-(wide?31:20);
        if(kind==3&&wide){top+=79;range=253;}
        double dy=range/(double)Math.max(1,maxY-minY);
        Map<Integer,Spot> map=new HashMap<>();
        for(Node n:nodes){
            int px=centerX+(int)Math.round((n.pos().x()-(minX+maxX)/2.0)*dx);
            int py=y+top+(int)Math.round((n.pos().y()-minY)*dy);
            var spot=new Spot(n,px,py,wide?14:8,abilities.contains(n.trait().entry()));
            map.put(n.trait().node(),spot);
            spots.add(spot);
        }
        // Paint selected paths last so unspent alternatives cannot obscure them.
        for(boolean active:new boolean[]{false,true})for(var from:map.values())for(int id:from.node.pos().next()){
            var to=map.get(id);
            if(to!=null&&active==(from.node.rank()>0&&to.node.rank()>0))
                branch(from.x,from.y,to.x,to.y,active);
        }
        if(!tree.layout()&&wide&&kind==1)
            label("Refresh data to load branches",x+w/2,y+h-5,10,GOLD,true);
        if(kind==3&&wide){
            if(!picker)label("HERO TALENTS",centerX,y+88,11,SOFT,true);
            else if(nodes.isEmpty())label("Choose a hero tree above",centerX,y+245,13,SOFT,true);
            label(draft==null?"Hover to inspect":"Left click to add or switch",centerX,y+447,12,INK,true);
            label(draft==null?"Click to pin details":"Right click to refund",centerX,y+469,12,SOFT,true);
        }
    }
    void branch(int x,int y,int endX,int endY,boolean on){
        g.setStroke(new BasicStroke(wide?(on?1.8f:1.35f):(on?1.2f:1f),BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
        g.setColor(on?new Color(0xbb9746):new Color(0x424652));
        g.drawLine(x,y,endX,endY);
    }
    void runes(){
        card(4,4,width-8,height-8);
        label("Omnium Folio",20,29,16,GOLD,false);
        label(tree.nodes().stream().filter(n->n.rank()>0).count()+" selected",width-94,28,12,SOFT,false);
        var rows=new TreeMap<Integer,List<Node>>();
        for(var n:tree.nodes())rows.computeIfAbsent(n.trait().row(),k->new ArrayList<>()).add(n);
        int y=wide?77:62,step=(height-y-38)/Math.max(1,rows.size()-1);
        List<Spot> prev=List.of();
        for(var row:rows.values()){
            var current=new ArrayList<Spot>();
            int spacing=Math.min(wide?132:93,(width-32)/row.size());
            for(int i=0;i<row.size();i++){
                var spot=new Spot(row.get(i),width/2+(2*i-row.size()+1)*spacing/2,y,wide?20:14,false);
                current.add(spot);
                spots.add(spot);
            }
            // Connect row groups through a common rail. The DBC lists choices, not pairwise prerequisites.
            if(!prev.isEmpty()){
                int mid=y-step/2;
                boolean connected=prev.stream().anyMatch(a->a.node.rank()>0)
                    &&current.stream().anyMatch(a->a.node.rank()>0);
                for(boolean on:new boolean[]{false,true}){
                    if(on&&!connected)break;
                    int left=width,right=0;
                    for(var lane:List.of(prev,current))for(var a:lane){
                        if(on&&a.node.rank()==0)continue;
                        left=Math.min(left,a.x);
                        right=Math.max(right,a.x);
                        branch(a.x,a.y,a.x,mid,on);
                    }
                    branch(left,mid,right,mid,on);
                }
            }
            prev=current;
            y+=step;
        }
    }
    static Shape shape(Spot p,int r){
        int x=p.x,y=p.y;
        if(p.node.choice()){
            Polygon poly=new Polygon();
            for(int i=0;i<8;i++){
                double angle=Math.PI*(i+0.5)/4;
                poly.addPoint(x+(int)Math.round(Math.cos(angle)*r*1.07),y+(int)Math.round(Math.sin(angle)*r*1.07));
            }
            return poly;
        }
        return p.square||p.node.trait().type()==1?new RoundRectangle2D.Double(x-r,y-r,r*2,r*2,6,6):
            new Ellipse2D.Double(x-r,y-r,r*2,r*2);
    }
    void paintNode(Spot p){
        int x=p.x,y=p.y,r=p.r;
        var n=p.node;
        boolean active=n.rank()>0;
        boolean available=draft!=null&&!active&&draft.reason(n).isEmpty();
        g.setColor(new Color(0x07080b));
        g.fill(shape(p,r+(wide?2:1)));
        Shape rim=shape(p,r);
        g.setColor(BG);g.fill(rim);
        String icon=text(data,n.trait().spell()+".icon");
        var img=icon.isEmpty()?null:SimcDocumentation.icon(icon,tree.ptr());
        var clip=g.getClip();
        g.clip(rim);
        if(img!=null){
            if(active)g.drawImage(img,x-r,y-r,2*r,2*r,null);
            else{
                // Desaturate only the small rendered icon, leaving the shared source untouched.
                var gray=new BufferedImage(4*r,4*r,BufferedImage.TYPE_BYTE_GRAY);
                var tile=gray.createGraphics();
                tile.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                tile.drawImage(img,0,0,4*r,4*r,null);
                tile.dispose();
                g.drawImage(gray,x-r,y-r,2*r,2*r,null);
                g.setColor(new Color(available?0x36101521:0x75101521,true));
                g.fill(rim);
            }
        }else label(n.trait().name().substring(0,1),x,y+4,wide?13:10,active?GOLD:SOFT,true);
        g.setClip(clip);
        g.setStroke(new BasicStroke(active||available?(wide?1.65f:1.2f):1));
        g.setColor(active?(n.rank()==n.max()?new Color(0xf4cc58):new Color(0x71edab)):available?new Color(0x58e6b2):new Color(0x656773));
        g.draw(rim);
        if(n.choice()){
            int size=wide?7:3;
            Color arrow=active?GOLD:available?new Color(0x71edab):SOFT;
            for(int side:new int[]{-1,1}){
                int base=x+side*(r+(wide?2:1));
                var triangle=new Polygon(new int[]{base,base+side*size,base},new int[]{y-size,y,y+size},3);
                g.setStroke(new BasicStroke(wide?2.5f:1.5f));
                g.setColor(BG);
                g.draw(triangle);
                g.setColor(arrow);
                g.fill(triangle);
            }
        }
        if(active&&n.max()>1){
            String rank=n.rank()+"/"+n.max();
            int d=wide?10:8,bx=x+r/2,by=y+r-1;
            g.setColor(new Color(0x08090c));g.fillRoundRect(bx-d,by-(wide?6:5),2*d,wide?13:10,4,4);
            label(rank,bx,by+(wide?4:3),wide?10:8,n.rank()==n.max()?INK:new Color(0x71edab),true);
        }
        if(tree.omnium()){
            String name=n.trait().name().replaceFirst("^Rune of (the )?","").replace("Void-Touched ","Void ");
            if(!wide)name=name.replace("Masterful Cunning","Mastery").replace("Versatile Warrior","Versatility");
            int baseline=y+r+(wide?14:11);
            g.setFont(new Font("Dialog",Font.BOLD,wide?11:9));
            int half=g.getFontMetrics().stringWidth(name)/2+4;
            g.setColor(BG);g.fillRoundRect(x-half,baseline-11,half*2,14,4,4);
            label(name,x,baseline,wide?11:9,active?GOLD:SOFT,true);
        }
    }

    String html(){
        try{
            var output=new ByteArrayOutputStream();
            ImageIO.write(image,"png",output);
            return "<img width='"+width+"' height='"+height+"' src='data:image/png;base64,"
                +Base64.getEncoder().encodeToString(output.toByteArray())+"'>";
        }catch(IOException e){return "";}
    }
    private record Preview(TalentCatalog catalog,String key,String value,SpellCatalog.Context context){}
    private static final Map<Preview,String> previews=new LinkedHashMap<>(16,.75f,true){
        protected boolean removeEldestEntry(Map.Entry<Preview,String> e){return size()>12;}
    };
    static void reset(){synchronized(previews){previews.clear();}}
    static String preview(TalentCatalog catalog,String key,String value,SpellCatalog.Context context,Map<String,byte[]> data){
        Preview id=new Preview(catalog,key,value,context);
        synchronized(previews){
            String existing=previews.get(id);
            if(existing!=null)return existing;
        }
        var tree=TalentTree.build(catalog,key,value,context,data);
        String result=new TreeView(tree,false).html();
        if(!loaded(tree,data))
            result+="<br><small>Click the download arrow to load this tree.</small>";
        else if(!tree.layout())result+="<br><small>Use Refresh data in the tree window to load connections.</small>";
        synchronized(previews){previews.put(id,result);}
        return result;
    }

    static Icon marker(){
        return new Icon(){
            public int getIconWidth(){return JBUI.scale(16);}
            public int getIconHeight(){return getIconWidth();}
            public void paintIcon(Component c,Graphics graphics,int x,int y){
                Graphics2D g=(Graphics2D)graphics.create();
                g.translate(x,y);
                g.scale(getIconWidth()/16.0,getIconHeight()/16.0);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(new Color(0xd19c44));g.setStroke(new BasicStroke(1.7f));
                g.drawLine(8,3,3,12);g.drawLine(8,3,13,12);
                for(Point p:List.of(new Point(8,3),new Point(3,12),new Point(13,12))){
                    g.setColor(new Color(0x282e3a));g.fillOval(p.x-3,p.y-3,6,6);
                    g.setColor(GOLD);g.drawOval(p.x-2,p.y-2,4,4);
                }
                g.dispose();
            }
        };
    }

    String description(Trait trait){
        if(tree.omnium())return SimcDocumentation.runeText(text(data,trait.spell()+".talent"));
        String[] parts=tree.profile().split(" ");
        return SimcDocumentation.talentDescription(trait,new SpellCatalog.Context(parts[0],parts[1],tree.ptr()));
    }

    private static String selectedLabel(){
        return "<font color='#71edab'><b>Selected</b></font>";
    }

    JPanel choices(Node node,java.util.function.Consumer<Trait> select,java.util.function.Consumer<Trait> preview){
        var menu=new JPanel(new GridLayout(1,0));
        menu.setBackground(BG);
        menu.setBorder(BorderFactory.createLineBorder(new Color(0x887044),JBUI.scale(1),true));
        String lock=node.rank()==0||draft.readOnly.contains(node.trait().tree())?draft.reason(node):"";
        for(Trait option:node.options()){
            boolean selected=node.rank()>0&&node.trait().equals(option);
            String icon=text(data,option.spell()+".icon");
            var img=icon.isBlank()?null:SimcDocumentation.icon(icon,tree.ptr());
            var item=new JButton(option.name()){
                @Override public Dimension getPreferredSize(){return JBUI.size(58,58);}
                @Override protected void paintComponent(Graphics graphics){
                    Graphics2D g=(Graphics2D)graphics.create();
                    g.scale(getWidth()/58.,getHeight()/58.);
                    g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                    g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                    boolean hover=getModel().isRollover()||hasFocus();
                    Color rim=selected?GOLD:isEnabled()?new Color(0x78b5cb):SOFT;
                    g.setPaint(new RadialGradientPaint(29,29,36,new float[]{0,1},
                        new Color[]{hover?Color.WHITE:selected?new Color(0xc98a26):new Color(0x395069),BG}));
                    g.fillRect(0,0,58,58);
                    var spot=new Spot(node,29,29,20,false);
                    Shape edge=shape(spot,20);
                    g.setColor(BG);
                    g.fill(edge);
                    if(img!=null){
                        var clip=g.getClip();
                        g.clip(edge);
                        g.drawImage(img,9,9,40,40,null);
                        g.setClip(clip);
                    }else{
                        g.setColor(INK);
                        g.setFont(new Font("Dialog",Font.BOLD,18));
                        String letter=option.name().isBlank()?"?":option.name().substring(0,1);
                        g.drawString(letter,29-g.getFontMetrics().stringWidth(letter)/2,36);
                    }
                    g.setColor(hover?Color.WHITE:rim);
                    g.setStroke(new BasicStroke(2));
                    g.draw(edge);
                    if(selected){
                        g.setStroke(new BasicStroke(1));
                        g.setColor(GOLD);
                        g.draw(shape(spot,23));
                        g.fillOval(36,36,18,18);
                        g.setColor(BG);
                        g.setStroke(new BasicStroke(2.4f,BasicStroke.CAP_ROUND,BasicStroke.JOIN_ROUND));
                        g.drawPolyline(new int[]{40,44,50},new int[]{45,49,41},3);
                    }
                    g.dispose();
                }
            };
            item.setBorderPainted(false);
            item.setRolloverEnabled(true);
            item.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
            item.setEnabled(lock.isEmpty());
            item.addMouseListener(new MouseAdapter(){
                @Override public void mouseEntered(MouseEvent e){preview.accept(option);}
            });
            item.addActionListener(e->select.accept(option));
            menu.add(item);
        }
        return menu;
    }

    BufferedImage heroIcon(Trait selector){
        var root=draft.catalog.traits.stream().filter(t->t.tree()==3&&t.subtree()==selector.subtree()
            &&t.cls().equals(selector.cls())&&!t.spell().equals("0"))
            .min(Comparator.comparingInt(Trait::row)).orElse(selector);
        String key=text(data,root.spell()+".icon");
        return key.isEmpty()?null:SimcDocumentation.icon(key,tree.ptr());
    }

    final class Canvas extends JComponent {
        void heroChoices(java.util.function.Consumer<String> select){
            if(heroHeader==null)return;
            draft.heroes.forEach((name,selector)->{
                boolean active=name.equals(tree.hero());
                var icon=heroIcon(selector);
                var button=new JButton(name){
                    @Override protected void paintComponent(Graphics graphics){
                        Graphics2D g=(Graphics2D)graphics.create();
                        g.scale(getWidth()/210.,getHeight()/36.);
                        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                        g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
                        boolean hover=getModel().isRollover()||hasFocus();
                        g.setColor(active?new Color(0x392f21):hover?new Color(0x303d52):new Color(0x202633));
                        g.fillRoundRect(1,1,208,34,10,10);
                        g.setColor(hasFocus()?Color.WHITE:active?GOLD:hover?SOFT:new Color(0x394252));
                        g.setStroke(new BasicStroke(active||hasFocus()?2:1));
                        g.drawRoundRect(1,1,208,34,10,10);
                        if(icon!=null)g.drawImage(icon,6,5,26,26,null);
                        int left=icon==null?12:40;
                        g.setFont(new Font("Dialog",Font.BOLD,13));
                        while(g.getFontMetrics().stringWidth(name)>200-left&&g.getFont().getSize()>9)
                            g.setFont(g.getFont().deriveFont(g.getFont().getSize2D()-1));
                        g.setColor(active?GOLD:INK);
                        g.drawString(name,left,23);
                        g.dispose();
                    }
                };
                button.setOpaque(false);
                button.setBorderPainted(false);
                button.setContentAreaFilled(false);
                button.setRolloverEnabled(true);
                button.setSelected(active);
                button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
                button.setToolTipText((active?"Selected: ":"Switch to ")+name);
                button.addActionListener(e->{if(!active)select.accept(name);});
                add(button);
            });
        }
        @Override public void doLayout(){
            if(flyout!=null)positionChoices();
            if(heroHeader==null)return;
            double sx=getWidth()/(double)width,sy=getHeight()/(double)height;
            int step=(heroHeader.height+6)/draft.heroes.size(),i=0;
            for(Component button:getComponents())if(button!=flyout){
                button.setBounds((int)(heroHeader.x*sx),(int)((heroHeader.y+i*step)*sy),
                    (int)(heroHeader.width*sx),(int)((step-6)*sy));
                i++;
            }
        }
        JPanel flyout;
        Spot expanded;
        void positionChoices(){
            var size=flyout.getPreferredSize();
            int x=expanded.x*getWidth()/width-size.width/2;
            int y=expanded.y*getHeight()/height-size.height/2;
            flyout.setBounds(Math.max(0,Math.min(x,getWidth()-size.width)),
                Math.max(0,Math.min(y,getHeight()-size.height)),size.width,size.height);
            flyout.doLayout();
        }
        void closeChoices(){
            if(flyout==null)return;
            remove(flyout);
            flyout=null;
            hideTip();
            expanded=null;
            revalidate();
            repaint();
        }
        void showChoices(Spot spot){
            if(expanded==spot)return;
            closeChoices();
            expanded=spot;
            flyout=choices(spot.node,t->{closeChoices();choose.accept(spot.node,t);},t->showTip(spot,t));
            var mouse=new MouseAdapter(){
                @Override public void mouseExited(MouseEvent e){
                    if(expanded==spot&&!flyout.contains(SwingUtilities.convertPoint(e.getComponent(),e.getPoint(),flyout)))
                        closeChoices();
                }
                @Override public void mouseClicked(MouseEvent e){
                    if(edit!=null&&SwingUtilities.isRightMouseButton(e)){
                        closeChoices();
                        edit.accept(spot.node,true);
                    }
                }
            };
            flyout.addMouseListener(mouse);
            for(Component item:flyout.getComponents())item.addMouseListener(mouse);
            add(flyout,0);
            positionChoices();
            showTip(spot,spot.node.trait());
            revalidate();
            repaint();
        }
        Spot at(MouseEvent event){
            double x=event.getX()*(double)width/getWidth(),y=event.getY()*(double)height/getHeight();
            for(var spot:spots){
                if(Point.distance(spot.x,spot.y,x,y)<=spot.r+3)return spot;
                if(choose!=null&&spot.node.choice()&&Math.abs(y-spot.y)<=7&&Math.abs(x-spot.x)<=spot.r+9)return spot;
            }
            return null;
        }
        java.util.function.BiConsumer<Node,Boolean> edit;
        java.util.function.BiConsumer<Node,Trait> choose;
        Spot hovered,pinned;
        final JLabel detail=new JLabel();
        boolean tipVisible;
        TalentValues.Stats stats;
        final JButton open;
        Trait current;
        Canvas(JButton open,double scale){
            this.open=open;
            detail.setForeground(INK);
            detail.setBackground(new Color(0x101522));
            detail.setOpaque(true);
            detail.setFont(detail.getFont().deriveFont(Font.PLAIN));
            detail.setBorder(BorderFactory.createCompoundBorder(
                BorderFactory.createLineBorder(new Color(0xb19357)),JBUI.Borders.empty(9,12)));
            setPreferredSize(new Dimension((int)(width*scale),(int)(height*scale)));
            var mouse=new MouseAdapter(){
                public void mouseMoved(MouseEvent event){
                    if(flyout!=null&&flyout.getBounds().contains(event.getPoint()))return;
                    closeChoices();
                    Spot found=at(event);
                    if(choose!=null&&found!=null&&found.node.choice())showChoices(found);
                    else if(pinned==null){
                        if(found==null)hideTip();
                        else if(!tipVisible||hovered!=found)showTip(found,found.node.trait());
                    }
                    setCursor(Cursor.getPredefinedCursor(found!=null?Cursor.HAND_CURSOR:Cursor.DEFAULT_CURSOR));
                }
                public void mouseExited(MouseEvent e){
                    if(flyout!=null&&!flyout.getBounds().contains(e.getPoint()))closeChoices();
                    if(flyout==null&&pinned==null)hideTip();
                }
                public void mouseClicked(MouseEvent e){
                    if(SwingUtilities.isLeftMouseButton(e)||edit!=null&&SwingUtilities.isRightMouseButton(e)){
                        var spot=at(e);
                        if(spot!=null){
                            if(choose!=null&&spot.node.choice()&&SwingUtilities.isLeftMouseButton(e)){
                                showChoices(spot);
                                return;
                            }
                            if(edit!=null){edit.accept(spot.node,SwingUtilities.isRightMouseButton(e));return;}
                            pinned=spot==pinned?null:spot;
                            showTip(spot,spot.node.trait());
                            return;
                        }
                        pinned=null;
                        hideTip();
                    }
                }
            };
            addMouseListener(mouse);addMouseMotionListener(mouse);
            open.addActionListener(e->showSpell());
            spots.stream().filter(s->s.node.rank()>0).findFirst().ifPresent(this::inspect);
        }
        void showSpell(){
            if(current!=null&&!current.spell().equals("0"))
                BrowserUtil.browse("https://www.wowhead.com/"+(tree.ptr()?"ptr-2/":"")+"spell="+current.spell());
        }
        void inspect(Spot spot){
            inspect(spot,spot.node.trait());
        }
        void hideTip(){
            if(!tipVisible)return;
            tipVisible=false;
            hovered=null;
            repaint();
        }
        void showTip(Spot spot,Trait option){
            tipVisible=true;
            inspect(spot,option);
        }
        void inspect(Spot spot,Trait option){
            hovered=spot;
            var node=spot.node;
            current=option;
            String description=description(current);
            String state=node.rank()==0||!node.trait().equals(option)?"Not selected":tree.omnium()||node.choice()?selectedLabel():"Rank "+node.rank()+" / "+node.max();
            if(draft!=null){
                String why=draft.reason(node);
                if(node.choice()&&!draft.readOnly.contains(current.tree())&&(node.rank()>0||why.isEmpty()))why="Click an icon to select";
                if(why.isEmpty())why=node.rank()>0&&tree.omnium()?"Right click to refund":"Available";
                state+=" &middot; "+com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(why);
            }
            String other=node.options().stream().filter(t->!t.name().equals(current.name())).map(Trait::name)
                .distinct().collect(java.util.stream.Collectors.joining(", "));
            String name=com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(current.name());
            String desc=TalentValues.annotate(com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(description),stats,current.spell());
            String alt=other.isEmpty()||flyout!=null?"":"<br>Alternative: "+com.intellij.openapi.util.text.StringUtil.escapeXmlEntities(other);
            detail.setText("<html><div style='width:245px'><font color='#ffd686'><b>"+name+"</b></font><br>"+
                "<font color='#acc2de'>"+(pinned!=null?"Pinned &middot; ":"")+state+alt+"</font>"+
                "<div style='margin-top:5px'>"+(desc.isBlank()?"Use Refresh data to load missing details.":desc)+"</div></div></html>");
            detail.setSize(detail.getPreferredSize());
            open.setEnabled(!current.spell().equals("0"));
            open.setToolTipText("Open "+current.name()+" on Wowhead");
            repaint();
        }
        Rectangle tipBounds(){
            int gap=JBUI.scale(9);
            int x=hovered.x*getWidth()/width,y=hovered.y*getHeight()/height;
            int radius=(hovered.r+4)*getWidth()/width;
            Rectangle anchor=flyout!=null?flyout.getBounds():new Rectangle(x-radius,y-radius,2*radius,2*radius);
            int right=anchor.x+anchor.width+gap,left=anchor.x-gap;
            int room=Math.max(left,getWidth()-right);
            double scale=Math.min(1,Math.min(room/(double)detail.getWidth(),getHeight()/(double)detail.getHeight()));
            int w=(int)(detail.getWidth()*scale),h=(int)(detail.getHeight()*scale);
            return new Rectangle(right+w<=getWidth()?right:left-w,Math.max(0,Math.min(y-JBUI.scale(18),getHeight()-h)),w,h);
        }
        // Paint above the choice buttons without intercepting their mouse events.
        @Override protected void paintChildren(Graphics graphics){
            super.paintChildren(graphics);
            if(!tipVisible||hovered==null)return;
            Rectangle box=tipBounds();
            if(box.isEmpty())return;
            Graphics2D g=(Graphics2D)graphics.create();
            g.translate(box.x,box.y);
            g.scale(box.width/(double)detail.getWidth(),box.height/(double)detail.getHeight());
            detail.paint(g);
            g.dispose();
        }
        @Override protected void paintComponent(Graphics graphics){
            Graphics2D g=(Graphics2D)graphics.create();
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION,RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g.drawImage(image,0,0,getWidth(),getHeight(),null);
            if(hovered!=null){
                g.scale(getWidth()/(double)width,getHeight()/(double)height);
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING,RenderingHints.VALUE_ANTIALIAS_ON);
                g.setColor(Color.WHITE);g.setStroke(new BasicStroke(2));
                g.draw(shape(hovered,hovered.r+3));
            }
            g.dispose();
        }
    }

    static void scheduleEditor(Runnable edit,java.util.function.BiConsumer<Runnable,ModalityState> queue){
        // The dialog inherits write safety from the task that opens it.
        queue.accept(edit,ModalityState.nonModal());
    }

    static void show(MouseEvent event,Tree tree,java.util.function.Consumer<Canvas> loadStats,Runnable edit,Runnable refresh){
        var view=new TreeView(tree,true);
        var panel=new JPanel(new BorderLayout());
        Rectangle screen=event.getComponent().getGraphicsConfiguration().getBounds();
        double scale=Math.min(JBUI.scale(1f),Math.min((screen.width-70.0)/view.width,(screen.height-220.0)/view.height));
        var open=new JButton("Wowhead");
        var canvas=view.new Canvas(open,Math.max(.5,scale));
        panel.add(canvas,BorderLayout.CENTER);
        JPanel actions=new JPanel(new FlowLayout(FlowLayout.RIGHT,6,5));
        JButton change=new JButton("Edit talents");
        actions.add(change);
        actions.add(open);
        JButton reload=new JButton("Refresh data");
        actions.add(reload);
        panel.add(actions,BorderLayout.SOUTH);
        String header=(tree.omnium()?"Omnium Folio":title(tree.profile()))+"  ·  "+(tree.ptr()?"PTR ":"Live ")+text(view.data,"build");
        var popup=JBPopupFactory.getInstance().createComponentPopupBuilder(panel,open)
            .setTitle(header).setMovable(true).setFocusable(true).setRequestFocus(true)
            .setCancelKeyEnabled(true).setCancelOnClickOutside(true).createPopup();
        reload.addActionListener(e->{popup.cancel();if(WowSettings.allows(WowData.Group.SPELLS))refresh.run();});
        change.addActionListener(e->{
            popup.cancel();
            scheduleEditor(edit,ApplicationManager.getApplication()::invokeLater);
        });
        popup.show(new RelativePoint(event.getComponent(),event.getPoint()));
        loadStats.accept(canvas);
    }
}
