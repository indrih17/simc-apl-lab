package lab.simc;

import com.intellij.openapi.util.IconLoader;
import javax.swing.Icon;

final class LabIcons {
    static final Icon LOGO=IconLoader.getIcon("/icons/simcAplLab.svg",LabIcons.class);
    static final Icon REPORT=IconLoader.getIcon("/icons/simcReport.svg",LabIcons.class);
    static java.awt.Image notification(){
        return IconLoader.toImage(IconLoader.getIcon("/META-INF/pluginIcon.svg",LabIcons.class));
    }
}
