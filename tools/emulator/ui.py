import subprocess, re, sys, os
A = os.path.expandvars(r"%LOCALAPPDATA%\Android\Sdk\platform-tools\adb.exe")
def sh(*a): return subprocess.run([A, *a], capture_output=True).stdout.decode("utf-8", "replace")
def dump():
    sh("shell", "uiautomator", "dump", "/sdcard/sst_mine_ui.xml")
    return sh("exec-out", "cat", "/sdcard/sst_mine_ui.xml")
def nodes():
    x = dump()
    out = []
    for m in re.finditer(r'<node [^>]*?text="([^"]*)"[^>]*?content-desc="([^"]*)"[^>]*?bounds="\[(\d+),(\d+)\]\[(\d+),(\d+)\]"', x):
        t, d, a, b, c, e = m.groups()
        out.append((t or d, (int(a)+int(c))//2, (int(b)+int(e))//2))
    return out
def tap(label, exact=False):
    for t, x, y in nodes():
        if (t == label) if exact else (label in t):
            sh("shell", "input", "tap", str(x), str(y)); print("tapped", t, x, y); return True
    print("NOT FOUND", label); return False
if __name__ == "__main__":
    cmd = sys.argv[1]
    if cmd == "list":
        for t, x, y in nodes():
            if t.strip(): print(t.replace("\u2068","").replace("\u2069",""), x, y)
    elif cmd == "tap": tap(sys.argv[2], len(sys.argv) > 3)
    elif cmd == "shot": open(sys.argv[2], "wb").write(subprocess.run([A, "exec-out", "screencap", "-p"], capture_output=True).stdout)
    elif cmd == "swipe": sh("shell", "input", "swipe", *sys.argv[2:6], "300")
