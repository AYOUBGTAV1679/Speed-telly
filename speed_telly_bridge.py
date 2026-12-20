# SpeedTellyBridge - input recorder/replayer for Windows
import ctypes
from ctypes import wintypes
import json, os, threading, time, zlib, socket, queue
from pathlib import Path
import tkinter as tk
from tkinter import messagebox, filedialog

if os.name != "nt":
    raise SystemExit("SpeedTellyBridge requires Windows.")

user32 = ctypes.WinDLL("user32", use_last_error=True)
kernel32 = ctypes.WinDLL("kernel32", use_last_error=True)
WH_KEYBOARD_LL, WH_MOUSE_LL = 13, 14
WM_KEYDOWN, WM_KEYUP, WM_SYSKEYDOWN, WM_SYSKEYUP = 0x100, 0x101, 0x104, 0x105
WM_MOUSEMOVE, WM_LBUTTONDOWN, WM_LBUTTONUP = 0x200, 0x201, 0x202
WM_RBUTTONDOWN, WM_RBUTTONUP, WM_MBUTTONDOWN, WM_MBUTTONUP = 0x204, 0x205, 0x207, 0x208
WM_MOUSEWHEEL = 0x20A
LLKHF_INJECTED, LLMHF_INJECTED = 0x10, 0x01
INPUT_MOUSE, INPUT_KEYBOARD = 0, 1
KEYEVENTF_KEYUP, MOUSEEVENTF_MOVE, MOUSEEVENTF_WHEEL = 0x0002, 0x0001, 0x0800
MOUSEEVENTF_LEFTDOWN, MOUSEEVENTF_LEFTUP = 0x0002, 0x0004
MOUSEEVENTF_RIGHTDOWN, MOUSEEVENTF_RIGHTUP = 0x0008, 0x0010
MOUSEEVENTF_MIDDLEDOWN, MOUSEEVENTF_MIDDLEUP = 0x0020, 0x0040

class KBDLLHOOKSTRUCT(ctypes.Structure):
    _fields_=[("vkCode",wintypes.DWORD),("scanCode",wintypes.DWORD),("flags",wintypes.DWORD),("time",wintypes.DWORD),("dwExtraInfo",ctypes.POINTER(ctypes.c_ulong))]
class POINT(ctypes.Structure):
    _fields_=[("x",wintypes.LONG),("y",wintypes.LONG)]
class MSLLHOOKSTRUCT(ctypes.Structure):
    _fields_=[("pt",POINT),("mouseData",wintypes.DWORD),("flags",wintypes.DWORD),("time",wintypes.DWORD),("dwExtraInfo",ctypes.POINTER(ctypes.c_ulong))]
class MOUSEINPUT(ctypes.Structure):
    _fields_=[("dx",wintypes.LONG),("dy",wintypes.LONG),("mouseData",wintypes.DWORD),("dwFlags",wintypes.DWORD),("time",wintypes.DWORD),("dwExtraInfo",ctypes.POINTER(ctypes.c_ulong))]
class KEYBDINPUT(ctypes.Structure):
    _fields_=[("wVk",wintypes.WORD),("wScan",wintypes.WORD),("dwFlags",wintypes.DWORD),("time",wintypes.DWORD),("dwExtraInfo",ctypes.POINTER(ctypes.c_ulong))]
class INPUTUNION(ctypes.Union):
    _fields_=[("mi",MOUSEINPUT),("ki",KEYBDINPUT)]
class INPUT(ctypes.Structure):
    _anonymous_=("u",)
    _fields_=[("type",wintypes.DWORD),("u",INPUTUNION)]

SendInput=user32.SendInput
SendInput.argtypes=[wintypes.UINT,ctypes.POINTER(INPUT),ctypes.c_int]
SendInput.restype=wintypes.UINT
CallNextHookEx=user32.CallNextHookEx
CallNextHookEx.restype=ctypes.c_ssize_t
SetWindowsHookExW=user32.SetWindowsHookExW
SetWindowsHookExW.argtypes=[ctypes.c_int,ctypes.c_void_p,wintypes.HMODULE,wintypes.DWORD]
SetWindowsHookExW.restype=wintypes.HHOOK
UnhookWindowsHookEx=user32.UnhookWindowsHookEx
UnhookWindowsHookEx.argtypes=[wintypes.HHOOK]
UnhookWindowsHookEx.restype=wintypes.BOOL
GetMessageW=user32.GetMessageW
GetMessageW.argtypes=[ctypes.POINTER(wintypes.MSG),wintypes.HWND,wintypes.UINT,wintypes.UINT]
GetMessageW.restype=wintypes.BOOL
GetModuleHandleW=kernel32.GetModuleHandleW
GetModuleHandleW.restype=wintypes.HMODULE

BASE=Path(os.environ.get("LOCALAPPDATA",str(Path.home()))) / "SpeedTellyBridge"
BASE.mkdir(parents=True,exist_ok=True)
PROFILE=BASE/"last-recording.stbr"

class Controller:
    def __init__(self, ui):
        self.ui=ui
        self.lock=threading.RLock()
        self.events=[]
        self.profile=PROFILE
        self.recording=False
        self.playing=False
        self.stop_play=threading.Event()
        self.last_move=None
        self.started=0.0
        self.held=set()
        self.hotkey_down=set()
        self.hooks=[]
        self.command_queue=queue.Queue()
        self.command_worker=threading.Thread(target=self.command_loop,daemon=True)
        self.command_worker.start()
        self.kb_cb=None
        self.ms_cb=None
        self.ui.after(120,self.refresh)

    def say(self,msg):
        self.ui.after(0,lambda:self.status.set(msg))

    def save(self):
        with self.lock:
            payload={"format":1,"created":time.time(),"events":self.events}
            raw=json.dumps(payload,separators=(",",":")).encode()
        tmp=PROFILE.with_suffix(".tmp")
        tmp.write_bytes(zlib.compress(raw,6))
        tmp.replace(PROFILE)
        return len(payload["events"])

    def toggle_record(self):
        with self.lock:
            if not self.recording:
                if self.playing: return
                self.profile=PROFILE
                self.events=[]; self.started=time.perf_counter(); self.last_move=None
                self.recording=True
                self.say("جارٍ التسجيل… اضغط R مرة ثانية للحفظ")
            else:
                self.recording=False
                count=self.save()
                self.say(f"تم حفظ التسجيل: {count} حدث")

    def add(self,kind,*values):
        with self.lock:
            if self.recording:
                self.events.append([round((time.perf_counter()-self.started)*1000,2),kind,*values])

    def command_loop(self):
        while True:
            command = self.command_queue.get()
            try:
                if command == "START_PLAY":
                    self.start_play()
                    continue
                if command == "STOP_PLAY":
                    self.stop_mod_playback()
                    continue
                reply = self.send_mod_command(command)
                if command == "START":
                    if reply.startswith("OK"):
                        self.say("بدأت إعادة الحركة داخل Minecraft. اترك B للإيقاف.")
                    else:
                        with self.lock: self.playing = False
                        self.say("المود غير متصل أو الملف غير صالح: " + reply)
                elif command == "STOP":
                    self.say("تم إيقاف الحركة داخل Minecraft.")
            finally:
                self.command_queue.task_done()

    def send_mod_command(self, command):
        try:
            with socket.socket(socket.AF_INET, socket.SOCK_DGRAM) as sock:
                sock.settimeout(0.35)
                if command == "START":
                    payload=("START\\n"+str(self.profile.resolve())).encode("utf-8")
                else:
                    payload=b"STOP"
                sock.sendto(payload, ("127.0.0.1", 47621))
                reply, _ = sock.recvfrom(512)
                return reply.decode("utf-8", errors="replace")
        except socket.timeout:
            return "NO_MOD"
        except OSError as exc:
            return "ERROR:"+str(exc)

    def start_play(self):
        with self.lock:
            if self.playing or self.recording: return
            if not self.profile.exists():
                self.say("لا يوجد تسجيل. استورد ملف STBR أولاً.")
                return
            self.playing=True
        self.command_queue.put("START")
        self.say("جارٍ الاتصال بالمود…")

    def stop_mod_playback(self):
        with self.lock: self.playing=False
        self.command_queue.put("STOP")

    def play(self,events):
        held_keys=set(); held_mouse=set()
        start=time.perf_counter()
        try:
            for ev in events:
                if self.stop_play.is_set(): break
                target=start+(ev[0]/1000)
                while not self.stop_play.is_set():
                    left=target-time.perf_counter()
                    if left<=0: break
                    self.stop_play.wait(min(left,0.004))
                if self.stop_play.is_set(): break
                kind=ev[1]
                if kind=="k":
                    vk,down=ev[2],bool(ev[3]); self.key(vk,down)
                    (held_keys.add if down else held_keys.discard)(vk)
                elif kind=="m":
                    dx,dy=ev[2],ev[3]; self.mouse(MOUSEEVENTF_MOVE,dx,dy)
                elif kind=="b":
                    flag=ev[2]; down=bool(ev[3])
                    upflag={MOUSEEVENTF_LEFTDOWN:MOUSEEVENTF_LEFTUP,MOUSEEVENTF_RIGHTDOWN:MOUSEEVENTF_RIGHTUP,MOUSEEVENTF_MIDDLEDOWN:MOUSEEVENTF_MIDDLEUP}.get(flag,flag)
                    self.mouse(flag if down else upflag,0,0)
                    (held_mouse.add if down else held_mouse.discard)(flag)
                elif kind=="w": self.mouse(MOUSEEVENTF_WHEEL,0,0,ev[2])
        finally:
            for vk in held_keys: self.key(vk,False)
            for flag in held_mouse:
                up={MOUSEEVENTF_LEFTDOWN:MOUSEEVENTF_LEFTUP,MOUSEEVENTF_RIGHTDOWN:MOUSEEVENTF_RIGHTUP,MOUSEEVENTF_MIDDLEDOWN:MOUSEEVENTF_MIDDLEUP}.get(flag)
                if up: self.mouse(up,0,0)
            with self.lock: self.playing=False
            self.say("التشغيل متوقف وتم تحرير الأزرار.")

    def key(self,vk,down):
        i=INPUT(type=INPUT_KEYBOARD,ki=KEYBDINPUT(wVk=vk,dwFlags=0 if down else KEYEVENTF_KEYUP))
        SendInput(1,ctypes.byref(i),ctypes.sizeof(INPUT))

    def mouse(self,flags,dx=0,dy=0,wheel=0):
        i=INPUT(type=INPUT_MOUSE,mi=MOUSEINPUT(dx=dx,dy=dy,mouseData=wheel & 0xffffffff,dwFlags=flags))
        SendInput(1,ctypes.byref(i),ctypes.sizeof(INPUT))

    def keyboard_hook(self,nCode,wParam,lParam):
        if nCode==0:
            k=ctypes.cast(lParam,ctypes.POINTER(KBDLLHOOKSTRUCT)).contents
            if not (k.flags & LLKHF_INJECTED):
                down=wParam in (WM_KEYDOWN,WM_SYSKEYDOWN)
                up=wParam in (WM_KEYUP,WM_SYSKEYUP)
                if k.vkCode == 0x42:
                    if down and k.vkCode not in self.hotkey_down:
                        self.hotkey_down.add(k.vkCode)
                        self.command_queue.put("START_PLAY")
                    elif up and k.vkCode in self.hotkey_down:
                        self.hotkey_down.discard(k.vkCode)
                        self.command_queue.put("STOP_PLAY")
                    return 1
                if (down or up) and k.vkCode != 0x52: self.add("k",int(k.vkCode),down)
        return CallNextHookEx(None,nCode,wParam,lParam)

    def mouse_hook(self,nCode,wParam,lParam):
        if nCode==0:
            m=ctypes.cast(lParam,ctypes.POINTER(MSLLHOOKSTRUCT)).contents
            if not (m.flags & LLMHF_INJECTED):
                if wParam==WM_MOUSEMOVE:
                    p=(m.pt.x,m.pt.y)
                    if self.last_move is not None:
                        dx,dy=p[0]-self.last_move[0],p[1]-self.last_move[1]
                        if dx or dy: self.add("m",dx,dy)
                    self.last_move=p
                else:
                    mapping={WM_LBUTTONDOWN:(MOUSEEVENTF_LEFTDOWN,True),WM_LBUTTONUP:(MOUSEEVENTF_LEFTDOWN,False),
                    WM_RBUTTONDOWN:(MOUSEEVENTF_RIGHTDOWN,True),WM_RBUTTONUP:(MOUSEEVENTF_RIGHTDOWN,False),
                    WM_MBUTTONDOWN:(MOUSEEVENTF_MIDDLEDOWN,True),WM_MBUTTONUP:(MOUSEEVENTF_MIDDLEDOWN,False)}
                    if wParam in mapping:
                        flag,down=mapping[wParam]; self.add("b",flag,down)
                    elif wParam==WM_MOUSEWHEEL:
                        delta=ctypes.c_short((m.mouseData>>16)&0xffff).value
                        self.add("w",delta)
        return CallNextHookEx(None,nCode,wParam,lParam)

    def hook_thread(self):
        self.kb_cb=ctypes.WINFUNCTYPE(ctypes.c_ssize_t,ctypes.c_int,wintypes.WPARAM,wintypes.LPARAM)(self.keyboard_hook)
        module=GetModuleHandleW(None)
        self.hooks=[
            SetWindowsHookExW(WH_KEYBOARD_LL,ctypes.cast(self.kb_cb,ctypes.c_void_p),module,0)
        ]
        if not all(self.hooks):
            err=ctypes.get_last_error()
            self.say(f"فشل تشغيل مراقبة الإدخال (Windows error {err}). شغّل البرنامج مجدداً.")
            return
        self.say("المراقبة تعمل. اضغط R داخل Minecraft للتسجيل، واستورد STBR ثم اضغط B للتشغيل.")
        msg=wintypes.MSG()
        while GetMessageW(ctypes.byref(msg),None,0,0)>0:
            user32.TranslateMessage(ctypes.byref(msg)); user32.DispatchMessageW(ctypes.byref(msg))

    def import_recording(self):
        path=filedialog.askopenfilename(title="Import STBR recording",filetypes=[("SpeedTelly recording","*.stbr"),("All files","*.*")])
        if not path: return
        try:
            data=json.loads(zlib.decompress(Path(path).read_bytes()))
            if data.get("format") != 1 or not isinstance(data.get("events"),list):
                raise ValueError("الملف ليس تسجيل STBR صالحاً (format/events غير موجودة).")
            if not data["events"]:
                raise ValueError("ملف التسجيل فارغ ولا يحتوي على أحداث.")
            self.profile=Path(path).resolve()
            self.say("تم استيراد %d حدث: %s" % (len(data["events"]), self.profile.name))
        except Exception as exc:
            messagebox.showerror("SpeedTellyBridge","Could not open STBR: "+str(exc))

    def refresh(self):
        with self.lock:
            rec=self.recording; play=self.playing
        self.mode.set("الحالة: تسجيل" if rec else "الحالة: تشغيل" if play else "الحالة: جاهز")
        self.ui.after(150,self.refresh)

    def close(self):
        self.stop_play.set()
        try: self.command_queue.put_nowait("STOP")
        except Exception: pass
        with self.lock:
            if self.recording:
                self.recording=False
                try:self.save()
                except Exception:pass
        for h in self.hooks:
            if h: UnhookWindowsHookEx(h)
        self.ui.destroy()

root=tk.Tk()
root.title("SpeedTellyBridge")
root.geometry("470x245")
root.resizable(False,False)
root.configure(padx=20,pady=18,bg="#20242b")
ctl=Controller(root)
ctl.status=tk.StringVar(value="R داخل المود للتسجيل | B لتشغيل الملف المستورد أثناء الضغط")
ctl.mode=tk.StringVar(value="الحالة: جاهز")
tk.Label(root,text="SpeedTellyBridge",font=("Segoe UI",18,"bold"),bg="#20242b",fg="#ffffff").pack(anchor="w")
tk.Label(root,textvariable=ctl.mode,font=("Segoe UI",12,"bold"),bg="#20242b",fg="#55dd99").pack(anchor="w",pady=(12,4))
tk.Label(root,textvariable=ctl.status,wraplength=420,justify="left",bg="#20242b",fg="#ffffff").pack(anchor="w",pady=7)
tk.Label(root,text="R: بدء التسجيل / حفظه\nB: إعادة الحركة أثناء استمرار الضغط فقط",bg="#20242b",fg="#d8dee9",justify="left").pack(anchor="w",pady=5)
tk.Button(root,text="استيراد تسجيل المود .stbr",command=ctl.import_recording,bg="#3b4655",fg="white",relief="flat",padx=10,pady=5).pack(anchor="w",pady=(7,0))
threading.Thread(target=ctl.hook_thread,daemon=True).start()
root.protocol("WM_DELETE_WINDOW",ctl.close)
root.mainloop()
