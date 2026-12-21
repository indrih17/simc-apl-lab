using System;
using System.IO;
using System.Linq;
using System.Collections.Generic;
using System.Diagnostics;
using System.Text.RegularExpressions;
using Map=System.Collections.Generic.Dictionary<string,string>;

partial class SuiteRun {
    static int historyHits,budget;
    static double eta,initial;
    static Scenario[] queue;
    static readonly Stopwatch elapsed=new Stopwatch();
    static readonly object progressLock=new object();
    static long lastMessage=-2000;
    static readonly Regex runId=new Regex(@"^\d{8}-\d{6}-\d{3}-sim$");
    static bool Regular(string path){
        return File.Exists(path)&&(File.GetAttributes(path)&FileAttributes.ReparsePoint)==0;
    }
    static int Actors(string path){
        return path==null||!Regular(path)?1:1+File.ReadLines(path).Count(s=>Regex.IsMatch(s,@"^\s*copy\s*=",RegexOptions.IgnoreCase));
    }
    static bool PlainDir(string path){
        return Directory.Exists(path)&&(File.GetAttributes(path)&FileAttributes.ReparsePoint)==0;
    }
    static IEnumerable<string> RunDirs(string logs){
        if(!PlainDir(logs))yield break;
        foreach(var dir in Directory.EnumerateDirectories(logs)){
            if(!PlainDir(dir))continue;
            if(runId.IsMatch(Path.GetFileName(dir)))yield return dir;
            else if(Managed(dir))
                foreach(var run in RunDirs(dir))yield return run;
        }
    }
    static bool Managed(string dir){
        return Regular(Path.Combine(dir,".apl-lab-group"))||Regular(Path.Combine(dir,".apl-lab-prefix"));
    }
    static string ExistingGroup(string parent,string name){
        foreach(var dir in Directory.EnumerateDirectories(parent)){
            if(!PlainDir(dir)||!Managed(dir))continue;
            string marker=Path.Combine(dir,".apl-lab-group");
            if(Regular(marker)&&CI.Equals(File.ReadAllText(marker),name))return dir;
            string child=ExistingGroup(dir,name);
            if(child!=null)return child;
        }
        return null;
    }
    static string GroupFolder(string logs,string name){
        var existing=ExistingGroup(logs,name);
        if(existing!=null)return existing;
        string safe=String.Concat(name.Select(c=>Path.GetInvalidFileNameChars().Contains(c)?'_':c)).Trim().TrimEnd('.',' ');
        if(safe.Length>48)safe=safe.Substring(0,Char.IsHighSurrogate(safe[47])?47:48).TrimEnd('.',' ');
        if(safe.Length==0)safe="Simulation";
        if(Regex.IsMatch(safe,@"(?i)^(con|prn|aux|nul|com[0-9¹²³]|lpt[0-9¹²³]) *(?:\.|$)|^\d{8}-\d{6}-\d{3}-(sim|full|quick)$|^\.git$"))safe="_"+safe;
        for(int i=1;i<=1000;i++){
            string dir=Path.Combine(logs,safe+(i==1?"":" ("+i+")"));
            string marker=Path.Combine(dir,".apl-lab-group");
            if(File.Exists(dir))continue;
            if(!Directory.Exists(dir)){
                Directory.CreateDirectory(dir);
                Check(PlainDir(dir),"Linked report group");
                using(var writer=new StreamWriter(new FileStream(marker,FileMode.CreateNew)))writer.Write(name);
                return dir;
            }
            if(PlainDir(dir)&&Regular(marker)&&File.ReadAllText(marker)==name)return dir;
        }
        throw new IOException("Cannot allocate report group for "+name);
    }
    // Normalize worker seconds by iterations and APL count. Ignore replayed and tiny samples.
    static Dictionary<string,List<double>> History(string logs){
        var history=new Dictionary<string,List<double>>(CI);
        if(!Directory.Exists(logs))return history;
        foreach(string dir in RunDirs(logs).OrderByDescending(x=>Path.GetFileName(x)).Take(100)){
            try{
                if(Regular(Path.Combine(dir,"run.paused"))||!Regular(Path.Combine(dir,"index.html")))continue;
                string config=Path.Combine(dir,"configuration.xml");
                if(!Regular(config))continue;
                var opts=ReadConfiguration(File.ReadAllBytes(config));
                var trials=Read(opts,"matrix").Split(',');
                var counts=trials.GroupBy(x=>x.Split('=')[0],CI).ToDictionary(g=>g.Key,g=>g.Count(),CI);
                var profiles=new Dictionary<string,int>(CI);
                string cmp=Read(opts,"comparison_file","Suite/comparisons.simc");
                int actors=Regex.IsMatch(cmp,@"^[a-zA-Z0-9_ /-]+\.simc$")?Actors(Path.Combine(dir,cmp)):1;
                foreach(string trial in trials){
                    var pair=trial.Split('=');
                    if(pair.Length!=2||!Regex.IsMatch(pair[0],@"^[\w+./ -]+$"))continue;
                    if(!profiles.ContainsKey(pair[1]))profiles.Add(pair[1],profiles.Count+1);
                    string prefix=Path.Combine(dir,PageId(pair[0])+(counts[pair[0]]==1?"":".p"+profiles[pair[1]]));
                    string cmd=prefix+".command.txt",result=prefix+".json";
                    if(!Regular(cmd)||!Regular(result)||File.Exists(prefix+".reused"))continue;
                    var m=Regex.Match(File.ReadLines(cmd).FirstOrDefault()??"",@" iterations=(\d+) threads=(\d+)");
                    if(!m.Success)continue;
                    int n=int.Parse(m.Groups[1].Value),t=int.Parse(m.Groups[2].Value);
                    double seconds=(File.GetLastWriteTimeUtc(result)-File.GetLastWriteTimeUtc(cmd)).TotalSeconds;
                    if(n<100||seconds<0.5||seconds>86400)continue;
                    foreach(string key in new[]{trial,pair[0]}){
                        List<double> samples;
                        if(!history.TryGetValue(key,out samples))history[key]=samples=new List<double>();
                        if(samples.Count<7)samples.Add(seconds*t/(n*actors));
                    }
                }
            }catch(Exception ex){if(ex is OutOfMemoryException)throw;}
        }
        return history;
    }
    static string Duration(double seconds){
        long n=(long)Math.Ceiling(seconds);
        return String.Format("{0:00}:{1:00}:{2:00}",n/3600,n/60%60,n%60);
    }
    static double Predict(int jobs,int threads){
        var load=new double[jobs];
        foreach(var sc in queue){
            int slot=Array.IndexOf(load,load.Min());
            load[slot]+=0.12+sc.Weight*(1+0.012*(threads-1))/threads;
        }
        return load.Max();
    }
    static void Plan(List<Scenario> scenarios,Map opts,string logs,int iterations,int actors,out int jobs,out int threads){
        int cpu=Environment.ProcessorCount;
        int percent=opts.ContainsKey("cpu_percent")?Number(opts,"cpu_percent",1,100,0):100;
        budget=Math.Max(1,cpu*percent/100);
        int manual=Read(opts,"threads")=="auto"?0:Number(opts,"threads",1,1024,0);
        Weights(scenarios,logs,iterations,actors);
        queue=scenarios.OrderByDescending(s=>s.Weight).ToArray();
        jobs=threads=1;
        double best=Double.MaxValue;
        for(int t=1;t<=budget;t++){
            if(manual>0&&t!=Math.Min(manual,budget))continue;
            if(manual==0&&t>iterations)continue;
            int concurrent=Math.Min(queue.Length,budget/t);
            double wall=Predict(concurrent,t);
            // Startup and per-process memory pressure favour fewer workers on near ties.
            double score=wall*(1+0.003*concurrent);
            if(score<best){best=score;eta=wall;threads=t;jobs=concurrent;}
        }
        Console.WriteLine("Plan: {0} x {1} threads | CPU budget {2}/{3} | ETA ~{4} | history {5}/{6}",
            jobs,threads,budget,cpu,Duration(eta),historyHits,queue.Length);
    }
    static void LimitCpu(Process child){
        if(budget>=Environment.ProcessorCount||Environment.ProcessorCount>64)return;
        try{
            long allowed=child.ProcessorAffinity.ToInt64(),mask=0;
            int left=budget;
            for(int i=63;i>=0&&left>0;i--)if((allowed&(1L<<i))!=0){mask|=1L<<i;left--;}
            if(mask!=0)child.ProcessorAffinity=new IntPtr(mask);
        }catch(Exception){Console.Error.WriteLine("Affinity unavailable. Worker thread limit still applies.");}
    }
    static void Update(Scenario sc,double fraction){
        lock(progressLock){
            sc.Progress=Math.Max(sc.Progress,fraction);
            if(fraction<1&&elapsed.ElapsedMilliseconds-lastMessage<2000)return;
            lastMessage=elapsed.ElapsedMilliseconds;
            double progress=queue.Sum(x=>x.Weight*x.Progress)/queue.Sum(x=>x.Weight);
            double remaining=eta*(1-progress);
            if(progress>initial&&elapsed.Elapsed.TotalSeconds>2)
                remaining=elapsed.Elapsed.TotalSeconds*(1-progress)/(progress-initial);
            Console.WriteLine("Overall {0,5}% | {1}/{2} tasks | ETA ~{3}",(Math.Floor(progress*1000)/10).ToString("F1",System.Globalization.CultureInfo.InvariantCulture),
                queue.Count(x=>x.Progress==1),queue.Length,Duration(Math.Max(0,remaining)));
        }
    }
}
