#!/usr/bin/env python3
"""Renders the house for the TV's Lights page from house.json.

  python3 make-house.py            final pictures into app/src/main/assets/house
  python3 make-house.py --draft    a quick noisy look

house.json is a made-up house written by example-house.py (rooms, walls, furniture, in inches; x east, y north,
z up). To show your own, change that script, or write your own house.json, and run this again: the pictures, the room outlines, the labels and the way the
arrows move between rooms all follow. lights.json says which room each light is in and where it hangs.
Needs g++ and ImageMagick.
"""
import json, math, os, subprocess, sys, tempfile
from pathlib import Path

HERE = Path(__file__).resolve().parent
OUT = HERE.parent.parent / "app/src/main/assets/house"
DRAFT = "--draft" in sys.argv
WIDTH = 1760                 # the page is 880 dp wide on a 1080p TV
CUT = 34                     # walls are drawn this high above the lower floor
FLOAT = 49                   # wall-hung things above this are left out, with nothing left to hang them on

house = json.loads((HERE / "house.json").read_text())
palette = json.loads((HERE / "palette.json").read_text())
conf = json.loads((HERE / "lights.json").read_text())
rooms = {r["key"]: r for r in house["rooms"]}

def linear(h):
    v = [int(h.lstrip("#")[i:i + 2], 16) / 255 for i in (0, 2, 4)]
    return [c / 12.92 if c <= .04045 else ((c + .055) / 1.055) ** 2.4 for c in v]

mats, lines = {}, []
def mat(name, glow=0):
    key = (name, glow)
    if key not in mats:
        p = palette[name]
        tex = {"wood": 1, "deck": 1, "vinyl": 2}.get(name, 0)
        mats[key] = (len(mats), linear(p["c"]) + [p.get("a", 1), tex, glow])
    return mats[key][0]

SEEN, LIT = 1, 2
def prim(kind, m, sets, a, b, r=0, r2=0):
    lines.append("prim %d %d %d %s %s %g %g" % (kind, m, sets, " ".join("%g" % v for v in a), " ".join("%g" % v for v in b), r, r2))
def box(m, sets, a, b):
    if min(b[k] - a[k] for k in range(3)) > 0:
        prim(0, m, sets, a, b)

hall = rooms["hallway"]["rect"]
def in_hall(g):              # the closet's clothes and shelves would hang in front of the bathroom
    if g["t"] != "box" or g["l"] != "furniture": return False
    x, y = (g["a"][0] + g["b"][0]) / 2, (g["a"][1] + g["b"][1]) / 2
    return hall[0] < x < hall[2] and hall[1] < y < hall[3]

for g in house["geometry"]:
    layer, m = g["l"], mat(g["m"])
    if in_hall(g):
        continue
    if layer in ("roof", "lights") or g["t"] == "mesh":
        continue
    if layer == "outside":
        continue
    if g["t"] == "box":
        a, b = g["a"], g["b"]
        if layer == "walls":
            box(m, LIT, a, b)
            box(m, SEEN, a, [b[0], b[1], min(b[2], CUT)])
        elif layer == "floors":
            box(m, SEEN | LIT, a, b)
        elif "curtain" in g["m"] or g["m"] == "shower" or a[2] >= FLOAT:
            box(m, LIT, a, b)
        else:
            box(m, SEEN | LIT, a, b)
    elif g["t"] == "cyl":
        prim(1, m, SEEN | LIT, [*g["c"], g["z"][0]], [*g["c"], g["z"][1]], g["r"], g["r2"])
    elif g["t"] == "disc":
        x, y, z = g["c"]
        prim(2, m, SEEN | LIT, [x - g["d"] / 2, y, z], [x + g["d"] / 2, y, z], g["r"], g["r"])

xs = [v for r in rooms.values() for v in r["rect"][::2]]
ys = [v for r in rooms.values() for v in r["rect"][1::2]]
x0, x1, y0, y1 = min(xs) - 5, max(xs) + 5, min(ys) - 5, max(ys) + 5
top = max(r["ceiling"] for r in rooms.values())
box(mat("ceiling"), LIT, [x0, y0, top], [x1, y1, top + 2])
box(mat("base"), LIT, [x0 - 400, y0 - 400, -15], [x1 + 400, y1 + 400, -14])

# the lights, in the order of lights.json; a porch and a floor lamp are drawn here because the model has neither
lights = conf["lights"]
regions = {}
for i, l in enumerate(lights):
    if l["kind"] == "ceiling":
        x, y = rooms[l["room"]]["light"]
        lines.append("light 0 %g %g %g %g" % (x, y, top - 4, 9))
    elif l["kind"] == "floor_lamp":
        x, y = l["at"]; z = rooms[l["room"]]["floor"]
        prim(1, mat("black"), SEEN, [x, y, z], [x, y, z + 1.2], 6, 6)
        prim(1, mat("black"), SEEN, [x, y, z], [x, y, z + 46], .8, .8)
        prim(1, mat("lamp", i + 1), SEEN, [x, y, z + 44], [x, y, z + 56], 6.5, 4.5)
        lines.append("light 1 %g %g %g %g" % (x, y, z + 58, 4))
    else:                    # porch: a deck by the front door and a small lantern beside it
        a, b = l["deck"]
        box(mat("deck"), SEEN | LIT, [a[0], a[1], -9], [b[0], b[1], -2])
        x, y = l["at"]
        prim(1, mat("black"), SEEN, [x, y, 27], [x, y, 29], 3.2, 1.2)
        prim(1, mat("lamp", i + 1), SEEN, [x, y, 19], [x, y, 27], 2.2, 2.8)
        lines.append("light 1 %g %g %g %g" % (x, y - 4, 46, 3))
    if l["kind"] == "porch":
        (a, b), z = l["deck"], -2
        regions[l["key"]] = ([a[0], a[1], b[0], b[1]], z, z)
    else:
        r = rooms[l["room"]]
        regions[l["key"]] = (r["rect"], r["floor"], CUT)

# ---- camera: from the south, high up, a long lens
cam, to = conf["camera"]["from"], conf["camera"]["to"]
def sub(a, b): return [p - q for p, q in zip(a, b)]
def unit(a): n = math.sqrt(sum(v * v for v in a)); return [v / n for v in a]
def cross(a, b): return [a[1]*b[2]-a[2]*b[1], a[2]*b[0]-a[0]*b[2], a[0]*b[1]-a[1]*b[0]]
def dot(a, b): return sum(p * q for p, q in zip(a, b))
fw = unit(sub(to, cam)); rt = unit(cross(fw, [0, 0, 1])); up = cross(rt, fw)
def flat(p):
    d = sub(p, cam); z = dot(d, fw); return dot(d, rt) / z, -dot(d, up) / z
corners = [(x, y, z) for x in (x0, x1) for y in (-10, y1) for z in (-10, CUT)] \
        + [(x, y, z) for x in (x0, x1) for y in (y0, 0) for z in (-10, CUT)] \
        + [(x, y, 40) for x in (x0 + 10, x1 - 10) for y in (y1 - 20,)] \
        + [(x, y, -9) for l in lights if l["kind"] == "porch" for x, y in ((l["deck"][0][0], l["deck"][0][1]), (l["deck"][1][0], l["deck"][0][1]))]
pts = [flat(c) for c in corners]
u0, u1, v0, v1 = min(p[0] for p in pts), max(p[0] for p in pts), min(p[1] for p in pts), max(p[1] for p in pts)
PAD, PAD_TOP = 14, 34        # room above for furniture taller than the cut walls
focal = (WIDTH - 2 * PAD) / (u1 - u0)
HEIGHT = int(round((v1 - v0) * focal + PAD + PAD_TOP))
cx, cy = PAD - u0 * focal, PAD_TOP - v0 * focal
def px(p):
    u, v = flat(p); return [round(cx + u * focal, 1), round(cy + v * focal, 1)]

def quad(rect, z, grow=0):
    a, b, c, d = rect
    return [px(p) for p in ((a - grow, d + grow, z), (c + grow, d + grow, z), (c + grow, b - grow, z), (a - grow, b - grow, z))]

# ---- arrows: the nearest room that way, from where the rooms really are
def go(key):
    ax0, ay0, ax1, ay1 = regions[key][0]; mx, my = (ax0 + ax1) / 2, (ay0 + ay1) / 2
    best = {}
    for other, (rect, _, _) in regions.items():
        if other == key: continue
        bx0, by0, bx1, by1 = rect; nx, ny = (bx0 + bx1) / 2, (by0 + by1) / 2
        lap_x, lap_y = min(ax1, bx1) - max(ax0, bx0), min(ay1, by1) - max(ay0, by0)
        for way, gap, lap, drift in (("right", bx0 - ax1, lap_y, abs(ny - my)), ("left", ax0 - bx1, lap_y, abs(ny - my)),
                                     ("up", by0 - ay1, lap_x, abs(nx - mx)), ("down", ay0 - by1, lap_x, abs(nx - mx))):
            if gap < -8 or lap <= 8: continue
            cost = gap + drift * .5 - min(lap, 60)
            if way not in best or cost < best[way][0]: best[way] = (cost, other)
    return {w: k for w, (_, k) in best.items()}

data = {"width": WIDTH, "height": HEIGHT, "base": "base.webp", "rooms": []}
scene = ["size %d %d" % (WIDTH, HEIGHT), "cam " + " ".join("%g" % v for v in [*cam, *to, focal, cx, cy])]
scene += ["mat " + " ".join("%g" % v for v in m) for _, m in sorted(mats.values())] + lines

with tempfile.TemporaryDirectory() as tmp:
    tmp = Path(tmp)
    (tmp / "scene.txt").write_text("\n".join(scene) + "\n")
    subprocess.run(["g++", "-O3", "-march=native", "-ffast-math", "-pthread", str(HERE / "render.cpp"), "-o", str(tmp / "render")], check=True)
    subprocess.run([str(tmp / "render"), str(tmp / "scene.txt"), str(tmp), "24" if DRAFT else str(conf.get("samples", 500))], check=True)
    OUT.mkdir(parents=True, exist_ok=True)
    for old in OUT.glob("*.webp"): old.unlink()
    subprocess.run(["magick", str(tmp / "base.pam"), "-quality", "88", "-define", "webp:method=6", str(OUT / "base.webp")], check=True)
    for i, l in enumerate(lights):
        src = tmp / f"light{i}.pam"
        # the part of the picture this light reaches
        size = subprocess.run(["magick", str(src), "-colorspace", "Gray", "-threshold", "5%", "-format", "%@", "info:"], capture_output=True, text=True, check=True).stdout
        wh, x, y = size.split("+"); w, h = map(int, wh.split("x")); x, y = int(x), int(y)
        x, y, w, h = max(0, x - 12), max(0, y - 12), w + 24, h + 24
        w, h = min(w, WIDTH - x), min(h, HEIGHT - y)
        name = l["key"] + ".webp"
        # fade the last few pixels to black so the crop never shows as an edge
        subprocess.run(["magick", str(src), "-crop", f"{w}x{h}+{x}+{y}", "+repage", "-level", "2%,100%",
                        "(", "-size", f"{w-20}x{h-20}", "xc:white", "-bordercolor", "black", "-border", "10", "-blur", "0x4", ")",
                        "-compose", "Multiply", "-composite", "-quality", "86", "-define", "webp:method=6", str(OUT / name)], check=True)
        rect, floor, line = regions[l["key"]]
        cxr, cyr = l.get("label") or [(rect[0] + rect[2]) / 2, (rect[1] + rect[3]) / 2]
        data["rooms"].append({"key": l["key"], "name": l["name"], "image": name, "at": [x, y, w, h],
                              "outline": quad(rect, line, 2.5 if line == CUT else 0), "floor": quad(rect, floor),
                              "label": px((cxr, cyr, floor)), "go": go(l["key"])})
(OUT / "house.json").write_text(json.dumps(data, indent=1) + "\n")
print(WIDTH, HEIGHT, {r["key"]: r["go"] for r in data["rooms"]})
