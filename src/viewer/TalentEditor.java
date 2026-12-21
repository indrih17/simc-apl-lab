package lab.simc;

import com.intellij.openapi.command.WriteCommandAction;
import com.intellij.openapi.editor.Document;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.ui.DialogWrapper;
import com.intellij.openapi.ui.Messages;
import com.intellij.psi.*;
import com.intellij.util.ui.JBUI;
import java.awt.*;
import java.awt.datatransfer.StringSelection;
import java.util.regex.Pattern;
import javax.swing.*;
import static lab.simc.TalentCatalog.*;

final class TalentEditor extends DialogWrapper {
    final PsiFile file;
    final Document doc;
    final long stamp;
    final int start,end;
    final TalentDraft draft;
    final JPanel panel=new JPanel(new BorderLayout(0,6));
    final JPanel center=new JPanel(new BorderLayout());
    final JLabel status=new JLabel(),notice=new JLabel();
    final JPanel buttons=new JPanel(new FlowLayout(FlowLayout.RIGHT,5,0));
    final JButton undo=new JButton("Undo"),reset=new JButton("Reset"),copy=new JButton("Copy string");
    final double scale;

    static int level(String prefix){
        int result=0;
        var settings=Pattern.compile("(?im)^\\h*(level|"+String.join("|",WowData.CLASSES)+")\\h*=\\h*([^#\\r\\n]+)").matcher(prefix);
        while(settings.find()){
            if(!settings.group(1).equalsIgnoreCase("level"))result=0;
            else{
                try{result=Integer.parseInt(settings.group(2).strip());}
                catch(NumberFormatException e){throw new IllegalArgumentException("Expected a numeric character level.");}
            }
        }
        return result;
    }
    static void open(PsiElement e,Document doc,String source,TalentTree.Tree tree){
        if(!e.isValid())return;
        var file=e.getContainingFile();
        int at=e.getTextOffset();
        var m=LINE.matcher(source);
        if(!m.find()||!doc.getText().startsWith(source,at)||doc.getLineEndOffset(doc.getLineNumber(at))!=at+source.length()){
            Messages.showWarningDialog(file.getProject(),"The line changed. Reopen the tree.","Talent Editor");
            return;
        }
        try{
            if(source.substring(0,m.start(2)).contains("+"))throw new IllegalArgumentException("Open a complete assignment to edit talents.");
            if(TalentCatalog.get(tree.ptr())==null)
                throw new IllegalArgumentException("Refresh talent data and reopen the tree.");
            var draft=new TalentDraft(tree,value(m),level(doc.getText().substring(0,at)));
            new TalentEditor(file,doc,at+m.start(2),draft).show();
        }catch(IllegalArgumentException ex){
            Messages.showWarningDialog(file.getProject(),ex.getMessage(),"Talent Editor");
        }
    }
    TalentEditor(PsiFile file,Document doc,int start,TalentDraft draft){
        super(file.getProject());
        this.file=file;
        this.doc=doc;
        this.draft=draft;
        this.start=start;
        end=start+draft.source.length();
        stamp=doc.getModificationStamp();
        var tree=draft.original;
        setTitle((tree.omnium()?"Omnium Folio":TreeView.title(tree.profile()))+"  ·  "+(tree.ptr()?"PTR":"Live")
            +(draft.level>0?"  ·  Level "+draft.level:""));
        setOKButtonText("Apply");
        var bounds=GraphicsEnvironment.getLocalGraphicsEnvironment().getMaximumWindowBounds();
        scale=Math.max(.5,Math.min(JBUI.scale(1f),Math.min((bounds.width-100)/1020.,(bounds.height-JBUI.scale(265))/530.)));
        var top=new JPanel(new BorderLayout());
        top.add(status,BorderLayout.WEST);
        top.add(buttons,BorderLayout.EAST);
        panel.add(top,BorderLayout.NORTH);
        panel.add(center,BorderLayout.CENTER);
        panel.add(notice,BorderLayout.SOUTH);
        notice.setPreferredSize(new Dimension(100,JBUI.scale(22)));
        undo.addActionListener(e->{draft.undo();render("Change undone.",null);});
        reset.addActionListener(e->{while(!draft.history.isEmpty())draft.undo();render("Original selection restored.",null);});
        copy.addActionListener(e->{
            try{
                CopyPasteManager.getInstance().setContents(new StringSelection(draft.export()));
                message("Copied to clipboard.");
            }catch(IllegalArgumentException ex){message(ex.getMessage());}
        });
        init();
        render("",null);
    }
    @Override protected JComponent createCenterPanel(){return panel;}
    void message(String text){
        String hint=draft.original.omnium()?"Left click to choose a rune. Right click to remove it.":
            "Hover over an octagon to see both talents. Click an icon to select it.";
        notice.setText(text.isEmpty()?hint:text);
        notice.setToolTipText(notice.getText());
    }
    void render(String msg,TalentTree.Node focus){
        var view=new TreeView(draft.view(),true,draft);
        JButton wow=new JButton("Wowhead");
        var canvas=view.new Canvas(wow,scale);
        if(doc.getModificationStamp()==stamp&&draft.heroLock().isEmpty()){
            try{
                TalentValues.request(file.getProject(),canvas,doc.getText(),start,draft.original.ptr(),
                    draft.export(),draft.original.omnium()?"omnium_talents":"talents");
            }catch(IllegalArgumentException ignored){ /* An incomplete draft can still be inspected. */ }
        }
        buttons.removeAll();
        buttons.add(wow);buttons.add(undo);buttons.add(reset);buttons.add(copy);
        buttons.revalidate();
        buttons.repaint();
        canvas.heroChoices(name->{
            try{
                draft.switchHero(name);
                render("Selected "+name+". "+(draft.budget[3]-draft.spent(3))+" hero points remaining.",null);
            }catch(IllegalArgumentException ex){
                message(ex.getMessage());
            }
        });
        canvas.choose=(node,option)->{
            int count=draft.history.size();
            String feedback=draft.choose(node,option);
            if(count==draft.history.size())message(feedback);
            else render(feedback,node);
        };
        canvas.edit=(node,remove)->{
            int count=draft.history.size();
            String feedback=draft.edit(node,remove);
            if(count==draft.history.size())message(feedback);
            else render(feedback,node);
        };
        if(focus!=null)view.spots.stream().filter(s->s.node().trait().node()==focus.trait().node()
            &&(!draft.original.omnium()||s.node().trait()==focus.trait())).findFirst().ifPresent(canvas::inspect);
        center.removeAll();
        center.add(canvas,BorderLayout.CENTER);
        int left=0;
        for(int k:new int[]{1,2,3,6})if(!draft.readOnly.contains(k))left+=draft.budget[k]-draft.spent(k);
        status.setForeground(left==0?new com.intellij.ui.JBColor(0x16714a,0x71edab):new com.intellij.ui.JBColor(0x945000,0xffcb70));
        status.setText(draft.original.omnium()?left+" empty rune slots":left==0?"All points spent":left+" unspent points");
        undo.setEnabled(!draft.history.isEmpty());
        reset.setEnabled(undo.isEnabled());
        String lock=draft.heroLock();
        copy.setEnabled(lock.isEmpty());
        setOKActionEnabled(lock.isEmpty()&&undo.isEnabled()&&doc.isWritable()&&(!draft.original.omnium()||!draft.chosen.isEmpty()));
        if(msg.isEmpty()&&!draft.readOnly.isEmpty())msg="Locked trees have mismatched rules and will be preserved. Check Live/PTR or refresh data.";
        message(lock.isEmpty()?msg:draft.active.hero()+" · "+lock);
        center.revalidate();
        center.repaint();
    }
    @Override protected void doOKAction(){
        if(!file.isValid()||doc.getModificationStamp()!=stamp||!doc.isWritable()){
            message("File changed or read-only. Copy your string and reopen the editor.");
            return;
        }
        try{
            String value=draft.export();
            WriteCommandAction.writeCommandAction(file.getProject(),file).withName("Change SimC talents")
                .run(()->doc.replaceString(start,end,value));
            if(doc.getText().startsWith(value,start))super.doOKAction();
        }catch(IllegalArgumentException ex){message(ex.getMessage());}
    }
}
