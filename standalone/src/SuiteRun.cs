using System;
using System.IO;
using System.Linq;
using System.Diagnostics;
using System.Collections.Generic;
using System.Globalization;
using System.Web.Script.Serialization;
using System.Text;
using System.Text.RegularExpressions;
using System.Threading;
using System.Threading.Tasks;
using System.Security.Cryptography;
using System.Net;
using D=System.Collections.Generic.Dictionary<string,object>;
using Map=System.Collections.Generic.Dictionary<string,string>;

class SuiteRun {
    static string root,folder,sim,exeHash,reportName,revision;
    static DateTime started;
    static readonly StringComparer CI=StringComparer.OrdinalIgnoreCase;
    static readonly JavaScriptSerializer json=new JavaScriptSerializer{MaxJsonLength=int.MaxValue,RecursionLimit=512};
    static readonly Regex token=new Regex(@"^[a-zA-Z0-9_+][a-zA-Z0-9_+-]{0,62}$");
    static string Local(string rel){return Path.Combine(folder,rel);}
    static string Q(string value){return "\""+value+"\"";}
    static string H(string s){return WebUtility.HtmlEncode(s);}
    static void Check(bool ok,string message){if(!ok)throw new InvalidDataException(message);}
    static string Hash(string file){
        using(var sha=SHA256.Create())using(var stream=File.OpenRead(file))
            return BitConverter.ToString(sha.ComputeHash(stream)).Replace("-","");
    }
    static string Revision(){
        if(!Directory.Exists(Path.Combine(root,".git"))&&!File.Exists(Path.Combine(root,".git")))return "no Git";
        try{
            var info=new ProcessStartInfo("git.exe","rev-parse --verify HEAD"){
                WorkingDirectory=root,UseShellExecute=false,RedirectStandardOutput=true,RedirectStandardError=true};
            using(var p=Process.Start(info)){
                var line=p.StandardOutput.ReadLine();
                p.WaitForExit();
                if(p.ExitCode==0 && Regex.IsMatch(line??"","^[0-9a-f]{40,64}$"))return line;
            }
        }catch(System.ComponentModel.Win32Exception){}
        return "no Git";
    }
    static string Input(string value,string ext){
        string rel=value.Replace('\\','/');
        string[] parts=rel.Split('/');
        Check(!CI.Equals(parts[0],"reports") && !rel.Contains("=") && !rel.StartsWith("-"),"Invalid input "+rel);
        string path=root;
        foreach(string part in parts){
            Check(part.Length>0 && part.Trim()==part && !part.EndsWith(".") && !CI.Equals(part,".git") &&
                part.IndexOfAny(Path.GetInvalidFileNameChars())<0,"Unsafe path "+rel);
            path=Path.Combine(path,part);
            Check((File.GetAttributes(path)&FileAttributes.ReparsePoint)==0,"Linked path "+rel);
        }
        Check(File.Exists(path)&&rel.EndsWith(ext,StringComparison.OrdinalIgnoreCase),"Expected "+ext+" at "+rel);
        return rel;
    }
    static string Read(Map map,string key,string fallback=null){
        string v;
        if(!map.TryGetValue(key,out v))v=fallback;
        Check(v!=null,"Missing "+key);
        return v;
    }
    static int Number(Map map,string key,int min,int max,int auto){
        string v=Read(map,key);
        if(v=="auto"&&auto>0)return auto;
        int n;
        Check(int.TryParse(v,NumberStyles.None,CultureInfo.InvariantCulture,out n)&&n>=min&&n<=max,"Invalid "+key+"="+v);
        return n;
    }
    const string AutoScenarios="etc.";
    static bool ScenarioEntry(string name){return CI.Equals(name,AutoScenarios)||token.IsMatch(name);}
    static string[] ScenarioList(string value){
        var items=value.Split(',').Select(x=>x.Trim()).ToArray();
        Check(items.All(x=>ScenarioEntry(x)) && items.Distinct(CI).Count()==items.Length,"Invalid or duplicate list entry in "+value);
        return items;
    }
    // Each array row is a switch. Keep disabled names so etc. cannot re-enable them.
    static string ReadArray(string[] lines,ref int i,string path){
        var rows=new List<string>();
        var seen=new HashSet<string>(CI);
        for(;i<lines.Length;i++){
            string row=lines[i].Trim();
            if(row==""||row.StartsWith(";"))continue;
            bool off=row.StartsWith("#");
            if(off)row=row.Substring(1).Trim();
            row=row.Split('#')[0].Trim();
            if(!off&&row=="]"){i++;return "["+string.Join(",",rows)+"]";}
            if(row.EndsWith(","))row=row.Substring(0,row.Length-1).TrimEnd();
            if(off&&!ScenarioEntry(row))continue;
            Check(ScenarioEntry(row)&&seen.Add(row),path+" line "+(i+1)+": invalid or duplicate scenario: "+row);
            rows.Add((off?"#":"")+row);
        }
        throw new InvalidDataException(path+": missing ] after scenarios");
    }
    static string[] SelectScenarios(string value,Dictionary<string,Scenario> found){
        var ordered=found.Keys.OrderBy(x=>Regex.Replace(x,@"\d+",m=>m.Value.PadLeft(64,'0')),CI).ThenBy(x=>x,CI).ToArray();
        if(CI.Equals(value,"all"))return ordered;
        bool array=value.StartsWith("[")&&value.EndsWith("]");
        var rows=array?value.Substring(1,value.Length-2).Split(new[]{','},StringSplitOptions.RemoveEmptyEntries):ScenarioList(value);
        var groups=ordered.GroupBy(id=>Path.GetFileNameWithoutExtension(found[id].File),CI)
            .ToDictionary(g=>g.Key,g=>g.ToArray(),CI);
        var blocked=new HashSet<string>(CI);
        var explicitIds=new HashSet<string>(CI);
        var selected=new List<string>();
        var expanded=new List<string[]>();
        bool automatic=rows.Contains(AutoScenarios,CI);
        foreach(string row in rows){
            bool off=row.StartsWith("#");
            string key=row.TrimStart('#');
            Check(off||!CI.Equals(key,"etc"),"Use etc. (with a period) for automatic scenario discovery.");
            if(CI.Equals(key,AutoScenarios)){if(!off)expanded.Add(null);continue;}
            string[] matches;
            if(!groups.TryGetValue(key,out matches)){
                if(found.ContainsKey(key))matches=new[]{found[key].Id};
                else {
                    if(off)continue;
                    string msg="Unknown scenario "+key+". Available: "+String.Join(", ",groups.Keys.Concat(ordered).Distinct(CI));
                    Check(automatic,msg);
                    Console.WriteLine("Warning: "+msg);
                    continue;
                }
            }
            if(off){blocked.UnionWith(matches);continue;}
            explicitIds.UnionWith(matches);
            expanded.Add(matches);
        }
        var used=new HashSet<string>(CI);
        foreach(var group in expanded){
            foreach(string id in group??ordered){
                if(blocked.Contains(id)||(group==null&&explicitIds.Contains(id)))continue;
                if(used.Add(id))selected.Add(id);
            }
        }
        Check(selected.Count>0,"No scenarios enabled. Enable a scenario or etc. in settings.");
        return selected.ToArray();
    }
    static Dictionary<string,Map> Ini(string path,bool flat){
        var sections=new Dictionary<string,Map>(CI);
        Map section=null;
        if(flat)sections.Add("",section=new Map(CI));
        int i=0;
        var lines=File.ReadAllLines(path,new UTF8Encoding(false,true));
        while(i<lines.Length){
            string raw=lines[i];
            i++;
            string s=raw.Trim(),where=path+" line "+i+": "+s;
            if(s==""||s.StartsWith("#")||s.StartsWith(";"))continue;
            if(!flat&&s.StartsWith("[")&&s.EndsWith("]")){
                var name=s.Substring(1,s.Length-2).Trim();
                Check(!sections.ContainsKey(name) && new[]{"project","characters","files"}.Contains(name,CI),where);
                sections.Add(name,section=new Map(CI));continue;
            }
            int pos=s.IndexOf('=');
            Check(section!=null&&pos>0,where);
            string key=s.Substring(0,pos).Trim();
            Check(token.IsMatch(key)&&!section.ContainsKey(key),where);
            string val=s.Substring(pos+1).Trim();
            if(flat&&CI.Equals(key,"scenarios")&&val=="[")val=ReadArray(lines,ref i,path);
            section.Add(key,val);
        }
        return sections;
    }
    static void Keys(Map map,params string[] allowed){
        foreach(var k in map.Keys)Check(allowed.Contains(k,CI),"Unknown key "+k);
    }
    const string ScenarioDir="Suite/scenarios";
    static Dictionary<string,Scenario> Discover(){
        string path=Path.Combine(root,ScenarioDir);
        foreach(var dir in new[]{Path.Combine(root,"Suite"),path})
            Check(Directory.Exists(dir)&&(File.GetAttributes(dir)&FileAttributes.ReparsePoint)==0,"Missing or linked directory "+dir);
        var found=new Dictionary<string,Scenario>(CI);
        foreach(string file in Directory.EnumerateFiles(path)){
            if(!CI.Equals(Path.GetExtension(file),".simc"))continue;
            string id=Path.GetFileNameWithoutExtension(file);
            Check(token.IsMatch(id)&&!Regex.IsMatch(id,@"^(index|lab|all|etc|con|aux|nul|prn|com\d|lpt\d)$",RegexOptions.IgnoreCase),"Invalid or reserved scenario: "+Path.GetFileName(file));
            string fight=Input(ScenarioDir+"/"+Path.GetFileName(file),".simc");
            string hash=Hash(file);
            var meta=Metadata(fight);
            bool sweep=meta.ContainsKey("targets");
            if(sweep)Check(!File.ReadLines(file).Any(line=>Regex.IsMatch(line,@"^\s*desired_targets\s*=",RegexOptions.IgnoreCase)),fight+": use either $(lab_targets) or desired_targets");
            foreach(string entry in sweep?meta["targets"].Split(','):new[]{""}){
                string[] parts=entry.Split(':');
                string n=parts[0],duration=null;
                if(parts.Length>1){
                    int seconds;
                    Check(parts.Length==2&&int.TryParse(parts[1],NumberStyles.None,CultureInfo.InvariantCulture,out seconds)&&seconds>0&&parts[1]==seconds.ToString(),
                        fight+": invalid timer "+entry+" (expected targets:seconds with positive whole seconds)");
                    duration=parts[1];
                }
                if(sweep){
                    int count;
                    Check(int.TryParse(n,NumberStyles.None,CultureInfo.InvariantCulture,out count)&&count>0&&n==count.ToString(),fight+": invalid target count "+n);
                }
                string label=sweep?n+"T":id;
                Check(!found.ContainsKey(label),"Duplicate scenario "+label+" in "+fight);
                found.Add(label,new Scenario{Id=label,File=fight,FileHash=hash,Targets=n,MaxTime=duration,Character=meta["character"],Baseline=Read(meta,"baseline","")});
            }
        }
        foreach(var sc in found.Values){
            string group=Path.GetFileNameWithoutExtension(sc.File);
            Check(!found.ContainsKey(group)||CI.Equals(found[group].File,sc.File),"Ambiguous scenario name "+group);
        }
        Check(found.Count>0,"No .simc files in "+ScenarioDir);
        return found;
    }
    static Map Metadata(string file){
        var meta=new Map(CI);
        foreach(string line in File.ReadLines(Path.Combine(root,file),new UTF8Encoding(false,true))){
            string text=line.Trim();
            if(!text.StartsWith("$(lab_",StringComparison.OrdinalIgnoreCase))continue;
            var m=Regex.Match(text,@"^\$\(lab_(character|baseline|targets)\)\s*=\s*([^\s#]+)\s*(?:#.*)?$",RegexOptions.IgnoreCase);
            Check(m.Success,file+": invalid APL Lab variable: "+text);
            string key=m.Groups[1].Value,value=m.Groups[2].Value.Trim();
            Check(value!=""&&!meta.ContainsKey(key),file+": empty or duplicate "+key);
            meta.Add(key,value);
        }
        Check(meta.ContainsKey("character"),file+": add $(lab_character)=PROFILE");
        return meta;
    }
    class Scenario { public string Id,Character,File,Baseline,Targets,MaxTime,FileHash; public string[] Sources; }
    static string Baseline(string profile,string requested){
        if(!String.IsNullOrEmpty(requested))return requested;
        foreach(var raw in File.ReadLines(Local(profile))){
            string line=raw.Trim();
            if(line==""||line.StartsWith("#"))continue;
            var m=Regex.Match(line,"^[A-Za-z_]+\\s*=\\s*\"?([^\"#]+)\"?\\s*$");
            if(m.Success)return m.Groups[1].Value.Trim();
            break;
        }
        throw new Exception("Set baseline explicitly for "+profile);
    }
    static bool Run(Scenario sc,int iterations,int threads) {
        string label=sc.Id;
        var sources=sc.Sources;

        string args=string.Join(" ",sources.Select(x=>Q("./"+x)))+(sc.Targets==""?"":" desired_targets="+sc.Targets)
            +(sc.MaxTime==null?"":" max_time="+sc.MaxTime)+" iterations="+iterations+" threads="+threads+" html="+label+".html json2="+label+".json";
        File.WriteAllText(Local(label+".command.txt"),Q(sim)+" "+args+Environment.NewLine+"SHA256 "+exeHash);
        var info=new ProcessStartInfo(sim,args){WorkingDirectory=folder,UseShellExecute=false,RedirectStandardError=true,RedirectStandardOutput=true,StandardOutputEncoding=Encoding.UTF8};
        Console.WriteLine(label+" started");
        using(var p=Process.Start(info)) {
            var errors=p.StandardError.ReadToEndAsync();
            try {p.PriorityClass=ProcessPriorityClass.BelowNormal;}catch(Exception){}
            using(var log=new StreamWriter(Local(label+".log"))) {
                string line;
                var clock=Stopwatch.StartNew();
                int previous=-1;
                var pattern=new System.Text.RegularExpressions.Regex(@"\]\s+(\d+)/(\d+)\s+\S+(?:\s+((?:\d+(?:hr|min|sec)\s*)+))?");
                while((line=p.StandardOutput.ReadLine())!=null) {
                    log.WriteLine(line);
                    if(!line.StartsWith("Generating ")) continue;
                    var m=pattern.Match(line);
                    int done,total;
                    if(!m.Success || !int.TryParse(m.Groups[1].Value,out done) ||
                        !int.TryParse(m.Groups[2].Value,out total) || total<1 || done>total) continue;
                    if(done==previous || (previous>=0 && done<total && clock.ElapsedMilliseconds<2500)) continue;
                    previous=done;
                    clock.Restart();
                    int percent=(int)(100L*done/total);
                    int bars=percent/5;
                    string eta=m.Groups[3].Value.Trim();
                    Console.WriteLine("[{0}] [{1}{2}] {3,3}%  {4}/{5}{6}",label,new string('=',bars),
                        new string('.',20-bars),percent,done,total,done==total?"  writing reports":eta==""?"":"  ETA "+eta);
                }
            }
            p.WaitForExit();
            File.AppendAllText(Local(label+".log"),errors.Result);
            if(p.ExitCode!=0)Console.Error.WriteLine(label+" failed. See "+Local(label+".log")+"\n"+errors.Result);
            Console.WriteLine(label+" exit "+p.ExitCode);
            return p.ExitCode==0 && File.Exists(Local(label+".json")) && File.Exists(Local(label+".html"));
        }
    }

    static string TabTitle(string label,bool quick,int iterations) {
        return label+" · "+(string.IsNullOrEmpty(reportName)?"":reportName+" · ")+
            started.ToString("HH:mm:ss")+" · "+(quick?"Quick":"Full")+" "+iterations+
            " · "+started.ToString("dd.MM.yyyy")+" · "+revision;
    }
    static void SetTabTitle(string label,bool quick,int iterations) {
        string path=Local(label+".html");
        try {
            var utf8=new UTF8Encoding(false,true);
            string html=utf8.GetString(File.ReadAllBytes(path));
            var title=System.Text.RegularExpressions.Regex.Match(html,@"(?is)<title\b[^>]*>.*?</title>");
            if(!title.Success) throw new InvalidDataException("No HTML title element");
            string updated=html.Substring(0,title.Index)+"<title>"+H(TabTitle(label,quick,iterations))+
                "</title>"+html.Substring(title.Index+title.Length);
            File.WriteAllText(path+".tmp",updated,utf8);
            File.Replace(path+".tmp",path,null);
        } catch(Exception e) {
            Console.Error.WriteLine("Could not rename tab for "+label+": "+e.Message);
        }
    }


    static D Obj(D obj,string key){return obj.ContainsKey(key)?obj[key] as D??new D():new D();}
    static object Get(D obj,string key){return obj.ContainsKey(key)?obj[key]:null;}
    static IEnumerable<D> Rows(D obj,string key){return ((Get(obj,key) as System.Collections.IEnumerable)??new object[0]).OfType<D>();}
    static D ReadResult(Scenario sc,string[] metrics){
        D doc=json.Deserialize<D>(File.ReadAllText(Local(sc.Id+".json")));
        D body=Obj(doc,"sim"),options=Obj(body,"options");
        var players=Rows(body,"players").ToList();
        string baseline=Baseline(sc.Character,sc.Baseline);
        Check(players.Count(x=>Equals(Get(x,"name"),baseline))==1,
            "Expected one baseline '"+baseline+"' in "+sc.Id+". Set baseline= in the scenario section.");
        var main=players.Single(x=>Equals(Get(x,"name"),baseline));
        var actors=new List<D>();
        foreach(var p in players.OrderByDescending(x=>x==main)){
            var values=new D();
            foreach(string k in metrics){
                D stat=Obj(Obj(p,"collected_data"),k);
                if(Get(stat,"mean")==null)continue;
                double n=Convert.ToDouble(Get(stat,"count"));
                object err=null;
                if(n>1&&Get(stat,"mean_std_dev")!=null&&Get(options,"confidence_estimator")!=null)
                    err=Convert.ToDouble(stat["mean_std_dev"])*Convert.ToDouble(options["confidence_estimator"]);
                values[k]=new{mean=stat["mean"],n=n,err=err};
            }
            actors.Add(new D{{"name",p["name"]},{"values",values}});
        }
        Check(actors.Select(x=>x["name"]).Distinct().Count()==actors.Count,"Duplicate actor in "+sc.Id);
        var gear=Obj(main,"gear");
        var stats=Obj(Obj(Obj(main,"collected_data"),"buffed_stats"),"stats");
        var extras=new D();
        extras["race"]=Get(main,"race");
        foreach(var k in new[]{"trinket1","trinket2"})if(gear.ContainsKey(k))
            extras[k]=Get(Obj(gear,k),"name")+" "+Get(Obj(gear,k),"ilevel");
        foreach(var k in new[]{"crit_rating","haste_rating","mastery_rating","versatility_rating"}.Where(stats.ContainsKey))extras[k]=stats[k];
        return new D{{"id",sc.Id},{"spec",Get(main,"specialization")},{"baseline",baseline},{"actors",actors},
            {"extras",extras},
            {"duration",Get(options,"max_time")},{"confidence",Get(options,"confidence")},
            {"version",Get(doc,"version")+" "+Get(doc,"git_revision")}};
    }
    static void WriteReport(D data,bool quick,int iterations){
        string payload=json.Serialize(data).Replace("<","\\u003c").Replace(">","\\u003e").Replace("&","\\u0026");
        using(var reader=new StreamReader(typeof(SuiteRun).Assembly.GetManifestResourceStream("report"))){
            var page=reader.ReadToEnd().Replace("@@TITLE@@",H(TabTitle("APL Lab",quick,iterations))).Replace("@@DATA@@",payload);
            File.WriteAllText(Local("index.html.tmp"),page);
            File.Move(Local("index.html.tmp"),Local("index.html"));
        }
    }
    static string Option(string[] args,string flag){
        int i=Array.IndexOf(args,flag);
        if(i<0)return null;
        Check(i+1<args.Length && Array.LastIndexOf(args,flag)==i && !String.IsNullOrWhiteSpace(args[i+1]),"Expected one path after "+flag);
        return Path.GetFullPath(args[i+1]);
    }
    static int Main(string[] args){
        Thread.CurrentThread.CurrentCulture=CultureInfo.InvariantCulture;
        Console.OutputEncoding=Encoding.UTF8;
        try{
            string tools=AppDomain.CurrentDomain.BaseDirectory.TrimEnd('\\');
            root=Option(args,"--project")??Directory.GetParent(tools).FullName;
            tools=Path.Combine(root,"SimCTools");
            Check(Directory.Exists(tools),"Missing project SimCTools directory.");
            bool quick=args.Contains("quick");
            Check(quick!=args.Contains("full"),"Choose quick or full.");
            sim=Option(args,"--simc");
            if(sim==null){
                sim=Path.Combine(tools,"simc.exe");
                string external=Environment.GetEnvironmentVariable("SIMC_EXE");
                if(!File.Exists(sim)&&!String.IsNullOrWhiteSpace(external))sim=Path.GetFullPath(external);
            }
            Check(File.Exists(sim)&&CI.Equals(Path.GetExtension(sim),".exe"),"Place simc.exe in SimCTools or select a valid SimulationCraft executable. Missing: "+sim);
            string logs=Directory.CreateDirectory(Path.Combine(root,"reports")).FullName;
            Check((File.GetAttributes(logs)&FileAttributes.ReparsePoint)==0,"Linked reports folder");
            using(var engineLock=File.Open(sim,FileMode.Open,FileAccess.Read,FileShare.Read))
            using(var guard=new FileStream(Path.Combine(logs,"run.lock"),FileMode.OpenOrCreate,FileAccess.Write,FileShare.None)){
                exeHash=Hash(sim);
                Console.WriteLine("SimulationCraft: "+sim+" ["+exeHash.Substring(0,12)+"]");
                string config=Input(File.Exists(Path.Combine(tools,"config.local.ini"))?"SimCTools/config.local.ini":"SimCTools/config.ini",".ini");
                string configHash=Hash(Path.Combine(root,config));
                var ini=Ini(Path.Combine(root,config),false);
                foreach(string k in new[]{"project","files","characters"})Check(ini.ContainsKey(k),"Missing ["+k+"]");
                var f=ini["files"];
                Keys(ini["project"],"name");Keys(f,"settings","details","apl","comparisons");
                string settings=Input(Read(f,"settings"),".txt"),details=Input(Read(f,"details"),".simc"),
                    apl=Input(Read(f,"apl"),".simc");
                string setHash=Hash(Path.Combine(root,settings));
                var opts=Ini(Path.Combine(root,settings),true)[""];
                Keys(opts,"iterations_quick","iterations_full","threads","scenarios","report_viewer");
                int quickN=Number(opts,"iterations_quick",1,int.MaxValue,0),fullN=Number(opts,"iterations_full",1,int.MaxValue,0);
                int iterations=quick?quickN:fullN;
                string viewer=Read(opts,"report_viewer");
                Check(new[]{"idea","browser","none"}.Contains(viewer),"Choose idea, browser or none");
                reportName=Read(ini["project"],"name");
                string[] metrics={"dps","prioritydps"};
                string selected=Read(opts,"scenarios");
                var found=Discover();
                string[] ids=SelectScenarios(selected,found);

                string comparisons=f.ContainsKey("comparisons")?Input(f["comparisons"],".simc"):null;
                var scenarios=new List<Scenario>();
                foreach(string requested in ids){
                    Check(found.ContainsKey(requested),"Unknown scenario "+requested+". Available: "+String.Join(", ",found.Keys));
                    var sc=found[requested];
                    string fight=sc.File,id=sc.Id,character=sc.Character;
                    Check(ini["characters"].ContainsKey(character),fight+": unknown character "+character+". Available: "+String.Join(", ",ini["characters"].Keys));
                    string profile=Input(ini["characters"][character],".simc");
                    var sources=comparisons==null?new[]{details,profile,apl,fight}:new[]{details,profile,apl,fight,comparisons};
                    Check(sources.Distinct(CI).Count()==sources.Length,"Duplicate source in "+id);
                    sc.Character=profile;sc.Sources=sources;scenarios.Add(sc);
                }
                int cpu=Environment.ProcessorCount;
                int jobs=Math.Min(ids.Length,Math.Min(4,cpu));
                int threads=Number(opts,"threads",1,1024,Math.Min(iterations,Math.Max(1,cpu/jobs)));
                jobs=Math.Min(jobs,Math.Max(1,cpu/threads));
                started=DateTime.Now;
                string run=started.ToString("yyyyMMdd-HHmmss-fff")+(quick?"-quick":"-full");
                folder=Path.Combine(logs,run);
                Check(!Directory.Exists(folder),"Run already exists");
                Directory.CreateDirectory(folder);
                Console.WriteLine(folder);
                var inputs=scenarios.SelectMany(s=>s.Sources).Concat(new[]{settings,config}).Distinct(CI).ToArray();
                var hashes=new Map(CI);
                foreach(string rel in inputs){
                    Directory.CreateDirectory(Path.GetDirectoryName(Local(rel)));
                    File.Copy(Path.Combine(root,rel),Local(rel));
                    hashes.Add(rel,Hash(Local(rel)));
                }
                Check(scenarios.All(x=>hashes[x.File]==x.FileHash)&&hashes[config]==configHash&&hashes[settings]==setHash&&inputs.All(x=>hashes[x]==Hash(Path.Combine(root,x))),"Inputs changed during snapshot. Run again.");
                string head=Revision();
                revision=head=="no Git"?head:"base "+head.Substring(0,7);
                File.WriteAllText(Local("revision.txt"),head);
                Console.WriteLine("{0} | {1} iterations | {2} threads per scenario | {3} parallel",quick?"QUICK":"FULL",iterations,threads,jobs);
                int failures=0;
                Parallel.ForEach(scenarios,new ParallelOptions{MaxDegreeOfParallelism=jobs},sc=>{
                    if(!Run(sc,iterations,threads))Interlocked.Increment(ref failures);
                });
                Check(failures==0,"Check scenario logs in "+folder);
                var rows=scenarios.Select(sc=>ReadResult(sc,metrics)).ToArray();
                foreach(var sc in scenarios)SetTabTitle(sc.Id,quick,iterations);
                D data=new D{{"id",run},{"engineHash",exeHash},{"name",reportName},{"metrics",metrics},
                    {"iterations",iterations},{"threads",threads},{"scenarios",rows}};
                WriteReport(data,quick,iterations);
                Console.WriteLine(Local("index.html"));
                if(!args.Contains("--no-open")){
                    if(viewer=="idea"&&!args.Contains("--standalone"))Console.WriteLine("APL Lab panel: "+Local("index.html"));
                    else if(viewer!="none")Process.Start(new ProcessStartInfo(Local("index.html")){UseShellExecute=true});
                }
            }
            return 0;
        }catch(Exception e){Console.Error.WriteLine(e.GetBaseException().Message);return 1;}
    }
}
