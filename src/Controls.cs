using System;
using System.IO;
using System.ComponentModel;
using System.Collections.Generic;
using System.Diagnostics;
using System.Threading;
using System.Runtime.InteropServices;

partial class SuiteRun {
    // The job handle is owned by SuiteRun until process exit. Even a forced Stop
    // must not strand suspended SimC processes.
    [DllImport("kernel32.dll")] static extern IntPtr CreateJobObject(IntPtr attributes,string name);
    [DllImport("kernel32.dll")] static extern bool SetInformationJobObject(IntPtr job,int kind,ref Limits info,int bytes);
    [DllImport("kernel32.dll")] static extern bool AssignProcessToJobObject(IntPtr job,IntPtr process);
    [DllImport("kernel32.dll")] static extern IntPtr OpenThread(uint access,bool inherit,int id);
    [DllImport("kernel32.dll")] static extern uint GetProcessIdOfThread(IntPtr thread);
    [DllImport("kernel32.dll")] static extern uint SuspendThread(IntPtr thread);
    [DllImport("kernel32.dll")] static extern uint ResumeThread(IntPtr thread);
    [DllImport("kernel32.dll")] static extern bool CloseHandle(IntPtr handle);
    [StructLayout(LayoutKind.Sequential)]
    struct Limits {
        public long userTime,jobTime;
        public uint flags;
        public UIntPtr min,max;
        public uint count;
        public UIntPtr mask;
        public uint priority,scheduling;
        public ulong read,write,other,readBytes,writeBytes,otherBytes;
        public UIntPtr processMemory,jobMemory,peakProcess,peakJob;
    }
    static IntPtr job;
    static readonly object workerLock=new object();
    static readonly List<Worker> workers=new List<Worker>();
    static bool paused,timing;
    sealed class Worker:IDisposable {
        public Process Process;
        public bool protectedByJob;
        readonly Dictionary<int,IntPtr> suspended=new Dictionary<int,IntPtr>();
        public void Pause(){
            if(Process.HasExited)return;
            if(!protectedByJob)throw new IOException("Windows job control unavailable");
            Process.Refresh();
            foreach(ProcessThread thread in Process.Threads)using(thread){
                if(suspended.ContainsKey(thread.Id))continue;
                IntPtr handle=OpenThread(0x0802,false,thread.Id); // query limited information + suspend/resume
                if(handle==IntPtr.Zero)continue; // thread already exited
                if(GetProcessIdOfThread(handle)!=Process.Id||SuspendThread(handle)==UInt32.MaxValue){
                    CloseHandle(handle);
                    continue;
                }
                suspended.Add(thread.Id,handle);
            }
            if(suspended.Count==0&&!Process.HasExited)throw new IOException("Cannot suspend SimC");
        }
        public void Continue(){
            foreach(var handle in suspended.Values){
                ResumeThread(handle);
                CloseHandle(handle);
            }
            suspended.Clear();
        }
        public void Dispose(){
            lock(workerLock){
                workers.Remove(this);
                Continue();
                Process.Dispose();
            }
        }
    }
    static Worker StartWorker(ProcessStartInfo info){
        lock(workerLock){
            while(paused)Monitor.Wait(workerLock);
            Process p=Process.Start(info);
            var worker=new Worker{Process=p};
            try{
                if(job!=IntPtr.Zero)worker.protectedByJob=AssignProcessToJobObject(job,p.Handle);
                p.PriorityClass=ProcessPriorityClass.BelowNormal;
            }catch(InvalidOperationException){}catch(Win32Exception){}
            LimitCpu(p);
            workers.Add(worker);
            return worker;
        }
    }
    static void ContinueWorkers(){
        foreach(var worker in workers)worker.Continue();
        paused=false;
        if(timing)elapsed.Start();
        Monitor.PulseAll(workerLock);
        Console.WriteLine("Simulation resumed");
    }
    static void PollControl(string signal){
        lock(workerLock){
            try{
                if(!File.Exists(signal)){
                    if(paused)ContinueWorkers();
                    return;
                }
                foreach(var worker in workers)worker.Pause();
                if(paused)return;
                elapsed.Stop();
                paused=true;
                File.WriteAllText(Local("run.paused"),"Exclude from timing samples");
                Console.WriteLine("Simulation paused");
            }catch(Exception e){
                ContinueWorkers();
                Console.Error.WriteLine("Pause unavailable: "+e.Message);
            }
        }
    }
    static void EnableControls(string signal){
        if(signal==null)return;
        job=CreateJobObject(IntPtr.Zero,null);
        var limits=new Limits{flags=0x2000}; // JOB_OBJECT_LIMIT_KILL_ON_JOB_CLOSE
        if(job==IntPtr.Zero||!SetInformationJobObject(job,9,ref limits,Marshal.SizeOf(limits))){
            Console.Error.WriteLine("Pause unavailable: could not initialize Windows job");
            return;
        }
        PollControl(signal);
        new Thread(()=>{while(true){Thread.Sleep(200);PollControl(signal);}}){IsBackground=true}.Start();
    }
}
