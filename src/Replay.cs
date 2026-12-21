using System;
using System.IO;
using System.Text;
using System.Linq;
using System.Text.RegularExpressions;
using System.Collections.Generic;
using Map=System.Collections.Generic.Dictionary<string,string>;

partial class SuiteRun {
    static string sourceRun;
    static bool resuming;
    static readonly Dictionary<string,Dictionary<string,object>> reusedRows=new Dictionary<string,Dictionary<string,object>>(CI);
    static string Source(string file){return Path.Combine(root,file);}
    static string RecordedEngine(string dir){
        string path=Path.Combine(dir,"engine.sha256");
        if(Regular(path))return File.ReadAllText(path).Trim();
        foreach(var cmd in Directory.EnumerateFiles(dir,"*.command.txt").Where(Regular)){
            var line=File.ReadLines(cmd).Skip(1).FirstOrDefault();
            if(line!=null&&line.StartsWith("SHA256 "))return line.Substring(7).Trim();
        }
        throw new InvalidDataException("This snapshot has no recorded engine hash.");
    }
    static string Manifest(IEnumerable<string> inputs){
        return String.Join("\n",inputs.OrderBy(x=>x,StringComparer.Ordinal).Select(x=>Hash(Local(x))+" "+x));
    }
    static bool Reuse(Scenario sc,string[] metrics,int iterations,int threads){
        string id=sc.Id;
        string[] required={".command.txt",".json",".html"};
        if(required.Any(ext=>!Regular(Source(id+ext)))||Regular(Source(id+".failed")))return false;
        bool marked=Regular(Source("run.plan"));
        if(marked&&!Regular(Source(id+".done")))return false;
        string cmd=File.ReadAllText(Source(id+".command.txt"));
        if(!cmd.Contains("SHA256 "+exeHash)||!cmd.Contains(" iterations="+iterations+" threads="+threads+" "))return false;
        if(marked){
            string marker=File.ReadAllText(Source(id+".done")).Trim();
            if(marker!="0"&&marker!=Hash(Source(id+".json")))return false;
        }
        if(new FileInfo(Source(id+".html")).Length==0||!Regular(Source(id+".log")))return false;
        using(var stream=File.OpenRead(Source(id+".html"))){
            stream.Position=Math.Max(0,stream.Length-4096);
            using(var reader=new StreamReader(stream))
                if(reader.ReadToEnd().IndexOf("</html>",StringComparison.OrdinalIgnoreCase)<0)return false;
        }
        File.Copy(Source(id+".json"),Local(id+".json"));
        File.Copy(Source(id+".log"),Local(id+".log"));
        try{
            var row=ReadResult(sc,metrics);
            Check(CI.Equals((string)row["baseline"],Baseline(sc.Profile,sc.Baseline)),"Unexpected saved baseline.");
            reusedRows.Add(id,row);
        }catch(Exception e){
            if(e is OutOfMemoryException)throw;
            File.Delete(Local(id+".json"));
            File.Delete(Local(id+".log"));
            Console.WriteLine(id+" incomplete JSON, recalculating.");
            return false;
        }
        foreach(string ext in new[]{".command.txt",".html"})
            if(Regular(Source(id+ext)))File.Copy(Source(id+ext),Local(id+ext));
        File.WriteAllText(Local(id+".done"),Hash(Local(id+".json")));
        File.WriteAllText(Local(id+".reused"),sourceRun);
        sc.Progress=1;
        Console.WriteLine(id+" reused");
        return true;
    }
    static Experiment Prepare(Map options,out string comparisons){
        var plan=LoadSimulation(options,Discover());
        string details=Input(Read(options,"details","Suite/details.simc"),".simc");
        string apl=Input(Read(options,"apl","Suite/apl.simc"),".simc");
        comparisons=Input(Read(options,"comparison_file","Suite/comparisons.simc"),".simc",optional:true);
        if(comparisons!=null&&!Regex.IsMatch(ReadSource(plan,comparisons),@"(?m)^[ \t]*copy[ \t]*="))comparisons=null;
        foreach(var sc in plan.Scenarios){
            sc.Sources=comparisons==null?new[]{details,sc.Profile,apl,sc.File}:new[]{details,sc.Profile,apl,sc.File,comparisons};
            Check(sc.Sources.Distinct(CI).Count()==sc.Sources.Length,"Duplicate source in "+sc.Id);
        }
        return plan;
    }
    static int Estimate(string configuration,string logs){
        var opts=ReadConfiguration(File.ReadAllBytes(configuration));
        string compare;
        var plan=Prepare(opts,out compare);
        folder=root;
        int jobs,threads;
        Plan(plan.Scenarios,opts,logs,Number(opts,"iterations",1,int.MaxValue,0),compare==null?1:Actors(Source(compare)),out jobs,out threads);
        return 0;
    }
}
