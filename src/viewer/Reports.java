package lab.simc;
import com.intellij.execution.ExecutionListener;
import com.intellij.execution.process.*;
import com.intellij.execution.runners.ExecutionEnvironment;
import com.intellij.openapi.actionSystem.*;
import com.intellij.openapi.application.ApplicationManager;
import com.intellij.openapi.diagnostic.Logger;
import com.intellij.openapi.wm.*;
import com.intellij.ui.content.*;
import com.intellij.ui.jcef.*;
import com.intellij.openapi.util.Disposer;
import com.intellij.openapi.project.DumbAware;
import com.intellij.openapi.project.Project;
import com.intellij.openapi.util.Key;
import java.nio.file.*;
import java.util.*;
import java.util.regex.*;
import java.util.stream.Stream;


public final class Reports implements ExecutionListener {
    private static final String PANEL="APL Lab";
    private static final Key<String> REPORT=Key.create("lab.simc.report");
    public static final class Panel implements ToolWindowFactory, DumbAware {
        @Override public boolean isApplicable(Project p){return ours(p);}
        @Override public void createToolWindowContent(Project project, ToolWindow window){
            window.setToHideOnEmptyContent(false);
            Content history=ContentFactory.getInstance().createContent(new ReportHistory(project),"History",false);
            history.setIcon(com.intellij.icons.AllIcons.General.History);
            history.putUserData(ToolWindow.SHOW_CONTENT_ICON,true);
            history.setCloseable(false);
            window.getContentManager().addContent(history);
        }
    }
    private static final Logger LOG=Logger.getInstance(Reports.class);
    private static final String RUN=ReportStore.RUN;
    private static final Pattern PATH=Pattern.compile("("+RUN+")[\\\\/]index\\.html");
    private static final Pattern TITLE=Pattern.compile("(?is)<title>(.*?)</title>");
    static boolean ours(Project p) {
        return p!=null && !p.isDisposed() && p.getBasePath()!=null &&
            Files.isRegularFile(Path.of(p.getBasePath(),"SimCTools","apl-lab.marker"));
    }
    private static Path reports(Project p)throws Exception{
        Path base=Path.of(p.getBasePath()).toRealPath();
        Path root=base.resolve("reports").toRealPath();
        if(!root.startsWith(base)) throw new IllegalArgumentException("Invalid report root");
        return root;
    }
    @Override public void processStarted(String executor,ExecutionEnvironment env,ProcessHandler handler) {
        Project project=env.getProject();
        if(!ours(project) || (!(env.getRunProfile() instanceof LabRun) && !Set.of("SimC Full","SimC Quick").contains(env.getRunProfile().getName()))) return;
        handler.addProcessListener(new ProcessListener(){
            final StringBuilder output=new StringBuilder();
            @Override public synchronized void onTextAvailable(ProcessEvent event,Key key){
                output.append(event.getText());
                if(output.length()>16384) output.delete(0,output.length()-8192);
            }
            @Override public synchronized void processTerminated(ProcessEvent event){
                handler.removeProcessListener(this);
                if(!ours(project)) return;
                ApplicationManager.getApplication().invokeLater(()->afterRun(project));
                if(event.getExitCode()!=0) return;
                int marker=output.lastIndexOf("APL Lab panel: ");
                if(marker<0) return;
                Matcher match=PATH.matcher(output.substring(marker));
                String id=null;
                while(match.find()) id=match.group(1);
                if(id!=null) open(project,id,"index");
                else LOG.warn("SimC did not print a report path.");
            }
        });
    }

    private static void browse(Project project,Path file,String saved,String html){
        Path view=file;
        if(!saved.equals(html)){
            try{view=HistoryView.browserCopy(file,html);}
            catch(java.io.IOException e){LOG.warn("Cannot prepare browser preview",e);}
        }
        var uri=view.toUri();
        ApplicationManager.getApplication().invokeLater(()->{
            if(ours(project))com.intellij.ide.BrowserUtil.browse(uri);
        });
    }

    static void afterRun(Project p){
        if(ours(p))Retention.apply(p,()->LabRun.organize(p));
    }
    static void history(Project p,boolean show){
        if(!ours(p))return;
        ToolWindow window=ToolWindowManager.getInstance(p).getToolWindow(PANEL);
        if(window==null)return;
        if(show)window.setAvailable(true);
        ContentManager manager=window.getContentManager();
        for(Content c:manager.getContents())if(c.getComponent() instanceof ReportHistory h){
            h.reload();
            if(show){manager.setSelectedContent(c);window.show(null);}
            return;
        }
    }
    static void syncTabs(Project p,List<ReportStore.Run> runs,boolean deleted,String name){
        ToolWindow window=ToolWindowManager.getInstance(p).getToolWindow(PANEL);
        if(window==null)return;
        ContentManager manager=window.getContentManager();
        for(Content c:manager.getContents()){
            String key=c.getUserData(REPORT);
            if(key==null)continue;
            for(var r:runs)if(key.startsWith(r.id()+"/")){
                if(deleted)manager.removeContent(c,true);
                else if(key.endsWith("/index"))c.setDisplayName(name.isBlank()?"APL Lab "+r.stamp().substring(11):name);
                break;
            }
        }
    }
    public static final class History extends AnAction {
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.BGT;}
        @Override public void update(AnActionEvent e){e.getPresentation().setEnabledAndVisible(ours(e.getProject()));}
        @Override public void actionPerformed(AnActionEvent e){history(e.getProject(),true);}
    }
    public static final class Latest extends AnAction {
        @Override public ActionUpdateThread getActionUpdateThread(){return ActionUpdateThread.BGT;}
        @Override public void update(AnActionEvent e){e.getPresentation().setEnabledAndVisible(ours(e.getProject()));}
        @Override public void actionPerformed(AnActionEvent e){if(ours(e.getProject())) open(e.getProject(),null,"index");}
    }
    static void open(Project project,String id,String page){
        open(project,id,page,false);
    }
    static void open(Project project,String id,String page,boolean external){
        if(!ours(project)||!com.intellij.ide.trustedProjects.TrustedProjects.isProjectTrusted(project))return;
        ApplicationManager.getApplication().executeOnPooledThread(()->{
            try {
                Path root=reports(project);
                Path dir=new ReportStore(root.getParent()).locate(id);
                final String run=dir.getFileName().toString();
                Path file=dir.resolve(page+".html").toRealPath();
                if(!file.startsWith(root)) return;
                String alias=ReportStore.properties(dir.resolve("report-info.xml")).getProperty("name","");
                String saved=Files.readString(file);
                String html=page.equals("index") ? HistoryView.render(saved) : saved;
                if(external){
                    browse(project,file,saved,html);
                    return;
                }
                Matcher m=TITLE.matcher(html);
                String label=page.equals("index")?"APL Lab":page;
                String name=label+" · "+run.substring(9,11)+":"+run.substring(11,13)+":"+run.substring(13,15)+" · "+run.substring(20);
                if(m.find() && m.group(1).startsWith(label+" ")) name=m.group(1).replace("&#183;","·").replace("&lt;","<").replace("&gt;",">").replace("&quot;","\"").replace("&#39;","'").replace("&amp;","&");
                final String title=name.replace('/','∕').replace('\\','∖');
                ApplicationManager.getApplication().invokeLater(()->{
                    if(!ours(project)) return;
                    ToolWindow panel=ToolWindowManager.getInstance(project).getToolWindow(PANEL);
                    if(panel==null || !JBCefApp.isSupported()){
                        ApplicationManager.getApplication().executeOnPooledThread(()->browse(project,file,saved,html));
                        return;
                    }
                    ContentManager manager=panel.getContentManager();
                    String key=run+"/"+page;
                    for(Content c:manager.getContents()){
                        if(key.equals(c.getUserData(REPORT))){
                            manager.setSelectedContent(c);
                            panel.show(null);
                            return;
                        }
                    }
                    JBCefBrowser browser=new JBCefBrowser();
                    if(page.equals("index")){
                        JBCefJSQuery query=JBCefJSQuery.create((JBCefBrowserBase)browser);
                        Disposer.register(browser,query);
                        query.addHandler(value->{
                            String[] parts=value.split("\\|",-1);
                            if(ours(project) && parts.length==3 && parts[0].equals("open")
                                && parts[1].equals(run) && parts[2].matches("[-a-zA-Z0-9_+]{1,63}(?:\\.[-a-zA-Z0-9_+]{1,63}){0,2}"))
                                open(project,run,parts[2]);
                            return null;
                        });
                        String bridge="<script>window.labBridge=function(message){"+query.inject("message")+"}</script>";
                        browser.loadHTML(html.replace("<body>","<body>"+bridge));
                    } else browser.loadURL(file.toUri().toASCIIString());
                    String shortName=label+" "+run.substring(9,11)+":"+run.substring(11,13)+":"+run.substring(13,15);
                    if(page.equals("index")&&!alias.isBlank())shortName=alias;
                    Content content=ContentFactory.getInstance().createContent(browser.getComponent(),shortName,false);
                    content.setIcon(LabIcons.REPORT);
                    content.putUserData(ToolWindow.SHOW_CONTENT_ICON,true);
                    content.setDescription(title);
                    content.putUserData(REPORT,key);
                    content.setDisposer(browser);
                    content.setCloseable(true);
                    manager.addContent(content);
                    manager.setSelectedContent(content);
                    panel.setAvailable(true);
                    panel.show(null);
                });
            }catch(Exception ex){LOG.warn("Cannot open APL Lab report",ex);}
        });
    }
}
