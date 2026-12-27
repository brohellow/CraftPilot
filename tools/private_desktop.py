"""Start only the isolated Java client on a private, non-interactive Windows desktop."""
import ctypes as c, os,subprocess,uuid,json,msvcrt
from ctypes import wintypes as w
class Startup(c.Structure):
    _fields_=[('cb',w.DWORD),('lpReserved',w.LPWSTR),('lpDesktop',w.LPWSTR),('lpTitle',w.LPWSTR)]+[(k,w.DWORD) for k in 'dwX dwY dwXSize dwYSize dwXCountChars dwYCountChars dwFillAttribute dwFlags'.split()]+[('wShowWindow',w.WORD),('cbReserved2',w.WORD),('lpReserved2',c.c_void_p),('hStdInput',w.HANDLE),('hStdOutput',w.HANDLE),('hStdError',w.HANDLE)]
class Proc(c.Structure):
    _fields_=[('process',w.HANDLE),('thread',w.HANDLE),('pid',w.DWORD),('tid',w.DWORD)]
def run(args,work,env,out,timeout_seconds=360):
    if not 1<=timeout_seconds<=1920:raise ValueError("Invalid isolated client timeout")
    u=c.WinDLL('user32',use_last_error=True);k=c.WinDLL('kernel32',use_last_error=True)
    u.CreateDesktopW.restype=w.HANDLE
    name='KaixinLab_'+uuid.uuid4().hex
    desktop=u.CreateDesktopW(name,None,None,0,0x1ff,None)
    if not desktop:raise c.WinError(c.get_last_error())
    try:
        with open(os.devnull,'rb') as inp:
            oh=msvcrt.get_osfhandle(out.fileno());ih=msvcrt.get_osfhandle(inp.fileno())
            info=Startup(cb=c.sizeof(Startup),lpDesktop=name,dwFlags=0x100,hStdInput=ih,hStdOutput=oh,hStdError=oh)
            proc=Proc()
            cmd=c.create_unicode_buffer(subprocess.list2cmdline([str(a) for a in args]))
            block=c.create_unicode_buffer(''.join(key+'='+val+'\0' for key,val in sorted(env.items(),key=lambda kv:kv[0].upper())))
            os.set_handle_inheritable(oh,True);os.set_handle_inheritable(ih,True)
            try:
                if not k.CreateProcessW(str(args[0])+'.exe',cmd,None,None,True,0x08000400,block,str(work),c.byref(info),c.byref(proc)):
                    raise c.WinError(c.get_last_error())
            finally:
                os.set_handle_inheritable(oh,False);os.set_handle_inheritable(ih,False)
        h=w.HANDLE(proc.process);k.CloseHandle(w.HANDLE(proc.thread))
        try:
            (work/'desktop.json').write_text(json.dumps(dict(pid=proc.pid,desktop=name)),encoding='utf8')
            if k.WaitForSingleObject(h,int(timeout_seconds*1000))!=0:raise TimeoutError('Lab exceeded '+str(timeout_seconds)+' seconds')
            code=w.DWORD()
            if not k.GetExitCodeProcess(h,c.byref(code)):raise c.WinError(c.get_last_error())
            if code.value:raise subprocess.CalledProcessError(code.value,[args[0]])
        finally:
            if k.WaitForSingleObject(h,0)==258:
                k.TerminateProcess(h,1);k.WaitForSingleObject(h,5000)
            k.CloseHandle(h)
    finally:u.CloseDesktop(w.HANDLE(desktop))
