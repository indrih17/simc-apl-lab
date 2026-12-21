package lab.simc;

import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.editor.event.*;
import com.intellij.openapi.editor.markup.*;
import com.intellij.openapi.fileEditor.*;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.util.Key;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.ui.JBColor;
import java.awt.Color;
import java.awt.Font;
import java.util.*;
import java.util.regex.Pattern;

/** Only the read-only dumps created by EffectEditor carry this key. */
public final class SpellHighlights implements FileEditorManagerListener,DumbAware {
    static final Key<String> SOURCE=Key.create("simc.spell.dump.effect");
    private static final Key<Boolean> INSTALLED=Key.create("simc.spell.dump.marked");
    private static final Pattern REFERENCE=Pattern.compile("\\$(\\d*)[sSwWtTmMoOaAxXqQ](\\d+)");
    private static final int[] DARK={0x6CDB93,0xFF8493,0x77BEFF,0xFFCB61,0xC8A2FF,0x56DED3,
        0xFFA46C,0xE994DF,0xB6D96B,0xA1ACFF,0x61D6FA,0xE7BA94,
        0xA7F3D0,0xFFB4C0,0xB4D7FF,0xF5E68B,0xE1C5FF,0x89F0FC,
        0xFFCDAB,0xFFB5F1,0xD5F582,0xCBCBFF,0xA5E4F6,0xF6DBB6,
        0x45D2AB,0xFF9078,0x69A6F7,0xE6B75A,0xAE94FA,0x7FCCDA,0xFFAB42,0xF083C3};
    private static final int[] LIGHT={0x13703A,0xB32540,0x145DB2,0x8B5C00,0x7837AD,0x006964,
        0xAE460B,0x9E247B,0x516E00,0x4548B1,0x006D89,0x855634,
        0x005B44,0x943751,0x204983,0x695B04,0x62368E,0x08667A,
        0x984C21,0x832865,0x435D13,0x413589,0x1B5773,0x775024,
        0x087952,0xAA3521,0x3061A2,0x885B17,0x6530B1,0x286F7C,0x9B4F00,0xA62C68};
    record Mark(int start,int end,int number,String id){
        Color color(){int i=(number-1)%DARK.length;return new JBColor(LIGHT[i],DARK[i]);}
    }
    static List<Mark> marks(CharSequence text){
        var header=SpellFetch.HEADER.matcher(text);
        if(!header.find())return List.of();
        String spell=header.group(2);
        var marks=new ArrayList<Mark>();
        var ids=new HashMap<String,String>();
        var row=EffectCatalog.EFFECT.matcher(text);
        while(row.find()){
            String number=row.group(1);
            if(number.length()>5||number.startsWith("0"))continue;
            ids.put(number,row.group(2));
            marks.add(new Mark(row.start(),row.end(2)+1,Integer.parseInt(number),row.group(2)));
        }
        var ref=REFERENCE.matcher(text);
        while(ref.find()){
            if(!ref.group(1).isEmpty()&&!ref.group(1).equals(spell))continue;
            String id=ids.get(ref.group(2));
            if(id!=null)marks.add(new Mark(ref.start(),ref.end(),Integer.parseInt(ref.group(2)),id));
        }
        return marks;
    }
    @Override public void fileOpened(FileEditorManager manager,VirtualFile file){
        String source=file.getUserData(SOURCE);
        if(source==null)return;
        for(var view:manager.getAllEditors(file)){
            if(!(view instanceof TextEditor text))continue;
            Editor editor=text.getEditor();
            if(editor.isDisposed()||editor.getUserData(INSTALLED)!=null)continue;
            editor.putUserData(INSTALLED,true);
            var marks=marks(editor.getDocument().getImmutableCharSequence());
            var model=editor.getMarkupModel();
            for(var m:marks){
                var style=new TextAttributes(m.color(),null,null,null,Font.BOLD);
                model.addRangeHighlighter(m.start(),m.end(),HighlighterLayer.ADDITIONAL_SYNTAX,
                    style,HighlighterTargetArea.EXACT_RANGE);
            }
            var selection=new Selection(model,marks);
            selection.focus(source);
            editor.getCaretModel().addCaretListener(selection,PluginLifetime.get(manager.getProject()));
        }
    }
    private static final class Selection implements CaretListener {
        final MarkupModel model;
        final List<Mark> marks;
        final List<RangeHighlighter> frames=new ArrayList<>();
        String active="";
        Selection(MarkupModel model,List<Mark> marks){this.model=model;this.marks=marks;}
        @Override public void caretPositionChanged(CaretEvent event){
            var caret=event.getCaret();
            if(caret==null)return;
            int offset=caret.getOffset();
            for(var mark:marks)if(mark.start()<=offset&&offset<mark.end()){
                focus(mark.id());
                return;
            }
        }
        void focus(String id){
            if(active.equals(id))return;
            active=id;
            for(var frame:frames)model.removeHighlighter(frame);
            frames.clear();
            for(var m:marks)if(m.id().equals(id)){
                var style=new TextAttributes(m.color(),null,m.color(),EffectType.ROUNDED_BOX,Font.BOLD);
                frames.add(model.addRangeHighlighter(m.start(),m.end(),HighlighterLayer.ELEMENT_UNDER_CARET,
                    style,HighlighterTargetArea.EXACT_RANGE));
            }
        }
    }
}
