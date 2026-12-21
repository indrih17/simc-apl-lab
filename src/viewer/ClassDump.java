package lab.simc;

import com.intellij.openapi.fileEditor.FileEditorManager;
import com.intellij.openapi.fileTypes.PlainTextFileType;
import com.intellij.openapi.progress.ProgressIndicator;
import com.intellij.openapi.progress.Task;
import com.intellij.openapi.ui.Messages;
import com.intellij.testFramework.LightVirtualFile;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.zip.GZIPInputStream;
import lab.simc.SimcDocumentation.Doc;

/** The entire class dump, independent of the completion filter for a specialization. */
final class ClassDump {
    static final String PREFIX="simc-class:";
    private static final int LIMIT=4*1024*1024;
    private static String filename(String cls,boolean ptr){
        return cls+(ptr?"_ptr":"")+".txt";
    }

    static Doc help(Doc option,SpellCatalog.Context context){
        if(!WowSettings.allows(WowData.Group.SPELLS))return option;
        boolean override=option.title().equals("override.spell_data");
        String cls=override?context.cls():option.title().replace("_","");
        if(!WowData.CLASSES.contains(cls)){
            if(!override)return option;
            return new Doc(option.title(),option.body()+"<p>Specify the class with a comment such as <code># class=rogue</code> above this line to open its SpellData.</p>");
        }
        String name=filename(cls,context.ptr());
        String body=option.body()+"<p><a href='"+PREFIX+cls+"'>Open full SpellData · "+name+"</a>"
            +" &nbsp;·&nbsp; <a href='https://github.com/simulationcraft/simc/blob/midnight/SpellDataDump/"+name+"'>GitHub</a></p>";
        return new Doc(option.title(),body,"","",context.ptr());
    }

    static LightVirtualFile read(String cls,WowFetch fetch)throws IOException{
        if(!WowData.CLASSES.contains(cls)||!WowSettings.allows(WowData.Group.SPELLS))
            throw new IOException("Class spell data unavailable.");
        boolean ptr=fetch.context.ptr();
        String name=filename(cls,ptr);
        byte[] cached=SpellCatalog.data(ptr).get(EffectCatalog.key(cls)+".gz");
        String text;
        if(cached==null){
            text=fetch.raw("SpellDataDump/"+name);
        }else try(var in=new GZIPInputStream(new ByteArrayInputStream(cached))){
            var bytes=in.readNBytes(LIMIT+1);
            if(bytes.length>LIMIT)throw new IOException("SpellData exceeds the size limit.");
            text=new String(bytes,StandardCharsets.UTF_8);
        }
        text=text.replace("\r","");
        if(text.length()>LIMIT||!text.lines().findFirst().orElse("").contains(ptr?" PTR":" Live")
            ||!SpellFetch.HEADER.matcher(text).find())
            throw new IOException("Invalid "+name+". Refresh spells in WoW Data.");
        var file=new LightVirtualFile(name,PlainTextFileType.INSTANCE,text);
        file.setWritable(false);
        return file;
    }

    static boolean open(Doc doc,String url){
        String cls=url.substring(PREFIX.length());
        var project=doc.project();
        if(project==null||project.isDisposed()||!WowData.CLASSES.contains(cls)
            ||!doc.body().contains("href='"+url+"'")||!WowSettings.allows(WowData.Group.SPELLS))return false;
        var task=new Task.Backgroundable(project,"Open "+filename(cls,doc.ptr()),true){
            LightVirtualFile file;
            String error;
            @Override public void run(ProgressIndicator indicator){
                var context=new SpellCatalog.Context(cls,"",doc.ptr());
                try{file=read(cls,new WowFetch(indicator,context,null,false));}
                catch(IOException ex){error=ex.getMessage();}
            }
            @Override public void onSuccess(){
                if(project.isDisposed()||!WowSettings.allows(WowData.Group.SPELLS))return;
                if(file==null){
                    Messages.showErrorDialog(project,"Could not open "+filename(cls,doc.ptr())+".\n"+error,"SimC SpellData");
                    return;
                }
                var manager=FileEditorManager.getInstance(project);
                for(var tab:manager.getOpenFiles()){
                    if(tab instanceof LightVirtualFile previous&&previous.getName().equals(file.getName())
                        &&!previous.isWritable()&&file.getContent().equals(previous.getContent())){
                        manager.openFile(previous,true);
                        return;
                    }
                }
                manager.openFile(file,true);
            }
        };
        com.intellij.openapi.application.ApplicationManager.getApplication().invokeLater(()->{
            if(!project.isDisposed()&&WowSettings.allows(WowData.Group.SPELLS))task.queue();
        });
        return true;
    }
}
