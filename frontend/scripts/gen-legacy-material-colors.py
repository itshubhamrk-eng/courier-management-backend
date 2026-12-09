"""Writes src/theme/_legacy-material-colors.scss.

Angular Material mixes many state colors in the browser with CSS color-mix() (hover, ripple,
disabled). Chrome before 111 (e.g. Chrome 109, the last on Windows 7) drops those, so disabled
buttons look enabled and hover/press highlights vanish. This reads a production build, finds every
`var(--mat-token, color-mix(in srgb, var(--mat-sys-x) N%, transparent))` fallback and writes the
token as a plain rgba() for the light and dark themes.

Run after upgrading @angular/material or changing the theme palettes:
  npx ng build --configuration production --output-path /tmp/dist
  python3 scripts/gen-legacy-material-colors.py /tmp/dist/browser > src/theme/_legacy-material-colors.scss
"""
import re,glob,sys
d=sys.argv[1].rstrip('/')+'/'
js=''.join(open(f).read() for f in glob.glob(d+'*.js'))
css=''.join(open(f).read() for f in glob.glob(d+'*.css'))
pat=re.compile(r"var\((--mat-[a-z0-9-]+),\s*color-mix\(in srgb,\s*var\((--mat-sys-[a-z0-9-]+)\)\s*([^,]+?),\s*transparent\)\)")
pairs={}
for m in pat.finditer(js+css):
    pairs.setdefault(m.group(1),(m.group(2),m.group(3).strip()))
def block(sel):
    i=css.index(sel+'{'); j=css.index('}',i); return dict(re.findall(r"(--mat-sys-[a-z0-9-]+):\s*([^;]+)",css[i:j]))
light=block('html'); dark=block('html[data-theme=dark]')
def pct(expr,sysv):
    m=re.fullmatch(r"([\d.]+)%",expr)
    if m: return float(m.group(1))/100
    m=re.fullmatch(r"calc\(var\((--mat-sys-[a-z0-9-]+)\)\s*\*\s*100%\)",expr)
    if m: return float(sysv[m.group(1)])
    raise ValueError(expr)
def rgba(h,a):
    h=h.strip().lstrip('#'); r,g,b=int(h[0:2],16),int(h[2:4],16),int(h[4:6],16); return f"rgba({r}, {g}, {b}, {round(a,4)})"
out=[]
bad=[]
for sel,sysv in (('html',light),("html[data-theme='dark']",{**light,**dark})):
    lines=[]
    for tok,(col,expr) in sorted(pairs.items()):
        try: lines.append(f"  {tok}: {rgba(sysv[col],pct(expr,sysv))};")
        except Exception as e: bad.append((tok,col,expr,str(e)))
    out.append(sel+' {\n'+'\n'.join(lines)+'\n}')
print(len(pairs),'tokens; unresolved',len(bad),bad[:5],file=sys.stderr)
print('\n'.join(out))
