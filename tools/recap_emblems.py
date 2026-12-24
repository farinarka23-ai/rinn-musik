"""The emblems of "Karakter kamu" (recap v6, round b58): the one source of the art in RecapEmblem.kt.

Drawn for Auvalys on a 120 x 120 grid (not traced from anything). Run
    python -I tools/recap_emblems.py <out folder>
to get emblems.html (a preview sheet, open it in a browser) and emblems.kt.txt (the ART map body to paste into
app/src/main/kotlin/com/auvalys/music/feature/you/RecapEmblem.kt).


Each emblem is a list of layers (role, kind, d, width): role ink (the mark) | accent (unused since v3) | light (cut out: drawn in the colour behind the mark), kind fill|stroke (each sub-path of a fill is filled on its own, so overlaps join).
Coordinates live in a 120 x 120 box; the badge (a circle r 56 at 60,60) is drawn by the renderer, not here.
"""
import math, sys, os

def f(v):
    s = ("%.2f" % v).rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s

def circle(cx, cy, r):
    return "M%s,%s A%s,%s 0 1,0 %s,%s A%s,%s 0 1,0 %s,%s Z" % (f(cx - r), f(cy), f(r), f(r), f(cx + r), f(cy), f(r), f(r), f(cx - r), f(cy))

def ellipse(cx, cy, rx, ry, rot=0.0):
    # as a 40-point polygon so a rotation is exact and simple for every parser
    pts = []
    a = math.radians(rot)
    for i in range(40):
        t = 2 * math.pi * i / 40
        x, y = rx * math.cos(t), ry * math.sin(t)
        pts.append((cx + x * math.cos(a) - y * math.sin(a), cy + x * math.sin(a) + y * math.cos(a)))
    return poly(pts)

def poly(pts):
    return "M" + " L".join("%s,%s" % (f(x), f(y)) for x, y in pts) + " Z"

def mirror(d):
    # mirror an absolute path made of M/L/C/Q/Z commands (no arcs) around x = 60
    out = []
    tok = d.replace(",", " ").split()
    i = 0
    while i < len(tok):
        t = tok[i]
        if t[0].isalpha():
            cmd = t[0]
            rest = t[1:]
            out.append(cmd)
            if rest:
                tok[i] = rest
                continue
            i += 1
            continue
        x = float(t); y = float(tok[i + 1])
        out.append("%s,%s" % (f(120 - x), f(y)))
        i += 2
    s = ""
    for o in out:
        if o.isalpha():
            s += " " + o
        else:
            s += o if s.endswith(tuple("MLCQZ")) else " " + o
    return s.strip()

def scallop(cx, cy, r, n, bump):
    # a circle of n round bumps (a mane, a sun)
    pts = []
    s = ""
    for i in range(n):
        a0 = 2 * math.pi * i / n - math.pi / 2
        a1 = 2 * math.pi * (i + 1) / n - math.pi / 2
        p0 = (cx + r * math.cos(a0), cy + r * math.sin(a0))
        p1 = (cx + r * math.cos(a1), cy + r * math.sin(a1))
        if i == 0:
            s += "M%s,%s " % (f(p0[0]), f(p0[1]))
        s += "A%s,%s 0 0,1 %s,%s " % (f(bump), f(bump), f(p1[0]), f(p1[1]))
    return s + "Z"

def crescent(cx, cy, r, dx, dy, r2):
    # the part of circle (cx,cy,r) outside circle (cx+dx, cy+dy, r2), as a closed path of two arcs
    d = math.hypot(dx, dy)
    a = (r * r - r2 * r2 + d * d) / (2 * d)
    h = math.sqrt(max(0.0, r * r - a * a))
    ux, uy = dx / d, dy / d
    px, py = cx + a * ux, cy + a * uy
    p1 = (px + h * -uy, py + h * ux)
    p2 = (px - h * -uy, py - h * ux)
    return "M%s,%s A%s,%s 0 1,1 %s,%s A%s,%s 0 0,0 %s,%s Z" % (f(p1[0]), f(p1[1]), f(r), f(r), f(p2[0]), f(p2[1]), f(r2), f(r2), f(p1[0]), f(p1[1]))

def rrect(x0, y0, x1, y1, r):
    return ("M%s,%s L%s,%s Q%s,%s %s,%s L%s,%s Q%s,%s %s,%s L%s,%s Q%s,%s %s,%s L%s,%s Q%s,%s %s,%s Z" % (
        f(x0 + r), f(y0), f(x1 - r), f(y0), f(x1), f(y0), f(x1), f(y0 + r), f(x1), f(y1 - r), f(x1), f(y1), f(x1 - r), f(y1),
        f(x0 + r), f(y1), f(x0), f(y1), f(x0), f(y1 - r), f(x0), f(y0 + r), f(x0), f(y0), f(x0 + r), f(y0)))


def blade(px, py, angle, length, w0, w1):
    """A tapered feather from (px, py) at [angle] degrees (screen: 0 = right, -90 = up), [w0] wide at the root and
    [w1] at the tip, the tip rounded by a quadratic curve."""
    a = math.radians(angle)
    ux, uy = math.cos(a), math.sin(a)
    nx, ny = -uy, ux
    tx, ty = px + ux * length, py + uy * length
    p1 = (px + nx * w0 / 2, py + ny * w0 / 2)
    p2 = (tx + nx * w1 / 2, ty + ny * w1 / 2)
    p3 = (tx - nx * w1 / 2, ty - ny * w1 / 2)
    p4 = (px - nx * w0 / 2, py - ny * w0 / 2)
    tip = (tx + ux * w1 * 0.9, ty + uy * w1 * 0.9)
    return "M%s,%s L%s,%s Q%s,%s %s,%s L%s,%s Z" % (f(p1[0]), f(p1[1]), f(p2[0]), f(p2[1]), f(tip[0]), f(tip[1]), f(p3[0]), f(p3[1]), f(p4[0]), f(p4[1]))

def join(*ds):
    return " ".join(ds)

I, A, L = "ink", "accent", "light"
FILL, STROKE = "fill", "stroke"

E = {}

# 1. Burung hantu: front, ear tufts, big round eyes, a crescent moon
owl_body = "M30,26 L47,40 L73,40 L90,26 L90,74 C90,92 77,103 60,103 C43,103 30,92 30,74 Z"
E["OWL"] = [
    (I, STROKE, "M24,101 L96,101", 6),
    (I, FILL, "M33,27 L46,39 Q60,35 74,39 L87,27 L87,70 Q87,96 60,96 Q33,96 33,70 Z", 0),
    (L, FILL, join(circle(48, 56, 11.5), circle(72, 56, 11.5), "M50,66 L70,66 L60,77 Z"), 0),
    (I, FILL, join(circle(48, 56, 5), circle(72, 56, 5), "M56.5,64 L63.5,64 L60,72 Z"), 0),
    (L, STROKE, "M39,72 C40,82 45,89 52,92 M81,72 C80,82 75,89 68,92", 3),
]

# 2. Ayam jago: side profile, comb and wattle, a fan of tail feathers
E["ROOSTER"] = [
    (I, STROKE, "M82,66 C90,54 91,40 84,28", 7),
    (I, STROKE, "M86,70 C99,62 104,49 101,36", 7),
    (I, STROKE, "M87,78 C101,77 109,68 111,55", 7),
    (I, FILL, join("M33,64 L95,64 C95,85 81,96 64,96 C47,96 33,85 33,64 Z", "M35,66 L36,42 L53,42 L60,66 Z", circle(44.5, 38, 11)), 0),
    (I, FILL, "M35,31 L36.5,20 L41,26 L44.5,16 L48.5,25 L53.5,19 L54,31 Z", 0),
    (I, FILL, "M34,35 L23,39.5 L34,43.5 Z", 0),
    (I, FILL, "M36,46 C35.5,52 38,55.5 41.5,54.5 C44,53 43.5,49 41,46 Z", 0),
    (L, FILL, circle(43, 36, 2.8), 0),
    (L, STROKE, "M55,73 L81,73 L73,84 L61,84 Z", 3),
    (I, STROKE, "M57,97 L57,107 M71,97 L71,107 M52,107 L61,107 M66,107 L75,107", 5),
]

# 3. Lebah: top view, round wings, a striped body
E["BEE"] = [
    (I, FILL, join(ellipse(41, 42, 13, 20, -50), ellipse(79, 42, 13, 20, 50), ellipse(44, 62, 8, 13, -70), ellipse(76, 62, 8, 13, 70)), 0),
    (L, STROKE, join("M47,62 C47,54 53,50 60,50 C67,50 73,54 73,62 L73,80 C73,92 66,100 60,106 C54,100 47,92 47,80 Z", circle(60, 44, 10)), 6),
    (L, STROKE, join(ellipse(41, 42, 13, 20, -50), ellipse(79, 42, 13, 20, 50)), 3),
    (I, FILL, join("M47,62 C47,54 53,50 60,50 C67,50 73,54 73,62 L73,80 C73,92 66,100 60,106 C54,100 47,92 47,80 Z", circle(60, 44, 10), circle(60, 29, 7.5)), 0),
    (L, FILL, join("M46,66 L74,66 L74,72 L46,72 Z", "M46,80 L74,80 L73.6,86 L46.4,86 Z"), 0),
    (I, STROKE, "M56,23 L50,13 L45,12 M64,23 L70,13 L75,12", 4),
]

# 4. Gajah: side profile, a big ear, the trunk curling up
E["ELEPHANT"] = [
    (I, FILL, join("M44,96 L44,62 C44,46 58,36 76,36 C92,36 101,47 101,63 L101,96 L89,96 L89,83 L58,83 L58,96 Z", circle(40, 57, 18.5)), 0),
    (I, STROKE, "M26,63 C20,79 23,91 31,96 C36,99 41,95 38,90", 10),
    (L, STROKE, "M50,42 C63,39 71,49 69,62 C67,74 58,78 50,75", 3),
    (L, FILL, circle(33.5, 52, 3.2), 0),
    (L, STROKE, "M31,71 C33,76 37,78 42,77", 3.5),
    (I, STROKE, "M101,61 C106,65 107,71 105,76", 4),
]

# 5. Kupu-kupu: upper wings in the accent with light spots, lower wings in ink
E["BUTTERFLY"] = [
    (I, FILL, join("M57,58 C47,30 24,20 18,36 C13,50 30,62 57,62 Z", mirror("M57,58 C47,30 24,20 18,36 C13,50 30,62 57,62 Z")), 0),
    (I, FILL, join("M57,64 C38,63 24,74 28,87 C32,100 50,94 57,74 Z", mirror("M57,64 C38,63 24,74 28,87 C32,100 50,94 57,74 Z")), 0),
    (L, STROKE, "M57,63 L32,63 M63,63 L88,63", 3),
    (L, FILL, join(circle(32, 41, 5), circle(88, 41, 5), circle(38, 82, 3.6), circle(82, 82, 3.6)), 0),
    (L, STROKE, rrect(56, 38, 64, 96, 4), 6),
    (I, FILL, join(rrect(56, 38, 64, 96, 4), circle(60, 34, 6.5)), 0),
    (I, STROKE, "M57.5,29 C55,22 51,17 46,15 M62.5,29 C65,22 69,17 74,15", 4),
]

# 6. Lumba-lumba: a leap over a wave
E["DOLPHIN"] = [
    (I, STROKE, "M26,99 Q34,92 42,99 T58,99 T74,99 T90,99", 5),
    (I, FILL, "M27,82 C30,54 55,32 84,34 C94,35 101,40 104,46 L114,49 L104,54 C97,52 90,50 83,50 C63,49 46,62 38,84 Z", 0),
    (I, FILL, "M56,38 L50,20 L72,35 Z", 0),
    (I, FILL, "M35,79 L16,72 L23,82 L18,95 Z", 0),
    (L, FILL, circle(92, 42, 3), 0),
]

# 7. Naga: an S of body with a crowned head and a whisker
E["DRAGON"] = [
    (I, STROKE, "M24,104 C38,108 52,100 50,88 C48,76 33,74 33,62 C33,48 50,41 64,47", 15),
    (I, FILL, "M32,58 L22,54 L29,66 Z M40,45 L35,36 L47,42 Z M52,94 L60,102 L48,101 Z M20,101 L12,96 L18,108 Z", 0),
    (I, FILL, "M58,50 C56,40 61,32 69,28 L86,23 L104,29 L109,36 L94,38 L107,45 L92,48 L84,56 C76,59 65,57 58,50 Z", 0),
    (I, FILL, "M65,30 L59,11 L72,24 Z M72,27 L72,7 L80,24 Z M79,25 L87,9 L87,24 Z", 0),
    (L, FILL, ellipse(84, 33, 3.6, 2.4, -12), 0),
    (I, STROKE, "M89,50 C93,58 91,65 84,67", 4),
    (L, STROKE, "M60,48 C66,52 74,53 82,51", 3),
]

# 8. Garuda: a mythic bird in flight, seen from the side (never the heraldic front view)
E["GARUDA"] = [
    (I, FILL, "M63,61 L55,25 C54,21 57,19 60,21 L63,29 L67,25 L67,35 L73,33 L71,45 L77,45 L70,59 Z", 0),
    (I, FILL, "M33,79 L14,84 L21,90 L12,96 L25,94 L22,103 L38,86 Z", 0),
    (L, STROKE, "M64,64 L40,22 C38,18 32,16 28,18", 6),
    (I, FILL, "M64,64 L40,22 C38,18 32,16 28,18 L34,26 L24,24 L32,34 L20,34 L30,44 L18,46 L30,54 L22,60 L46,72 Z", 0),
    (L, STROKE, "M36,28 L58,62 M30,38 L55,65 M27,49 L52,68", 3),
    (L, STROKE, "M30,80 C40,70 58,62 76,58 C84,56 90,58 92,62", 5),
    (I, FILL, "M30,80 C40,70 58,62 76,58 C84,56 90,58 92,62 C84,66 70,72 56,78 C46,82 38,84 30,80 Z", 0),
    (I, FILL, join(circle(88, 52, 9.5), "M95,47 C102,47 108,51 109,58 C105,56 100,56 96,57.5 Z", blade(82, 47, -160, 15, 6, 2.6), blade(84.5, 44, -132, 15, 6, 2.6)), 0),
    (L, STROKE, "M95,46.5 C96.5,50 96.5,54 95.5,57.5", 2.6),
    (L, FILL, circle(90.5, 50.5, 2.5), 0),
    (L, STROKE, "M84.5,46 L93.5,47.5", 2.4),
]

# 9. Kura-kura: a dome shell with plates, a head looking forward
E["TURTLE"] = [
    (I, FILL, join(rrect(32, 80, 46, 98, 4), rrect(74, 80, 88, 98, 4)), 0),
    (I, FILL, "M94,76 L100,66 C102,60 108,58 112,61 C116,64 115,71 110,73 L102,80 Z", 0),
    (I, FILL, "M22,80 L12,86 L22,87 Z", 0),
    (I, FILL, "M22,80 C22,54 40,40 60,40 C80,40 98,54 98,80 Z", 0),
    (I, FILL, rrect(17, 77, 103, 86, 4.5), 0),
    (L, STROKE, "M40,77 L46,63 L60,56 L74,63 L80,77 M46,63 L36,52 M74,63 L84,52 M60,56 L60,41 M19,77.5 L101,77.5", 3),
    (L, FILL, circle(109, 64, 2.6), 0),
]

# 10. Singa: front face in a scalloped mane
E["LION"] = [
    (I, FILL, "M60,12 L72,19 L84,14 L87,27 L100,28 L97,41 L108,48 L99,58 L106,70 L93,74 L93,88 L80,88 L73,100 L60,108 L47,100 L40,88 L27,88 L27,74 L14,70 L21,58 L12,48 L23,41 L20,28 L33,27 L36,14 L48,19 Z", 0),
    (L, FILL, join("M41,41 C47,32 73,32 79,41 L76.5,64 C74.5,77 68,86.5 60,88.5 C52,86.5 45.5,77 43.5,64 Z", circle(45, 38, 7.5), circle(75, 38, 7.5)), 0),
    (I, FILL, join(circle(45, 38, 3.6), circle(75, 38, 3.6)), 0),
    (I, FILL, join("M46.5,51 L56.5,54 L55.5,57.5 L46,55 Z", "M73.5,51 L63.5,54 L64.5,57.5 L74,55 Z"), 0),
    (I, FILL, "M56,55 L64,55 L66,65 L69,66 L64,73 L56,73 L51,66 L54,65 Z", 0),
    (I, STROKE, "M60,73 L60,78 M60,78 C57,81 53.5,81 50.5,79 M60,78 C63,81 66.5,81 69.5,79", 3),
]

# 11. Rusa: a calm face with branched antlers
E["DEER"] = [
    (I, STROKE, "M51,40 C46,30 41,22 35,13 M45,31 L31,27 M40,22 L43,11", 5),
    (I, STROKE, "M69,40 C74,30 79,22 85,13 M75,31 L89,27 M80,22 L77,11", 5),
    (I, FILL, join("M47,47 C35,43 25,46 19,54 C28,59 40,58 49,53 Z", mirror("M47,47 C35,43 25,46 19,54 C28,59 40,58 49,53 Z")), 0),
    (I, FILL, "M43,46 C43,39 77,39 77,46 L73,80 C71,93 66,100 60,100 C54,100 49,93 47,80 Z", 0),
    (L, FILL, join(circle(52, 61, 3), circle(68, 61, 3)), 0),
]

# 12. Kucing: sitting, tail curled, almond eyes
E["CAT"] = [
    (I, STROKE, "M80,98 C96,97 104,84 96,73", 7),
    (I, FILL, "M37,104 C33,84 40,68 50,62 L70,62 C80,68 87,84 83,104 Z", 0),
    (I, FILL, join(circle(60, 46, 21), "M40,40 L41,16 L57,30 Z", "M80,40 L79,16 L63,30 Z"), 0),
    (L, FILL, join(ellipse(51.5, 46, 5.2, 3.6), ellipse(68.5, 46, 5.2, 3.6), "M57,53 L63,53 L60,56.5 Z"), 0),
    (I, FILL, join(ellipse(51.5, 46, 1.4, 3.4), ellipse(68.5, 46, 1.4, 3.4)), 0),
    (L, STROKE, "M52,104 L52,96 M68,104 L68,96", 3),
]

ORDER = ["GARUDA", "DRAGON", "OWL", "ROOSTER", "BEE", "ELEPHANT", "LION", "DEER", "DOLPHIN", "BUTTERFLY", "TURTLE", "CAT"]

def svg(name, badge, ink, accent, light, size=240, ring=None):
    s = '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 120 120" width="%d" height="%d">' % (size, size)
    s += '<circle cx="60" cy="60" r="56" fill="%s"%s/>' % (badge, (' stroke="%s" stroke-width="3"' % ring) if ring else "")
    col = {"ink": ink, "accent": accent, "light": light}
    for role, kind, d, w in layers(name):
        if kind == FILL:
            s += '<path d="%s" fill="%s"/>' % (d, col[role])
        else:
            s += '<path d="%s" fill="none" stroke="%s" stroke-width="%s" stroke-linecap="round" stroke-linejoin="round"/>' % (d, col[role], w)
    return s + "</svg>"

def split(d):
    parts = [("M" + x).strip() if i else x.strip() for i, x in enumerate(d.split(" M"))]
    return [x for x in parts if x]

def layers(n):
    out = []
    for role, kind, d, w in E[n]:
        if kind == FILL:
            for sub in split(d):
                out.append((role, kind, sub, w))
        else:
            out.append((role, kind, d, w))
    return out

def kotlin():
    out = []
    for n in ORDER:
        out.append("            RecapCharacter.%s to arrayOf(" % n)
        for role, kind, d, w in layers(n):
            out.append('                Layer(Role.%s, %s, "%s"),' % (role.upper(), "0f" if kind == FILL else (f(w) + "f"), d))
        out.append("            ),")
    return chr(10).join(out)

if __name__ == "__main__":
    outdir = sys.argv[1]
    # (disc, mark, accent, cut): the cut parts take the colour behind the mark
    sets = [("#CCFF33", "#0E0E10", "#0E0E10", "#CCFF33"), ("#0E0E10", "#FFFFFF", "#FFFFFF", "#0E0E10"), ("#2E3BFF", "#FFFFFF", "#FFFFFF", "#2E3BFF"), ("#FF3B30", "#0E0E10", "#0E0E10", "#FF3B30")]
    html = '<html><body style="margin:0;background:#FFFFFF"><div style="display:flex;flex-wrap:wrap;width:1560px;padding:20px;gap:20px">'
    for i, n in enumerate(ORDER):
        b, ink, acc, li = sets[i % 4]
        html += '<div style="text-align:center;font:600 18px sans-serif">%s<br>%s</div>' % (svg(n, b, ink, acc, li, 240, None), n)
    html += "</div></body></html>"
    open(os.path.join(outdir, "emblems.html"), "w", encoding="utf-8").write(html)
    open(os.path.join(outdir, "emblems.kt.txt"), "w", encoding="utf-8").write(kotlin())
    # every emblem at page size (300 px) and at 48 dp on a 440 dpi phone (132 px) and 48 px
    html = '<html><body style="margin:0;background:#FFFFFF"><div style="display:flex;flex-wrap:wrap;width:2400px;padding:16px;gap:16px">'
    for i, n in enumerate(ORDER):
        b, ink, acc, li = sets[i % 4]
        html += '<div style="display:flex;align-items:flex-end;gap:10px;font:600 16px sans-serif">%s%s%s<span>%s</span></div>' % (svg(n, b, ink, acc, li, 300, None), svg(n, b, ink, acc, li, 132, None), svg(n, b, ink, acc, li, 48, None), n)
    html += "</div></body></html>"
    open(os.path.join(outdir, "emblems-sizes.html"), "w", encoding="utf-8").write(html)
    print("ok")
