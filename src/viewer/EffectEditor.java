package lab.simc;

import com.intellij.codeInsight.completion.*;
import com.intellij.codeInsight.lookup.*;
import com.intellij.codeInsight.navigation.actions.GotoDeclarationHandler;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.editor.Editor;
import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileTypes.PlainTextFileType;
import com.intellij.openapi.ide.CopyPasteManager;
import com.intellij.openapi.project.DumbAware;
import com.intellij.platform.backend.documentation.*;
import com.intellij.psi.*;
import com.intellij.testFramework.LightVirtualFile;
import java.awt.datatransfer.StringSelection;
import java.util.*;
import java.util.regex.*;
import static lab.simc.SimcDocumentation.escape;
import lab.simc.EffectCatalog.Effect;
import lab.simc.SimcDocumentation.Doc;

public final class EffectEditor {
    static final Pattern OPTION=Pattern.compile("(?im)^\\h*(override\\.spell_data)\\h*=");
    static final Pattern PREFIX=Pattern.compile("(?i)^\\h*override\\.spell_data\\h*=\\h*effect\\.(\\w*)(?:\\.(\\w*))?$");
    static final Pattern TARGET=Pattern.compile("(?i)^\\h*override\\.spell_data\\h*=\\h*effect\\.(\\d+)\\b(?:\\.(\\w+)(?:=("+EffectCatalog.NUMBER+"))?)?");
    static final Pattern COPY=Pattern.compile("simc-copy:(\\d+)/([a-z0-9_]+)");
    static boolean complete(String before,CompletionParameters params,CompletionResultSet result){
        if(!WowSettings.allows(WowData.Group.SPELLS))return false;
        if(!OPTION.matcher(before).find())return false;
        String suffix=before.substring(before.indexOf('=')+1).stripLeading();
        if("effect".startsWith(suffix.toLowerCase(Locale.ROOT))){
            result.withPrefixMatcher(suffix).addElement(AutoCompletionPolicy.NEVER_AUTOCOMPLETE.applyPolicy(
                LookupElementBuilder.create("effect").withTailText(" · spell effect ID",true)));
            // Leave spell and power completions available to other contributors.
            return false;
        }
        var m=PREFIX.matcher(before);
        if(!m.matches())return false;
        var ctx=SpellCatalog.forEditor(params.getOriginalFile(),params.getEditor().getDocument(),params.getOffset());
        var catalog=EffectCatalog.get(ctx);
        if(m.group(2)==null){
            String prefix=m.group(1).toLowerCase(Locale.ROOT);
            var matches=result.withPrefixMatcher(prefix);
            matches.restartCompletionOnAnyPrefixChange();
            var found=new LinkedHashSet<Effect>();
            if(catalog.byId.containsKey(prefix))found.add(catalog.byId.get(prefix));
            found.addAll(catalog.bySpell.getOrDefault(prefix,List.of()));
            for(var e:catalog.byId.values()){
                if(matches(e,prefix,ctx.cls()))found.add(e);
                if(found.size()>=250){matches.addLookupAdvertisement("Type more of the spell name or effect ID");break;}
            }
            for(var e:found){
                var item=effectItem(e);
                int priority=e.id().equals(prefix)?100:e.token().equals(prefix)?80:0;
                matches.addElement(PrioritizedLookupElement.withPriority(
                    AutoCompletionPolicy.NEVER_AUTOCOMPLETE.applyPolicy(item),priority));
            }
            if(found.isEmpty())matches.addLookupAdvertisement(EffectCatalog.ready(SpellCatalog.data(ctx.ptr()),ctx.cls())
                ? "No matching effects in "+(ctx.cls().isEmpty()?"all spells":ctx.cls())+" · "+ctx.branch()
                : "Download "+ctx.cls()+" spells with the gutter arrow or refresh SimC WoW Data");
        }else{
            // A manually entered ID may refer to a shared item or encounter effect.
            Effect effect=EffectCatalog.get(ctx.ptr()).byId.get(m.group(1));
            var matches=result.withPrefixMatcher(m.group(2));
            var fields=EffectFields.suggestions(effect);
            int priority=fields.size();
            for(var field:fields){
                var item=LookupElementBuilder.create(field,field.name()).withTypeText(field.value())
                    .withBoldness(field.group()==EffectFields.Group.RELEVANT)
                    .withTailText("   "+field.group().label+(effect==null?"":" · "+effect.name()+" #"+effect.number()),true)
                    .withInsertHandler((insert,selected)->{
                        int at=insert.getTailOffset();
                        var doc=insert.getDocument();
                        if(insert.getCompletionChar()=='=')insert.setAddCompletionChar(false);
                        if(at==doc.getTextLength()||doc.getCharsSequence().charAt(at)!='=')doc.insertString(at,"=");
                        insert.getEditor().getCaretModel().moveToOffset(at+1);
                    });
                matches.addElement(PrioritizedLookupElement.withGrouping(PrioritizedLookupElement.withPriority(
                    AutoCompletionPolicy.NEVER_AUTOCOMPLETE.applyPolicy(item),priority--),field.group().rank));
            }
        }
        result.stopHere();
        return true;
    }
    static boolean matches(Effect e,String prefix,String cls){
        if(!cls.isEmpty()&&!cls.equals(e.cls()))return false;
        return e.token().startsWith(prefix)||e.id().startsWith(prefix)||e.spell().startsWith(prefix);
    }
    static LookupElementBuilder effectItem(Effect e){
        String shortValue=summary(e).replace("ap_coefficient=","AP ").replace("sp_coefficient=","SP ")
            .replace("base_value=","Base ").replace("period=","Tick ");
        String type=e.type().replace("School Damage: physical","Physical damage");
        return LookupElementBuilder.create(e,e.id()).withLookupString(e.token()).withLookupString(e.spell())
            .withPresentableText(e.id()+"   "+e.name()+" #"+e.number())
            .withTailText("   spell "+e.spell()+" · "+type,true).withTypeText(shortValue);
    }
    static String summary(Effect e){
        String first=e.order().get(0);
        String value=e.fields().get(first);
        return value==null?"":first+"="+value+(first.equals("period")?" ms":"");
    }
    static String copy(Effect e,String field){
        String line=e.line(field);
        if(line==null)return "";
        String value=line.substring(line.lastIndexOf('=')+1);
        return "<a href='simc-copy:"+e.id()+"/"+field+"'>"+field+"="+value+"</a>"+(field.equals("period")?" ms":"");
    }
    static String links(String id,boolean ptr){
        var effects=EffectCatalog.get(ptr).bySpell.get(id);
        if(effects==null)return "";
        var html=new StringBuilder("<p><b>Effects</b> · Click a value to copy its override</p>");
        for(var e:effects){
            html.append("<p>#").append(e.number()).append(" (").append(e.id()).append(") ").append(escape(e.type()));
            var values=e.fields();
            var links=new StringJoiner(" · ");
            for(String key:e.order()){
                if(values.containsKey(key)&&(key.equals("base_value")||!values.get(key).equals("0")
                    &&Set.of("ap_coefficient","sp_coefficient","coefficient","period","points_per_combo_points").contains(key)))
                    links.add(copy(e,key));
            }
            if(links.length()>0)html.append("<br>").append(links);
            html.append("</p>");
        }
        return html.toString();
    }
    static Doc hover(CharSequence line,int offset,SpellCatalog.Context ctx){
        var m=TARGET.matcher(line);
        if(!m.find()||offset<m.start(1)||offset>=m.end())return null;
        var e=EffectCatalog.get(ctx.ptr()).byId.get(m.group(1));
        String field=m.group(2)==null?"base_value":m.group(2).toLowerCase(Locale.ROOT);
        var info=m.group(2)==null?null:EffectFields.find(e,field);
        if(e==null)return new Doc("Effect "+m.group(1),(info==null?"":info.html())+"<p>No matching effect in the "+escape(ctx.label())+" cache. Download or refresh spells.</p>");
        String value=e.fields().get(field);
        String body="<b>"+escape(e.name())+"</b> (#"+e.spell()+") · "+escape(ctx.label())
            +"<p>Effect #"+e.number()+" ("+e.id()+") · "+escape(e.type())+"</p>"
            +(value==null?escape(field):copy(e,field))+(m.group(3)==null?"":(value==null?" = ":" &rarr; ")+m.group(3))
            +(info==null?"":"<p><b>"+info.group().label+"</b> · "+escape(info.description())+"</p>")
            +(e.modified().isEmpty()?"":"<p>Modified by "+escape(e.modified())+"</p>")
            +"<p>Ctrl+Click the ID for the full spell. Click a value to copy the original override.</p>";
        return new Doc("effect."+e.id(),body,e.spell(),WowData.text(SpellCatalog.data(ctx.ptr()),e.spell()+".icon"),ctx.ptr());
    }
    static Effect spellSource(Doc doc){
        if(doc.id().isEmpty()||!WowSettings.allows(WowData.Group.SPELLS))return null;
        var effects=EffectCatalog.get(doc.ptr()).bySpell.get(doc.id());
        if(effects==null||effects.isEmpty())return null;
        var effect=effects.getFirst();
        return SpellCatalog.data(doc.ptr()).containsKey(EffectCatalog.key(effect.cls())+".gz")?effect:null;
    }
    static LightVirtualFile spellFile(Effect effect,boolean ptr){
        return spellFile(effect,ptr,"");
    }
    static LightVirtualFile spellFile(Effect effect,boolean ptr,String selectedId){
        if(effect==null)return null;
        String full=effect.full(SpellCatalog.data(ptr));
        var header=SpellFetch.HEADER.matcher(full);
        if(!header.lookingAt()||!effect.spell().equals(header.group(2)))return null;
        var ctx=new SpellCatalog.Context("","",ptr);
        var file=new LightVirtualFile(effect.token()+"-"+effect.spell()+"-"+ctx.branch()+".txt",PlainTextFileType.INSTANCE,
            ctx.label()+"\n\n"+full.replace("\r",""));
        file.putUserData(SpellHighlights.SOURCE,selectedId);
        file.setWritable(false);
        return file;
    }
    public static final class Links implements DocumentationLinkHandler,DumbAware {
        static String copyLine(Doc doc,String url){
            if(!WowSettings.allows(WowData.Group.SPELLS))return null;
            var m=COPY.matcher(url);
            if(!m.matches()||!doc.body().contains("href='"+url+"'"))return null;
            var e=EffectCatalog.get(doc.ptr()).byId.get(m.group(1));
            if(e==null||!e.spell().equals(doc.id()))return null;
            String line=e.line(m.group(2));
            if(line==null||!doc.body().contains(copy(e,m.group(2))))return null;
            return line;
        }
        @Override public LinkResolveResult resolveLink(DocumentationTarget target,String url){
            if(!(target instanceof Doc doc))return null;
            if(url.startsWith(ClassDump.PREFIX))
                return ClassDump.open(doc,url)?LinkResolveResult.resolvedTarget(doc):null;
            if(url.equals("simc-spell:"+doc.id())&&!doc.id().isEmpty()){
                var file=spellFile(spellSource(doc),doc.ptr());
                if(file==null)return LinkResolveResult.resolvedTarget(new Doc("SpellData unavailable",
                    "Download or refresh spells for "+(doc.ptr()?"PTR":"Live")+"."));
                var project=doc.project();
                if(project==null||project.isDisposed())return null;
                ApplicationManager.getApplication().invokeLater(()->{
                    if(!project.isDisposed())FileEditorManager.getInstance(project).openFile(file,true);
                });
                return LinkResolveResult.resolvedTarget(doc);
            }
            String line=copyLine(doc,url);
            if(line==null)return null;
            ApplicationManager.getApplication().invokeLater(()->CopyPasteManager.getInstance().setContents(new StringSelection(line)));
            return LinkResolveResult.resolvedTarget(new Doc("Copied override",doc.body(),doc.id(),doc.iconKey(),doc.ptr(),doc.project()));
        }
    }
    public static final class GoTo implements GotoDeclarationHandler,DumbAware {
        @Override public PsiElement[] getGotoDeclarationTargets(PsiElement source,int offset,Editor editor){
            if(source==null||editor==null||source.getLanguage()!=Simc.LANG||!WowSettings.allows(WowData.Group.SPELLS))return null;
            var document=editor.getDocument();
            if(offset<0||offset>=document.getTextLength())return null;
            int line=document.getLineNumber(offset),start=document.getLineStartOffset(line);
            var m=TARGET.matcher(document.getImmutableCharSequence().subSequence(start,document.getLineEndOffset(line)));
            if(!m.find()||offset-start<m.start(1)||offset-start>=m.end(1))return null;
            var ctx=SpellCatalog.forEditor(source.getContainingFile(),document,offset);
            var e=EffectCatalog.get(ctx.ptr()).byId.get(m.group(1));
            var file=spellFile(e,ctx.ptr(),m.group(1));
            if(file==null)return null;
            PsiFile psi=PsiManager.getInstance(source.getProject()).findFile(file);
            return psi==null?null:new PsiElement[]{psi};
        }
    }
}
