#!/usr/bin/env python3
"""
External Export Topology & Format Auditor for IsleCraft (V1.1.0).
Independently validates pulled Android emulator exports (.obj + .mtl, Binary .stl, .isle.json)
using Python standard library parsers (zero Kotlin runtime assumptions) and emits docs/EXPORT_AUDIT_REPORT.md.
"""
import argparse
import hashlib
import json
import math
import os
import struct
import sys
from datetime import datetime, timezone
from pathlib import Path


def sha256_file(path: Path) -> str:
    h = hashlib.sha256()
    with path.open("rb") as f:
        for chunk in iter(lambda: f.read(65536), b""):
            h.update(chunk)
    return h.hexdigest()


def audit_mtl(mtl_path: Path) -> dict:
    materials = {}
    current = None
    emissive_nonzero = 0
    with mtl_path.open("r", encoding="utf-8") as f:
        for line in f:
            s = line.strip()
            if not s or s.startswith("#"):
                continue
            parts = s.split()
            if parts[0] == "newmtl" and len(parts) >= 2:
                current = parts[1]
                materials[current] = {"kd": None, "ke": None}
            elif current and parts[0] == "Kd" and len(parts) >= 4:
                vals = [float(x) for x in parts[1:4]]
                assert all(math.isfinite(v) and 0.0 <= v <= 1.5 for v in vals), f"Invalid Kd in {current}: {vals}"
                materials[current]["kd"] = vals
            elif current and parts[0] == "Ke" and len(parts) >= 4:
                vals = [float(x) for x in parts[1:4]]
                assert all(math.isfinite(v) for v in vals), f"Invalid Ke in {current}: {vals}"
                materials[current]["ke"] = vals
                if any(v > 0.01 for v in vals):
                    emissive_nonzero += 1
    return {
        "file": mtl_path.name,
        "bytes": mtl_path.stat().st_size,
        "sha256": sha256_file(mtl_path),
        "material_count": len(materials),
        "materials": set(materials.keys()),
        "emissive_nonzero_count": emissive_nonzero,
    }


def audit_obj(obj_path: Path, mtl_info: dict | None) -> dict:
    v_count = 0
    vt_count = 0
    vn_count = 0
    f_count = 0
    groups = set()
    used_mtls = set()
    mtllibs = []
    min_pt = [math.inf, math.inf, math.inf]
    max_pt = [-math.inf, -math.inf, -math.inf]
    oob_indices = 0
    degenerate_faces = 0
    non_finite = 0

    with obj_path.open("r", encoding="utf-8") as f:
        for raw in f:
            s = raw.strip()
            if not s or s.startswith("#"):
                continue
            parts = s.split()
            tag = parts[0]
            if tag == "mtllib" and len(parts) >= 2:
                mtllibs.append(parts[1])
            elif tag == "g" and len(parts) >= 2:
                groups.add(parts[1])
            elif tag == "usemtl" and len(parts) >= 2:
                used_mtls.add(parts[1])
            elif tag == "v" and len(parts) >= 4:
                vals = [float(x) for x in parts[1:4]]
                if not all(math.isfinite(x) for x in vals):
                    non_finite += 1
                else:
                    for i in range(3):
                        if vals[i] < min_pt[i]:
                            min_pt[i] = vals[i]
                        if vals[i] > max_pt[i]:
                            max_pt[i] = vals[i]
                v_count += 1
            elif tag == "vt":
                vt_count += 1
            elif tag == "vn":
                vn_count += 1
            elif tag == "f" and len(parts) >= 4:
                idxs = []
                for tok in parts[1:4]:
                    v_idx = int(tok.split("/")[0])
                    if v_idx < 1 or v_idx > v_count:
                        oob_indices += 1
                    idxs.append(v_idx)
                if len(set(idxs)) < 3:
                    degenerate_faces += 1
                f_count += 1

    missing_mtls = []
    if mtl_info is not None:
        missing_mtls = sorted(used_mtls - mtl_info["materials"])

    return {
        "file": obj_path.name,
        "bytes": obj_path.stat().st_size,
        "sha256": sha256_file(obj_path),
        "mtllibs": mtllibs,
        "vertices": v_count,
        "uvs": vt_count,
        "normals": vn_count,
        "triangles": f_count,
        "groups": sorted(groups),
        "used_materials": sorted(used_mtls),
        "missing_materials": missing_mtls,
        "oob_indices": oob_indices,
        "degenerate_faces": degenerate_faces,
        "non_finite": non_finite,
        "bounds_m": [round(max_pt[i] - min_pt[i], 4) for i in range(3)] if v_count > 0 else [0, 0, 0],
    }


def audit_binary_stl(stl_path: Path) -> dict:
    raw = stl_path.read_bytes()
    assert len(raw) >= 84, f"Binary STL too short: {len(raw)} bytes"
    header = raw[:80].rstrip(b"\x00").decode("ascii", errors="replace").strip()
    tri_count = struct.unpack_from("<I", raw, 80)[0]
    expected_bytes = 84 + 50 * tri_count
    exact_size_match = (len(raw) == expected_bytes)

    min_pt = [math.inf, math.inf, math.inf]
    max_pt = [-math.inf, -math.inf, -math.inf]
    non_finite = 0
    zero_area_tris = 0
    bad_normals = 0
    offset = 84

    for _ in range(min(tri_count, (len(raw) - 84) // 50)):
        nx, ny, nz, x1, y1, z1, x2, y2, z2, x3, y3, z3, _attr = struct.unpack_from("<12fH", raw, offset)
        offset += 50
        vals = (nx, ny, nz, x1, y1, z1, x2, y2, z2, x3, y3, z3)
        if not all(math.isfinite(v) for v in vals):
            non_finite += 1
            continue
        n_len = math.sqrt(nx * nx + ny * ny + nz * nz)
        if n_len < 0.90 or n_len > 1.10:
            bad_normals += 1
        ux, uy, uz = x2 - x1, y2 - y1, z2 - z1
        vx, vy, vz = x3 - x1, y3 - y1, z3 - z1
        cx = uy * vz - uz * vy
        cy = uz * vx - ux * vz
        cz = ux * vy - uy * vx
        area2 = math.sqrt(cx * cx + cy * cy + cz * cz)
        if area2 < 1e-8:
            zero_area_tris += 1
        for px, py, pz in ((x1, y1, z1), (x2, y2, z2), (x3, y3, z3)):
            if px < min_pt[0]: min_pt[0] = px
            if py < min_pt[1]: min_pt[1] = py
            if pz < min_pt[2]: min_pt[2] = pz
            if px > max_pt[0]: max_pt[0] = px
            if py > max_pt[1]: max_pt[1] = py
            if pz > max_pt[2]: max_pt[2] = pz

    return {
        "file": stl_path.name,
        "bytes": len(raw),
        "expected_bytes": expected_bytes,
        "exact_size_match": exact_size_match,
        "sha256": sha256_file(stl_path),
        "header": header,
        "triangles": tri_count,
        "non_finite": non_finite,
        "bad_normals": bad_normals,
        "zero_area_tris": zero_area_tris,
        "bounds_mm": [round(max_pt[i] - min_pt[i], 2) for i in range(3)] if tri_count > 0 else [0, 0, 0],
    }


def audit_json(json_path: Path) -> dict:
    text = json_path.read_text(encoding="utf-8")
    data = json.loads(text)
    schema = data.get("schemaVersion")
    cells = data.get("cells", [])
    coords = set()
    oob_cells = 0
    for c in cells:
        x, y, z = c.get("x", -1), c.get("y", -1), c.get("z", -1)
        if not (0 <= x < 10 and 0 <= y < 6 and 0 <= z < 10):
            oob_cells += 1
        coords.add((x, y, z))
    return {
        "file": json_path.name,
        "bytes": json_path.stat().st_size,
        "sha256": sha256_file(json_path),
        "schema_version": schema,
        "name": data.get("name"),
        "style": data.get("style"),
        "time_of_day": data.get("timeOfDay"),
        "cell_count": len(cells),
        "unique_cells": len(coords),
        "oob_cells": oob_cells,
    }


def main():
    ap = argparse.ArgumentParser()
    ap.add_argument("--dir", required=True, help="Directory containing pulled .obj, .mtl, .stl, .isle.json")
    ap.add_argument("--out", required=True, help="Output markdown report path")
    ap.add_argument("--apk-sha256", default="", help="Frozen APK SHA-256")
    args = ap.parse_args()

    d = Path(args.dir)
    objs = sorted(d.glob("*.obj"))
    mtls = sorted(d.glob("*.mtl"))
    stls = sorted(d.glob("*.stl"))
    jsons = sorted(d.glob("*.isle.json"))

    if not (objs and mtls and stls and jsons):
        print(f"Missing expected files in {d}: obj={len(objs)} mtl={len(mtls)} stl={len(stls)} json={len(jsons)}", file=sys.stderr)
        sys.exit(2)

    mtl = audit_mtl(mtls[0])
    obj = audit_obj(objs[0], mtl)
    stl = audit_binary_stl(stls[0])
    js = audit_json(jsons[0])

    passed = (
        obj["triangles"] > 0
        and obj["oob_indices"] == 0
        and obj["non_finite"] == 0
        and len(obj["missing_materials"]) == 0
        and len(obj["groups"]) == 7
        and mtl["material_count"] >= 35
        and stl["exact_size_match"]
        and stl["triangles"] == obj["triangles"]
        and stl["non_finite"] == 0
        and stl["bad_normals"] == 0
        and stl["bounds_mm"][0] > 50.0
        and js["cell_count"] > 0
        and js["oob_cells"] == 0
    )

    now = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    lines = [
        "# IsleCraft V1.1.0 External Export Topology & Format Audit Report",
        "",
        f"- **Verdict**: **{'PASS' if passed else 'FAIL'}**",
        f"- **Audited At**: `{now}`",
        f"- **Auditor**: Independent Python `struct` / `json` parser (`scripts/audit_exports.py`, zero Kotlin runtime dependencies)",
    ]
    if args.apk_sha256:
        lines.append(f"- **Source APK SHA-256**: `{args.apk_sha256}`")
    lines += [
        "",
        "## 1. Wavefront Full-Color `.OBJ + .MTL` Audit",
        f"- **OBJ File**: `{obj['file']}` ({obj['bytes']:,} bytes · SHA-256 `{obj['sha256'][:16]}...`)",
        f"- **MTL Companion**: `{mtl['file']}` ({mtl['bytes']:,} bytes · **{mtl['material_count']} materials**: 7 base + 28 tonal sub-bands, `{mtl['emissive_nonzero_count']}` emissive bands)",
        f"- **Geometry**: `{obj['vertices']:,}` vertices · `{obj['uvs']:,}` UVs · `{obj['normals']:,}` normals · **`{obj['triangles']:,}` triangles**",
        f"- **Material Groups**: `{len(obj['groups'])}` groups (`{', '.join(obj['groups'])}`)",
        f"- **Sub-Band Materials Referenced**: `{len(obj['used_materials'])}` unique `usemtl` references · missing refs = **`{len(obj['missing_materials'])}`**",
        f"- **Integrity**: out-of-bounds indices = `{obj['oob_indices']}`, non-finite coords = `{obj['non_finite']}`, degenerate faces = `{obj['degenerate_faces']}`",
        f"- **Bounds (cm, 100x OBJ scale)**: `{obj['bounds_m'][0]} × {obj['bounds_m'][1]} × {obj['bounds_m'][2]} cm`",
        "",
        "## 2. Compact Binary `.STL` Render Mesh Audit (150 mm Display Scale)",
        f"- **STL File**: `{stl['file']}` ({stl['bytes']:,} bytes · expected `84 + 50 × {stl['triangles']}` = `{stl['expected_bytes']:,}` bytes · exact match = **`{stl['exact_size_match']}`**)",
        f"- **Header**: `{stl['header']}`",
        f"- **Triangles**: **`{stl['triangles']:,}`** (matches OBJ triangle count 1:1 = **`{stl['triangles'] == obj['triangles']}`**)",
        f"- **Integrity**: non-finite floats = `{stl['non_finite']}`, non-unit normals = `{stl['bad_normals']}`, zero-area tris = `{stl['zero_area_tris']}`",
        f"- **Scaled Bounding Box**: **`{stl['bounds_mm'][0]} × {stl['bounds_mm'][1]} × {stl['bounds_mm'][2]} mm`** (render mesh for 3D preview & pre-slicing inspection; not claimed as directly watertight 3D-printable)",
        "",
        "## 3. Sparse Blueprint `.isle.json` Audit",
        f"- **JSON File**: `{js['file']}` ({js['bytes']:,} bytes · SHA-256 `{js['sha256'][:16]}...`)",
        f"- **Schema Version**: `v{js['schema_version']}` · Island: `{js['name']}` · Style: `{js['style']}` · Time: `{js['time_of_day']}`",
        f"- **Voxel Grid**: `{js['cell_count']}` occupied cells (`{js['unique_cells']}` unique coords, `{js['oob_cells']}` out-of-bounds)",
        "",
    ]

    out_path = Path(args.out)
    out_path.parent.mkdir(parents=True, exist_ok=True)
    out_path.write_text("\n".join(lines), encoding="utf-8")
    print("\n".join(lines))
    sys.exit(0 if passed else 1)


if __name__ == "__main__":
    main()
