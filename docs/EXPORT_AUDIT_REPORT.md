# IsleCraft V1.1.0 External Export Topology & Format Audit Report

- **Verdict**: **PASS**
- **Audited At**: `2026-12-14T09:46:39Z`
- **Auditor**: Independent Python `struct` / `json` parser (`scripts/audit_exports.py`, zero Kotlin runtime dependencies)
- **Source APK SHA-256**: `A10CA5C116DC925097E4BB43DB8A0415EB0990DEAD454FCCE7B44C937758C636`

## 1. Wavefront Full-Color `.OBJ + .MTL` Audit
- **OBJ File**: `misty_jiangnan.obj` (2,949,072 bytes · SHA-256 `19732c1361b01217...`)
- **MTL Companion**: `misty_jiangnan.mtl` (3,977 bytes · **35 materials**: 7 base + 28 tonal sub-bands, `31` emissive bands)
- **Geometry**: `30,251` vertices · `30,251` UVs · `30,251` normals · **`13,689` triangles**
- **Material Groups**: `7` groups (`foliage, glow, rock, roof, wall, water, wood`)
- **Sub-Band Materials Referenced**: `24` unique `usemtl` references · missing refs = **`0`**
- **Integrity**: out-of-bounds indices = `0`, non-finite coords = `0`, degenerate faces = `0`
- **Bounds (cm, 100x OBJ scale)**: `56.1889 × 55.6046 × 57.672 cm`

## 2. Compact Binary `.STL` Render Mesh Audit (150 mm Display Scale)
- **STL File**: `misty_jiangnan.stl` (684,534 bytes · expected `84 + 50 × 13689` = `684,534` bytes · exact match = **`True`**)
- **Header**: `IsleCraft V1.1 jiangnan 150mm`
- **Triangles**: **`13,689`** (matches OBJ triangle count 1:1 = **`True`**)
- **Integrity**: non-finite floats = `0`, non-unit normals = `0`, zero-area tris = `0`
- **Scaled Bounding Box**: **`123.62 × 122.33 × 126.88 mm`** (render mesh for 3D preview & pre-slicing inspection; not claimed as directly watertight 3D-printable)

## 3. Sparse Blueprint `.isle.json` Audit
- **JSON File**: `misty_jiangnan.isle.json` (5,088 bytes · SHA-256 `7e264fb2abea0acd...`)
- **Schema Version**: `v1` · Island: `烟雨江南` · Style: `jiangnan` · Time: `night`
- **Voxel Grid**: `64` occupied cells (`64` unique coords, `0` out-of-bounds)
