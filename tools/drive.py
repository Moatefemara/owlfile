"""Uses the real app on an emulator the way a person would, and checks the files on the phone afterwards.
drive.py <tour|safe|card|doors|fresh|update|pace> <apk>"""
import os, re, subprocess, sys, time, xml.etree.ElementTree as ET
PLAN, APK = sys.argv[1], sys.argv[2]; OUT = "out"; os.makedirs(OUT, exist_ok=True); PKG = "com.owlfile.app"; bad, good = [], []; row = 0; T0 = time.time()
def adb(*a, timeout=90): return subprocess.run(["adb", *a], capture_output=True, timeout=timeout)
def sh(c, timeout=90): return adb("shell", c, timeout=timeout).stdout.decode("utf-8", "replace").strip()
def shot(n):
    with open(f"{OUT}/{n}.png", "wb") as f: f.write(adb("exec-out", "screencap", "-p").stdout)
def check(n, ok, why=""):
    (good if ok else bad).append(n); print(("ok   " if ok else "FAIL ") + n + ("" if ok else "  " + str(why)[:900].replace("\n", " | ")), flush=True)
    global row
    row = 0 if ok else row + 1
    if not ok: shot("fail-%02d" % len(bad))
    if row >= 6: row = 0; raise RuntimeError("lost: six in a row failed")
    return ok
class Node:
    def __init__(s, e): s.text = e.get("text") or ""; s.desc = e.get("content-desc") or ""; s.click = e.get("clickable") == "true"; s.checked = e.get("checked") == "true"; s.cls = e.get("class"); s.pkg = e.get("package"); s.box = list(map(int, re.findall(r"-?\d+", e.get("bounds"))))
    def mid(s): return (s.box[0] + s.box[2]) // 2, (s.box[1] + s.box[3]) // 2
def dump():
    for _ in range(10):
        sh("rm -f /data/local/tmp/w.xml; uiautomator dump /data/local/tmp/w.xml"); raw = adb("exec-out", "cat", "/data/local/tmp/w.xml").stdout.decode("utf-8", "replace")
        try: l = [Node(e) for e in ET.fromstring(raw).iter("node")]
        except ET.ParseError: time.sleep(.7); continue
        w = [n for n in l if n.text in ("Wait", "انتظار")]
        if w and not any("OWLFILE" in n.text for n in l): x, y = w[0].mid(); sh(f"input tap {x} {y}"); time.sleep(5); continue
        return l
    return []
def words(l=None): return "\n".join(dict.fromkeys(n.text or n.desc for n in (l or dump()) if n.text or n.desc))
def find(s, l=None, exact=False):
    l = l if l is not None else dump(); h = [n for n in l if s in (n.text, n.desc)] or ([] if exact else [n for n in l if s in n.text or s in n.desc]); return h[0] if h else None
def wait(s, sec=15, exact=False):
    end = time.time() + sec
    while True:
        n = find(s, exact=exact)
        if n or time.time() > end: return n
        time.sleep(.4)
def gone(s, sec=20):
    end = time.time() + sec
    while time.time() < end:
        if not find(s): return True
        time.sleep(.5)
    return False
def point(x, y, t=.6): sh(f"input tap {x} {y}"); time.sleep(t)
W, H = 1080, 2400
def scroll(up=True): sh(f"input swipe {W//2} {int(H*(.68 if up else .4))} {W//2} {int(H*(.4 if up else .68))} 350"); time.sleep(.6)
def tap(s, sec=10, exact=False, roll=True):
    n = wait(s, sec if not roll else min(sec, 6), exact)
    way = []
    for d in ([True] * 6 + [False] * 8) if roll and not n else []:
        scroll(d); time.sleep(.3); l = dump(); n = find(s, l, exact=exact); way.append([x.text or x.desc for x in l if x.text or x.desc][8:])
        if n: break
    if not n: check(f"tap {s}", False, words() + "\n" + str(way[1:7:2])); return False
    point(*n.mid()); return True
def more():
    """More, on the bar of the selected files and not the one of the page."""
    n = [x for x in dump() if "المزيد" in (x.text, x.desc)]; point(*n[-1].mid(), .8) if n else check("tap المزيد", False, words())
def hold(s, ms=700):
    n = wait(s, 5, True) or wait(s, 2)
    for d in [False] * 4 + [True] * 8 if not n else []:
        scroll(d); time.sleep(.5); n = find(s, exact=True)
        if n: break
    if not n: check(f"hold {s}", False, words()); return False
    x, y = n.mid(); sh(f"input swipe {x} {y} {x} {y} {ms}"); time.sleep(.6); return True
def saw(name, s, sec=15): n = wait(s, sec); check(name, n is not None, words()); return n
def back(t=.7): sh("input keyevent 4"); time.sleep(t)
def typed(s): sh("input text '" + s.replace(" ", "%s") + "'"); time.sleep(.5)
API = int(sh("getprop ro.build.version.sdk")); SD = "/sdcard"
def allow():
    if API >= 30: sh(f"appops set {PKG} MANAGE_EXTERNAL_STORAGE allow")
    else: sh(f"pm grant {PKG} android.permission.READ_EXTERNAL_STORAGE; pm grant {PKG} android.permission.WRITE_EXTERNAL_STORAGE")
    if API >= 33: sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS")
def start(wait_home=True):
    sh(f"am start -W -n {PKG}/.MainActivity"); 
    if wait_home: wait("الرئيسية", 25)
def stop(): sh(f"am force-stop {PKG}"); time.sleep(.6)
def kill(): sh(f"su 0 kill -9 $(pidof {PKG}) || kill -9 $(pidof {PKG})"); time.sleep(.6)
def crash(name):
    c = "\n".join(l for l in adb("logcat", "-d", "-b", "crash").stdout.decode("utf-8", "replace").split("\n")); mine = PKG in c; check(f"{name}: no crash", not mine, c[-1500:])
    a = sh("logcat -d -s ActivityManager:E | grep -i 'ANR in com.owlfile' | head -3"); check(f"{name}: never stuck", not a, a)
    if mine: open(f"{OUT}/crash.txt", "w").write(c)
def sums(d): return dict(reversed(l.split("  ", 1)) for l in sh(f"cd '{d}' && find . -type f ! -name '.nomedia' ! -path '*/.OwlBin/*' -exec sha256sum {{}} + | sort -k2", 300).split("\n") if "  " in l)
def ls(d): return sh(f"ls -A '{d}'").split("\n")

def boot(first=None):
    global W, H
    adb("root"); time.sleep(2); adb("wait-for-device")
    sh("setprop persist.sys.timezone Africa/Cairo")
    # The newest system doesn't come up again after this, so there only the app itself is put in Arabic.
    if API < 37: sh("setprop persist.sys.locale ar-EG; stop; sleep 2; setprop sys.boot_completed 0; start"); time.sleep(6)
    end = time.time() + 240
    while time.time() < end and sh("getprop sys.boot_completed") != "1": time.sleep(2)
    time.sleep(10); sh("input keyevent 82; wm dismiss-keyguard; settings put secure show_ime_with_hard_keyboard 0; settings put system screen_off_timeout 1800000; settings put global package_verifier_enable 0; settings put secure immersive_mode_confirmations confirmed; settings put global hidden_api_policy 1")
    sh("settings put global sysui_demo_allowed 1"); [sh("am broadcast -a com.android.systemui.demo -e command " + c) for c in ("enter", "clock -e hhmm 1010", "battery -e level 100 -e plugged false", "network -e wifi show -e level 4 -e fully true", "network -e mobile hide", "notifications -e visible false")]
    m = []
    for _ in range(60):
        m = re.findall(r"(\d+)x(\d+)", sh("wm size"))
        if m and "package:" in sh("pm path android"): break
        time.sleep(2)
    W, H = map(int, m[-1]); r = adb("install", "-r", first or APK, timeout=180); check("installs", b"Success" in r.stdout, r.stdout + r.stderr); sh(f"cmd locale set-app-locales {PKG} --user 0 --locales ar-EG") if API >= 37 else 0; sh("logcat -c; logcat -b crash -c")
def fill():
    for d in os.listdir("samples"): adb("push", f"samples/{d}", f"{SD}/", timeout=180)
    sh(f"cd {SD}/DCIM/Camera; for f in IMG_*; do n=${{f#IMG_}}; touch -t $(echo $n | cut -c1-8)$(echo $n | cut -c10-13) $f; done; cd {SD}; find Documents Pictures Movies Music -type f -exec touch -t 202612201130 {{}} +; rmdir Alarms Audiobooks Notifications Podcasts Ringtones Recordings")
    sh("content call --uri content://media --method scan_volume --arg external_primary" if API >= 29 else f"for f in $(find {SD}/DCIM {SD}/Pictures -type f | tr ' ' '?'); do am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d \"file://$f\" > /dev/null; done", 180); time.sleep(4)

def look():
    """Only to see whether this phone can be used at all."""
    allow(); start(); shot("home"); check("home shows", find("الرئيسية") is not None, words())

def probe():
    """How lists move on this phone, step by step."""
    allow(); start(); into(); sh(f"mkdir -p {SD}/تاني {SD}/قديم {SD}/هدف {SD}/وارد"); time.sleep(1); into()
    def at(): return [n.text or n.desc for n in dump() if n.box[0] > 200 and n.box[1] > 400 and (n.text or n.desc)]
    print("     first", at(), flush=True)
    for i in range(5): scroll(True); print("     up", i, at(), flush=True)
    print("     found", find("وارد", exact=True) is not None, flush=True); tap("وارد", exact=True); print("     inside", words().replace("\n", " | "), flush=True); shot("inside")
    sh(f"echo x > {SD}/وارد/ورقة.txt"); time.sleep(3); print("     a file made meanwhile", words().replace("\n", " | "), flush=True)

def photos(n, of=()):
    """Big pictures the way a phone's camera writes them: twelve million points, and a small picture of itself inside."""
    from PIL import Image, ImageDraw, ImageFilter
    import io, random, struct; os.makedirs("made12", exist_ok=True)
    for k in range(n):
        r = random.Random(k); im = Image.effect_noise((1000, 750), 60).convert("RGB").resize((4000, 3000), Image.BILINEAR); d = ImageDraw.Draw(im)
        for _ in range(60): x, y = r.randrange(4000), r.randrange(3000); g = r.randrange(256); d.ellipse([x, y, x + r.randrange(900), y + r.randrange(900)], fill=(g, g, g))
        if of: im = Image.open(of[k % len(of)]).convert("RGB"); im = im.crop((0, 0, im.width, im.width * 3 // 4)).resize((4000, 3000), Image.LANCZOS)
        im = Image.blend(im, Image.effect_noise((4000, 3000), 40).convert("RGB"), .07 if of else .25); t = io.BytesIO(); im.resize((512, 384)).save(t, "JPEG", quality=80); t = t.getvalue(); b = io.BytesIO(); im.save(b, "JPEG", quality=96 if of else 88); b = b.getvalue()
        e = lambda tag, typ, cnt, v: struct.pack("<HHII", tag, typ, cnt, v)
        ifd0 = struct.pack("<H", 1) + e(0x112, 3, 1, 1) + struct.pack("<I", 26); ifd1 = struct.pack("<H", 3) + e(0x103, 3, 1, 6) + e(0x201, 4, 1, 26 + 42) + e(0x202, 4, 1, len(t)) + struct.pack("<I", 0)
        x = b"Exif\0\0" + b"II*\0" + struct.pack("<I", 8) + ifd0 + ifd1 + t; open(f"made12/{k}.jpg", "wb").write(b[:2] + b"\xff\xe1" + struct.pack(">H", len(x) + 2) + x + b[2:])
def longpdf(n):
    o = [b"<</Type/Catalog/Pages 2 0 R>>", b"<</Type/Pages/Count %d/Kids[%s]>>" % (n, b" ".join(b"%d 0 R" % (4 + 2 * i) for i in range(n))), b"<</Type/Font/Subtype/Type1/BaseFont/Helvetica>>"]
    for i in range(n): s = b"BT /F 14 Tf 60 760 Td 18 TL " + b"".join(b"(Page %d line %d of plain words) ' " % (i + 1, j) for j in range(38)) + b"ET"; o += [b"<</Type/Page/Parent 2 0 R/MediaBox[0 0 595 842]/Resources<</Font<</F 3 0 R>>>>/Contents %d 0 R>>" % (5 + 2 * i), b"<</Length %d>>stream\n%s\nendstream" % (len(s), s)]
    b = b"%PDF-1.4\n"; at = []
    for i, x in enumerate(o): at.append(len(b)); b += b"%d 0 obj%s endobj\n" % (i + 1, x)
    z = len(b); b += b"xref\n0 %d\n0000000000 65535 f \n" % (len(o) + 1) + b"".join(b"%010d 00000 n \n" % a for a in at) + b"trailer<</Size %d/Root 1 0 R>>startxref\n%d\n%%%%EOF" % (len(o) + 1, z); open("long.pdf", "wb").write(b)
def marks(): return [(int(m[1]), m[2]) for m in re.finditer(r"owlpace\s*: (\d+) (.*)", adb("logcat", "-d", "-s", "owlpace:D").stdout.decode("utf-8", "replace"))]
def pace():
    """How long the owner waits, measured inside the app: from asking for something to seeing it."""
    allow(); sh("setprop log.tag.owlpace DEBUG"); photos(8); longpdf(400); D = f"{SD}/Pace"; sh(f"mkdir -p {D}/many {D}/photos {D}/tree"); [adb("push", f"made12/{k}.jpg", f"{D}/src{k}.jpg") for k in range(8)]; adb("push", "long.pdf", f"{D}/long.pdf"); adb("push", next(os.path.join("samples/Movies", f) for f in os.listdir("samples/Movies")), f"{D}/v.mp4")
    sh(f"cd {D}/many; i=0; while [ $i -lt 5000 ]; do echo $i > note$i.txt; i=$((i+1)); done; i=0; while [ $i -lt 60 ]; do mkdir dir$i; i=$((i+1)); done", 600)
    sh(f"cd {D}; i=0; while [ $i -lt 400 ]; do cp src$((i%8)).jpg photos/IMG_$((10000+i)).jpg; i=$((i+1)); done; mkdir videos; i=0; while [ $i -lt 40 ]; do cp v.mp4 videos/VID_$i.mp4; i=$((i+1)); done; rm src*.jpg", 900)
    sh(f"cd {D}/tree; i=0; while [ $i -lt 400 ]; do mkdir -p d$((i%20))/e$i; j=0; while [ $j -lt 25 ]; do echo $j > d$((i%20))/e$i/f$i-$j.dat; j=$((j+1)); done; i=$((i+1)); done", 900)
    sh("content call --uri content://media --method scan_volume --arg external_primary", 300); time.sleep(8); res = {}
    def cold(): sh("su 0 sh -c 'sync; echo 3 > /proc/sys/vm/drop_caches'"); time.sleep(1)
    def go(p): sh(f"am start -n {PKG}/.MainActivity -a com.owlfile.app.GO --es at 'file|{p}'")
    def took(a, *names, sec=60):
        end = time.time() + sec; m = []
        while time.time() < end:
            m = marks(); i = next((k for k in range(len(m) - 1, -1, -1) if m[k][1] == a or a == "go" and m[k][1].startswith("go ")), None)
            if i is not None and all(any(x[1].startswith(n) for x in m[i + 1:]) for n in names): return [next(x[0] for x in m[i + 1:] if x[1].startswith(n)) - m[i][0] for n in names]
            time.sleep(.5)
        return [None] * len(names)
    def note(k, v): res.setdefault(k, []).append(v); print(f"     {k}: {v}", flush=True)
    def clear(): adb("logcat", "-c"); time.sleep(.3)
    for r in range(4):
        stop(); cold(); clear(); sh(f"am start -n {PKG}/.MainActivity"); time.sleep(6); m = marks(); s = next((int(x[1].split()[1]) for x in m if x[1].startswith("app ")), 0); h = next((x[0] for x in m if x[1] == "home"), 0); note("start to home", h - s)
        if r == 0: continue
        for name, p in [("5000 files", "many"), ("400 photos", "photos"), ("40 videos", "videos")]:
            if r == 1: sh(f"su 0 rm -rf /data/data/{PKG}/cache/thumbs"); stop(); sh(f"am start -n {PKG}/.MainActivity"); time.sleep(5)
            go(f"{D}/tree"); time.sleep(1.5); stop(); cold(); sh(f"am start -n {PKG}/.MainActivity"); time.sleep(4); clear(); go(f"{D}/{p}"); a = took("go", "drawn", "filled"); note(f"{name}, {'first time' if r == 1 else 'later'}: names, pictures", a); m = marks(); k0 = next((x[0] for x in m if x[1].startswith("go ")), 0); print("       " + ", ".join(f"{x[1]} {x[0] - k0}" for x in m if x[0] >= k0), flush=True); shot(f"pace-{p}-{r}"); time.sleep(1)
            if p != "photos": continue
            clear(); sh(f"dumpsys gfxinfo {PKG} reset"); [sh(f"input swipe 540 1700 540 500 100") for _ in range(8)]; o = sh(f"dumpsys gfxinfo {PKG} framestats"); hd = re.search(r"Flags,.*", o); hd = hd[0].strip().strip(",").split(",") if hd else []; fr = [dict(zip(hd, map(int, l.strip().strip(",").split(",")))) for l in o.split("\n") if re.match(r"\d+,\d+,", l)]; ms = sorted((f["SyncQueued"] - f["HandleInputStart"]) / 1e6 for f in fr if f.get("SyncQueued")); note("fling over photos, the app's part of a frame: half, nine in ten, worst", [round(ms[len(ms) // 2], 2), round(ms[len(ms) * 9 // 10], 2), round(ms[-1], 2)] if ms else None)
        clear(); go(f"{D}/tree"); took("go", "drawn"); clear(); go(f"{D}/many"); note("5000 files, again at once", took("go", "drawn", "filled"))
        time.sleep(3); clear(); go(f"{D}/photos/IMG_10003.jpg"); note("open a photo: something to see, sharp", took("pic", "pic", "pic seen")); back(1); clear(); go(f"{D}/long.pdf"); note("open a 400 page PDF", took("pdf", "pdf seen")); back(1)
        stop(); cold(); sh(f"am start -n {PKG}/.MainActivity"); time.sleep(5); clear(); tap("الصور", exact=True); note("all pictures", took("cat", "drawn", "filled")); back(1)
        stop(); cold(); clear(); sh(f"am start -n {PKG}/.MainActivity -a com.owlfile.app.GO --es go search"); time.sleep(4); clear(); sh("input text note49"); note("search", took("find", "show", "found")); back(); back()
        stop(); cold(); clear(); sh(f"am start -n {PKG}/.MainActivity -a com.owlfile.app.GO --es go storage"); note("measure the storage", took("scan", "scanned"))
    crash("pace"); check("measured", True); import json; json.dump(res, open(f"{OUT}/pace.json", "w"), ensure_ascii=False, indent=1)

def fields(): return [n for n in dump() if n.cls == "android.widget.EditText"]
def pages(f):
    """How many pages a document has. Newer Androids pack that part of it."""
    import zlib; d = open(f, "rb").read(); more = [d]
    for m in re.finditer(rb"stream\r?\n", d):
        try: more.append(zlib.decompressobj().decompress(d[m.end():]))
        except zlib.error: pass
    return len(re.findall(rb"/Type\s*/Page[^s]", b" ".join(more) + b" "))
def fresh():
    """What is new in the second version: the ways to look, the gestures, and the cleaning."""
    allow(); fill(); photos(3, sorted(os.path.join(r, f) for r, _, l in os.walk("samples/DCIM") for f in l if f.endswith(".jpg"))[1::3]); [adb("push", f"made12/{k}.jpg", f"{SD}/DCIM/Camera/IMG_2026120{k + 1}_10000{k}.jpg") for k in range(3)]; adb("push", "made12/0.jpg", f"{SD}/DCIM/Camera/IMG_20261201_100009.jpg")
    old = "touch -t 202601011200"; sh(f"cd {SD}; mkdir -p 'فاضي خالص' Download DCIM/.thumbnails Pictures/Screenshots; dd if=/dev/urandom of=Download/film.mp4.crdownload bs=1048576 count=30; dd if=/dev/urandom of=DCIM/.thumbnails/9.jpg bs=1024 count=900; dd if=/dev/urandom of='Download/كتاب قديم.pdf' bs=1024 count=5000; {old} Download/film.mp4.crdownload DCIM/.thumbnails/9.jpg 'Download/كتاب قديم.pdf'"); sh("content call --uri content://media --method scan_volume --arg external_primary" if API >= 29 else f"for f in {SD}/DCIM/Camera/*; do am broadcast -a android.intent.action.MEDIA_SCANNER_SCAN_FILE -d file://$f > /dev/null; done", 180)
    start(); time.sleep(4); shot("n01-home"); into(); shot("n02-files")
    # ways to look
    tap("طريقة العرض", exact=True); time.sleep(.6); shot("n03-ways"); tap("جدول", exact=True); back(); time.sleep(.6); shot("n04-table"); check("table: heads of columns", find("التاريخ", exact=True) is not None, words()); tap("طريقة العرض", exact=True); tap("شجرة", exact=True); back(); time.sleep(.5); n = wait("الكاميرا")
    if n: point(n.box[2] - 26, n.mid()[1], 1.2); shot("n05-tree"); check("tree: unfolds in place", find("Camera") is not None, words())
    tap("طريقة العرض", exact=True); tap("قايمة", exact=True); back(); tap("الكاميرا", exact=True); tap("Camera", exact=True); time.sleep(3); shot("n06-auto"); tap("طريقة العرض", exact=True); tap("حيطة صور", exact=True); back(); time.sleep(2.5); shot("n07-wall"); tap("طريقة العرض", exact=True); tap("كروت", exact=True); back(); time.sleep(2); shot("n08-cards"); tap("طريقة العرض", exact=True); tap("بالتاريخ", exact=True); tap("مربعات", exact=True); back(); time.sleep(2); shot("n09-days")
    back(); back(); into("مشروع العمارة"); check("another folder keeps the usual look", find("طريقة العرض") is not None); shot("n10-other")
    # a closer look
    into("المستندات"); n = [x for x in dump() if x.text.endswith((".pdf", ".docx", ".xlsx")) or ".pdf" in x.desc]; 
    if n: x, y = n[0].mid(); subprocess.Popen(["adb", "shell", f"input swipe {x} {y} {x} {y} 2600"]); time.sleep(2.2); shot("n11-peek"); time.sleep(1.4); shot("n12-stay"); saw("a long hold brings it closer", "افتح"); back()
    check("and back closes it", find("المستندات") is not None, words())
    # the round button
    tap("جديد", exact=True); time.sleep(.6); shot("n13-fan"); saw("the round button fans out", "صورة هنا"); tap("فولدر", exact=True); time.sleep(.8); back(); back() if not find("المستندات") else 0; tap("ملفاتي", exact=True)
    hold("ملفاتي"); time.sleep(.8); shot("n14-jump"); saw("hold Files: places", "روح لـ"); back()
    # pictures into a document, folders held against each other
    tap("الرئيسية", exact=True); scroll(False); tap("الصور", exact=True); time.sleep(3); shot("n15-pictures"); n = [x for x in dump() if "IMG_" in x.desc or "IMG_" in x.text]
    if n: x, y = n[0].mid(); sh(f"input swipe {x} {y} {x} {y} 700"); time.sleep(.8); point(*n[1].mid(), .5) if len(n) > 1 else 0; shot("n16-picked"); more(); tap("اعملهم ملف PDF"); time.sleep(1); tap("اعمله", exact=True); idle_work(90); time.sleep(2); p = sh(f"find {SD}/ -name '*.pdf' -newer '{SD}/DCIM/.thumbnails/9.jpg' -mmin -3 | head -3"); check("pictures become a PDF", p != "" and sh(f"head -c 5 '{p.splitlines()[0]}'") == "%PDF-", p); adb("pull", p.splitlines()[0], f"{OUT}/two.pdf") if p else 0; n = pages(f"{OUT}/two.pdf") if p else 0; check("with a page for each of the two", n == 2, n); shot("n17-pdf")
    sh(f"cd {SD}; mkdir -p مقارنة; cd مقارنة; mkdir -p 'نسخة 1/جوه' 'نسخة 2/جوه'; echo a > 'نسخة 1/أ.txt'; echo b > 'نسخة 1/جوه/ب.txt'; echo c > 'نسخة 2/ج.txt'; echo new12 > 'نسخة 1/د.txt'; echo old > 'نسخة 2/د.txt'"); into("مقارنة"); hold("نسخة 1"); tap("نسخة 2", exact=True); more(); tap("قارن بينهم"); saw("folders compared", "في الأول بس"); time.sleep(.8); shot("n18-compare"); hold("أ.txt"); [tap(k, exact=True) for k in ("ب.txt", "د.txt")]; tap("انسخ للتاني", exact=True); time.sleep(.8); tap("انسخ", exact=True); idle_work(); time.sleep(1.5); check("what was missing is copied across", sh(f"cat '{SD}/مقارنة/نسخة 2/أ.txt' '{SD}/مقارنة/نسخة 2/جوه/ب.txt' '{SD}/مقارنة/نسخة 2/د.txt' '{SD}/مقارنة/نسخة 2/ج.txt'").split() == ["a", "b", "new12", "c"], sh(f"cat '{SD}/مقارنة/نسخة 2/'*")); back()
    # cleaning
    tap("الأدوات", exact=True); time.sleep(1); shot("n19-tools"); tap("التنضيف", exact=True); time.sleep(.5); shot("n20-looking"); saw("cleaning finds leftovers", "بواقي وملفات مؤقتة", 40); time.sleep(1.5); shot("n21-found"); w = words(); check("old downloads are listed but not ticked", "تنزيلات قديمة" in w, w); tap("شيل ", roll=False); time.sleep(.8); shot("n22-ask"); saw("says what goes", "ده اللي هيروح السلة"); check("nothing moved before the yes", "film.mp4.crdownload" in ls(f"{SD}/Download")); tap("حطهم في السلة"); idle_work(); time.sleep(2.5); shot("n23-binned"); check("leftovers are gone, the old book is not", "film.mp4.crdownload" not in ls(f"{SD}/Download") and "كتاب قديم.pdf" in ls(f"{SD}/Download"), ls(f"{SD}/Download")); b = sh(f"find {SD}/.OwlBin -name 'film.mp4*'"); check("they wait in the bin", b != "")
    tap("امسحهم نهائي"); time.sleep(.6); tap("امسح نهائي", exact=True); idle_work(); time.sleep(2); check("and only they are emptied out", sh(f"find {SD}/.OwlBin -name 'film.mp4*'") == "" and sh(f"find {SD}/.OwlBin -name 'د.txt'") != "", sh(f"find {SD}/.OwlBin -type f | head"))
    tap("الصور المتشابهة"); saw("alike pictures are found", "حدّد الباقي", 60); time.sleep(1.5); shot("n24-alike"); back()
    cam = f"{SD}/DCIM/Camera/IMG_20261202_100001.jpg"; s0 = int(sh(f"stat -c %s {cam}")); t0 = sh(f"stat -c %Y {cam}"); tap("صغّر حجم الصور"); n = wait("وفّر حوالي", 40); check("lighter pictures: says how much", n is not None, words()); time.sleep(1.5); shot("n25-shrink"); point(*n.mid(), 1) if n else 0; shot("n26-sure"); tap("صغّرهم", exact=True); idle_work(120); time.sleep(2); s1 = int(sh(f"stat -c %s {cam}")); print(f"     a picture of {s0} bytes takes {s1} now", flush=True); check("pictures got lighter", 0 < s1 < s0 * .9, f"{s0} {s1}"); t1 = sh(f"stat -c %Y {cam}"); check("and kept their time", t1 == t0, f"{t0} {t1}"); check("the originals wait in the bin", int(sh(f"stat -c %s $(find {SD}/.OwlBin -name IMG_20261202_100001.jpg) | head -1") or 0) == s0); tap("تراجع", roll=False); idle_work(); time.sleep(2); check("undo brings the originals back", int(sh(f"stat -c %s {cam}")) == s0)
    tap("راجع ملفاتك واحد واحد"); time.sleep(.6); tap("صور الكاميرا من الأقدم"); time.sleep(3); shot("n27-cards"); subprocess.Popen(["adb", "shell", f"input swipe {W//4} {H//2} {W*3//5} {H//2} 1500"]); time.sleep(1.1); shot("n28-push"); time.sleep(1.4); tap("يروح", exact=True); time.sleep(.8); tap("يفضل", exact=True); time.sleep(.6); check("cards: counts what goes", find("هيروح 1") is not None or find("هيروح 2") is not None, words()); back(); time.sleep(.5); shot("n29-stop"); tap("سيبهم كلهم واطلع"); time.sleep(.6)
    tap("إيه اللي كبر"); time.sleep(3); shot("n30-grown"); back(); tap("التطبيقات اللي واكلة مساحة"); time.sleep(3); shot("n31-apps"); back(); back(); tap("اللي اتعمل", exact=True); time.sleep(.8); shot("n32-past"); saw("what was done is written down", "في السلة"); back(); tap("الإعدادات", exact=True); tap("أسود كامل", exact=True); time.sleep(2.5); tap("ملفاتي", exact=True); time.sleep(1); shot("n33-black"); tap("الأدوات", exact=True); tap("الإعدادات", exact=True); tap("إيدك تقدر تعمل إيه"); time.sleep(.8); shot("n34-hands"); back(); back()
    # gestures on a list
    into("الكاميرا", "Camera"); time.sleep(1); shot("n35-camera"); into(); n = wait("الموسيقى"); sh(f"input swipe 540 900 540 2000 700"); time.sleep(1); shot("n36-pulled"); check("a far pull opens the search", bool(fields()), words()); crash("fresh")

def update():
    """The published 1.0 with a bin, a vault and settings of its own, and then the new version over it."""
    allow(); fill(); start(); time.sleep(2); pw = "abc12345"; one = sh(f"sha256sum '{SD}/Documents/عقد التوريد.pdf'").split()[0]; sh(f"echo keep > '{SD}/Documents/للسلة.txt'"); v0 = sh(f"dumpsys package {PKG} | grep versionName | head -1"); print("     " + v0, flush=True)
    into("المستندات"); hold("للسلة.txt"); tap("للسلة", exact=True); time.sleep(2); check("before: in the bin", "للسلة.txt" not in ls(f"{SD}/Documents")); hold("عقد التوريد.pdf"); more(); tap("انقل للخزنة"); wait("اعمل خزنة"); e = fields(); point(*e[0].mid(), .5); typed(pw); point(*e[1].mid(), .5); typed(pw); n = [x for x in dump() if "اعمل الخزنة" in (x.desc, x.text)]; point(*n[-1].mid(), 3) if n else 0; idle_work(); time.sleep(3); check("before: in the vault", "عقد التوريد.pdf" not in ls(f"{SD}/Documents"))
    into(); hold("مشروع العمارة"); more(); tap("ضيف للمفضلة"); time.sleep(1); tap("الأدوات", exact=True); tap("الإعدادات", exact=True); tap("بعد 90 يوم", exact=True); tap("فاتح", exact=True); time.sleep(2.5); shot("u1-before"); stop(); prefs = sh(f"su 0 cat /data/data/{PKG}/shared_prefs/owlfile.xml")
    r = adb("install", "-r", APK, timeout=180); check("installs over 1.0", b"Success" in r.stdout, r.stdout + r.stderr); v1 = sh(f"dumpsys package {PKG} | grep versionName | head -1"); print("     " + v1, flush=True); check("it is the new one", v0 != v1 and "2.0" in v1, v1); sh("logcat -b crash -c"); start(); time.sleep(3); shot("u2-after")
    check("after: the favourite is still there", find("مشروع العمارة") is not None, words()); tap("الأدوات", exact=True); tap("الإعدادات", exact=True); n = wait("فاتح", exact=True); time.sleep(.5); shot("u3-settings"); x = sh(f"su 0 cat /data/data/{PKG}/shared_prefs/owlfile.xml"); check("after: the settings are the same", all(k in x for k in re.findall(r'<(?:int|boolean) [^>]*(?:binDays|theme)[^>]*>', prefs)) and "binDays" in x, x[:600]); back(); tap("السلة", exact=True); saw("after: the bin still holds it", "للسلة.txt"); shot("u4-bin"); tap("للسلة.txt"); tap("رجّعه مكانه"); time.sleep(2); check("after: and gives it back", sh(f"cat '{SD}/Documents/للسلة.txt'") == "keep"); back()
    tap("الخزنة", exact=True); time.sleep(1); typed(pw); sh("input keyevent 66"); time.sleep(2.5); saw("after: the vault opens with the same password", "عقد التوريد.pdf"); shot("u5-vault"); hold("عقد التوريد.pdf"); more(); tap("طلّع من الخزنة"); time.sleep(1); tap("المستندات"); time.sleep(.6); tap("طلّعه هنا", exact=True); idle_work(); time.sleep(1.5); check("after: and gives the file back whole", sh(f"sha256sum '{SD}/Documents/عقد التوريد.pdf'").startswith(one), ls(f"{SD}/Documents")); crash("update")

def tour():
    fill(); start(False); time.sleep(.9); shot("00-splash"); saw("asks for the permission with a reason", "ادّي الإذن", 25); shot("01-welcome"); tap("ادّي الإذن", roll=False)
    if API >= 30:
        time.sleep(2); l = dump(); sw = [n for n in l if "السماح بالوصول" in n.text or "السماح للوصول" in n.text or "Switch" in (n.cls or "")]; check("the phone's page opens", bool(sw), words(l))
        if sw: point(*sw[0].mid(), 1.5)
        back(1.5)
    saw("home after the permission", "الرئيسية", 20); sh(f"pm grant {PKG} android.permission.POST_NOTIFICATIONS"); time.sleep(2.5); shot("02-home"); check("latest files are on the home page", find("آخر حاجة وصلت") is not None, words())
    tap("ملفاتي", exact=True); saw("the phone's folders", "Pictures" if False else "الصور"); time.sleep(.5); shot("03-lean"); time.sleep(3.5); shot("03-files"); tap("مشروع العمارة"); saw("goes into a folder", "لوحات"); time.sleep(.8); shot("04-inside"); tap("لوحات", exact=True); saw("drawings", "لوحة 10.dwg"); time.sleep(1); shot("05-drawings")
    tap("مسقط الدور الرابع.png"); time.sleep(2.5); shot("06-picture"); back(); tap("لوحات التنفيذ.pdf"); time.sleep(3); shot("07-pdf"); saw("pdf shows its page", "لوحات التنفيذ.pdf"); back(); back(); back()
    tap("الرئيسية", exact=True); tap("الصور", exact=True); time.sleep(3); shot("08-pictures"); check("pictures listed", find("IMG_2026") is not None, words()); n = find("IMG_2026"); point(*n.mid(), 2) if n else 0; shot("09-photo"); back(); back()
    tap("المستندات", exact=True); time.sleep(2); shot("10-documents"); back(); tap("ملفاتي", exact=True); hold("الكاميرا"); n = find("المستندات"); shot("11-selected"); tap("نسخ", exact=True); time.sleep(1); shot("12-shelf"); tap("فضّي الرف")
    x = wait("الموسيقى"); 
    if x: px, py = x.mid(); subprocess.Popen(["adb", "shell", f"input swipe {W*3//4} {py} {W//5} {py} 2600"]); time.sleep(1.9); shot("13-push"); time.sleep(1.6); tap("فضّي الرف")
    tap("بحث", exact=True); time.sleep(1); adb("shell", "input text img"); back(.5); time.sleep(1); shot("14-search"); back(); 
    if not find("الرئيسية", exact=True): back()
    tap("الأدوات", exact=True); time.sleep(1.2); shot("15-tools"); tap("المساحة راحت فين"); time.sleep(4); shot("16-space"); back(); tap("الملفات المتكررة"); saw("finds the repeated files", "نسخ، كل واحدة" if False else "حدّد النسخ الزيادة", 25); time.sleep(1); shot("17-twins"); back()
    tap("السلة", exact=True); time.sleep(1); shot("18-bin"); back(); tap("أجهزة الشبكة"); time.sleep(1); shot("19-network"); tap("ضيف جهاز", exact=True); time.sleep(1); shot("20-add"); back(); 
    if find("ضيف جهاز", exact=True): back()
    tap("افتح ملفاتك من الكمبيوتر"); tap("ابدأ", exact=True); time.sleep(1.5); shot("21-computer"); saw("shows the address", "ftp://"); tap("اقفل", exact=True); back(); tap("التطبيقات", exact=True); time.sleep(3); shot("22-apps"); back(); tap("الإعدادات", exact=True); time.sleep(1); shot("23-settings"); tap("فاتح", exact=True); time.sleep(2.5); saw("light theme", "الرئيسية"); shot("24-light-home"); tap("ملفاتي", exact=True); time.sleep(1); shot("25-light-files"); tap("الأدوات", exact=True); tap("الإعدادات", exact=True); tap("English", exact=True); time.sleep(2.5); saw("English", "Home"); shot("26-english"); tap("Tools", exact=True); tap("Settings", exact=True); tap("Dark", exact=True); time.sleep(2); tap("Tools", exact=True); tap("Settings", exact=True); tap("العربية", exact=True); time.sleep(2.5); saw("Arabic again", "الرئيسية")
    into("مشروع العمارة"); sh("settings put system accelerometer_rotation 0; settings put system user_rotation 1"); time.sleep(3); shot("27-two-panes"); sh("settings put system user_rotation 0"); time.sleep(2); saw("upright again", "الرئيسية")
    tap("الرئيسية", exact=True); tap("الفيديو", exact=True); time.sleep(2); n = find("جولة"); point(*n.mid(), 2.2) if n else 0; shot("28-video"); back(); back(); tap("الصوت", exact=True); time.sleep(1.5); n = find("تسجيل"); point(*n.mid(), 2.5) if n else 0; shot("29-audio"); back(); back()

def pick_all(): tap("المزيد", exact=True); tap("حدّد الكل")
def into(*p):
    """To a folder of the phone, from its top."""
    for _ in range(4):
        if find("الرئيسية", exact=True): break
        back()
    tap("الرئيسية", exact=True); scroll(False); tap("ذاكرة الموبايل", exact=True); time.sleep(.7)
    for x in p: tap(x, exact=True); time.sleep(.5)
def idle_work(sec=240):
    end = time.time() + sec; time.sleep(1)
    while time.time() < end:
        if not find("الشغل اللي ماشي"): return True
        time.sleep(1)
    return False
def leftovers(d): return sh(f"find {SD}/{d} -name '.owl-*' | head").strip()

def safe():
    allow(); sh(f"mkdir -p '{SD}/كبير/جوه' '{SD}/هدف' '{SD}/تاني'; cd '{SD}/كبير'; for i in 1 2 3; do dd if=/dev/urandom of=big$i.bin bs=1048576 count=260 2>/dev/null; done; i=0; while [ $i -lt 250 ]; do dd if=/dev/urandom of=\"جوه/ملف $i.dat\" bs=9000 count=1 2>/dev/null; i=$((i+1)); done", 400)
    orig = sums(f"{SD}/كبير"); check("made the test files", len(orig) == 253, len(orig)); start(); time.sleep(2)
    for name, act, dest, killer in (("copy", "نسخ", "هدف", stop), ("move", "نقل", "تاني", kill)):
        into(); hold("كبير"); shot(f"{name}-0"); tap(act, exact=True); tap(dest, exact=True); time.sleep(.6); n = wait("انسخ هنا" if name == "copy" else "انقل هنا"); 
        if not check(f"{name}: can be put here", n is not None, words()): continue
        x, y = n.mid(); sh(f"input tap {x} {y}; sleep 1.3"); shot(f"{name}-1"); killer(); part = sums(f"{SD}/{dest}"); src = sums(f"{SD}/كبير")
        final = {k: v for k, v in part.items() if "/.owl-" not in k}; both = {**{k: v for k, v in src.items()}, **{k.replace("./كبير/", "./"): v for k, v in final.items()}}
        print(f"     cut with {len(final)} of {len(orig)} arrived, {len(src)} still at the source", flush=True)
        if name == "move" and len(final) == len(orig): check("move: on one disk it is done at once, nothing to cut", part == {k.replace("./", "./كبير/", 1): v for k, v in orig.items()} and not src, len(src)); start(); continue
        check(f"{name}: cut short before the end", len(final) < len(orig), len(final)); check(f"{name}: nothing lost when cut", both == orig, f"{len(both)} of {len(orig)}"); check(f"{name}: every finished file is whole", all(orig[k.replace('./كبير/', './')] == v for k, v in final.items()))
        start(False); saw(f"{name}: offers to go on", "ما كملش", 25); shot(f"{name}-2"); tap("كمّل", exact=True); check(f"{name}: goes on to the end", idle_work(), words()); time.sleep(1); shot(f"{name}-3")
        check(f"{name}: all arrived whole", sums(f"{SD}/{dest}/كبير") == orig, len(sums(f"{SD}/{dest}/كبير"))); check(f"{name}: no scraps left", not leftovers(dest), leftovers(dest)); check(f"{name}: source " + ("kept" if name == "copy" else "gone"), (sums(f"{SD}/كبير") == orig) if name == "copy" else not sh(f"ls -d '{SD}/كبير'").strip(), sh(f"ls -R '{SD}/كبير' | head"))
    # the same names again
    sh(f"mkdir -p '{SD}/قديم' '{SD}/وارد'; echo old > '{SD}/قديم/تقرير.txt'; echo new > '{SD}/وارد/تقرير.txt'"); into("وارد"); hold("تقرير.txt"); tap("نسخ", exact=True); into("قديم"); tap("انسخ هنا", exact=True); saw("clash: asks", "في ملف بنفس الاسم"); shot("clash"); tap("سيب الاتنين"); time.sleep(1.5); check("clash: keeps both", sh(f"cat '{SD}/قديم/تقرير.txt' '{SD}/قديم/تقرير (2).txt'").split() == ["old", "new"], ls(f"{SD}/قديم"))
    into("وارد"); hold("تقرير.txt"); tap("نسخ", exact=True); into("قديم"); tap("انسخ هنا", exact=True); wait("في ملف بنفس الاسم"); tap("بدّل القديم"); time.sleep(1.5); check("clash: replaces", sh(f"cat '{SD}/قديم/تقرير.txt'") == "new"); tap("تراجع", roll=False); [time.sleep(1) for _ in range(10) if sh(f"cat '{SD}/قديم/تقرير.txt'") != "old"]; check("clash: undo brings the old one back", sh(f"cat '{SD}/قديم/تقرير.txt'") == "old", sh(f"cat '{SD}/قديم/'*"))
    # bin
    into("قديم"); n = wait("تقرير (2).txt"); x, y = n.mid(); sh(f"input swipe {W//5} {y} {W*4//5} {y} 260"); time.sleep(1.6); check("push to the bin", "تقرير (2).txt" not in ls(f"{SD}/قديم"), ls(f"{SD}/قديم")); shot("binned"); tap("الأدوات", exact=True); tap("السلة", exact=True); tap("تقرير (2).txt"); tap("رجّعه مكانه"); time.sleep(1.5); check("comes back from the bin", sh(f"cat '{SD}/قديم/تقرير (2).txt'") == "new", ls(f"{SD}/قديم")); back()
    # more than one at a time
    sh(f"mkdir -p '{SD}/كذا'; cd '{SD}/كذا'; for i in 1 2 3 4; do echo $i > ورقة$i.txt; done"); into("كذا"); hold("ورقة1.txt"); [tap(f"ورقة{i}.txt", exact=True) for i in (2, 4)]; tap("للسلة", exact=True); time.sleep(2); check("three chosen: all three go to the bin", ls(f"{SD}/كذا") == ["ورقة3.txt"], ls(f"{SD}/كذا")); tap("تراجع", roll=False); time.sleep(2); check("three chosen: and all come back", len(ls(f"{SD}/كذا")) == 4, ls(f"{SD}/كذا"))
    hold("ورقة1.txt"); [tap(f"ورقة{i}.txt", exact=True) for i in (2, 4)]; tap("نسخ", exact=True); into("وارد"); tap("انسخ هنا", exact=True); time.sleep(2); check("three chosen: all three are copied", all(f"ورقة{i}.txt" in ls(f"{SD}/وارد") for i in (1, 2, 4)), ls(f"{SD}/وارد"))
    into(); hold("تاني"); tap("للسلة", exact=True); time.sleep(1.5); check("a big folder goes to the bin at once", "تاني" not in ls(SD)); tap("تراجع", roll=False); time.sleep(2); check("and undo brings all of it back", sums(f"{SD}/تاني/كبير") == orig)
    # full storage, seen before starting and met in the middle
    free = int(sh("df /data | tail -1").split()[3]) // 1024; sh(f"fallocate -l {free - 330}M /data/local/tmp/fill"); before = sums(f"{SD}/تاني"); into(); hold("تاني"); tap("نسخ", exact=True); into("وارد"); tap("انسخ هنا", exact=True); saw("full: says so before starting", "المساحة مش كفاية"); shot("full-1"); tap("وقّف"); time.sleep(1); check("full: nothing half made", "تاني" not in ls(f"{SD}/وارد") or not leftovers("وارد"), ls(f"{SD}/وارد")); back() if find("ما كملش") else 0; time.sleep(.5)
    sh("rm /data/local/tmp/fill"); free = int(sh("df /data | tail -1").split()[3]) // 1024; into(); hold("تاني"); tap("نسخ", exact=True); into("وارد"); tap("انسخ هنا", exact=True); sh(f"fallocate -l {max(1, free - 420)}M /data/local/tmp/fill"); n = wait("المساحة خلصت", 40); shot("full-2"); check("full: told in the middle", n is not None, words())
    if n: sh("rm /data/local/tmp/fill"); tap("جرّب تاني"); check("full: goes on after room is made", idle_work(), words()); time.sleep(1); now = sums(f"{SD}/وارد/تاني"); off = [k for k in before if now.get(k) != before[k]]; check("full: all whole in the end", now == before, f"{len(now)} there, different: " + str([(k, sh(f"stat -c %s '{SD}/تاني/{k}' '{SD}/وارد/تاني/{k}'").split()) for k in off[:6]]) + f" of {len(off)}")
    sh("rm -f /data/local/tmp/fill"); check("full: source untouched", sums(f"{SD}/تاني") == before)
    # a folder with very many files
    sh(f"mkdir -p '{SD}/كتير'; cd '{SD}/كتير'; i=0; while [ $i -lt 6000 ]; do echo $i > f$i.txt; i=$((i+1)); done", 400); into("كتير"); n = saw("6000 files open", "6000 ملف", 25); [scroll() for _ in range(3)]; shot("many"); sh(f"dumpsys gfxinfo {PKG} reset"); [sh(f"input swipe 540 1700 540 500 120") for _ in range(6)]; g = sh(f"dumpsys gfxinfo {PKG} | grep -E 'Janky|percentile' | head -6"); print("     " + g.replace("\n", " | "), flush=True)
    o = sh(f"dumpsys gfxinfo {PKG} framestats"); hd = re.search(r"Flags,.*", o); hd = hd[0].strip().strip(",").split(",") if hd else []; fr = [dict(zip(hd, map(int, l.strip().strip(",").split(",")))) for l in o.split("\n") if re.match(r"\d+,\d+,", l)]; ms = sorted((f["SyncQueued"] - f["HandleInputStart"]) / 1e6 for f in fr if f.get("SyncQueued")); print("     the app's own part of a frame, ms: " + (f"half under {ms[len(ms) // 2]:.1f}, nine in ten under {ms[len(ms) * 9 // 10]:.1f}" if ms else "none"), flush=True)
    into(); hold("كتير"); tap("نقل", exact=True); into("هدف"); tap("انقل هنا", exact=True); idle_work(); check("6000 files moved", sh(f"ls '{SD}/هدف/كتير' | wc -l") == "6000")

def card():
    allow(); fill(); v = sh("sm list-volumes public")
    if "mounted" not in v: print("     " + sh("sm set-virtual-disk true 2>&1")); [time.sleep(2) for _ in range(12) if "disk:" not in sh("sm list-disks")]; d = sh("sm list-disks").split("\n")[0].strip(); print("     disk", d, flush=True); sh(f"sm partition {d} public"); [time.sleep(2) for _ in range(12) if "mounted" not in sh("sm list-volumes public")]; v = sh("sm list-volumes public")
    v = v.split("\n")[0]; print("     " + v, flush=True); check("the card is in", "mounted" in v, v); uuid = v.split()[-1] if v else ""; CARD = f"/storage/{uuid}"; pub = v.split()[0] if v else ""
    start(); time.sleep(2); shot("card-home"); saw("home shows the card", "كارت الذاكرة"); sh(f"dd if=/dev/urandom of='{SD}/فيلم.bin' bs=1048576 count=300 2>/dev/null", 120); one = sh(f"sha256sum '{SD}/فيلم.bin'").split()[0]; into(); hold("فيلم.bin"); tap("نسخ", exact=True); tap("الرئيسية", exact=True); tap("كارت الذاكرة"); time.sleep(1); tap("انسخ هنا", exact=True); time.sleep(1)
    if API < 30:
        saw("asks for the card's permission", "ادّي الإذن"); shot("card-door-0"); tap("ادّي الإذن"); tap("افتح الصفحة"); time.sleep(3); shot("card-door"); print("     " + words().replace("\n", " | ")[:400], flush=True)
        if not find("SELECT") and not find("اختيار") and not find("تحديد"):
            m = find("Show roots") or find("إظهار الجذور") or find("عرض الجذور"); point(*m.mid(), 1.5) if m else 0; n = [x for x in dump() if "SDCARD" in x.text.upper() or "SD" in x.text or "بطاقة" in x.text]; point(*n[0].mid(), 2) if n else 0
        shot("card-door-2"); n = find("SELECT") or find("تحديد") or find("اختيار"); point(*n.mid(), 1.5) if n else print("     " + words(), flush=True); n = find("ALLOW") or find("سماح"); point(*n.mid(), 2) if n else 0; shot("card-door-3")
    subprocess.Popen(["adb", "shell", "true"]); time.sleep(.2); t0 = time.time()
    check("copied to the card", idle_work(180), words()); time.sleep(1); check("whole on the card", sh(f"sha256sum '{CARD}/فيلم.bin'").startswith(one), ls(CARD)); shot("card-1")
    # pulled out in the middle
    sh(f"rm -f '{CARD}/فيلم.bin'"); time.sleep(1); into(); hold("فيلم.bin"); tap("نقل", exact=True); tap("الرئيسية", exact=True); tap("كارت الذاكرة"); time.sleep(1); n = wait("انقل هنا")
    if n: x, y = n.mid(); sh(f"input tap {x} {y}; sleep 0.6; sm unmount {pub}"); time.sleep(4); shot("card-pulled"); w = words(); check("pulled: the source is still whole", sh(f"sha256sum '{SD}/فيلم.bin'").startswith(one), w); sh(f"sm mount {pub}"); time.sleep(5); up = sh(f"pidof {PKG}"); print("     the app " + ("stayed open" if up else "was closed by Android"), flush=True); start(False) if not up else 0; time.sleep(3); shot("card-back"); print("     after: " + words().replace("\n", " | ")[:500], flush=True)
    n = find("جرّب تاني") or find("كمّل", exact=True); 
    if n: point(*n.mid(), 1); idle_work(120); print("     again: " + words().replace("\n", " | ")[:300], flush=True)
    a = sh(f"sha256sum '{SD}/فيلم.bin'").startswith(one); b = sh(f"sha256sum '{CARD}/فيلم.bin'").startswith(one); check("in the end the file is whole in one place at least", a or b, f"{a} {b} {ls(CARD)}"); 
    check("pulled: goes on to the end", b and not a, f"source {a} card {b}"); check("pulled: no scraps on the card", not [x for x in ls(CARD) if x.startswith(".owl-")], ls(CARD))
    # the app killed in the middle of moving from the card back to the phone
    start(False); tap("الرئيسية", exact=True); scroll(False); tap("كارت الذاكرة"); time.sleep(1); hold("فيلم.bin"); tap("نقل", exact=True); into("المستندات"); n = wait("انقل هنا")
    if n: x, y = n.mid(); sh(f"input tap {x} {y}; sleep .5"); kill(); a = sh(f"sha256sum '{SD}/Documents/فيلم.bin'").startswith(one); b = sh(f"sha256sum '{CARD}/فيلم.bin'").startswith(one); check("killed: whole in one place", a or b, f"{a} {b}"); print("     killed with it " + ("arrived" if a else "on the way"), flush=True); start(False); time.sleep(3); shot("card-killed"); n = find("كمّل", exact=True); point(*n.mid(), 1) if n else 0; idle_work(120); time.sleep(1); check("killed: moved whole in the end", sh(f"sha256sum '{SD}/Documents/فيلم.bin'").startswith(one) and "فيلم.bin" not in ls(CARD), f"{ls(SD + '/Documents')} {ls(CARD)}"); check("killed: no scraps", not leftovers("Documents"), leftovers("Documents"))
    if find("ما كملش"): back()
    # bin and rename on the card
    sh(f"echo hi > '{CARD}/ورقة.txt'"); tap("الرئيسية", exact=True); tap("كارت الذاكرة"); time.sleep(1); hold("ورقة.txt"); tap("للسلة", exact=True); time.sleep(2); check("bin on the card", "ورقة.txt" not in ls(CARD), ls(CARD)); tap("تراجع", roll=False); time.sleep(2); check("back on the card", "ورقة.txt" in ls(CARD), ls(CARD))
    # many tiny jobs right on top of each other: each is over before Android has started the service for it
    sh(f"mkdir -p '{SD}/هدف'; echo hi > '{SD}/هدف/ورقة.txt'"); into("هدف"); n = wait("ورقة.txt"); x, y = n.mid(); push = f"input swipe {W//5} {y} {W*4//5} {y} 200"; sh(push); u = wait("تراجع"); ux, uy = u.mid() if u else (0, 0); point(ux, uy, 1.5); pid = sh(f"pidof {PKG}")
    for i in range(12): sh(f"{push}; sleep 0.{i % 6 + 2}; input tap {ux} {uy}; sleep 0.{(i * 3) % 7 + 2}")
    time.sleep(12); check("quick jobs: the app is still up", sh(f"pidof {PKG}") == pid, words()); k = find("تراجع"); point(*k.mid(), 1.5) if k and "ورقة.txt" not in ls(f"{SD}/هدف") else 0; w = ls(f"{SD}/هدف"); b = sh(f"find {SD}/.OwlBin -name '*ورقة*' | head -3"); check("quick jobs: the file is somewhere to be found", "ورقة.txt" in w or b, f"{w} {b}")

def lent(ip, port, code):
    """What a computer sees, through the emulator's own cable."""
    import ftplib, io
    def way(p): return int(adb("forward", "tcp:0", f"tcp:{p}").stdout.decode().strip())
    class Ftp(ftplib.FTP):
        def makepasv(s): h, p = (ftplib.parse227(s.sendcmd("PASV"))); return "127.0.0.1", way(p)
    try:
        wrong = False; f = Ftp(); f.connect("127.0.0.1", way(port), 20)
        try: f.login("owl", "000000" if code != "000000" else "111111")
        except ftplib.error_perm: wrong = True
        check("computer: a wrong password is refused", wrong); f = Ftp(); f.connect("127.0.0.1", way(port), 20); f.encoding = "utf-8"; f.login("owl", code); f.cwd("Documents"); l = f.nlst(); check("computer: lists the files", "عقد التوريد.pdf" in " ".join(l), l)
        b = io.BytesIO(); f.retrbinary("RETR عقد التوريد.pdf", b.write); import hashlib; check("computer: a file arrives whole", sh(f"sha256sum '{SD}/Documents/عقد التوريد.pdf'").startswith(hashlib.sha256(b.getvalue()).hexdigest()), len(b.getvalue()))
        f.storbinary("STOR من الكمبيوتر.txt", io.BytesIO(b"hello")); check("computer: puts a file on the phone", sh(f"cat '{SD}/Documents/من الكمبيوتر.txt'") == "hello"); f.delete("من الكمبيوتر.txt"); check("computer: what it deletes goes to the bin", "من الكمبيوتر.txt" not in ls(f"{SD}/Documents") and "من الكمبيوتر.txt" in sh(f"find {SD}/.OwlBin")); tap("الكمبيوتر يقدر يعدّل ويمسح"); time.sleep(1)
        try: f.storbinary("STOR x.txt", io.BytesIO(b"x")); no = False
        except ftplib.all_errors: no = True
        check("computer: can't write once that is switched off", no and "x.txt" not in ls(f"{SD}/Documents")); f.close()
    except Exception as e: check("computer: talks", False, repr(e))
def doors():
    allow(); fill(); start(); time.sleep(2); into("التنزيلات"); tap("صور الموقع.zip"); saw("opens inside an archive", "صور الموقع"); shot("zip-inside"); tap("ملاحظات الموقع.txt"); saw("reads a file in the archive", "ملاحظات الموقع"); time.sleep(1); shot("zip-text"); back(); hold("صور الموقع"); tap("فك لـ", exact=True); time.sleep(1); shot("zip-to"); tap("فك هنا", exact=True); idle_work(); time.sleep(1); check("unpacked", len(ls(f"{SD}/Download/صور الموقع")) == 4, ls(f"{SD}/Download")); back(); 
    into("المستندات"); tap("ملاحظات الموقع.txt"); time.sleep(1.5); shot("text"); point(W // 2, H // 2); typed("ZZ9"); shot("text-2"); tap("احفظ", exact=True, roll=False); time.sleep(1.5); check("saves what was typed", "ZZ9" in sh(f"cat '{SD}/Documents/ملاحظات الموقع.txt'"), sh(f"cat '{SD}/Documents/ملاحظات الموقع.txt'")); back(.5); back() if not find("الرئيسية", exact=True) else 0
    hold("قديم.txt"); more(); time.sleep(.6); shot("more"); tap("غيّر الاسم"); time.sleep(.8); sh("input keyevent 29"); time.sleep(.3); tap("احفظ", exact=True, roll=False); time.sleep(1.5); print("     " + str(ls(f"{SD}/Documents")), flush=True); check("renames, and keeps the ending", "a.txt" in ls(f"{SD}/Documents"), ls(f"{SD}/Documents"))
    # vault
    pw = "abc12345"; one = sh(f"sha256sum '{SD}/Documents/عقد التوريد.pdf'").split()[0]; hold("عقد التوريد.pdf"); more(); tap("انقل للخزنة"); saw("vault: asks to be made", "اعمل خزنة"); e = [n for n in dump() if n.cls == "android.widget.EditText"]; point(*e[0].mid(), .5); typed(pw); point(*e[1].mid(), .5); e = [n for n in dump() if n.cls == "android.widget.EditText"]; typed(pw); shot("vault-make"); n = [x for x in dump() if x.desc == "اعمل الخزنة" or x.text == "اعمل الخزنة"]; point(*n[-1].mid(), 3) if n else 0; idle_work(); [time.sleep(1) for _ in range(12) if "عقد التوريد.pdf" in ls(f"{SD}/Documents")]; check("vault: the file left the folder", "عقد التوريد.pdf" not in ls(f"{SD}/Documents")); r = sh(f"grep -rl '%PDF-' {SD}/.OwlVault | head"); check("vault: nothing readable inside", not r, r)
    stop(); start(); tap("الأدوات", exact=True); tap("الخزنة", exact=True); time.sleep(1); e = [n for n in dump() if n.cls == "android.widget.EditText"]; typed("wrongpw"); sh("input keyevent 66"); saw("vault: a wrong password is refused", "كلمة السر غلط"); [sh("input keyevent 67") for _ in range(9)]; typed(pw); sh("input keyevent 66"); time.sleep(2); saw("vault: opens", "عقد التوريد.pdf"); hold("عقد التوريد.pdf"); more(); tap("طلّع من الخزنة"); time.sleep(1); tap("المستندات"); time.sleep(.6); tap("طلّعه هنا", exact=True); idle_work(); time.sleep(1); check("vault: gives the file back whole", sh(f"sha256sum '{SD}/Documents/عقد التوريد.pdf'").startswith(one), ls(f"{SD}/Documents"))
    # pack
    into(); hold("مشروع العمارة"); more(); tap("اعمل ملف مضغوط"); time.sleep(.8); shot("pack"); tap("اضغط", exact=True); idle_work(); time.sleep(1); sh(f"cd /data/local/tmp && rm -rf z && mkdir z && cd z && unzip -q '{SD}/مشروع العمارة.zip'"); a = sums(f"{SD}/مشروع العمارة"); b = sums("/data/local/tmp/z/مشروع العمارة"); check("packs a folder whole", a == b and len(a) > 5, f"{len(a)} {len(b)} {ls(SD)}")
    # lent to a computer
    tap("الأدوات", exact=True); tap("افتح ملفاتك من الكمبيوتر"); tap("ابدأ", exact=True); time.sleep(1.5); l = dump(); w = words(l); port = re.search(r"ftp://[\d.]+:(\d+)", w); code = [n.text for n in l if re.fullmatch(r"\d{6}", n.text)]
    if check("computer: address and password show", bool(port and code), w): lent(re.search(r"ftp://([\d.]+):", w)[1], int(port[1]), code[0])
    tap("اقفل", exact=True); back()
    # from other apps
    i = sh("content query --uri content://media/external/images/media --projection _id --sort '_id LIMIT 1'"); m = re.search(r"_id=(\d+)", i) or re.search(r"_id=(\d+)", sh("content query --uri content://media/external/images/media --projection _id")); stop()
    if m: u = f"content://media/external/images/media/{m[1]}"; sh(f"am start -W -a android.intent.action.VIEW -d {u} -t image/jpeg --grant-read-uri-permission -n {PKG}/.OpenActivity"); time.sleep(3); shot("open-picture"); saw("opens a picture for another app", ".jpg"); back(1.5); sh(f"am start -W -a android.intent.action.SEND -t image/jpeg --eu android.intent.extra.STREAM {u} --grant-read-uri-permission -n {PKG}/.SaveActivity"); saw("takes a shared file", "احفظ هنا"); time.sleep(1); shot("save-here"); k = len(ls(f"{SD}/Download")); tap("احفظ هنا", exact=True); time.sleep(3); check("puts it in the folder", len(ls(f"{SD}/Download")) == k + 1, ls(f"{SD}/Download"))
    sh(f"am start -W -a android.intent.action.GET_CONTENT -c android.intent.category.OPENABLE -t 'image/*' -n {PKG}/.PickActivity"); saw("offers files to other apps", "اختار ملف"); shot("pick"); n = find(".jpg"); point(*n.mid(), 1.5) if n else 0; check("the choice closes the page", not find("اختار ملف"), words())
    start(); tap("ملفاتي", exact=True); into(); tap("Android"); time.sleep(1); 
    if API >= 30 and tap("data", exact=True): saw("closed folders are explained", "أندرويد قافل"); shot("closed"); back()

boot("old.apk" if PLAN == "update" else None)
try: globals()[PLAN]()
except Exception as e: check("the plan ran to its end", False, repr(e) + " " + words()[:300]); import traceback; traceback.print_exc()
crash(PLAN); open(f"{OUT}/log.txt", "w").write(sh(f"logcat -d | grep -iE 'owlfile|AndroidRuntime' | tail -400")); print(f"{len(good)} ok, {len(bad)} failed, {int(time.time() - T0)} s, Android API {API}"); sys.exit(1 if bad else 0)
