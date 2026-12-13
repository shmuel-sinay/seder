import os, sys, time, subprocess
os.environ["ANDROID_SERIAL"] = "emulator-5554"
sys.path.insert(0, os.path.dirname(os.path.abspath(__file__)))
import ui

def wait_tap(label, exact=False, tries=8, delay=1.0):
    for _ in range(tries):
        for t, x, y in ui.nodes():
            t2 = t.replace("\u2068", "").replace("\u2069", "")
            if (t2 == label) if exact else (label in t2):
                ui.sh("shell", "input", "tap", str(x), str(y))
                print("tapped:", t2, x, y)
                time.sleep(delay)
                return True
        time.sleep(delay)
    print("NOT FOUND:", label)
    return False

def texts():
    return [t.replace("\u2068", "").replace("\u2069", "") for t, x, y in ui.nodes() if t.strip()]

def shot(name):
    open(os.path.join(os.environ.get("SST_OUT", "."), name), "wb").write(subprocess.run([ui.A, "exec-out", "screencap", "-p"], capture_output=True, env=os.environ).stdout)

def type_text(s):
    ui.sh("shell", "input", "text", s)
