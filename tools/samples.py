"""Makes a phone's worth of files to try the app with. samples.py <folder>"""
import math, os, random, subprocess, sys, zipfile
from PIL import Image, ImageDraw, ImageFilter
O = sys.argv[1]; random.seed(7)
def p(n): f = os.path.join(O, n); os.makedirs(os.path.dirname(f), exist_ok=True); return f
def sky(w, h, a, b): im = Image.new('RGB', (1, h)); [im.putpixel((0, y), tuple(int(a[i] + (b[i] - a[i]) * y / h) for i in range(3))) for y in range(h)]; return im.resize((w, h))
def dunes(n, w=1600, h=1200, a=(60, 66, 76), b=(214, 206, 196), sun=True):
    im = sky(w, h, a, b); d = ImageDraw.Draw(im)
    if sun: x = random.randint(300, w - 300); g = Image.new('L', (w, h)); ImageDraw.Draw(g).ellipse((x - 90, 300, x + 90, 480), fill=255); im.paste((250, 246, 240), mask=g.filter(ImageFilter.GaussianBlur(6))); d = ImageDraw.Draw(im)
    for k in range(6):
        t = k / 5; c = tuple(int(b[i] * (1 - t) * .72 + 24 * t) for i in range(3)); base = h * (.46 + k * .1); f = random.uniform(.6, 2.2); s = random.random() * 6
        d.polygon([(0, h)] + [(x, base + math.sin(x / w * 6 * f + s) * 46 + math.sin(x / w * 17 + s * 2) * 14) for x in range(0, w + 20, 20)] + [(w, h)], fill=c)
    im.save(p(n), quality=88)
def tower(n, w=1200, h=1600):
    im = sky(w, h, (92, 104, 122), (226, 224, 220)); d = ImageDraw.Draw(im)
    for k in range(5):
        x = 60 + k * 230 + random.randint(-30, 30); bw = random.randint(170, 250); top = random.randint(200, 800); c = random.randint(38, 90); d.rectangle((x, top, x + bw, h), fill=(c, c + 3, c + 8))
        for yy in range(top + 24, h, 44):
            for xx in range(x + 14, x + bw - 24, 36): v = random.choice([c + 22, c + 34, 228 if random.random() < .16 else c + 16]); d.rectangle((xx, yy, xx + 22, yy + 26), fill=(v, v, min(255, v + 4)))
    im.save(p(n), quality=88)
def plan(n, w=1500, h=1100, pdf=False):
    im = Image.new('RGB', (w, h), 'white'); d = ImageDraw.Draw(im); d.rectangle((40, 40, w - 40, h - 40), outline='black', width=5); xs = [140, 460, 780, 1060, 1360]; ys = [150, 420, 700, 930]
    for x in xs: d.line((x, 90, x, 980), fill=(170, 170, 170), width=2)
    for y in ys: d.line((90, y, 1420, y), fill=(170, 170, 170), width=2)
    for x in xs:
        for y in ys: d.rectangle((x - 16, y - 16, x + 16, y + 16), fill='black')
    for a, b in zip(xs, xs[1:]): d.rectangle((a, ys[0] - 7, b, ys[0] + 7), fill=(60, 60, 60)); d.rectangle((a, ys[-1] - 7, b, ys[-1] + 7), fill=(60, 60, 60))
    for x in (xs[0], xs[2], xs[-1]): d.rectangle((x - 7, ys[0], x + 7, ys[-1]), fill=(60, 60, 60))
    im.save(p(n), 'PDF', resolution=120, save_all=True, append_images=[im.rotate(180), im]) if pdf else im.save(p(n))
def raw(n, k): open(p(n), 'wb').write(random.randbytes(k))
def office(n, part, text):
    with zipfile.ZipFile(p(n), 'w', zipfile.ZIP_DEFLATED) as z: z.writestr('[Content_Types].xml', '<Types/>'); z.writestr(part, f'<w>{text}</w>'); z.writestr('media/x.bin', random.randbytes(60000))
for i in range(6): dunes(f'DCIM/Camera/IMG_2026120{i+1}_1{i}3012.jpg', a=random.choice([(60, 66, 76), (88, 78, 82), (44, 54, 70)]), b=random.choice([(214, 206, 196), (222, 196, 170), (190, 200, 208)]))
for i in range(4): tower(f'DCIM/Camera/IMG_2026121{i}_091{i}40.jpg')
for i in range(3): dunes(f'Pictures/رحلة سيوة/سيوة {i+1}.jpg', b=(228, 190, 150))
plan('مشروع العمارة/لوحات/مسقط الدور الرابع.png'); plan('مشروع العمارة/لوحات/لوحات التنفيذ.pdf', pdf=True); plan('Documents/عقد التوريد.pdf', pdf=True)
for i in (1, 2, 10): raw(f'مشروع العمارة/لوحات/لوحة {i}.dwg', 400000 + i * 9000)
office('مشروع العمارة/حصر/حصر الحديد - الدور الرابع.xlsx', 'xl/sharedStrings.xml', 'حديد تسليح 16 مم'); office('مشروع العمارة/محضر استلام الموقع.docx', 'word/document.xml', 'تم استلام الموقع خالي من العوائق'); office('Documents/خطة الأسبوع.pptx', 'ppt/slides/slide1.xml', 'خطة')
open(p('Documents/ملاحظات الموقع.txt'), 'w').write('ملاحظات الموقع\n\n1. مراجعة تسليح الأعمدة قبل الصب\n2. استلام توريد الأسمنت يوم الخميس\n3. تصوير الدور الرابع بعد البياض\n\nConcrete C30 / Rebar B500\n')
open(p('Documents/قديم.txt'), 'wb').write('ملف نص قديم من ويندوز\r\nسطر تاني\r\n'.encode('cp1256'))
raw('Download/backup-2026.7z.part', 900000); raw('Download/Setup.bin', 2500000)
with zipfile.ZipFile(p('Download/صور الموقع.zip'), 'w') as z:
    for i in range(4): z.write(p(f'DCIM/Camera/IMG_2026121{i}_091{i}40.jpg'), f'صور الموقع/صورة {i+1}.jpg')
    z.write(p('Documents/ملاحظات الموقع.txt'), 'ملاحظات الموقع.txt')
import shutil
shutil.copy(p('DCIM/Camera/IMG_20261210_091040.jpg'), p('Download/نسخة من الصورة.jpg')); shutil.copy(p('Documents/عقد التوريد.pdf'), p('Download/عقد التوريد.pdf')); os.makedirs(os.path.join(O, 'Download/فولدر فاضي'), exist_ok=True)
def ff(*a): subprocess.run(['ffmpeg', '-v', 'error', '-y', *a], check=True)
ff('-f', 'lavfi', '-i', 'gradients=s=1280x720:c0=0x14161a:c1=0x9da3ab:c2=0x33373c:nb_colors=3:d=14:speed=0.03', '-f', 'lavfi', '-i', 'sine=f=220:d=14', '-c:v', 'libx264', '-pix_fmt', 'yuv420p', '-c:a', 'aac', '-shortest', p('Movies/جولة في الموقع.mp4'))
ff('-f', 'lavfi', '-i', 'sine=f=330:d=40', p('Music/تسجيل الاجتماع.mp3')); ff('-f', 'lavfi', '-i', 'sine=f=440:d=12', p('Music/ملاحظة صوتية.m4a'))
now = __import__('time').time(); k = 0
for r, _, fs in os.walk(O):
    for f in sorted(fs): k += 1; t = now - k * 5 * 3600; os.utime(os.path.join(r, f), (t, t))
