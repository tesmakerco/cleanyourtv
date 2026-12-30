#!/usr/bin/env python3
"""Writes house.json: a made-up house for the Lights page. Inches; x east, y north, z up; walls stand on z = 0.

Change ROOMS, DOORS, WINDOWS and the furniture to look like your own, then run make-house.py. Keep the room keys:
the launcher finds a light's room by them (HouseRooms.KEYS).
"""
import json
from pathlib import Path

TOP, WALL = 96, 5
ROOMS = {   # key: name, west, south, east, north
    "bedroom": ("Bedroom", -300, -170, -150, -5),
    "hallway": ("Hallway", -145, -170, -105, -5),
    "living_room": ("Living room", -100, -170, 130, -5),
    "office": ("Office", -300, 0, -185, 130),
    "bathroom": ("Bathroom", -180, 0, -105, 130),
    "kitchen": ("Kitchen", -100, 0, 20, 130),
    "dining": ("Dining room", 25, 0, 130, 130),
    "laundry": ("Laundry room", 135, -80, 225, 60),
}
# gaps in walls: (runs along, fixed middle of the wall, from, to)
DOORS = [("y", -147.5, -60, -28), ("y", -102.5, -110, -70), ("x", -2.5, -220, -188), ("x", -2.5, -142, -112),
         ("x", -2.5, -70, -10), ("x", -2.5, 50, 105), ("y", 22.5, 35, 95), ("y", 132.5, -45, -13), ("x", -172.5, 86, 122)]
WINDOWS = [("x", -172.5, -250, -200), ("x", -172.5, -70, -20), ("x", -172.5, 5, 50), ("x", 132.5, -265, -220),
           ("x", 132.5, -65, -15), ("x", 132.5, 55, 105), ("y", 227.5, -35, 15)]
FLOORS = {"bathroom": "vinyl", "kitchen": "vinyl", "laundry": "vinyl"}

geometry = []
def box(material, a, b, layer="furniture"):
    geometry.append({"t": "box", "m": material, "a": a, "b": b, "l": layer, "bev": 0})
def cyl(material, x, y, z0, z1, r, r2=None):
    geometry.append({"t": "cyl", "m": material, "c": [x, y], "z": [z0, z1], "r": r, "r2": r if r2 is None else r2, "l": "furniture"})

def wall(along, mid, lo, hi):
    """One straight wall, left open at its doors and glazed at its windows."""
    def piece(m, u0, u1, z0, z1, half=WALL / 2):
        if u1 > u0 and z1 > z0:
            a, b = ([u0, mid - half, z0], [u1, mid + half, z1]) if along == "x" else ([mid - half, u0, z0], [mid + half, u1, z1])
            box(m, a, b, "walls")
    holes = sorted([(g[2], g[3], 0, 80) for g in DOORS if g[:2] == (along, mid) and lo <= g[2] and g[3] <= hi]
                   + [(g[2], g[3], 34, 80) for g in WINDOWS if g[:2] == (along, mid) and lo <= g[2] and g[3] <= hi])
    at = lo
    for u0, u1, sill, head in holes:
        piece("wall", at, u0, 0, TOP); piece("wall", u0, u1, 0, sill); piece("wall", u0, u1, head, TOP)
        if sill: piece("glass", u0, u1, sill, head, .3)
        at = u1
    piece("wall", at, hi, 0, TOP)

wall("x", -172.5, -305, 135); wall("x", 132.5, -305, 135); wall("y", -302.5, -170, 130)
wall("x", -2.5, -300, 130); wall("y", 132.5, -170, 130)
wall("y", -147.5, -170, -5); wall("y", -102.5, -170, -5)
wall("y", -182.5, 0, 130); wall("y", -102.5, 0, 130); wall("y", 22.5, 0, 130)
wall("x", -82.5, 135, 230); wall("x", 62.5, 135, 230); wall("y", 227.5, -80, 60)

rooms = []
for key, (name, w, s, e, n) in ROOMS.items():
    rooms.append({"key": key, "name": name, "rect": [w, s, e, n], "floor": 0, "ceiling": TOP, "light": [(w + e) / 2, (s + n) / 2]})
    box(FLOORS.get(key, "wood"), [w - WALL, s - WALL, -4], [e + WALL, n + WALL, 0], "floors")

# living room
box("rug", [-40, -130, 0], [70, -55, .6])
box("navy", [-30, -165, 0], [60, -132, 17]); box("navy", [-30, -168, 17], [60, -160, 33])
box("oak", [-12, -108, 13], [42, -84, 16])
for x in (-10, 38):
    for y in (-106, -88): box("oak", [x, y, 0], [x + 2, y + 2, 13])
box("oak2", [-25, -24, 0], [45, -8, 20]); box("screen", [-22, -13, 23], [42, -11, 47])
box("green", [92, -110, 0], [124, -76, 16]); box("green", [118, -110, 16], [124, -76, 32])
# bedroom
box("oak", [-262, -84, 0], [-194, -8, 12]); box("sheet", [-260, -82, 12], [-196, -10, 22]); box("duvet", [-261, -83, 21], [-195, -32, 24])
box("white", [-256, -26, 22], [-230, -12, 27]); box("white", [-226, -26, 22], [-200, -12, 27])
box("oak2", [-286, -26, 0], [-268, -8, 22]); box("oak2", [-190, -26, 0], [-172, -8, 22]); box("oak2", [-298, -160, 0], [-280, -110, 32])
# kitchen and dining
box("cabw", [-98, 104, 0], [-60, 128, 34]); box("cabw", [-28, 104, 0], [18, 128, 34]); box("counter", [-98, 103, 34], [18, 128, 36])
box("steel", [-60, 103, 0], [-28, 128, 35]); box("fridge", [-98, 68, 0], [-70, 100, 68]); box("cabw", [-52, 42, 0], [-6, 66, 34]); box("counter", [-54, 40, 34], [-4, 68, 36])
cyl("oak", 78, 65, 27, 29, 27); cyl("oak2", 78, 65, 0, 27, 3); cyl("creamrug", 78, 65, 0, .6, 44)
for x, y in ((78, 27), (78, 103), (40, 65), (116, 65)): cyl("grey", x, y, 0, 17, 8)
# office
box("desk1", [-296, 100, 27], [-226, 127, 29])
for x in (-294, -230): box("black", [x, 102, 0], [x + 2, 125, 27])
box("screen", [-276, 119, 33], [-246, 121, 50]); cyl("charcoal", -260, 84, 14, 18, 10); cyl("black", -260, 84, 0, 14, 2)
box("shelfwood", [-298, 6, 0], [-286, 50, 47])
# bathroom
box("white", [-178, 98, 0], [-108, 128, 18]); box("cabw", [-178, 30, 0], [-158, 66, 32]); cyl("white", -122, 72, 0, 16, 8)
# laundry
box("white", [196, 30, 0], [224, 58, 38]); box("white", [166, 30, 0], [194, 58, 38]); box("mat", [150, -40, 0], [190, -14, .5])

out = Path(__file__).resolve().parent / "house.json"
out.write_text(json.dumps({"units": "inches", "rooms": rooms, "geometry": geometry}) + "\n")
print(out.name, len(geometry), "shapes")
