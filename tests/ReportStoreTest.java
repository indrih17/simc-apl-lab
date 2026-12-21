package lab.simc;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import static lab.simc.ReportStore.*;

public class ReportStoreTest {
    static Path make(ReportStore store,int i,int done,boolean complete)throws Exception{
        Path d=Files.createDirectories(store.root.resolve("20261221-051648-00"+i+"-sim"));
        Properties c=new Properties();c.setProperty("name","Рейд & test");
        try(var out=Files.newOutputStream(d.resolve("configuration.xml"))){c.storeToXML(out,null);}
        List<String> plan=new ArrayList<>();
        for(int j=0;j<10;j++){
            String id="raid."+j+"T.p1";
            plan.add(id);
            if(j<done){
                for(String ext:List.of(".html",".json",".done"))Files.writeString(d.resolve(id+ext),"1");
            }
        }
        Files.write(d.resolve("run.plan"),plan);
        if(complete)Files.writeString(d.resolve("index.html"),"ok");
        return d;
    }
    public static void main(String[] args)throws Exception{
        if(args.length>1&&args[1].equals("--organize")){
            Path project=Path.of(args[0]);
            var store=new ReportStore(project);
            var before=store.scan();
            var names=List.of(args).subList(2,args.length);
            var map=Folders.organize(project,names);
            var after=store.scan();
            if(!before.skipped().isEmpty()||!after.skipped().isEmpty()||
                !before.runs().stream().map(r->r.id()+r.bytes()+r.state()).toList().equals(after.runs().stream().map(r->r.id()+r.bytes()+r.state()).toList()))
                throw new AssertionError("Changed reports");
            System.out.println("Verified "+after.runs().size()+" reports, "+map);
            return;
        }
        if(args.length>0){
            Snapshot s=new ReportStore(Path.of(args[0])).scan();
            System.out.println("Read-only scan: "+s.runs().size()+" skipped "+s.skipped()+" busy "+s.busy());
            System.out.println(s.runs().stream().collect(java.util.stream.Collectors.groupingBy(Run::state,java.util.stream.Collectors.counting())));
            System.out.println(s.runs().stream().mapToInt(r->r.pages().size()).sum()+" standalone results");
            return;
        }
        Path tmp=Files.createTempDirectory("report-store-");
        var test=Files.createTempDirectory("folders-");
        var names=List.of("S2 raid A","s2 Raid B","s2 full","S3 full","S20 test","Full test","S3 dotc","s3 dotc M+");
        var initial=Folders.organize(test,List.of("S2 raid A"));
        var sample=Files.createDirectory(test.resolve("reports/S2 raid A/20261221-051648-005-sim"));
        Files.writeString(sample.resolve("index.html"),"unchanged");
        var layout=Folders.organize(test,names);
        assert layout.get("S2 raid A").equals(List.of("S2","raid","A"));
        assert layout.get("S20 test").equals(List.of("S20 test"));

        assert Folders.organize(test,names).equals(layout);
        assert Files.exists(test.resolve("reports/S3/dotc/M+/.apl-lab-group"));
        assert new ReportStore(test).locate(null).equals(test.resolve("reports/S2/raid/A").resolve(sample.getFileName()));
        ReportStore store=new ReportStore(tmp);
        assert store.scan().runs().isEmpty();
        Path a=make(store,1,7,false),b=make(store,2,6,false),c=make(store,3,1,false);
        Files.writeString(c.resolve("run.failed"),"error");
        make(store,4,0,true);make(store,5,0,true);
        Files.createDirectory(store.root.resolve("configuration-migration"));
        var group=Files.createDirectory(store.root.resolve("Рейд & test"));
        Files.writeString(group.resolve(".apl-lab-group"),"Рейд & test");
        var latest=store.root.resolve("20261221-051648-005-sim");
        Files.move(latest,group.resolve(latest.getFileName()));
        assert store.locate(null).equals(group.resolve(latest.getFileName()));
        assert store.locate(a.getFileName().toString()).equals(a);
        b=Files.move(b,group.resolve(b.getFileName()));
        var runs=store.scan().runs();
        assert runs.size()==5;
        assert runs.get(4).state().equals("Partial") && runs.get(4).pages().size()==7;
        assert runs.get(2).state().equals("Failed");
        assert candidates(runs,null,0,true).equals(List.of(runs.get(3)));
        assert candidates(runs,null,1,false).equals(List.of(runs.get(1)));
        assert candidates(runs,"other",0,false).isEmpty();
        var now=java.time.LocalDateTime.of(2026,12,30,12,0);
        assert !new Retention(0,0,0,false).enabled();
        assert new Retention(1,0,0,true).candidates(runs,now).equals(List.of(runs.get(1),runs.get(3)));
        assert new Retention(0,1,0,false).candidates(runs,now).equals(List.of(runs.get(1)));
        var big=new Run(runs.get(1).dir(),"big","",false,"Completed",1,List.of(),2L<<30);
        assert new Retention(0,0,1,false).candidates(List.of(runs.get(0),big),now).equals(List.of(big));
        Run old=runs.get(0);
        if(System.getProperty("os.name").startsWith("Windows")){
            try(var lock=java.nio.channels.FileChannel.open(store.root.resolve("run.lock"),
                StandardOpenOption.CREATE,StandardOpenOption.WRITE,com.sun.nio.file.ExtendedOpenOption.NOSHARE_WRITE)){
                assert store.scan().busy();
                try{store.remove(List.of(old),p->{throw new AssertionError();});throw new AssertionError();}catch(IOException expected){}
            }
        }
        store.save(old,"Тест <1>",true);
        var saved=store.scan().runs().get(0);
        assert saved.alias().equals("Тест <1>")&&saved.pinned();
        assert new Retention(1,1,1,true).candidates(List.of(runs.get(1),saved,runs.get(2),runs.get(4)),now).isEmpty();
        System.out.println("Retention by count, age and size, 70 percent, pinned and failed protections passed");
        assert candidates(store.scan().runs(),null,0,false).size()==1;
        try{store.remove(List.of(old),p->{throw new AssertionError();});throw new AssertionError();}catch(IOException expected){}
        try{store.remove(List.of(saved),p->{throw new AssertionError();});throw new AssertionError();}catch(IOException expected){}
        store.save(saved,"",false);
        assert !store.scan().runs().get(0).pinned();
        store.remove(List.of(runs.get(3)),p->{Files.move(p,tmp.resolve("trash"));return true;});
        assert !Files.exists(b)&&Files.exists(a)&&Files.exists(c);
        Files.delete(a.resolve("run.plan"));
        Files.writeString(a.resolve("raid.1T.p1.command.txt"),"legacy");
        assert store.read(a,false).pages().equals(List.of("raid.1T.p1"));
        assert store.read(a,true).state().equals("Unfinished");
        System.out.println("Report store tests passed.");
    }
}
