"""The Auvalys launcher icons (variant A, plain) and the one-colour mark as drawing models (see model.py).

The colours come from look.json. Adaptive icon: the 1024 px tile of the owner's pick = the 72 dp visible area (18 dp
margin on the 108 dp layer), so a tile pixel is 72/1024 dp. The pick places the mark with translate(512 522)
scale(1.536) translate(-256 -248): grid -> dp is x = 54 + (gx - 256) * K, y = 54.703 + (gy - 248) * K with
K = 1.536 * 72 / 1024 = 0.108. The mark (43 dp wide) stays well inside the 66 dp safe circle."""
import json
import math
import os

from model import (Clip, Doc, Group, Linear, Shape, Solid, ARC_D, BARS_D, MARK_D, arc_d, circle_d, f)

PX = 72.0 / 1024.0
K = 1.536 * PX
TX = 54.0 - 256.0 * K
TY = 18.0 + 522.0 * PX - 248.0 * K
MARK_CX, MARK_CY = 54.0, 18.0 + 522.0 * PX      # where the arc's centre lands (dp)
MC = (MARK_CX, MARK_CY)

LOOK = json.load(open(os.path.join(os.path.dirname(os.path.abspath(__file__)), "look.json"), encoding="utf-8"))
W = "#FFFFFF"


def mark_group(children):
    return Group(K, TX, TY, children)


# ------------------------------------------------------------------------------------------------ default
def tile_background():
    t = LOOK["tile"]
    bg = Linear(0, 18, 0, 90, [(0, t["top"], 1), (1, t["bottom"], 1)])
    full = "M0,0 L108,0 L108,108 L0,108 Z"
    shapes = [Shape(full, fill=bg)]
    if t.get("topLight", 0) > 0:
        # the tile's light rim cannot follow the launcher's mask: a thin light along the top edge instead
        shapes.append(Shape(full, fill=Linear(0, 18, 0, 19.6, [(0, W, t["topLight"]), (1, W, 0)])))
    return Doc(108, 108, shapes)


def tile_foreground():
    return Doc(108, 108, [mark_group([Shape(ARC_D, fill=Solid(LOOK["mark"]["onDark"])), Shape(BARS_D, fill=Solid("#B794FF"))])])


def monochrome():
    return Doc(108, 108, [mark_group([Shape(MARK_D, fill=Solid("#000000"))])])


def notification(width_dp=20.0):
    """24 dp, the mark 20 dp wide (2 dp each side), centred on its box."""
    k = width_dp / 402.0
    return Doc(24, 24, [Group(k, 12 - 256 * k, 12 - 233.5 * k, [Shape(MARK_D, fill=Solid("#FFFFFF"))])])


def brand_tile():
    """The default icon as one 72 dp picture (the visible part of the two layers) with 12 dp corners: the widget
    preview's cover."""
    r = 12.0
    clip = (f"M{r},0 L{72 - r},0 A{r},{r} 0 0 1 72,{r} L72,{72 - r} A{r},{r} 0 0 1 {72 - r},72 L{r},72 "
            f"A{r},{r} 0 0 1 0,{72 - r} L0,{r} A{r},{r} 0 0 1 {r},0 Z")
    return Doc(72, 72, [Group(1.0, 0, 0, [Clip(clip), Group(1.0, -18, -18, tile_background().children + tile_foreground().children)])])


# ------------------------------------------------------------------------------------------------ the 19 alternates
def ring(cx, cy, r, color, alpha, w):
    return Shape(circle_d(cx, cy, r), stroke=Solid(color, alpha), width=w)


def disc(cx, cy, r, color, alpha):
    return Shape(circle_d(cx, cy, r), fill=Solid(color, alpha))


def echo(r_dp, color, alpha, w):
    """An arc concentric with the mark's arc, with the same opening and flat ends (dp)."""
    return Shape(arc_d(r=r_dp, cx=MARK_CX, cy=MARK_CY), stroke=Solid(color, alpha), width=w, cap="butt")


def arc_between(cx, cy, r, a0, a1):
    x0, y0 = cx + r * math.cos(math.radians(a0)), cy + r * math.sin(math.radians(a0))
    x1, y1 = cx + r * math.cos(math.radians(a1)), cy + r * math.sin(math.radians(a1))
    return f"M{f(x0)},{f(y0)} A{f(r)},{f(r)} 0 0 1 {f(x1)},{f(y1)}"


# id -> (arc colour, bars colour, decorations in dp). The colours are each style's old pair (the sun's colour on the
# arc, the ink's on the bars); the backgrounds (ic_launcher_bg_*) are unchanged; rings are centred on the mark's arc.
# Flat colours, no glow (also Neon: its rings carry the neon idea).
ALTS = {
    "night": ("#F08A5D", "#F4F0E8", []),
    "glass": ("#FFFFFF", "#FFFFFF", []),
    "gold": ("#E0B84A", "#F6E7B4", []),
    "forest": ("#52703F", "#1E2A18", []),
    "ocean": ("#6AD1F2", "#EAF8FD", []),
    "senja": ("#FFFFFF", "#FFE9F3", []),
    "piringan": ("#E0B84A", "#F4E7BD",
                 [ring(*MC, r, "#FFFFFF", 0x29 / 255, 0.8) for r in (32, 35, 38, 41, 44, 47, 50)]
                 + [Shape(arc_between(*MC, 33.5, 200, 250), stroke=Solid("#FFFFFF", 0x38 / 255), width=2.2)]),
    "neon": ("#FF3D9A", "#00E5FF", [ring(*MC, 34, "#00E5FF", 0xD9 / 255, 1.6), ring(*MC, 38, "#FF3D9A", 0x73 / 255, 0.9)]),
    "gema": ("#FFFFFF", "#CFE8FF", [echo(r, "#9CC8FF", a, 1.8) for r, a in ((26.5, 0.60), (31.0, 0.42), (35.5, 0.27), (40.0, 0.15))]),
    "bintang": ("#F4E9C8", "#C9B98A",
                [disc(x, y, r, "#FFFFFF", a / 255) for x, y, r, a in (
                    (22, 24, 1.6, 0xE6), (34, 16, 1.1, 0xB2), (78, 20, 1.7, 0xE6), (88, 34, 1.0, 0xB2), (18, 46, 1.0, 0x99),
                    (92, 52, 1.4, 0xCC), (70, 12, 0.9, 0x99), (26, 82, 1.1, 0x80), (84, 80, 1.2, 0x80), (46, 90, 0.9, 0x80))]),
    "aurora": ("#FFFFFF", "#E6FFF4",
               [Shape("M0,70 C30,50 60,90 108,60 L108,108 L0,108 Z", fill=Solid("#FFFFFF", 0x24 / 255)),
                Shape("M0,88 C34,70 70,100 108,80 L108,108 L0,108 Z", fill=Solid("#FFFFFF", 0x1F / 255))]),
    "sakura": ("#D6336C", "#7A1F43", [disc(24, 22, 16, "#FFFFFF", 0x8C / 255), disc(86, 84, 20, "#FFFFFF", 0x80 / 255), disc(92, 22, 8, "#FFFFFF", 0x80 / 255)]),
    "mono": ("#111111", "#111111", []),
    "kopi": ("#F1E3D0", "#C9A27A", [ring(*MC, 34, "#C9A27A", 0x8C / 255, 1.0), ring(*MC, 37.5, "#C9A27A", 0x8C / 255, 1.0)]),
    "ruby": ("#FFFFFF", "#FFD6E0", [ring(*MC, 35, "#FFFFFF", 0x59 / 255, 1.2)]),
    "matcha": ("#3F5E2A", "#27401A", [ring(*MC, 34, "#8FB36A", 0xB2 / 255, 1.4), ring(*MC, 37.5, "#8FB36A", 0xB2 / 255, 1.4)]),
    "lavender": ("#2A1F5C", "#4A3C8F", [disc(84, 24, 14, "#FFFFFF", 0x4C / 255), disc(22, 84, 18, "#FFFFFF", 0x40 / 255)]),
    "mewah": ("#E8C766", "#B8973F", [ring(*MC, 34, "#E8C766", 0xE6 / 255, 1.4), ring(*MC, 37.5, "#E8C766", 0x8C / 255, 0.6)]),
    "cair": ("#FFFFFF", "#FFFFFF", [Shape("M6,26 A34,15 0 1 0 74,26 A34,15 0 1 0 6,26 Z", fill=Solid("#FFFFFF", 0x33 / 255)),
                                    ring(*MC, 50, "#FFFFFF", 0x59 / 255, 1.4)]),
}


def alt_foreground(key):
    arc, bars, deco = ALTS[key]
    if arc == bars:
        shapes = [Shape(MARK_D, fill=Solid(arc))]
    else:
        shapes = [Shape(ARC_D, fill=Solid(arc)), Shape(BARS_D, fill=Solid(bars))]
    return Doc(108, 108, deco + [mark_group(shapes)])
