"""One drawing model -> Android VectorDrawable XML and an SVG mirror (for previews that show exactly what the VD holds).

Shapes are paths with an optional fill and an optional stroke; a paint is a solid colour (with alpha) or a linear /
radial gradient in the path's own coordinates (VectorDrawable gradients live in the path space, like SVG
userSpaceOnUse inside a transformed group). Groups carry scale + translate (VD: p' = s * p + t)."""
import math
from dataclasses import dataclass, field
from typing import List, Optional, Tuple, Union

# ------------------------------------------------------------------------------------------------ mark geometry (512)
# variant A (the owner's pick after B, 27 Nov 2026): the arc a filled band whose ends are cut along the radius, the bars
# rectangles with 7-unit corners
CX, CY, RM, SW = 256.0, 248.0, 178.0, 46.0
OPEN = 29.0
BAR_W, GAP, BOTTOM = 40.0, 16.0, 420.0
HEIGHTS = (170.0, 300.0, 230.0)
BAR_R = 7.0


def pt(deg, r=RM, cx=CX, cy=CY):
    a = math.radians(deg)
    return cx + r * math.cos(a), cy + r * math.sin(a)


def f(v):
    s = f"{v:.2f}".rstrip("0").rstrip(".")
    return "0" if s in ("-0", "") else s


def arc_d(r=RM, cx=CX, cy=CY, open_deg=OPEN):
    """An open arc as a line (for strokes): from the lower left over the top to the lower right."""
    x0, y0 = pt(180 - open_deg, r, cx, cy)
    x1, y1 = pt(open_deg, r, cx, cy)
    return f"M{f(x0)},{f(y0)} A{f(r)},{f(r)} 0 1 1 {f(x1)},{f(y1)}"


def arc_band_d(ro=RM + SW / 2, ri=RM - SW / 2, cx=CX, cy=CY, open_deg=OPEN):
    """The mark's arc: a filled band, its ends cut along the radius."""
    xo0, yo0 = pt(180 - open_deg, ro, cx, cy)
    xo1, yo1 = pt(open_deg, ro, cx, cy)
    xi1, yi1 = pt(open_deg, ri, cx, cy)
    xi0, yi0 = pt(180 - open_deg, ri, cx, cy)
    return (f"M{f(xo0)},{f(yo0)} A{f(ro)},{f(ro)} 0 1 1 {f(xo1)},{f(yo1)} L{f(xi1)},{f(yi1)} "
            f"A{f(ri)},{f(ri)} 0 1 0 {f(xi0)},{f(yi0)} Z")


def bar_rects():
    """(left, top, width, height) of the three bars."""
    total = 3 * BAR_W + 2 * GAP
    x = 300.0
    out = []
    for h in HEIGHTS:
        out.append((x, BOTTOM - h, BAR_W, h))
        x += BAR_W + GAP
    return out


def rrect_d(x, y, w, h, r):
    return (f"M{f(x + r)},{f(y)} L{f(x + w - r)},{f(y)} A{f(r)},{f(r)} 0 0 1 {f(x + w)},{f(y + r)} "
            f"L{f(x + w)},{f(y + h - r)} A{f(r)},{f(r)} 0 0 1 {f(x + w - r)},{f(y + h)} "
            f"L{f(x + r)},{f(y + h)} A{f(r)},{f(r)} 0 0 1 {f(x)},{f(y + h - r)} "
            f"L{f(x)},{f(y + r)} A{f(r)},{f(r)} 0 0 1 {f(x + r)},{f(y)} Z")


def bars_band_d(r=BAR_R):
    return " ".join(rrect_d(x, y, w, h, r) for x, y, w, h in bar_rects())


ARC_D = ("M70,92 L175,92 C235,92 272,128 272,185 C272,228 250,258 214,270 L278,420 L210,420 L153,282 "
         "L132,282 L132,420 L70,420 Z M132,148 L132,228 L172,228 C198,228 210,212 210,188 C210,164 198,148 172,148 Z")
BARS_D = bars_band_d()
MARK_D = ARC_D + " " + BARS_D
SHAPES = {"mark": MARK_D, "arc": ARC_D, "bars": BARS_D}


def circle_d(cx, cy, r):
    return f"M{f(cx - r)},{f(cy)} A{f(r)},{f(r)} 0 1 0 {f(cx + r)},{f(cy)} A{f(r)},{f(r)} 0 1 0 {f(cx - r)},{f(cy)} Z"


# ------------------------------------------------------------------------------------------------ model
@dataclass
class Solid:
    color: str          # #RRGGBB
    alpha: float = 1.0


@dataclass
class Linear:
    x1: float
    y1: float
    x2: float
    y2: float
    stops: List[Tuple[float, str, float]]   # offset, #RRGGBB, alpha


@dataclass
class Radial:
    cx: float
    cy: float
    r: float
    stops: List[Tuple[float, str, float]]


Paint = Union[Solid, Linear, Radial]


@dataclass
class Clip:
    """A VectorDrawable clip-path: clips the shapes after it in the same group."""
    d: str


@dataclass
class Shape:
    d: str
    fill: Optional[Paint] = None
    stroke: Optional[Paint] = None
    width: float = 0.0
    cap: str = "round"
    alpha: float = 1.0          # strokeAlpha / fillAlpha


@dataclass
class Group:
    s: float = 1.0
    tx: float = 0.0
    ty: float = 0.0
    children: list = field(default_factory=list)
    sy: Optional[float] = None


@dataclass
class Doc:
    dp: float
    viewport: float
    children: list


def argb(color, alpha):
    a = max(0, min(255, round(alpha * 255)))
    return f"#{a:02X}{color.lstrip('#').upper()}"


# ------------------------------------------------------------------------------------------------ VectorDrawable
def _vd_gradient(p, ind):
    if isinstance(p, Linear):
        head = (f'<gradient android:type="linear" android:startX="{f(p.x1)}" android:startY="{f(p.y1)}" '
                f'android:endX="{f(p.x2)}" android:endY="{f(p.y2)}">')
    else:
        head = (f'<gradient android:type="radial" android:centerX="{f(p.cx)}" android:centerY="{f(p.cy)}" '
                f'android:gradientRadius="{f(p.r)}">')
    items = "".join(f'\n{ind}        <item android:offset="{f(o)}" android:color="{argb(c, a)}"/>' for o, c, a in p.stops)
    return f"{ind}    {head}{items}\n{ind}    </gradient>"


def _vd_shape(sh: Shape, ind):
    attrs = [f'android:pathData="{sh.d}"']
    inner = []
    if sh.fill is None:
        pass
    elif isinstance(sh.fill, Solid):
        attrs.append(f'android:fillColor="{argb(sh.fill.color, sh.fill.alpha)}"')
    else:
        inner.append(f'{ind}    <aapt:attr name="android:fillColor">\n{_vd_gradient(sh.fill, ind + "    ")}\n{ind}    </aapt:attr>')
    if sh.stroke is not None:
        attrs.append(f'android:strokeWidth="{f(sh.width)}"')
        attrs.append(f'android:strokeLineCap="{sh.cap}"')
        attrs.append('android:strokeLineJoin="round"')
        if isinstance(sh.stroke, Solid):
            attrs.append(f'android:strokeColor="{argb(sh.stroke.color, sh.stroke.alpha)}"')
        else:
            inner.append(f'{ind}    <aapt:attr name="android:strokeColor">\n{_vd_gradient(sh.stroke, ind + "    ")}\n{ind}    </aapt:attr>')
        if sh.alpha != 1.0:
            attrs.append(f'android:strokeAlpha="{f(sh.alpha)}"')
    elif sh.alpha != 1.0:
        attrs.append(f'android:fillAlpha="{f(sh.alpha)}"')
    a = " ".join(attrs)
    if not inner:
        return f"{ind}<path {a}/>"
    return f"{ind}<path {a}>\n" + "\n".join(inner) + f"\n{ind}</path>"


def _vd_node(n, ind):
    if isinstance(n, Shape):
        return _vd_shape(n, ind)
    if isinstance(n, Clip):
        return f'{ind}<clip-path android:pathData="{n.d}"/>'
    attrs = []
    sy = n.s if n.sy is None else n.sy
    if n.s != 1.0 or sy != 1.0:
        attrs += [f'android:scaleX="{n.s:.6g}"', f'android:scaleY="{sy:.6g}"']
    if n.tx:
        attrs.append(f'android:translateX="{n.tx:.6g}"')
    if n.ty:
        attrs.append(f'android:translateY="{n.ty:.6g}"')
    body = "\n".join(_vd_node(c, ind + "    ") for c in n.children)
    head = f"<group {' '.join(attrs)}>" if attrs else "<group>"
    return ind + head + "\n" + body + "\n" + ind + "</group>"


def vd(doc: Doc, comment: str):
    uses_aapt = "aapt" in "".join(_vd_node(c, "") for c in doc.children)
    ns = ' xmlns:aapt="http://schemas.android.com/aapt"' if uses_aapt else ""
    body = "\n".join(_vd_node(c, "    ") for c in doc.children)
    return (f'<?xml version="1.0" encoding="utf-8"?>\n<!-- {comment} -->\n'
            f'<vector xmlns:android="http://schemas.android.com/apk/res/android"{ns}\n'
            f'    android:width="{f(doc.dp)}dp" android:height="{f(doc.dp)}dp"\n'
            f'    android:viewportWidth="{f(doc.viewport)}" android:viewportHeight="{f(doc.viewport)}">\n'
            f"{body}\n</vector>\n")


# ------------------------------------------------------------------------------------------------ SVG mirror
_ids = [0]


def _svg_paint(p, defs):
    if isinstance(p, Solid):
        return p.color, p.alpha
    _ids[0] += 1
    gid = f"g{_ids[0]}"
    stops = "".join(f'<stop offset="{o}" stop-color="{c}" stop-opacity="{a}"/>' for o, c, a in p.stops)
    if isinstance(p, Linear):
        defs.append(f'<linearGradient id="{gid}" gradientUnits="userSpaceOnUse" x1="{p.x1}" y1="{p.y1}" x2="{p.x2}" y2="{p.y2}">{stops}</linearGradient>')
    else:
        defs.append(f'<radialGradient id="{gid}" gradientUnits="userSpaceOnUse" cx="{p.cx}" cy="{p.cy}" r="{p.r}">{stops}</radialGradient>')
    return f"url(#{gid})", 1.0


def _svg_node(n, defs):
    if isinstance(n, Clip):
        return ""
    if isinstance(n, Shape):
        a = [f'd="{n.d}"']
        if n.fill is None:
            a.append('fill="none"')
        else:
            v, op = _svg_paint(n.fill, defs)
            a.append(f'fill="{v}"')
            if isinstance(n.fill, Solid):
                a.append(f'fill-opacity="{op * (n.alpha if n.stroke is None else 1)}"')
            elif n.stroke is None and n.alpha != 1:
                a.append(f'fill-opacity="{n.alpha}"')
        if n.stroke is not None:
            v, op = _svg_paint(n.stroke, defs)
            a.append(f'stroke="{v}"')
            a.append(f'stroke-opacity="{op * n.alpha}"')
            a.append(f'stroke-width="{n.width}" stroke-linecap="{n.cap}" stroke-linejoin="round"')
        return f"<path {' '.join(a)}/>"
    body = "".join(_svg_node(c, defs) for c in n.children)
    clips = [c for c in n.children if isinstance(c, Clip)]
    if clips:
        # a VectorDrawable clip-path clips the group's shapes: the same as an SVG clipPath on the group's content
        _ids[0] += 1
        cid = f"c{_ids[0]}"
        defs.append(f'<clipPath id="{cid}"><path d="{clips[0].d}"/></clipPath>')
        body = f'<g clip-path="url(#{cid})">{body}</g>'
    sy = n.s if n.sy is None else n.sy
    return f'<g transform="translate({n.tx} {n.ty}) scale({n.s} {sy})">{body}</g>'


def svg_inner(doc: Doc, defs):
    return "".join(_svg_node(c, defs) for c in doc.children)


def svg(doc: Doc, px, extra_defs=""):
    defs = []
    inner = svg_inner(doc, defs)
    return (f'<svg width="{px}" height="{px}" viewBox="0 0 {doc.viewport} {doc.viewport}" style="display:block">'
            f'<defs>{"".join(defs)}{extra_defs}</defs>{inner}</svg>')
