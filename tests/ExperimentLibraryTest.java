package lab.simc;

import java.nio.file.*;
import java.util.List;
import java.util.Properties;
import lab.simc.ExperimentLibrary.Profile;
import lab.simc.ExperimentLibrary.Trial;

final class ExperimentLibraryTest {
    public static void main(String[] args) throws Exception {
        Path root = Files.createTempDirectory(Path.of(args[0]), "experiments");
        Files.createDirectory(root.resolve("SimCTools"));
        Files.createDirectory(root.resolve("Suite"));
        var library = ExperimentLibrary.load(root);
        assert library.experiments.isEmpty();
        var character = ExperimentLibrary.character(null, "", "# export\ndruid=\"Взбучкаю\"\nspec=guardian\nmain_hand=,id=268215");
        var build = ExperimentLibrary.build(null, "Alt", character.spec(), "talents=Abc123+/==");
        var trials = List.of(new Trial("raid.1T", new Profile(character.id(), null)),
                             new Trial("M+", new Profile(character.id(), build.id())));
        var experiment = ExperimentLibrary.experiment(null, "Рейд & ключ", trials, true);
        library.writeCharacter(root, character, false);
        library.writeBuild(root, build, false);
        library.experiments.put(experiment.id(), experiment);
        library.save(root);
        var reloaded = ExperimentLibrary.load(root);
        assert reloaded.characters.get(character.id()).equals(character);
        assert reloaded.builds.get(build.id()).equals(build);
        assert reloaded.experiments.get(experiment.id()).equals(experiment);
        Path source = root.resolve("Suite/characters/" + character.id() + ".simc");
        Files.writeString(source, Files.readString(source).replace("268215", "268216"));
        var revised = ExperimentLibrary.character(character.id(), character.name(), character.export().replace("268215", "268216"));
        assert ExperimentLibrary.load(root).characters.get(character.id()).equals(revised);
        assert ExperimentLibrary.load(root).experiments.get(experiment.id()).trials().equals(trials);
        assert !Files.readString(root.resolve(ExperimentLibrary.FILE)).contains("268215");

        Files.copy(source, source.resolveSibling("mplus_киндрих.simc"));
        Files.copy(root.resolve("Suite/builds/" + build.id() + ".simc"), root.resolve("Suite/builds/таланты.simc"));
        var synced = ExperimentLibrary.load(root);
        assert synced.characters.get("mplus_киндрих").name().equals(character.name());
        assert synced.builds.get("таланты").talents().equals(build.talents());
        assert synced.problems.isEmpty();
        assert Trial.parse("M+=mplus_киндрих:таланты").profile().equals(new Profile("mplus_киндрих", "таланты"));

        String oldId = "11111111111111111111111111111111";
        Properties previous = new Properties();
        previous.setProperty("character." + oldId + ".name", character.name());
        previous.setProperty("character." + oldId + ".export", character.export());
        String prefix = "experiment." + oldId + ".";
        previous.setProperty(prefix + "name", "Old Quick");
        previous.setProperty(prefix + "scenarios", "raid.1T,M+");
        previous.setProperty(prefix + "profiles", oldId);
        previous.setProperty(prefix + "comparisons", "false");
        try (var out = Files.newOutputStream(root.resolve(ExperimentLibrary.FILE))) { previous.storeToXML(out, null); }
        var migrated = ExperimentLibrary.load(root);
        assert Files.exists(root.resolve("SimCTools/experiments-v1.5.local.xml"));
        assert Files.exists(root.resolve("Suite/characters/" + oldId + ".simc"));
        assert migrated.experiments.get(oldId).trials().size() == 2;
        assert ExperimentLibrary.load(root).experiments.get(oldId).equals(migrated.experiments.get(oldId));
        try {
            ExperimentLibrary.build(null, "Broken", character.spec(), "Abc\ntalents=foo");
            throw new AssertionError("Accepted multiline talents");
        } catch (IllegalArgumentException expected) {}
        var copyRoot=Files.createTempDirectory(Path.of(args[0]),"copies");
        Files.createDirectory(copyRoot.resolve("SimCTools"));
        Files.createDirectory(copyRoot.resolve("Suite"));
        var copies=ExperimentLibrary.load(copyRoot);
        String raw="druid=\"Base\"\nspec=guardian\n# copy=ignore\ncopy=Alt\ntalents=Abc\ncopy=Тринкет,Base\ntrinket1=,id=123";
        var sourceCharacter=ExperimentLibrary.character("hero","Displayed name",raw);
        copies.writeCharacter(copyRoot,sourceCharacter,false);
        copies.writeBuild(copyRoot,ExperimentLibrary.build("other","Other","druid/guardian","XyZ"),false);
        var copyLibrary=ExperimentLibrary.load(copyRoot);
        assert copyLibrary.characters.get("hero").copies().equals(List.of("Alt","Тринкет"));
        var matrix=new Experiments.ProfileTable(copyLibrary,List.of("raid.1T","M+"));
        assert matrix.getRowCount()==6&&matrix.getColumnName(1).equals("Variant");
        assert matrix.getValueAt(4,1).equals("Тринкет")&&matrix.getValueAt(5,2).equals("Other");
        matrix.setValueAt(true,2,3);
        matrix.setValueAt(true,5,4);
        var picks=matrix.selected();
        assert picks.size()==3;
        assert picks.stream().map(Trial::key).toList().equals(List.of("raid.1T=hero@Alt","raid.1T=hero@Тринкет:other","M+=hero@Alt"));
        assert SimulationOptions.read(SimulationOptions.defaults(picks).toElement()).trials().equals(picks);
        var copyMatrix=new Experiments.ProfileTable(ExperimentLibrary.load(copyRoot),List.of("raid.1T","M+"));
        copyMatrix.load(matrix.checkedTrials());
        assert copyMatrix.selected().equals(picks);
        for(String invalid:List.of("copy=Missing,Nope","copy=base","copy=ALt","copy=Bad\ninput=bad","copy=Action\nactions=swipe")){
            try{ExperimentLibrary.character("x","",raw+"\n"+invalid);throw new AssertionError(invalid);}
            catch(IllegalArgumentException expected){}
        }
        System.out.println("Copy discovery, independent scenario selections, save/load, sync and invalid inputs passed");
        var nested=Files.createDirectories(root.resolve("Suite/characters/S2/Рейд"));
        Files.move(source,nested.resolve(source.getFileName()));
        var moved=ExperimentLibrary.load(root);
        String id="S2/Рейд/"+character.id();
        assert moved.characters.containsKey(id);
        var table=new Experiments.ProfileTable(moved,List.of("Keys/M+","Raid/raid.1T"));
        table.load(trials);
        assert table.selected().size()==2;
        assert table.selected().stream().allMatch(t->t.profile().character().equals(id));
        assert Trial.parse("Raid/raid.1T="+id).profile().character().equals(id);
        moved.writeCharacter(root,moved.characters.get(id),true);
        assert Files.notExists(source);
        var empty=Files.createTempDirectory("prefixes-");
        Files.createDirectory(empty.resolve("SimCTools"));
        var grouped=ExperimentLibrary.load(empty);
        for(var pair:List.of("one=S2_mplus_dotc","two=s2_mplus_elune","raid_char=S2_raid_elune",
            "a=S3 raid Cat","b=s3 raid Bear","other=S20_raid","single=Solo")){
            var parts=pair.split("=");
            grouped.characters.put(parts[0],ExperimentLibrary.character(parts[0],"","druid="+parts[1]+"\nspec=guardian"));
        }
        var tree=new Experiments.ProfileTable(grouped,List.of("raid.1T"));
        assert tree.lines.stream().map(Experiments.ProfileTable.Line::label).toList().equals(
            List.of("S2 (3)","mplus (2)","dotc","elune","raid_elune","S3 (2)","raid (2)","Cat","Bear","S20_raid","Solo")):tree.lines;
        assert !tree.isCellEditable(0,tree.allColumn());
        javax.swing.SwingUtilities.invokeAndWait(()->{
            var grid=new javax.swing.JTable(tree);
            grid.setSize(600,400);
            grid.setRowHeight(22);
            grid.doLayout();
            var label=new javax.swing.table.DefaultTableCellRenderer();
            label.setIcon(new javax.swing.ImageIcon(new java.awt.image.BufferedImage(12,12,2)));
            grid.getColumnModel().getColumn(0).setCellRenderer(label);
            for(int row:new int[]{0,1,5,6}){
                var cell=grid.getCellRect(row,0,false);
                int y=cell.y+cell.height/2;
                assert Experiments.groupTitleAt(grid,new java.awt.Point(6,y))==row;
                assert Experiments.groupTitleAt(grid,new java.awt.Point(20,y))==row;
                for(int x:new int[]{cell.width-5,cell.width+5,590,700})
                    assert Experiments.groupTitleAt(grid,new java.awt.Point(x,y))==-1;
            }
            assert Experiments.groupTitleAt(grid,new java.awt.Point(20,54))==-1;
        });
        tree.setValueAt(true,2,tree.allColumn());
        tree.toggle(0);
        assert tree.selected().equals(List.of(Trial.parse("raid.1T=one")));
        assert tree.lines.get(1).label().equals("S3 (2)");
        assert List.copyOf(tree.groups.keySet()).equals(List.of("S2/","S2/mplus/","S3/","S3/raid/"));
        tree.showFolder("S2/mplus/");
        assert tree.lines.stream().map(Experiments.ProfileTable.Line::label).toList().equals(List.of("dotc","elune"));
        assert tree.lines.getFirst().depth()==0;
        tree.showFolder("S3/");
        assert tree.lines.size()==3 && tree.lines.getFirst().label().equals("raid (2)");
        tree.showFolder("S3/raid/");
        assert tree.lines.size()==2;
        tree.setValueAt(true,0,tree.allColumn());
        tree.load(tree.checkedTrials());
        assert tree.lines.size()==2 && tree.selected().size()==2;
        assert Boolean.TRUE.equals(tree.getValueAt(0,tree.allColumn()));
        tree.showFolder("");
        assert tree.lines.get(1).label().equals("S3 (2)");
        javax.swing.SwingUtilities.invokeAndWait(()->{
            var box=new javax.swing.JComboBox<String>();
            Experiments.Editor.directories(box,tree.groups.keySet());
            assert box.getItemCount()==5;
            box.setSelectedItem("S3/raid/");
            Experiments.Editor.directories(box,tree.groups.keySet());
            assert box.getSelectedIndex()==4;
            Experiments.Editor.directories(box,List.of("S2/"));
            assert box.getSelectedIndex()==0;
        });
        tree.toggle(0);
        assert Boolean.TRUE.equals(tree.getValueAt(2,tree.allColumn()));
        System.out.println("Automatic character grouping and collapsed selections passed");
        System.out.println("File-backed profiles, sparse matrix, direct file updates and legacy migration passed");
    }
}
