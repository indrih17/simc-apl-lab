package lab.simc;

import com.intellij.codeInsight.lookup.*;
import com.intellij.openapi.project.DumbAware;
import com.intellij.util.ui.UIUtil;
import com.intellij.ui.components.JBScrollPane;
import com.intellij.ui.components.JBList;
import java.awt.event.*;
import javax.swing.*;

/** Use the actual row under the pointer, even when the keyboard selection is elsewhere. */
public final class EffectLookup implements LookupManagerListener,DumbAware {
    @Override public void activeLookupChanged(Lookup old,Lookup current){
        if(!(current instanceof LookupEx lookup))return;
        var file=current.getEditor().getVirtualFile();
        if(file==null||file.getFileType()!=Simc.Type.INSTANCE)return;
        current.addLookupListener(new LookupListener(){
            @Override public void lookupShown(LookupEvent event){
                // IDEA fires lookupShown before it assembles the popup.
                SwingUtilities.invokeLater(()->{
                    if(lookup.getEditor().isDisposed()||LookupManager.getActiveLookup(lookup.getEditor())!=lookup)return;
                    if(!(lookup.getComponent() instanceof JComponent root))return;
                    JList<?> list=UIUtil.findComponentOfType(root,JList.class);
                    if(list!=null)attach(list);
                });
            }
        });
    }
    static void attach(JList<?> list){
        // The default lookup allows the thumb to cover the last column.
        if(SwingUtilities.getAncestorOfClass(JBScrollPane.class,list) instanceof JBScrollPane pane){
            pane.setOverlappingScrollBar(false);
            pane.getVerticalScrollBar().setOpaque(true);
            pane.revalidate();
        }
        if(list instanceof JBList<?> jb&&list.getModel().getSize()>0&&
            list.getModel().getElementAt(0) instanceof LookupElement first&&tip(first)!=null)
            jb.setExpandableItemsEnabled(false);
        var tips=new MouseAdapter(){
            String original;
            boolean showing;
            void restore(){
                if(showing)list.setToolTipText(original);
                showing=false;
            }
            @Override public void mouseExited(MouseEvent event){restore();}
            @Override public void mouseMoved(MouseEvent event){
                int row=list.locationToIndex(event.getPoint());
                String html=row>=0&&list.getCellBounds(row,row).contains(event.getPoint())
                    &&list.getModel().getElementAt(row) instanceof LookupElement item?tip(item):null;
                if(html!=null){
                    boolean first=!showing;
                    if(first)original=list.getToolTipText();
                    showing=true;
                    list.setToolTipText("<html><div style='width:290px'>"+html+"</div></html>");
                    if(first&&list.isShowing())ToolTipManager.sharedInstance().mouseMoved(event);
                }else restore();
            }
        };
        list.addMouseMotionListener(tips);
        list.addMouseListener(tips);
    }
    static String tip(LookupElement item){
        if(item.getObject() instanceof EffectFields.Field field)return field.html();
        if(item.getObject() instanceof EffectCatalog.Effect e){
            return "<b>"+SimcDocumentation.escape(e.name())+"</b> · spell "+e.spell()
                +"<br>Effect #"+e.number()+" ("+e.id()+") · "+SimcDocumentation.escape(e.type())
                +"<br><code>"+EffectEditor.summary(e)+"</code>";
        }
        return null;
    }
}
