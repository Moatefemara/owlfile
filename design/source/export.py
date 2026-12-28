# Everything the app and the page need from the chosen mark: the full logo, simpler ones for small sizes, one colour, icons, and the app's moving layers.
from marks import *
import marks, os, sys
D=os.path.expanduser('~/owlfile/design'); R=os.path.expanduser('~/owlfile/app/src/main/res'); os.makedirs(D,exist_ok=True)
def save(name,vb,body,w,folder=D,bg=None,fmt='png'):
    x,y,ww,hh=vb; svg=f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="{x} {y} {ww} {hh}">'+(f'<rect x="{x}" y="{y}" width="{ww}" height="{hh}" fill="{bg}"/>' if bg else '')+body+'</svg>'
    p=f'/tmp/{name}.svg'; open(p,'w').write(svg); os.makedirs(folder,exist_ok=True)
    out=f'{folder}/{name}.png'; subprocess.run(['rsvg-convert','-w',str(w),p,'-o',out],check=True)
    if fmt=='webp':
        from PIL import Image
        Image.open(out).save(out[:-3]+'webp',quality=92,method=6); os.remove(out)
    return svg
VB=(-6,-6,429.03,408)
for z,n in ((0,'mark'),(1,'mark-small'),(2,'mark-tiny')): open(f'{D}/owlfile_{n}.svg','w').write(save(f'owlfile_{n}',VB,mark_b(z).inner(),1024)); os.remove(f'{D}/owlfile_{n}.png')
def flat(c):
    pocket='M6 298H146Q160 298 167 287L179 268Q186 257 199 257H411V352Q411 392 371 392H46Q6 392 6 352Z'
    return (f'<defs><clipPath id="u"><path d="M0 92L417 154V246H190Q178 246 171 257L159 276Q153 286 142 286H0Z"/></clipPath></defs><path d="M0 0L417 121.4V136L0 74.5Z" fill="{c}"/><path d="{pocket}" fill="{c}"/>'
      f'<g clip-path="url(#u)"><path fill="{c}" fill-rule="evenodd" d="M208.5 26A175 175 0 1 0 208.5 376A175 175 0 1 0 208.5 26ZM208.5 52A149 149 0 1 1 208.5 350A149 149 0 1 1 208.5 52Z"/><path fill="{c}" fill-rule="evenodd" d="M208.5 128A73 73 0 1 0 208.5 274A73 73 0 1 0 208.5 128ZM172 204A37 37 0 0 1 206 164L208 178A22 22 0 0 0 187 206Z"/></g>')
for c,n in (('#0E0F10','black'),('#FFFFFF','white')): open(f'{D}/owlfile_one-colour-{n}.svg','w').write(save('x',VB,flat(c),64,'/tmp'))
def app_icon(z,part=.74): return '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 512 512">'+icon(mark_b(z),0,0,512,part)+'</svg>'
open(f'{D}/owlfile_icon.svg','w').write(app_icon(1)); 
for w in (1024,512): subprocess.run(['rsvg-convert','-w',str(w),f'{D}/owlfile_icon.svg','-o',f'{D}/icon-{w}.png'],check=True)
open('/tmp/wm.svg','w').write(f'<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 {WW} 88.2">{word(0,0,WW)}</svg>')
open(f'{D}/owlfile_wordmark.svg','w').write(open('/tmp/wm.svg').read())
# launcher: 108 units wide, the phone may cut all but the middle 72
def fore(z,w): k=w/417.03; return place(mark_b(z),(108-w)/2,(108-w*.955)/2-.6,w)
from PIL import Image
for d,px in (('xxxhdpi',432),('xxhdpi',324),('xhdpi',216),('hdpi',162),('mdpi',108)):
    save('ic_launcher_fg',(0,0,108,108),fore(1 if px>200 else 2,54),px,f'{R}/mipmap-{d}',fmt='webp')
# the moving layers, all on one canvas so that they line up
for n,l in layers_b().items(): save('eye_'+n,(0,0,417.03,402),l.inner(),834,f'{R}/drawable-nodpi',fmt='webp')
