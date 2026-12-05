#!/usr/bin/env python3
"""
Generates the TalkingAvatarSDK *procedural test head* (GLB + descriptor).

This is a stylised, low-poly test asset written from scratch for this project (no third-party
content). It exists to validate the rendering pipeline: transparent rendering, glTF loading,
morph-target (blendshape) mapping, joint rotation and camera framing. It is NOT the product
avatar.

Scene graph (glTF, Y up, avatar faces +Z, metres):
  Root
   └─ Chest           joint "chest"  (pivot low in the torso; breathing)
       ├─ BodyMesh    (torso/shoulders)
       ├─ ShoulderL / ShoulderR   rigid arms (upper arm → Elbow* → Hand*), no skinning
       └─ Neck        joint "neck"   (neck mesh)
           └─ Head    joint "head"   (skull, hair, nose, ears, mouth, lids, brows)
               ├─ EyeL  joint "leftEye"  (eyeball + iris + pupil)
               └─ EyeR  joint "rightEye"

Morph targets use ARKit names: jawOpen, mouthClose, mouthFunnel, mouthPucker, mouthSmileLeft/Right,
mouthStretchLeft/Right, mouthRollLower, mouthPressLeft/Right, eyeBlinkLeft/Right, browInnerUp,
browDownLeft/Right, browOuterUpLeft/Right.

Animations: "Wave" (2.4 s) raises the avatar's right arm forward and waves the forearm. Its first and
last keyframes equal the rest pose, so the clip starts and ends without a pop.

Usage:  python3 tools/testhead/generate_test_head.py <output_dir>
"""
import json
import math
import struct
import sys
from pathlib import Path

# --------------------------------------------------------------------------- geometry helpers


def v_add(a, b): return (a[0] + b[0], a[1] + b[1], a[2] + b[2])
def v_sub(a, b): return (a[0] - b[0], a[1] - b[1], a[2] - b[2])
def v_cross(a, b): return (a[1] * b[2] - a[2] * b[1], a[2] * b[0] - a[0] * b[2], a[0] * b[1] - a[1] * b[0])


def v_norm(a):
    l = math.sqrt(a[0] ** 2 + a[1] ** 2 + a[2] ** 2)
    return (0.0, 0.0, 1.0) if l < 1e-12 else (a[0] / l, a[1] / l, a[2] / l)


def q_mul(a, b):
    ax, ay, az, aw = a
    bx, by, bz, bw = b
    return (aw * bx + ax * bw + ay * bz - az * by, aw * by - ax * bz + ay * bw + az * bx,
            aw * bz + ax * by - ay * bx + az * bw, aw * bw - ax * bx - ay * by - az * bz)


def q_conj(q): return (-q[0], -q[1], -q[2], q[3])


def q_axis(axis, deg):
    ax = v_norm(axis)
    h = math.radians(deg) / 2
    return (ax[0] * math.sin(h), ax[1] * math.sin(h), ax[2] * math.sin(h), math.cos(h))


def q_from_to(a, b):
    """Shortest-arc rotation taking unit direction a to b (glTF order x, y, z, w)."""
    a, b = v_norm(a), v_norm(b)
    c = v_cross(a, b)
    d = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]
    q = (c[0], c[1], c[2], 1.0 + d)
    n = math.sqrt(sum(x * x for x in q))
    return tuple(x / n for x in q)


def q_slerp(a, b, t):
    d = sum(x * y for x, y in zip(a, b))
    if d < 0:
        b, d = tuple(-x for x in b), -d
    if d > 0.9995:
        q = tuple(x + (y - x) * t for x, y in zip(a, b))
    else:
        th = math.acos(d)
        q = tuple((math.sin((1 - t) * th) * x + math.sin(t * th) * y) / math.sin(th) for x, y in zip(a, b))
    n = math.sqrt(sum(x * x for x in q))
    return tuple(x / n for x in q)


def smoothstep(x):
    x = min(1.0, max(0.0, x))
    return x * x * (3 - 2 * x)


def grid_indices(nu, nv, wrap_u=False):
    """Indices for a (nu+1) x (nv+1) vertex grid, row-major by v. Counter-clockwise seen from outside."""
    idx = []
    cols = nu + 1
    for j in range(nv):
        for i in range(nu):
            a = j * cols + i
            b = a + 1
            c = a + cols
            d = c + 1
            idx += [a, c, b, b, c, d]
    return idx


def compute_normals(pos, idx):
    acc = [(0.0, 0.0, 0.0)] * len(pos)
    for t in range(0, len(idx), 3):
        a, b, c = idx[t], idx[t + 1], idx[t + 2]
        n = v_cross(v_sub(pos[b], pos[a]), v_sub(pos[c], pos[a]))
        acc[a] = v_add(acc[a], n)
        acc[b] = v_add(acc[b], n)
        acc[c] = v_add(acc[c], n)
    return [v_norm(n) for n in acc]


def ellipsoid_grid(center, radii, nu, nv, phi_max_fn=None, theta_range=(0.0, 2 * math.pi)):
    """
    Grid over an ellipsoid. phi from 0 (top, +Y) to phi_max (default pi), theta around Y,
    theta = 0 at +Z (front). Returns positions (row-major by phi).
    """
    cx, cy, cz = center
    rx, ry, rz = radii
    t0, t1 = theta_range
    pos = []
    for j in range(nv + 1):
        v = j / nv
        for i in range(nu + 1):
            th = t0 + (t1 - t0) * i / nu
            pmax = phi_max_fn(th) if phi_max_fn else math.pi
            ph = v * pmax
            pos.append((cx + rx * math.sin(ph) * math.sin(th),
                        cy + ry * math.cos(ph),
                        cz + rz * math.sin(ph) * math.cos(th)))
    return pos


def ellipsoid(center, radii, nu=32, nv=20, **kw):
    pos = ellipsoid_grid(center, radii, nu, nv, **kw)
    idx = grid_indices(nu, nv)
    return pos, idx


def cap_z(center, radius, t_max, nu=24, nv=6):
    """Spherical cap around +Z (used for iris/pupil). t from 0 (pole) to t_max."""
    cx, cy, cz = center
    pos = []
    for j in range(nv + 1):
        t = t_max * j / nv
        for i in range(nu + 1):
            p = 2 * math.pi * i / nu
            pos.append((cx + radius * math.sin(t) * math.cos(p),
                        cy + radius * math.sin(t) * math.sin(p),
                        cz + radius * math.cos(t)))
    # winding: pole at +Z; grid_indices produces outward faces for this param order
    return pos, grid_indices(nu, nv)


def cylinder_y(center, radius, y0, y1, nu=24):
    cx, _, cz = center
    pos = []
    for j in range(2):
        y = y0 if j == 1 else y1
        for i in range(nu + 1):
            th = 2 * math.pi * i / nu
            pos.append((cx - radius * math.sin(th), y, cz + radius * math.cos(th)))
    return pos, grid_indices(nu, 1)


def fix_winding(pos, idx, center):
    """Flip triangles whose normal points towards `center` (keeps all shells outward-facing)."""
    out = []
    for t in range(0, len(idx), 3):
        a, b, c = idx[t], idx[t + 1], idx[t + 2]
        n = v_cross(v_sub(pos[b], pos[a]), v_sub(pos[c], pos[a]))
        mid = ((pos[a][0] + pos[b][0] + pos[c][0]) / 3, (pos[a][1] + pos[b][1] + pos[c][1]) / 3,
               (pos[a][2] + pos[b][2] + pos[c][2]) / 3)
        out_dir = v_sub(mid, center)
        if n[0] * out_dir[0] + n[1] * out_dir[1] + n[2] * out_dir[2] < 0:
            out += [a, c, b]
        else:
            out += [a, b, c]
    return out


def fix_winding_dir(pos, idx, direction):
    """Flip triangles so their normals agree with a fixed direction (for flat features)."""
    out = []
    for t in range(0, len(idx), 3):
        a, b, c = idx[t], idx[t + 1], idx[t + 2]
        n = v_cross(v_sub(pos[b], pos[a]), v_sub(pos[c], pos[a]))
        if n[0] * direction[0] + n[1] * direction[1] + n[2] * direction[2] < 0:
            out += [a, c, b]
        else:
            out += [a, b, c]
    return out

# --------------------------------------------------------------------------- avatar layout (Head-local coordinates)


HEAD_C = (0.0, 0.095, 0.0)          # skull centre relative to the Head joint (top of neck)
HEAD_R = (0.083, 0.108, 0.094)
EYE_Y, EYE_X, EYE_R = 0.105, 0.031, 0.0135
MOUTH_Y = 0.048
BROW_Y = 0.128


def face_z(x, y, offset=0.0):
    """Z of the skull surface at (x, y) in Head-local coordinates (+offset)."""
    rx, ry, rz = HEAD_R
    k = 1 - (x / rx) ** 2 - ((y - HEAD_C[1]) / ry) ** 2
    return HEAD_C[2] + rz * math.sqrt(max(k, 0.0)) + offset


EYE_Z = face_z(EYE_X, EYE_Y) - EYE_R * 0.55

# ---- mouth: lips ring + cavity, with morph targets driven by a parametric ring function

MOUTH_W, MOUTH_H, LIP_R = 0.024, 0.0065, 0.0042
MOUTH_TARGETS = [
    "jawOpen", "mouthClose", "mouthFunnel", "mouthPucker",
    "mouthSmileLeft", "mouthSmileRight", "mouthStretchLeft", "mouthStretchRight",
    "mouthRollLower", "mouthPressLeft", "mouthPressRight",
]


def mouth_ring_point(a, shape):
    """Ring centre-line point for angle a (0 = avatar's left corner, +X) under a single morph `shape`."""
    w, h = MOUTH_W, MOUTH_H
    s, c = math.sin(a), math.cos(a)
    x, y, dz = w * c, h * s, 0.0
    left = max(0.0, c) ** 2      # weight towards the avatar's left corner (+X)
    right = max(0.0, -c) ** 2
    if shape == "jawOpen":
        y = h * s - (0.021 * -s if s < 0 else -0.0015 * s)
        x = w * c * 0.92
    elif shape == "mouthClose":
        y = h * s * 0.15
    elif shape == "mouthFunnel":
        x, y, dz = w * c * 0.58, h * s * 1.9, 0.007
    elif shape == "mouthPucker":
        x, y, dz = w * c * 0.42, h * s * 0.9, 0.011
    elif shape == "mouthSmileLeft":
        x, y = w * c + 0.004 * left, h * s + 0.009 * left
    elif shape == "mouthSmileRight":
        x, y = w * c - 0.004 * right, h * s + 0.009 * right
    elif shape == "mouthStretchLeft":
        x, y = w * c + 0.007 * left, h * s - 0.002 * left
    elif shape == "mouthStretchRight":
        x, y = w * c - 0.007 * right, h * s - 0.002 * right
    elif shape == "mouthRollLower":
        if s < 0:
            y, dz = h * s * 0.2 + 0.002, -0.004 * -s
    elif shape == "mouthPressLeft":
        y = h * s * (1 - 0.7 * left)
    elif shape == "mouthPressRight":
        y = h * s * (1 - 0.7 * right)
    return x, y, dz


def lips(shape=None, nu=48, nv=10):
    pos = []
    for j in range(nv + 1):
        b = 2 * math.pi * j / nv
        for i in range(nu + 1):
            a = 2 * math.pi * i / nu
            x, y, dz = mouth_ring_point(a, shape)
            # tube cross-section: outward in the ring plane + forward
            ox, oy = math.cos(a), math.sin(a)
            r_in = LIP_R * math.cos(b)
            px = x + ox * r_in
            py = y + oy * r_in * 0.9
            pz = face_z(px * 0.9, MOUTH_Y + py * 0.5, 0.001) + LIP_R * math.sin(b) * 0.9 + dz
            pos.append((px, MOUTH_Y + py, pz))
    return pos


def cavity(shape=None, nu=48):
    pos = [None]  # centre filled below
    ring = []
    for i in range(nu + 1):
        a = 2 * math.pi * i / nu
        x, y, dz = mouth_ring_point(a, shape)
        ring.append((x * 0.95, MOUTH_Y + y * 0.95, face_z(x * 0.5, MOUTH_Y, -0.004) + dz))
    cx = sum(p[0] for p in ring) / len(ring)
    cy = sum(p[1] for p in ring) / len(ring)
    cz = min(p[2] for p in ring) - 0.004
    pos[0] = (cx, cy, cz)
    return pos + ring


def cavity_indices(nu=48):
    idx = []
    for i in range(nu):
        idx += [0, 1 + i, 2 + i]
    return idx

# ---- eyelids: upper lid shell over each eye; blink closes it


def lid(side, closed, nu=20, nv=8):
    """side = +1 (avatar's left, +X) or -1. Rest covers the top of the eye; closed covers it all."""
    cx = EYE_X * side
    r = EYE_R * 1.12
    phi_max = 2.55 if closed else 0.85
    pos = []
    for j in range(nv + 1):
        ph = phi_max * j / nv
        for i in range(nu + 1):
            th = -1.9 + 3.8 * i / nu
            pos.append((cx + r * math.sin(ph) * math.sin(th), EYE_Y + r * math.cos(ph), EYE_Z + r * math.sin(ph) * math.cos(th)))
    return pos

# ---- brows


def brow_points(shape=None, n=10):
    """Both brows as one strip mesh. Returns positions (4 verts per sample: a thin extruded bar)."""
    pos = []
    for side in (1, -1):
        for k in range(n + 1):
            t = k / n                                  # 0 = inner end, 1 = outer end
            x = side * (0.011 + 0.040 * t)
            y = BROW_Y + 0.006 * math.sin(math.pi * (0.25 + 0.6 * t)) - 0.004 * t
            dy = 0.0
            if shape == "browInnerUp":
                dy = 0.008 * (1 - t) ** 1.5
            elif shape == "browDownLeft" and side == 1:
                dy = -0.004 - 0.003 * (1 - t)
            elif shape == "browDownRight" and side == -1:
                dy = -0.004 - 0.003 * (1 - t)
            elif shape == "browOuterUpLeft" and side == 1:
                dy = 0.008 * t ** 1.5
            elif shape == "browOuterUpRight" and side == -1:
                dy = 0.008 * t ** 1.5
            y += dy
            thick = 0.0042 * (1 - 0.45 * t)
            z = face_z(x, y, 0.0025)
            pos += [(x, y + thick / 2, z), (x, y - thick / 2, z), (x, y + thick / 2, z - 0.003), (x, y - thick / 2, z - 0.003)]
    return pos


def brow_indices(n=10):
    idx = []
    for s in range(2):
        base = s * (n + 1) * 4
        for k in range(n):
            a = base + k * 4
            b = a + 4
            idx += [a, a + 1, b, b, a + 1, b + 1]          # front face
            idx += [a + 2, a, b + 2, b + 2, a, b]          # top
            idx += [a + 1, a + 3, b + 1, b + 1, a + 3, b + 3]  # bottom
    return idx


BROW_TARGETS = ["browInnerUp", "browDownLeft", "browDownRight", "browOuterUpLeft", "browOuterUpRight"]

# --------------------------------------------------------------------------- glTF writer


class Gltf:
    def __init__(self):
        self.bin = bytearray()
        self.json = {
            "asset": {"version": "2.0", "generator": "TalkingAvatarSDK generate_test_head.py"},
            "scene": 0, "scenes": [{"nodes": [0]}],
            "nodes": [], "meshes": [], "materials": [], "accessors": [], "bufferViews": [], "buffers": [],
        }

    def _view(self, data, target=None):
        while len(self.bin) % 4:
            self.bin.append(0)
        off = len(self.bin)
        self.bin += data
        bv = {"buffer": 0, "byteOffset": off, "byteLength": len(data)}
        if target:
            bv["target"] = target
        self.json["bufferViews"].append(bv)
        return len(self.json["bufferViews"]) - 1

    def vec3(self, values, with_bounds=True):
        data = b"".join(struct.pack("<3f", *v) for v in values)
        acc = {"bufferView": self._view(data, 34962), "componentType": 5126, "count": len(values), "type": "VEC3"}
        if with_bounds:
            acc["min"] = [min(v[i] for v in values) for i in range(3)]
            acc["max"] = [max(v[i] for v in values) for i in range(3)]
        self.json["accessors"].append(acc)
        return len(self.json["accessors"]) - 1

    def floats(self, values, comps):
        """Animation sampler data (no buffer target). comps: 1 → SCALAR, 3 → VEC3, 4 → VEC4."""
        flat = [x for v in values for x in (v if comps > 1 else (v,))]
        data = struct.pack("<%df" % len(flat), *flat)
        acc = {"bufferView": self._view(data), "componentType": 5126, "count": len(values),
               "type": {1: "SCALAR", 3: "VEC3", 4: "VEC4"}[comps]}
        if comps == 1:
            acc["min"], acc["max"] = [min(values)], [max(values)]
        self.json["accessors"].append(acc)
        return len(self.json["accessors"]) - 1

    def animation(self, name, times, rotations_by_node):
        """rotations_by_node: {node_index: [quat per time]} (LINEAR rotation channels).

        Each animated node also gets a constant translation channel holding its rest translation:
        gltfio's Animator rebuilds the node's local matrix from the animated channels, and without
        one the node's translation is lost while the clip plays (found on device: the arm vanished)."""
        t_acc = self.floats(times, 1)
        t_ends = self.floats([times[0], times[-1]], 1)
        samplers, channels = [], []
        for node, quats in rotations_by_node.items():
            samplers.append({"input": t_acc, "output": self.floats(quats, 4), "interpolation": "LINEAR"})
            channels.append({"sampler": len(samplers) - 1, "target": {"node": node, "path": "rotation"}})
            tr = tuple(self.json["nodes"][node]["translation"])
            samplers.append({"input": t_ends, "output": self.floats([tr, tr], 3), "interpolation": "LINEAR"})
            channels.append({"sampler": len(samplers) - 1, "target": {"node": node, "path": "translation"}})
        self.json.setdefault("animations", []).append({"name": name, "samplers": samplers, "channels": channels})

    def indices(self, idx):
        assert max(idx) < 65535
        data = struct.pack("<%dH" % len(idx), *idx)
        self.json["accessors"].append({"bufferView": self._view(data, 34963), "componentType": 5123, "count": len(idx), "type": "SCALAR"})
        return len(self.json["accessors"]) - 1

    def material(self, name, rgb, roughness=0.6, metallic=0.0):
        self.json["materials"].append({"name": name, "pbrMetallicRoughness": {
            "baseColorFactor": [rgb[0], rgb[1], rgb[2], 1.0], "metallicFactor": metallic, "roughnessFactor": roughness}})
        return len(self.json["materials"]) - 1

    def mesh(self, name, primitives, target_names=None):
        """primitives: list of (positions, indices, material, [target_positions...])"""
        prims = []
        for pos, idx, mat, targets in primitives:
            p = {"attributes": {"POSITION": self.vec3(pos), "NORMAL": self.vec3(compute_normals(pos, idx), False)},
                 "indices": self.indices(idx), "material": mat}
            if targets:
                p["targets"] = [{"POSITION": self.vec3([v_sub(t[i], pos[i]) for i in range(len(pos))])} for t in targets]
            prims.append(p)
        m = {"name": name, "primitives": prims}
        if target_names:
            m["weights"] = [0.0] * len(target_names)
            m["extras"] = {"targetNames": target_names}
        self.json["meshes"].append(m)
        return len(self.json["meshes"]) - 1

    def node(self, name, mesh=None, translation=(0, 0, 0), children=None, rotation=None):
        n = {"name": name, "translation": list(translation)}
        if rotation is not None:
            n["rotation"] = list(rotation)
        if mesh is not None:
            n["mesh"] = mesh
        if children:
            n["children"] = children
        self.json["nodes"].append(n)
        return len(self.json["nodes"]) - 1

    def glb(self):
        self.json["buffers"] = [{"byteLength": len(self.bin)}]
        js = json.dumps(self.json, separators=(",", ":")).encode()
        js += b" " * ((4 - len(js) % 4) % 4)
        binp = bytes(self.bin) + b"\0" * ((4 - len(self.bin) % 4) % 4)
        total = 12 + 8 + len(js) + 8 + len(binp)
        return (struct.pack("<III", 0x46546C67, 2, total) + struct.pack("<II", len(js), 0x4E4F534A) + js
                + struct.pack("<II", len(binp), 0x004E4942) + binp)

# --------------------------------------------------------------------------- build


def build():
    g = Gltf()
    skin = g.material("skin", (0.86, 0.64, 0.52), 0.55)
    lip = g.material("lips", (0.74, 0.36, 0.36), 0.45)
    mouth_in = g.material("mouth_cavity", (0.22, 0.05, 0.07), 0.8)
    eye_white = g.material("eye_white", (0.95, 0.95, 0.93), 0.25)
    iris = g.material("iris", (0.20, 0.42, 0.62), 0.3)
    pupil = g.material("pupil", (0.02, 0.02, 0.03), 0.2)
    hair = g.material("hair", (0.20, 0.12, 0.08), 0.7)
    brow = g.material("brows", (0.17, 0.10, 0.07), 0.8)
    shirt = g.material("shirt", (0.10, 0.17, 0.36), 0.75)

    # Skull + nose + ears (static skin)
    skull_p, skull_i = ellipsoid(HEAD_C, HEAD_R, 40, 28)
    skull_i = fix_winding(skull_p, skull_i, HEAD_C)
    nose_c = (0.0, 0.074, face_z(0, 0.074, -0.004))
    nose_p, nose_i = ellipsoid(nose_c, (0.0115, 0.019, 0.0145), 16, 10)
    nose_i = fix_winding(nose_p, nose_i, nose_c)
    ears = []
    for side in (1, -1):
        ec = (side * 0.082, 0.098, -0.004)
        ep, ei = ellipsoid(ec, (0.009, 0.021, 0.013), 12, 8)
        ears.append((ep, fix_winding(ep, ei, ec)))
    # hair cap: covers top/back, hairline in front
    hc = HEAD_C
    hair_p, hair_i = ellipsoid((hc[0], hc[1] + 0.004, hc[2] - 0.004), (HEAD_R[0] * 1.07, HEAD_R[1] * 1.04, HEAD_R[2] * 1.07), 40, 14,
                               phi_max_fn=lambda th: 0.62 + 0.95 * (1 - math.cos(th)) / 2)
    hair_i = fix_winding(hair_p, hair_i, HEAD_C)

    def merge(parts):
        P, I = [], []
        for p, i in parts:
            I += [k + len(P) for k in i]
            P += p
        return P, I

    head_static_p, head_static_i = merge([(skull_p, skull_i), (nose_p, nose_i)] + ears)
    # Appearance shape slider: a wider face (x scaled up to +14 % around the skull centre, most at cheek level).
    def widen(p):
        w = 1.0 + 0.14 * max(0.0, 1.0 - abs(p[1] - (HEAD_C[1] - 0.01)) / 0.12)
        return (HEAD_C[0] + (p[0] - HEAD_C[0]) * w, p[1], p[2])
    head_static = g.mesh("HeadSkin", [(head_static_p, head_static_i, skin, [[widen(v) for v in head_static_p]])], ["faceWidth"])
    # Hairstyles (appearance option "hairStyle"): the short cap, or the cap plus a bun at the back.
    hair_short = g.mesh("HairShort", [(hair_p, hair_i, hair, None)])
    bun_c = (hc[0], hc[1] + 0.07, hc[2] - 0.085)
    bun_p, bun_i = ellipsoid(bun_c, (0.034, 0.032, 0.03), 20, 12)
    bun_i = fix_winding(bun_p, bun_i, bun_c)
    hair_bun = g.mesh("HairBun", [(hair_p, hair_i, hair, None), (bun_p, bun_i, hair, None)])

    # Mouth (lips + cavity share the target list)
    lip_rest = lips()
    lip_idx = fix_winding(lip_rest, grid_indices(48, 10), (0.0, MOUTH_Y, face_z(0, MOUTH_Y) - LIP_R))
    cav_rest = cavity()
    cav_idx = fix_winding_dir(cav_rest, cavity_indices(), (0, 0, 1))
    mouth = g.mesh("Mouth", [
        (lip_rest, lip_idx, lip, [lips(t) for t in MOUTH_TARGETS]),
        (cav_rest, cav_idx, mouth_in, [cavity(t) for t in MOUTH_TARGETS]),
    ], MOUTH_TARGETS)

    # Eyelids (skin) with blink targets
    lid_targets = ["eyeBlinkLeft", "eyeBlinkRight"]
    lid_prims = []
    for side, name in ((1, "eyeBlinkLeft"), (-1, "eyeBlinkRight")):
        rest = lid(side, False)
        idx = fix_winding(rest, grid_indices(20, 8), (EYE_X * side, EYE_Y, EYE_Z))
        closed = lid(side, True)
        targets = [closed if t == name else rest for t in lid_targets]
        lid_prims.append((rest, idx, skin, targets))
    lids = g.mesh("Eyelids", lid_prims, lid_targets)

    # Brows
    bp = brow_points()
    bi = fix_winding_dir(bp, brow_indices(), (0, 0.3, 1))
    brows = g.mesh("Brows", [(bp, bi, brow, [brow_points(t) for t in BROW_TARGETS])], BROW_TARGETS)

    # Eyes (rotate via joint nodes; geometry centred on the node)
    ew_p, ew_i = ellipsoid((0, 0, 0), (EYE_R, EYE_R, EYE_R), 24, 16)
    ew_i = fix_winding(ew_p, ew_i, (0, 0, 0))
    ir_p, ir_i = cap_z((0, 0, 0), EYE_R * 1.004, 0.55)
    ir_i = fix_winding(ir_p, ir_i, (0, 0, 0))
    pu_p, pu_i = cap_z((0, 0, 0), EYE_R * 1.008, 0.24)
    pu_i = fix_winding(pu_p, pu_i, (0, 0, 0))
    eye_mesh = g.mesh("Eye", [(ew_p, ew_i, eye_white, None), (ir_p, ir_i, iris, None), (pu_p, pu_i, pupil, None)])

    # Neck and body
    neck_p, neck_i = cylinder_y((0, 0, 0), 0.034, -0.03, 0.085)
    neck_i = fix_winding(neck_p, neck_i, (0, 0.03, 0))
    neck = g.mesh("Neck", [(neck_p, neck_i, skin, None)])
    body_c = (0, -0.125, -0.005)
    body_p, body_i = ellipsoid(body_c, (0.185, 0.15, 0.105), 36, 20)
    body_i = fix_winding(body_p, body_i, body_c)
    collar_c = (0, -0.02, 0)
    collar_p, collar_i = ellipsoid(collar_c, (0.05, 0.02, 0.045), 20, 8)
    collar_i = fix_winding(collar_p, collar_i, collar_c)
    body = g.mesh("Body", [(body_p, body_i, shirt, None), (collar_p, collar_i, shirt, None)])

    # Nodes (children are created first; root must be node 0, so build in a list then reorder)
    nodes = g.json["nodes"]
    root = g.node("Root")  # index 0
    eye_l = g.node("EyeL", eye_mesh, (EYE_X, EYE_Y, EYE_Z))
    eye_r = g.node("EyeR", eye_mesh, (-EYE_X, EYE_Y, EYE_Z))
    head_skin = g.node("HeadSkin", head_static)
    hair_short_n = g.node("HairShort", hair_short)
    hair_bun_n = g.node("HairBun", hair_bun)
    mouth_n = g.node("Mouth", mouth)
    lids_n = g.node("Eyelids", lids)
    brows_n = g.node("Brows", brows)
    head = g.node("Head", None, (0, 0.075, 0), [head_skin, hair_short_n, hair_bun_n, mouth_n, lids_n, brows_n, eye_l, eye_r])
    neck_mesh_n = g.node("NeckMesh", neck)
    # Chest pivot sits low in the torso so a small pitch reads as the chest rising (breathing).
    chest_y = -0.2
    neck_n = g.node("Neck", None, (0, -chest_y, 0), [neck_mesh_n, head])
    body_n = g.node("BodyMesh", body, (0, -chest_y, 0))
    arm_nodes = build_arms(g, shirt, skin)
    chest_n = g.node("Chest", None, (0, chest_y, 0), [body_n, neck_n, arm_nodes["ShoulderL"], arm_nodes["ShoulderR"]])
    nodes[root]["children"] = [chest_n]
    build_wave(g, arm_nodes)
    return g


# Arms: rigid segments hanging along -Y from the shoulder pivot (Chest-local coordinates).
SHOULDER = (0.172, 0.14, -0.01)   # world y ≈ -0.06; x mirrored for the right arm (-X)
UPPER_LEN, FORE_LEN = 0.16, 0.15
ARM_REST_DEG = 20.0                # hang slightly away from the torso
DOWN = (0.0, -1.0, 0.0)


def arm_rest(side):
    # side +1 = avatar's left (+X), -1 = right (-X). Rotating about +Z by +θ swings "down" towards +X.
    return q_axis((0, 0, 1), ARM_REST_DEG * side)


def build_arms(g, shirt, skin):
    up_p, up_i = cylinder_y((0, 0, 0), 0.03, -UPPER_LEN, 0.0, 16)
    up_i = fix_winding(up_p, up_i, (0, -UPPER_LEN / 2, 0))
    sh_p, sh_i = ellipsoid((0, 0, 0), (0.036, 0.036, 0.036), 14, 10)
    sh_i = fix_winding(sh_p, sh_i, (0, 0, 0))
    upper = g.mesh("UpperArm", [(up_p, up_i, shirt, None), (sh_p, sh_i, shirt, None)])
    fo_p, fo_i = cylinder_y((0, 0, 0), 0.024, -FORE_LEN, 0.0, 16)
    fo_i = fix_winding(fo_p, fo_i, (0, -FORE_LEN / 2, 0))
    el_p, el_i = ellipsoid((0, 0, 0), (0.028, 0.028, 0.028), 12, 8)
    el_i = fix_winding(el_p, el_i, (0, 0, 0))
    fore = g.mesh("Forearm", [(fo_p, fo_i, skin, None), (el_p, el_i, shirt, None)])
    hd_c = (0, -0.035, 0)
    hd_p, hd_i = ellipsoid(hd_c, (0.012, 0.038, 0.027), 14, 10)  # flat palm facing ±X
    hd_i = fix_winding(hd_p, hd_i, hd_c)
    hand = g.mesh("Hand", [(hd_p, hd_i, skin, None)])
    out = {}
    for side, suffix in ((1, "L"), (-1, "R")):
        hand_n = g.node("Hand" + suffix, hand, (0, -FORE_LEN, 0))
        elbow_n = g.node("Elbow" + suffix, fore, (0, -UPPER_LEN, 0), [hand_n])
        shoulder_n = g.node("Shoulder" + suffix, upper, (SHOULDER[0] * side, SHOULDER[1], SHOULDER[2]), [elbow_n], arm_rest(side))
        out.update({"Shoulder" + suffix: shoulder_n, "Elbow" + suffix: elbow_n, "Hand" + suffix: hand_n})
    return out


WAVE_SEC = 2.4


def build_wave(g, n):
    """Right arm (-X): raise forward/up (0–0.5 s), wave the forearm 3 times, lower (1.9–2.4 s)."""
    rest_s, ident = arm_rest(-1), (0.0, 0.0, 0.0, 1.0)
    up_dir = (0.1, -0.45, 0.88)                        # upper arm: forward and a little inward, so the hand stays in frame
    raised_s = q_from_to(DOWN, up_dir)
    times, sh, el, hd = [], [], [], []
    steps = int(WAVE_SEC * 30)
    for k in range(steps + 1):
        t = WAVE_SEC * k / steps
        lift = smoothstep(t / 0.5) * (1 - smoothstep((t - 1.9) / 0.5))
        q_s = q_slerp(rest_s, raised_s, lift)
        # Forearm points up (slightly forward) and swings sideways while raised.
        swing = math.sin(2 * math.pi * 1.5 * max(0.0, t - 0.45)) * smoothstep((t - 0.35) / 0.3) * (1 - smoothstep((t - 1.75) / 0.25))
        fore_dir = (0.06 + 0.26 * swing, 1.0, 0.12)
        world_fore = q_from_to(DOWN, fore_dir)
        q_e_raised = q_mul(q_conj(raised_s), world_fore)  # elbow local, relative to the raised upper arm
        q_e = q_slerp(ident, q_e_raised, lift)
        q_h = q_slerp(ident, q_axis((0, 0, 1), 12 * swing), lift)
        times.append(round(t, 5)); sh.append(q_s); el.append(q_e); hd.append(q_h)
    sh[0] = sh[-1] = rest_s
    el[0] = el[-1] = hd[0] = hd[-1] = ident
    g.animation("Wave", times, {n["ShoulderR"]: sh, n["ElbowR"]: el, n["HandR"]: hd})


APPEARANCE = {
    "colors": {"skin": ["skin"], "hair": ["hair", "brows"], "eyes": ["iris"], "outfit": ["shirt"], "lips": ["lips"]},
    "shapes": {"faceWidth": "faceWidth"},
    "options": {"hairStyle": {"default": "short", "variants": {"short": ["HairShort"], "bun": ["HairBun"], "none": []}}},
}


def descriptor(name="TalkingAvatar procedural test head", default_hair="short"):
    shapes = MOUTH_TARGETS + ["eyeBlinkLeft", "eyeBlinkRight"] + BROW_TARGETS
    appearance = json.loads(json.dumps(APPEARANCE))
    appearance["options"]["hairStyle"]["default"] = default_hair
    return {
        "name": name,
        "model": "testhead.glb",
        "license": "Generated by TalkingAvatarSDK tools/testhead (project-owned test asset). Not the product avatar.",
        "blendshapes": {s: s for s in shapes},
        "joints": {"chest": "Chest", "neck": "Neck", "head": "Head", "leftEye": "EyeL", "rightEye": "EyeR"},
        "clips": {"wave": "Wave", "greeting": "Wave"},
        "framing": {
            "head": {"target": [0.0, 0.17, 0.0], "distance": 0.52, "fov": 30},
            "bust": {"target": [0.0, 0.08, 0.0], "distance": 0.9, "fov": 30},
        },
        "appearance": appearance,
    }


def main():
    out = Path(sys.argv[1] if len(sys.argv) > 1 else ".")
    out.mkdir(parents=True, exist_ok=True)
    g = build()
    (out / "testhead.glb").write_bytes(g.glb())
    (out / "testhead.avatar.json").write_text(json.dumps(descriptor(), indent=2) + "\n")
    # A second descriptor on the same GLB (bun by default), to exercise runtime avatar switching.
    alt = descriptor("TalkingAvatar test head (alt)", default_hair="bun")
    (out / "testhead-alt.avatar.json").write_text(json.dumps(alt, indent=2) + "\n")
    print("wrote", out / "testhead.glb", (out / "testhead.glb").stat().st_size, "bytes")


if __name__ == "__main__":
    main()
