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
using System.Xml;
using System.Xml.Linq;
using D=System.Collections.Generic.Dictionary<string,object>;
using Map=System.Collections.Generic.Dictionary<string,string>;

partial class SuiteRun {
    static string root,folder,sim,exeHash,reportName,revision,gameData;
    static DateTime started;
    static int printedVersion;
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
    static string Input(string value,string ext,bool optional=false){
        string rel=value.Replace('\\','/');
        string[] parts=rel.Split('/');
        Check(!CI.Equals(parts[0],"reports") && !rel.Contains("=") && !rel.StartsWith("-"),"Invalid input "+rel);
        Check(rel.EndsWith(ext,StringComparison.OrdinalIgnoreCase),"Expected "+ext+" at "+rel);
        foreach(string part in parts){
            Check(part.Length>0 && part.Trim()==part && !part.EndsWith(".") && !CI.Equals(part,".git") &&
                part.IndexOfAny(Path.GetInvalidFileNameChars())<0,"Unsafe path "+rel);
        }
        string path=root;
        foreach(string part in parts){
            path=Path.Combine(path,part);
            try{
                Check((File.GetAttributes(path)&FileAttributes.ReparsePoint)==0,"Linked path "+rel);
            }catch(FileNotFoundException){
                if(optional)return null;
                throw;
            }catch(DirectoryNotFoundException){
                if(optional)return null;
                throw;
            }
        }
        Check(File.Exists(path),"Expected "+ext+" at "+rel);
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
    static string[] OrderedScenarios(Dictionary<string,Scenario> found){
        return found.Keys.OrderBy(x=>Regex.Replace(x,@"\d+",m=>m.Value.PadLeft(64,'0')),CI).ThenBy(x=>x,CI).ToArray();
    }
    static IEnumerable<string> SuiteFiles(string path){
        foreach(var file in Directory.EnumerateFiles(path,"*.simc"))
            if(CI.Equals(Path.GetExtension(file),".simc")&&Regular(file))yield return file;
        foreach(var dir in Directory.EnumerateDirectories(path)){
            if(!PlainDir(dir)||!Regex.IsMatch(Path.GetFileName(dir),@"^[\p{L}\d_+][\p{L}\d_+ -]*$"))continue;
            foreach(var file in SuiteFiles(dir))yield return file;
        }
    }
    static string PageId(string id){
        if(!id.Contains("/"))return id;
        using(var sha=SHA256.Create())
            return "group_"+BitConverter.ToString(sha.ComputeHash(Encoding.UTF8.GetBytes(id)),0,12).Replace("-","");
    }
    static string ResolveKey(IEnumerable<string> keys,string id){
        var matches=keys.Where(k=>CI.Equals(k,id)||CI.Equals(Path.GetFileName(k),Path.GetFileName(id))).ToArray();
        return matches.FirstOrDefault(k=>CI.Equals(k,id))??(matches.Length==1?matches[0]:id);
    }
    const string ScenarioDir="Suite/scenarios";
    static Dictionary<string,Scenario> Discover(){
        string path=Path.Combine(root,ScenarioDir);
        foreach(var dir in new[]{Path.Combine(root,"Suite"),path})
            Check(Directory.Exists(dir)&&(File.GetAttributes(dir)&FileAttributes.ReparsePoint)==0,"Missing or linked directory "+dir);
        var discovered=new List<Scenario>();
        foreach(string file in SuiteFiles(path)){
            if(!CI.Equals(Path.GetExtension(file),".simc"))continue;
            string id=Path.GetFileNameWithoutExtension(file);
            Check(token.IsMatch(id)&&!Regex.IsMatch(id,@"^(index|lab|all|etc|con|aux|nul|prn|com\d|lpt\d)$",RegexOptions.IgnoreCase),"Invalid or reserved scenario: "+Path.GetFileName(file));
            string rel=file.Substring(path.Length+1).Replace('\\','/');
            string fight=Input(ScenarioDir+"/"+rel,".simc");
            id=rel.Substring(0,rel.Length-5);
            string hash=Hash(file);
            var meta=Metadata(fight);
            bool sweep=meta.ContainsKey("targets");
            var labels=new HashSet<string>(CI);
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
                string label=sweep?id+"."+n+"T":id;
                Check(labels.Add(label),"Duplicate scenario "+label+" in "+fight);
                string character;
                meta.TryGetValue("character",out character);
                discovered.Add(new Scenario{Id=label,File=fight,FileHash=hash,Targets=n,MaxTime=duration,Character=character,Baseline=Read(meta,"baseline","")});
            }
        }
        var found=discovered.ToDictionary(sc=>sc.Id,CI);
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
        return meta;
    }
    class Scenario { public string Id,ScenarioId,Character,CharacterId,Variant,Profile,Build,BuildId,File,Baseline,Targets,MaxTime,FileHash; public string[] Sources; public string Trial; public double Weight,Progress; }
    class ExperimentProfile { public string Character,CharacterId,Variant,Build,BuildId,Baseline,Text; }
    class Experiment {
        public List<Scenario> Scenarios=new List<Scenario>();
        public Dictionary<string,ExperimentProfile> Profiles=new Dictionary<string,ExperimentProfile>(CI);
        public Map SourceHashes=new Map(CI);
        public Map Sources=new Map(CI);
    }
    static readonly Regex experimentId=new Regex(@"^[a-f0-9]{32}$");
    static readonly Regex profileFileId=new Regex(@"\A[\p{L}0-9_+][\p{L}0-9_+-]{0,62}(?:\.local)?\z",RegexOptions.IgnoreCase|RegexOptions.CultureInvariant);
    static readonly Regex actorClass=new Regex(@"^(death_knight|demon_hunter|druid|evoker|hunter|mage|monk|paladin|priest|rogue|shaman|warlock|warrior)$",RegexOptions.IgnoreCase);
    static string ProfileSource(Experiment experiment,string directory,string id){
        Check(directory=="Suite/characters"?ValidCharacter(id):profileFileId.IsMatch(id),"Invalid .simc profile ID: "+id);
        string path=directory+"/"+id+".simc";
        Check(File.Exists(Path.Combine(root,path)),"Missing "+path+". Open the experiment and select the profile again.");
        return ReadSource(experiment,Input(path,".simc"));
    }
    static string ReadSource(Experiment experiment,string path){
        string text;
        if(experiment.Sources.TryGetValue(path,out text))return text;
        var bytes=File.ReadAllBytes(Path.Combine(root,path));
        text=new UTF8Encoding(false,true).GetString(bytes).TrimStart('\uFEFF');
        experiment.Sources.Add(path,text);
        using(var sha=SHA256.Create())experiment.SourceHashes.Add(path,BitConverter.ToString(sha.ComputeHash(bytes)).Replace("-",""));
        return text;
    }
    static string SimcComment(string text,string key,string fallback){
        var match=Regex.Match(text,@"(?im)^[ \t]*#[ \t]*lab_"+key+@"[ \t]*=[ \t]*([^\r\n]+)\r?$");
        return match.Success?match.Groups[1].Value.Trim():fallback;
    }
    static readonly Regex copyName=new Regex(@"\A[\p{L}0-9_+][\p{L}0-9_+.' -]{0,79}\z");
    static readonly Regex copyHeader=new Regex(@"^copy\s*=\s*([^#]*)(?:#.*)?$",RegexOptions.IgnoreCase);
    static readonly Regex copyOption=new Regex(@"^(talents|class_talents|spec_talents|hero_talents|omnium_talents|head|neck|shoulder|shoulders|back|chest|shirt|tabard|wrist|wrists|hands|waist|legs|feet|finger[12]|trinket[12]|main_hand|off_hand|ranged|items|set_bonus|temporary_enchant|enchant\.[a-z_]+|gear_[a-z_]+|race|food|flask|potion|augmentation)\s*(\+?=)(.*)$",RegexOptions.IgnoreCase);
    static string CopyLabel(string text){
        text=text.Trim();
        return text.Length>=2&&text[0]=='"'&&text[text.Length-1]=='"'?text.Substring(1,text.Length-2).Trim():text;
    }
    static string OptionKey(string line){
        string key=line.Split('=')[0].Trim().TrimEnd('+').Trim().ToLowerInvariant();
        return key=="shoulders"?"shoulder":key=="wrists"?"wrist":key;
    }
    static string SelectCopy(string text,string requested,string file){
        if(!Regex.IsMatch(text,@"(?im)^[ \t]*copy\s*=")){
            Check(requested==null,file+": missing copy "+requested);
            return text;
        }
        var profiles=new Dictionary<string,List<string>>(CI);
        var lines=new List<string>();
        string current=null,baseName=null;
        int declaration=-1,lineNo=0;
        bool hasSpec=false;
        foreach(string raw in text.Split('\n')){
            lineNo++;
            string line=raw.Trim(),where=file+":"+lineNo+": ";
            var header=copyHeader.Match(line);
            if(header.Success){
                Check(baseName!=null&&hasSpec,where+"put copy= after the character and spec.");
                string[] parts=header.Groups[1].Value.Split(',').Select(CopyLabel).ToArray();
                string name=parts[0],parent=parts.Length==2?parts[1]:current;
                Check(parts.Length<=2&&copyName.IsMatch(name),where+"expected copy=Name or copy=Name,Parent");
                Check(!profiles.ContainsKey(name),where+"duplicate copy "+name);
                Check(profiles.ContainsKey(parent),where+"unknown copy parent "+parent);
                lines=new List<string>(profiles[parent]);
                current=name;
                profiles.Add(name,lines);
                continue;
            }
            if(baseName==null||current==baseName){
                if(line!=""&&!line.StartsWith("#")){
                    string key=OptionKey(line);
                    if(actorClass.IsMatch(key)&&baseName==null){
                        declaration=lines.Count;
                        baseName=current=CopyLabel(line.Substring(line.IndexOf('=')+1));
                        profiles.Add(current,lines);
                    }
                    if(key=="spec")hasSpec=true;
                }
                lines.Add(raw.TrimEnd('\r'));
                continue;
            }
            if(line==""||line.StartsWith("#"))continue;
            var option=copyOption.Match(line);
            Check(option.Success,where+"unsupported copy override: "+OptionKey(line));
            string field=OptionKey(line);
            if(option.Groups[2].Value=="="){
                lines.RemoveAll(existing=>{
                    string key=OptionKey(existing);
                    return key==field || (field=="talents"&&new[]{"class_talents","spec_talents","hero_talents"}.Contains(key));
                });
            }
            lines.Add(line);
        }
        Check(baseName!=null&&!CI.Equals(requested,baseName)&&profiles.TryGetValue(requested??baseName,out lines),file+": missing copy "+requested);
        if(requested!=null){
            string declared=profiles.Keys.Single(key=>CI.Equals(key,requested));
            lines[declaration]=OptionKey(lines[declaration])+"=\""+declared+"\"";
            lines.RemoveAll(line=>OptionKey(line)=="name");
        }
        return string.Join("\n",lines);
    }
    static string ComposeProfile(string export,string talents,out string spec,out string baseline){
        var output=new StringBuilder();
        string playerClass=null;
        spec=null;
        baseline=null;
        foreach(string raw in export.TrimStart('\uFEFF').Split('\n')){
            string line=raw.Trim();
            if(line==""||line.StartsWith("#")){output.AppendLine(raw.TrimEnd('\r'));continue;}
            var assignment=Regex.Match(line,@"^([a-zA-Z0-9_.]+)\s*(\+?=)\s*(.*)$");
            Check(assignment.Success,"Expected a single /simc character export. Invalid line: "+line);
            string key=assignment.Groups[1].Value.ToLowerInvariant();
            string value=assignment.Groups[3].Value;
            if(playerClass==null){
                Check(actorClass.IsMatch(key)&&value.Length>0,"The /simc export must start with a character declaration.");
                playerClass=key;
            }else Check(!actorClass.IsMatch(key)&&!new[]{"copy","armory","guild","input","player","enemy","target","pet","profileset","active"}.Contains(key)
                &&!key.StartsWith("profileset."),"Import a single /simc character export. Unexpected option: "+key);
            if(key=="spec")spec=value.Trim();
            if(key=="name")baseline=value.Trim().Trim('"');
            if(key=="actions"||key.StartsWith("actions."))continue;
            if(talents!=null&&new[]{"talents","class_talents","spec_talents","hero_talents"}.Contains(key))continue;
            output.AppendLine(raw.TrimEnd('\r'));
        }
        Check(playerClass!=null&&spec!=null&&Regex.IsMatch(spec,@"^[a-zA-Z_]+$"),"The /simc export must include spec=.");
        spec=playerClass+"/"+spec.ToLowerInvariant();
        if(talents!=null)output.AppendLine("talents="+talents);
        return output.ToString();
    }
    static Map ReadConfiguration(byte[] bytes){
        var settings=new XmlReaderSettings{DtdProcessing=DtdProcessing.Ignore,XmlResolver=null};
        using(var stream=new MemoryStream(bytes))
        using(var reader=XmlReader.Create(stream,settings)){
            var document=XElement.Load(reader);
            Check(document.Name=="properties","Invalid simulation configuration");
            return document.Elements("entry").ToDictionary(e=>(string)e.Attribute("key"),e=>e.Value,CI);
        }
    }
    static bool ValidCharacter(string id){
        var pieces=id.Split('/');
        return profileFileId.IsMatch(pieces.Last())&&pieces.Take(pieces.Length-1).All(s=>Regex.IsMatch(s,@"^[\p{L}\d_+][\p{L}\d_+ -]*$"));
    }
    static Experiment LoadSimulation(Map options,Dictionary<string,Scenario> found){
        var plan=new Experiment();
        string matrix=Read(options,"matrix");
        Check(!String.IsNullOrWhiteSpace(matrix),"Select at least one profile and scenario in the run configuration.");
        var trials=matrix.Split(',');
        Check(trials.Distinct(CI).Count()==trials.Length,"Duplicate selections in simulation configuration");
        var profileIds=new Map(CI);
        string charDir=Path.Combine(root,"Suite","characters");
        Check(PlainDir(charDir),"Missing character directory");
        var characters=SuiteFiles(charDir).Select(f=>f.Substring(charDir.Length+1,f.Length-charDir.Length-6).Replace('\\','/')).ToList();
        foreach(string trial in trials){
            var pair=trial.Split('=');
            Scenario template=null;
            Check(pair.Length==2&&Regex.IsMatch(pair[0],@"^(?:[\p{L}\d_+][\p{L}\d_+ -]*/)*[\w+-]+(?:\.\d+T)?$")&&found.TryGetValue(ResolveKey(found.Keys,pair[0]),out template),"Missing or ambiguous scenario: "+pair[0]);
            string profileId;
            if(!profileIds.TryGetValue(pair[1],out profileId)){
                var ids=pair[1].Split(':');
                var selection=ids[0].Split('@');
                ids[0]=selection[0];
                Check(ids.Length<=2&&ValidCharacter(ids[0])&&ids.Skip(1).All(profileFileId.IsMatch)&&selection.Length<=2&&
                    (selection.Length==1||copyName.IsMatch(selection[1])),"Invalid .simc profile: "+pair[1]);
                ids[0]=ResolveKey(characters,ids[0]);
                var profile=LoadSimulationProfile(plan,ids,selection.Length==2?selection[1]:null);
                profileId="p"+(plan.Profiles.Count+1);
                profileIds.Add(pair[1],profileId);
                plan.Profiles.Add(profileId,profile);
            }
            var input=plan.Profiles[profileId];
            plan.Scenarios.Add(new Scenario{Trial=trial,Id=PageId(template.Id),ScenarioId=template.Id,Character=input.Character,CharacterId=input.CharacterId,
                Variant=input.Variant,Build=input.Build,BuildId=input.BuildId,
                Profile="experiment-profiles/"+profileId+".simc",Baseline=input.Baseline,File=template.File,Targets=template.Targets,
                MaxTime=template.MaxTime,FileHash=template.FileHash});
        }
        foreach(var group in plan.Scenarios.GroupBy(sc=>sc.ScenarioId,CI).Where(group=>group.Count()>1)){
            foreach(var sc in group)sc.Id+="."+Path.GetFileNameWithoutExtension(sc.Profile);
        }
        return plan;
    }
    static ExperimentProfile LoadSimulationProfile(Experiment plan,string[] ids,string variant){
        string export=ProfileSource(plan,"Suite/characters",ids[0]);
        string character=SimcComment(export,"name",null);
        string selected=SelectCopy(export,variant,"Suite/characters/"+ids[0]+".simc");
        string buildName="Original talents",talents=null,buildSpec=null;
        if(ids.Length==2){
            string build=ProfileSource(plan,"Suite/builds",ids[1]);
            buildName=SimcComment(build,"name",ids[1]);
            buildSpec=SimcComment(build,"spec",null);
            string input=String.Join("\n",build.Split('\n').Select(l=>l.Trim()).Where(l=>l!=""&&!l.StartsWith("#")));
            var directive=Regex.Match(input,@"\Atalents[ \t]*=[ \t]*([A-Za-z0-9+/]+={0,2})\z",RegexOptions.IgnoreCase);
            Check(directive.Success,"Expected one talents= line in Suite/builds/"+ids[1]+".simc");
            talents=directive.Groups[1].Value;
        }
        string spec;
        var profile=new ExperimentProfile{CharacterId=ids[0].ToLowerInvariant(),Build=buildName,BuildId=ids.Length==2?ids[1]:null};
        profile.Variant=variant;
        profile.Text=ComposeProfile(selected,talents,out spec,out profile.Baseline);
        if(character==null){
            var actor=export.Split('\n').Select(l=>l.Trim()).First(l=>l!=""&&!l.StartsWith("#"));
            character=actor.Substring(actor.IndexOf('=')+1).Trim().Trim('"');
        }
        profile.Character=character;
        Check(talents==null||CI.Equals(spec,buildSpec),"Build "+buildName+" is incompatible with "+character);
        return profile;
    }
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
    // Estimate cost from the immutable inputs. Preserve report order and all SimC arguments.
    static void Weights(IEnumerable<Scenario> scenarios,string logs,int iterations,int actors){
        var options=new Dictionary<string,Dictionary<string,double>>(CI);
        var setting=new Regex(@"^\s*(max_time|desired_targets)\s*=\s*(\d+(?:\.\d+)?)\s*(?:#.*)?$",RegexOptions.IgnoreCase);
        foreach(var file in scenarios.SelectMany(sc=>sc.Sources).Distinct(CI)){
            var values=new Dictionary<string,double>(CI);
            if(file.StartsWith("experiment-profiles/",StringComparison.OrdinalIgnoreCase)){options[file]=values;continue;}
            foreach(string line in File.ReadLines(Local(file))){
                var match=setting.Match(line);
                double number;
                if(match.Success&&double.TryParse(match.Groups[2].Value,NumberStyles.AllowDecimalPoint,CultureInfo.InvariantCulture,out number))
                    values[match.Groups[1].Value]=number;
            }
            options[file]=values;
        }
        Func<Scenario,string,string,double> estimate=(sc,key,explicitValue)=>{
            double value;
            if(double.TryParse(explicitValue,NumberStyles.AllowDecimalPoint,CultureInfo.InvariantCulture,out value))return value;
            foreach(string source in sc.Sources.Reverse())
                if(options[source].TryGetValue(key,out value))return value;
            return 0;
        };
        var history=History(logs);
        foreach(var sc in scenarios){
            double duration=estimate(sc,"max_time",sc.MaxTime);
            double targets=estimate(sc,"desired_targets",sc.Targets);
            double cost=(duration>0?duration:300)*0.000024*(1+0.07*Math.Max(0,targets-1));
            List<double> samples;
            if(history.TryGetValue(sc.Trial,out samples)||history.TryGetValue(sc.ScenarioId,out samples)){
                var values=samples.OrderBy(x=>x).ToArray();
                cost=values[values.Length/2];
                historyHits++;
            }
            sc.Weight=iterations*actors*cost;
        }
    }
    static string SimArguments(Scenario sc,int iterations,int threads) {
        var sources=sc.Sources;

        var arguments=sources.Select(x=>Q("./"+x)).ToList();
        if(gameData!="inherit")arguments.Insert(1,gameData=="ptr"?"ptr=1":"ptr=0");
        return string.Join(" ",arguments)+(sc.Targets==""?"":" desired_targets="+sc.Targets)
            +(sc.MaxTime==null?"":" max_time="+sc.MaxTime)+" iterations="+iterations+" threads="+threads;
    }
    static ProcessStartInfo Command(string args){
        return new ProcessStartInfo(sim,args){WorkingDirectory=folder,UseShellExecute=false,RedirectStandardError=true,RedirectStandardOutput=true,StandardOutputEncoding=Encoding.UTF8,StandardErrorEncoding=Encoding.UTF8,CreateNoWindow=true};
    }
    static void Preflight(int jobs){
        var pending=queue.Where(sc=>sc.Progress<1).ToList();
        if(pending.Count==0)return;
        Console.WriteLine("Preflight: checking {0} combinations with one iteration each",pending.Count);
        int failures=0;
        Parallel.ForEach(pending,new ParallelOptions{MaxDegreeOfParallelism=jobs},(sc,state)=>{
            using(var child=StartWorker(Command(SimArguments(sc,1,1)+" report_progress=0"))){
                var p=child.Process;
                var stdout=p.StandardOutput.ReadToEndAsync();
                var stderr=p.StandardError.ReadToEndAsync();
                p.WaitForExit();
                string output=stdout.Result+"\n"+stderr.Result;
                if(p.ExitCode==0&&!Regex.IsMatch(output,@"(?im)^\s*Error:"))return;
                string log=Local(sc.Id+".preflight.log");
                File.WriteAllText(log,output);
                var lines=output.Split(new[]{'\n','\r'},StringSplitOptions.RemoveEmptyEntries);
                var message=lines.FirstOrDefault(l=>l.Contains("Error:"))??lines.LastOrDefault();
                Console.Error.WriteLine("Preflight failed: "+sc.Trial+" | "+message+" | "+log);
                Interlocked.Increment(ref failures);
                state.Stop();
            }
        });
        Check(failures==0,"Preflight failed. Full simulation not started.");
        Console.WriteLine("Preflight passed.");
    }
    static bool Run(Scenario sc,int iterations,int threads) {
        string label=sc.Id;
        string args=SimArguments(sc,iterations,threads)+" html="+label+".html json2="+label+".json";
        File.WriteAllText(Local(label+".command.txt"),Q(sim)+" "+args+Environment.NewLine+"SHA256 "+exeHash);
        using(var child=StartWorker(Command(args))) {
            var p=child.Process;
            Console.WriteLine(label+" started");
            var errors=p.StandardError.ReadToEndAsync();
            using(var log=new StreamWriter(Local(label+".log"))) {
                string line;
                var clock=Stopwatch.StartNew();
                int previous=-1,stage=0;
                var pattern=new System.Text.RegularExpressions.Regex(@"\]\s+(\d+)/(\d+)\s+\S+(?:\s+((?:\d+(?:hr|min|sec)\s*)+))?");
                while((line=p.StandardOutput.ReadLine())!=null) {
                    log.WriteLine(line);
                    if(line.StartsWith("SimulationCraft ") && Interlocked.Exchange(ref printedVersion,1)==0)
                        Console.WriteLine(line);
                    if(!line.StartsWith("Generating ")) continue;
                    var m=pattern.Match(line);
                    int done,total;
                    if(!m.Success || !int.TryParse(m.Groups[1].Value,out done) ||
                        !int.TryParse(m.Groups[2].Value,out total) || total<1 || done>total) continue;
                    var batch=Regex.Match(line,@" (\d+)/(\d+) \[");
                    int part=batch.Success?int.Parse(batch.Groups[1].Value):1;
                    int parts=batch.Success?int.Parse(batch.Groups[2].Value):1;
                    if(parts>0&&part>0&&part<=parts)Update(sc,Math.Min(0.99,(part-1+done/(double)total)/parts));
                    if(part!=stage){previous=-1;stage=part;}
                    if(done==previous || (previous>=0 && done<total && clock.ElapsedMilliseconds<2500)) continue;
                    previous=done;
                    clock.Restart();
                    int percent=(int)(100L*done/total);
                    int bars=percent/5;
                    string eta=m.Groups[3].Value.Trim();
                    Console.WriteLine("[{0}] [{1}{2}] {3,3}%  {4}/{5}{6}",label,new string('=',bars),
                        new string('.',20-bars),percent,done,total,done==total?(part==parts?"  writing reports":"  actor complete"):eta==""?"":"  ETA "+eta);
                }
            }
            p.WaitForExit();
            File.AppendAllText(Local(label+".log"),errors.Result);
            if(p.ExitCode!=0)Console.Error.WriteLine(label+" failed. See "+Local(label+".log")+"\n"+errors.Result);
            Console.WriteLine(label+" exit "+p.ExitCode);
            bool ok=p.ExitCode==0 && File.Exists(Local(label+".json")) && File.Exists(Local(label+".html"));
            File.WriteAllText(Local(label+(ok?".done":".failed")),ok?Hash(Local(label+".json")):p.ExitCode.ToString());
            return ok;
        }
    }

    static string TabTitle(string label,int iterations) {
        return label+" · "+(string.IsNullOrEmpty(reportName)?"":reportName+" · ")+
            started.ToString("HH:mm:ss")+" · "+iterations+" iterations"+
            " · "+started.ToString("dd.MM.yyyy")+" · "+revision;
    }
    static void SetTabTitle(string label,int iterations) {
        string path=Local(label+".html");
        try {
            var utf8=new UTF8Encoding(false,true);
            string html=utf8.GetString(File.ReadAllBytes(path));
            var title=System.Text.RegularExpressions.Regex.Match(html,@"(?is)<title\b[^>]*>.*?</title>");
            if(!title.Success) throw new InvalidDataException("No HTML title element");
            string updated=html.Substring(0,title.Index)+"<title>"+H(TabTitle(label,iterations))+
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
        D db=Obj(options,"dbc");
        string used=Get(db,"version_used") as string;
        if(gameData!="inherit")Check(CI.Equals(used,gameData),sc.Id+": requested "+gameData+" but SimC reported "+(used??"unknown data"));
        foreach(var actor in players){
            string active=Get(Obj(actor,"dbc"),"version_used") as string;
            Check(active==null||CI.Equals(active,used),sc.Id+": actor and simulation use different game data. Check ptr settings.");
        }
        D database=Obj(db,used??"");
        string game=used==null?"Unknown game data":"WoW "+Get(database,"wow_version")+" "+used+
            (Get(database,"hotfix_date")==null?"":" · Hotfix "+Get(database,"hotfix_date")+"/"+Get(database,"hotfix_build"));
        string baseline=Baseline(sc.Profile,sc.Baseline);
        Check(players.Count(x=>Equals(Get(x,"name"),baseline))==1,
            "Expected one baseline '"+baseline+"' in "+sc.Id+". Set baseline= in the scenario section.");
        var main=players.Single(x=>Equals(Get(x,"name"),baseline));
        var rates=new Dictionary<string,double[]>(StringComparer.Ordinal);
        string logPath=Local(sc.Id+".log"),actorName=null;
        if(File.Exists(logPath))foreach(string line in File.ReadLines(logPath)){
            if(line.StartsWith("Player: ")){
                actorName=players.Select(x=>(string)x["name"]).OrderByDescending(x=>x.Length)
                    .FirstOrDefault(n=>line.StartsWith("Player: "+n+" ",StringComparison.Ordinal));
            }else if(actorName!=null&&line.TrimStart().StartsWith("DTPS=")){
                var match=Regex.Match(line,@"^\s*DTPS=([0-9.eE+-]+)\s+DTPS-Error=([0-9.eE+-]+)");
                double rate,error;
                if(match.Success&&Double.TryParse(match.Groups[1].Value,out rate)&&Double.TryParse(match.Groups[2].Value,out error))
                    rates[actorName]=new[]{rate,error};
                actorName=null;
            }else if(line.StartsWith("Target: ")||line.StartsWith("Enemy: "))actorName=null;
        }
        var actors=new List<D>();
        foreach(var p in players.OrderByDescending(x=>x==main)){
            var values=new D();
            foreach(string k in metrics){
                var collected=Obj(p,"collected_data");
                if(k=="dtps"){
                    double[] rate;
                    if(CI.Equals(Get(p,"role") as string,"tank")&&rates.TryGetValue((string)p["name"],out rate))
                        values[k]=new{mean=rate[0],err=rate[1],n=Get(Obj(collected,"dtps"),"count")};
                    continue;
                }
                D stat=Obj(collected,k);
                if(k=="damage_taken"){
                    if(!CI.Equals(Get(p,"role") as string,"tank"))continue;
                    // Current SimC JSON2 stores per-fight damage in dtps (verified against HTML).
                    if(Get(stat,"mean")==null)stat=Obj(collected,"dmg_taken");
                    if(Get(stat,"mean")==null)stat=Obj(collected,"dtps");
                }
                if(Get(stat,"mean")==null)continue;
                double n=Convert.ToDouble(Get(stat,"count"));
                object err=null;
                if(n>1&&Get(stat,"mean_std_dev")!=null&&Get(options,"confidence_estimator")!=null)
                    err=Convert.ToDouble(stat["mean_std_dev"])*Convert.ToDouble(options["confidence_estimator"]);
                values[k]=new{mean=stat["mean"],n=n,err=err};
            }
            var equipment=Obj(p,"gear").Keys.ToDictionary(k=>k,k=>Get(Obj(Obj(p,"gear"),k),"encoded_item"));
            actors.Add(new D{{"name",p["name"]},{"values",values},{"talents",Get(p,"talents")},{"items",equipment}});
        }
        Check(actors.Select(x=>x["name"]).Distinct().Count()==actors.Count,"Duplicate actor in "+sc.Id);
        var gear=Obj(main,"gear");
        var stats=Obj(Obj(Obj(main,"collected_data"),"buffed_stats"),"stats");
        var extras=new D();
        extras["race"]=Get(main,"race");
        foreach(var k in new[]{"trinket1","trinket2"})if(gear.ContainsKey(k))
            extras[k]=Get(Obj(gear,k),"name")+" "+Get(Obj(gear,k),"ilevel");
        foreach(var k in new[]{"crit_rating","haste_rating","mastery_rating","versatility_rating"}.Where(stats.ContainsKey))extras[k]=stats[k];
        return new D{{"id",sc.Id},{"scenario",sc.ScenarioId},{"character",sc.Character},{"characterId",sc.CharacterId},
            {"targets",sc.Targets},
            {"variant",sc.Variant},{"build",sc.Build},{"buildId",sc.BuildId},{"profileId",Path.GetFileNameWithoutExtension(sc.Profile)},
            {"spec",Get(main,"specialization")},{"baseline",baseline},{"actors",actors},
            {"extras",extras},{"game",game},
            {"duration",Get(options,"max_time")},{"confidence",Get(options,"confidence")},
            {"version",Get(doc,"version")+" "+Get(doc,"git_revision")}};
    }
    static void WriteReport(D data,int iterations){
        string payload=json.Serialize(data).Replace("<","\\u003c").Replace(">","\\u003e").Replace("&","\\u0026");
        using(var reader=new StreamReader(typeof(SuiteRun).Assembly.GetManifestResourceStream("report"))){
            var page=reader.ReadToEnd().Replace("@@TITLE@@",H(TabTitle("APL Lab",iterations))).Replace("@@DATA@@",payload);
            File.WriteAllText(Local("index.html.tmp"),page);
            File.Move(Local("index.html.tmp"),Local("index.html"));
        }
    }
    static string Argument(string[] args,string flag){
        int i=Array.IndexOf(args,flag);
        if(i<0)return null;
        Check(i+1<args.Length && Array.LastIndexOf(args,flag)==i && !String.IsNullOrWhiteSpace(args[i+1]),"Expected a value after "+flag);
        return args[i+1];
    }
    static string Option(string[] args,string flag){var value=Argument(args,flag);return value==null?null:Path.GetFullPath(value);}
    static int Main(string[] args){
        CultureInfo.DefaultThreadCurrentCulture=CultureInfo.InvariantCulture;
        Thread.CurrentThread.CurrentCulture=CultureInfo.InvariantCulture;
        Console.OutputEncoding=Encoding.UTF8;
        bool created=false;
        try{
            string tools=AppDomain.CurrentDomain.BaseDirectory.TrimEnd('\\');
            root=Option(args,"--project")??Directory.GetParent(tools).FullName;
                if(args.Contains("--list-scenarios")){
                    foreach(string id in OrderedScenarios(Discover()))Console.WriteLine(id);
                    return 0;
                }
            tools=Path.Combine(root,"SimCTools");
            Check(Directory.Exists(tools),"Missing project SimCTools directory.");
            string configuration=Option(args,"--configuration");
            string logs=Path.Combine(root,"reports");
            if(args.Contains("--estimate"))return Estimate(configuration,logs);
            string resumeId=Argument(args,"--resume"),rerunId=Argument(args,"--rerun");
            Check(resumeId==null||rerunId==null,"Choose Resume or Rerun.");
            sourceRun=resumeId??rerunId;
            resuming=resumeId!=null;
            sim=Option(args,"--simc");
            if(sim==null){
                sim=Path.Combine(tools,"simc.exe");
                string external=Environment.GetEnvironmentVariable("SIMC_EXE");
                if(!File.Exists(sim)&&!String.IsNullOrWhiteSpace(external))sim=Path.GetFullPath(external);
            }
            Check(File.Exists(sim)&&CI.Equals(Path.GetExtension(sim),".exe"),"Place simc.exe in SimCTools or select a valid SimulationCraft executable. Missing: "+sim);
            Directory.CreateDirectory(logs);
            Check((File.GetAttributes(logs)&FileAttributes.ReparsePoint)==0,"Linked reports folder");
            using(var engineLock=File.Open(sim,FileMode.Open,FileAccess.Read,FileShare.Read))
            using(var guard=new FileStream(Path.Combine(logs,"run.lock"),FileMode.OpenOrCreate,FileAccess.Write,FileShare.None)){
                exeHash=Hash(sim);
                if(sourceRun!=null){
                    Check(runId.IsMatch(sourceRun),"Invalid snapshot ID.");
                    root=RunDirs(logs).Single(x=>Path.GetFileName(x)==sourceRun);
                    Check(Directory.Exists(root)&&(File.GetAttributes(root)&FileAttributes.ReparsePoint)==0,"Invalid snapshot directory.");
                    configuration=Source(Input("configuration.xml",".xml"));
                    Check(CI.Equals(RecordedEngine(root),exeHash),"The engine does not match the saved snapshot.");
                }
                Check(configuration!=null,"Pass a simulation configuration with --configuration.");
                byte[] configurationBytes=File.ReadAllBytes(configuration);
                Console.WriteLine("SimulationCraft: "+sim+" ["+exeHash.Substring(0,12)+"]");
                var options=ReadConfiguration(configurationBytes);
                gameData=Read(options,"game_data","inherit");
                Check(new[]{"inherit","live","ptr"}.Contains(gameData),"Invalid game_data");
                string engineName=Read(options,"engine_name",Path.GetFileName(sim));
                Console.WriteLine("Engine: "+engineName+" | Game data: "+gameData);
                int iterations=Number(options,"iterations",1,int.MaxValue,0);
                string viewer=Read(options,"report_viewer","idea");
                bool targetChart=!string.Equals(Read(options,"target_chart","true"),"false",StringComparison.OrdinalIgnoreCase);
                Check(new[]{"idea","browser","none"}.Contains(viewer),"Choose idea, browser or none");
                reportName=Read(options,"name");
                string[] metrics={"dps","prioritydps","dtps","damage_taken"};
                string comparisons;
                var plan=Prepare(options,out comparisons);
                var scenarios=plan.Scenarios;
                int jobs,threads;
                started=DateTime.Now;
                string run=started.ToString("yyyyMMdd-HHmmss-fff")+"-sim";
                folder=Path.Combine(GroupFolder(logs,reportName),run);
                Check(!Directory.Exists(folder),"Run already exists");
                Directory.CreateDirectory(folder);
                created=true;
                File.WriteAllText(Local("engine.sha256"),exeHash);
                if(sourceRun!=null)File.WriteAllText(Local("source.txt"),(resuming?"Resume ":"Rerun ")+sourceRun);
                File.WriteAllLines(Local("run.plan"),scenarios.Select(sc=>sc.Id));
                Console.WriteLine(folder);
                var generated=plan.Profiles.ToDictionary(p=>"experiment-profiles/"+p.Key+".simc",p=>p.Value.Text,CI);
                var inputs=scenarios.SelectMany(s=>s.Sources).Concat(plan.SourceHashes.Keys)
                    .Distinct(CI).Where(p=>!generated.ContainsKey(p)).ToArray();
                var hashes=new Map(CI);
                foreach(string rel in inputs){
                    Directory.CreateDirectory(Path.GetDirectoryName(Local(rel)));
                    File.Copy(Path.Combine(root,rel),Local(rel));
                    hashes.Add(rel,Hash(Local(rel)));
                }
                Check(scenarios.All(x=>hashes[x.File]==x.FileHash)&&inputs.All(x=>hashes[x]==Hash(Path.Combine(root,x))),
                    "Inputs changed during snapshot. Run again.");
                Check(plan.SourceHashes.All(source=>hashes[source.Key]==source.Value),"A SimC input changed during snapshot. Run again.");
                File.WriteAllBytes(Local("configuration.xml"),configurationBytes);
                foreach(var profile in generated){
                    Directory.CreateDirectory(Path.GetDirectoryName(Local(profile.Key)));
                    if(sourceRun==null)File.WriteAllText(Local(profile.Key),profile.Value,new UTF8Encoding(false));
                    else File.Copy(Source(Input(profile.Key,".simc")),Local(profile.Key));
                }
                string manifest=Manifest(inputs.Concat(generated.Keys).Concat(new[]{"configuration.xml","engine.sha256"}));
                if(sourceRun!=null&&Regular(Source("inputs.sha256")))
                    Check(File.ReadAllText(Source("inputs.sha256"))==manifest,"Snapshot inputs have changed. Cannot replay.");
                File.WriteAllText(Local("inputs.sha256"),manifest);
                if(sourceRun!=null){
                    if(Regular(Source("threads.txt")))options["threads"]=File.ReadAllText(Source("threads.txt")).Trim();
                    else if(options["threads"]=="auto"){
                        var oldCommand=Directory.EnumerateFiles(root,"*.command.txt").FirstOrDefault(Regular);
                        if(oldCommand!=null){
                            var oldThreads=Regex.Match(File.ReadLines(oldCommand).First(),@" threads=(\d+) ");
                            if(oldThreads.Success)options["threads"]=oldThreads.Groups[1].Value;
                        }
                    }
                }
                Plan(scenarios,options,logs,iterations,comparisons==null?1:Actors(Local(comparisons)),out jobs,out threads);
                File.WriteAllText(Local("threads.txt"),threads.ToString());
                string head=sourceRun==null?Revision():(Regular(Source("revision.txt"))?File.ReadAllText(Source("revision.txt")).Trim():"no Git");
                if(head.Length<7)head="no Git";
                revision=head=="no Git"?head:"base "+head.Substring(0,7);
                File.WriteAllText(Local("revision.txt"),head);
                Console.WriteLine("{0} | {1} iterations | {2} threads per scenario | {3} parallel",reportName,iterations,threads,jobs);
                if(resuming){
                    foreach(var sc in queue)Reuse(sc,metrics,iterations,threads);
                    initial=queue.Sum(x=>x.Weight*x.Progress)/queue.Sum(x=>x.Weight);
                    Console.WriteLine("Resume: {0} reused, {1} pending",queue.Count(x=>x.Progress==1),queue.Count(x=>x.Progress==0));
                }
                EnableControls(Option(args,"--control"));
                if(iterations>1)Preflight(jobs);
                lock(workerLock){timing=true;if(!paused)elapsed.Start();}
                Update(queue[0],queue[0].Progress);
                int failures=0,next=-1;
                Parallel.For(0,jobs,new ParallelOptions{MaxDegreeOfParallelism=jobs},worker=>{
                    int index;
                    while((index=Interlocked.Increment(ref next))<queue.Length){
                        var sc=queue[index];
                        if(sc.Progress==1)continue;
                        if(!Run(sc,iterations,threads))Interlocked.Increment(ref failures);
                        else Update(sc,1);
                    }
                });
                Check(failures==0,"Check scenario logs in "+folder);
                var rows=scenarios.Select(sc=>reusedRows.ContainsKey(sc.Id)?reusedRows[sc.Id]:ReadResult(sc,metrics)).ToArray();
                Check(rows.Select(r=>r["game"]).Distinct().Count()==1,"Scenarios use different game data.");
                Console.WriteLine(rows[0]["game"]);
                foreach(var sc in scenarios)SetTabTitle(sc.Id,iterations);
                D data=new D{{"id",run},{"targetChart",targetChart},{"engineHash",exeHash},{"engineName",engineName},{"name",reportName},{"metrics",metrics},
                    {"iterations",iterations},{"threads",threads},{"jobs",jobs},{"cpuBudget",budget},{"reused",queue.Count(s=>File.Exists(Local(s.Id+".reused")))},{"scenarios",rows}};
                WriteReport(data,iterations);
                Console.WriteLine(Local("index.html"));
                if(!args.Contains("--no-open")){
                    if(viewer=="idea"&&!args.Contains("--standalone"))Console.WriteLine("APL Lab panel: "+Local("index.html"));
                    else if(viewer!="none")Process.Start(new ProcessStartInfo(Local("index.html")){UseShellExecute=true});
                }
            }
            return 0;
        }catch(Exception e){
            if(created)try{File.WriteAllText(Local("run.failed"),e.GetBaseException().Message);}catch(IOException){}catch(UnauthorizedAccessException){}
            Console.Error.WriteLine(e.GetBaseException().Message);return 1;
        }
    }
}
