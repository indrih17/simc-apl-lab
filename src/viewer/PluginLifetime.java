package lab.simc;

import com.intellij.ide.plugins.DynamicPluginVetoer;
import com.intellij.ide.plugins.IdeaPluginDescriptor;
import com.intellij.openapi.Disposable;
import com.intellij.openapi.components.Service;
import com.intellij.openapi.project.Project;
import java.util.List;

/** One lifetime per project, ending on project close or plugin unload. */
@Service(Service.Level.PROJECT)
public final class PluginLifetime implements Disposable {
    volatile List<SimcDiagnostics.Failure> errors;
    volatile Object run;
    static PluginLifetime get(Project project){return project.getService(PluginLifetime.class);}
    @Override public void dispose(){
        run=null;
        errors=null;
    }

    public static final class Guard implements DynamicPluginVetoer {
        static String reason(String id,boolean running){
            return running&&"lab.simc.reports".equals(id)
                ?"A SimC simulation is running or paused. Finish it before updating SimC APL Lab.":null;
        }
        @Override public String vetoPluginUnload(IdeaPluginDescriptor plugin){
            return reason(plugin.getPluginId().getIdString(),RunControls.busy());
        }
    }
}
