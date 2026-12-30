# .BIN models (MRGL)

The model format of Monster Truck Madness 1 and 2, CART Precision Racing, Terminal Velocity, Fury3 and Hellbender. A `.BIN` is a stream of 32-bit little-endian records, each an opcode word followed by its payload. The opcode names are the engine's own, from `3D.H` by way of Traxx's `TrackPODModel.cpp`, and they are exported as `MRGL`. The engine writes them in decimal.

```
MRGL_MAGNIFY  power                          the model's scale power
MRGL_VLIST    slot, n, then n (x, z, y)      the vertex list
...           texture, colour, material and facet records
MRGL_EOL                                     the end
```

`parseBin(bytes)` returns the model as the file states it:

- **`vertices`:** the raw words, three per vertex in file order. The engine shifts each right by one, and the three are (x, z, y) with z up.
- **`faces`:** in file order. Each face carries:
  - its opcode, byte offset and corners (vertex index, plus u and v for mapped faces);
  - the facet header's stored normal and fourth word;
  - the texture, `MRGL_COLOR` and material **in force when it was read**, plus which record set that texture.
- **`materials` and `materials2`:** the `MRGL_MATERIAL` and `MRGL_MATERIAL2` records. Their 16.16 fields are decoded, and the flags are named by `MRGLMAT` and `MRGLMAT2`.
- **`frameNames`:** for an `ANIMATED_BIN`. It is not geometry but a keyframe control file naming its frame models, which are separate `.BIN` entries.
- **`frameSeconds`:** for an `ANIMATED_BIN`, how long one frame lasts (the header's fourth word, 16.16 seconds; 0.1 to 2 s in the stock files). The game loops the frames on its frame clock and joins them with a Catmull-Rom spline through four frames (MTM2 `MONSTER.EXE` 0x431960). TrackPOD took this word for a magnify value; `magnify` still returns it.

Scaling, axes, batching into meshes, triangulation and shading are left to the consumer.

## The record walk

The walk follows the engine's own stride table (`MRGLSizeRaw()`, via Traxx's `mrglSkipInts`). A record the walk does not interpret is **stepped over** by its known length, and the walk stops only at `MRGL_EOL`, at an opcode with no known length, or at a record that runs past the end. A model that stops early is still a valid model with fewer faces, so `incomplete` and `stopReason` say so.

Stopping at the first record a decoder doesn't draw is how `MRGL_MATERIAL2` and `MRGL_NORMALMAP` once truncated models without any warning. `MRGL_MATERIAL`, `MRGL_TEXTURE64` and `MRGL_MATERIAL2` exist because the Community Patch engine added them.

The walk also encodes these rules:

- **Texture names:** `MRGL_TEXTURE` has a 16-byte name and `MRGL_TEXTURE64` a 64-byte one. The fork caps stored names at 31 characters (`BIN_TEXTURE_NAME_MAX`), and a full 64-byte name has no NUL. `MRGL_TEXTURECYCLE`'s first frame name becomes the current texture.
- **`MRGL_COLOR`:** sets the colour for the flat `0x19` faces that follow and **does not clear the texture**. Traxx's editor does clear it, which ends texture mapping partway through a model. JSPod established the correct behaviour against real models.
- **One-based indices:** a face whose indices are out of range as zero-based but valid as one-based is corrected (`oneBased`). Any other out-of-range face is dropped.
- **A second vertex list:** `MRGL_VLIST` writes its points into the engine's vertex table from its slot word on (MTM2 `MONSTER.EXE` 0x4ed910), over the points there, and the faces after it draw the new ones. `parseBin` puts them at the end of `vertices` and gives those faces their indices there. MTM2's `HELI.BIN` is the one stock model with any: two four-point lists, one for each rotor.
- **`MRGL_TEXTURECYCLE`:** opcode, 0, the frame count, the frame shown, **the time one frame lasts** (16.16 seconds, `textureFrameSeconds`), the cycle's clock and a changed flag, then the names, 32 bytes each. The engine adds the frame's time to the clock each time the model is drawn and shows frame `clock / time mod count` (0x4f0f50). Stock and community models use 1/64 s (the helicopter's rotors) to 0.667 s (warning lamps).
- **`MRGL_OPACITY`:** 16.16, taken as 0 to 255 (0x4f31a0), in force until the next one or until a see-through facet (`UZFACETTTMAP`, `TTFACET`), which draws opaque and puts it back to 255. Of the mapped facets here only `ZXFACETTMAP` (56, colour-keyed as `0x33` is) is drawn by it: `opacity`. The rotors are at 0x4000, 64 of 255.
- **Bad corner counts:** a face with an implausible corner count consumes only its count word, exactly as every earlier decoder read it.

## Evidence

The code was consolidated from JSTrackViewer's, JSTruckViewer's and JSPod's decoders, which had diverged by up to 942 lines. Three findings settled the differences:

- **The walks agree on real data.** On all 2,335 stock and community models (2,277 geometry, 53 animated), all three walks produce the same faces and none stops early. The records they disagreed on never occur in what they drew: `MRGL_OUTLINE`, `MRGL_KEYFRAME`, and opcodes with no handling. JSTrackViewer's engine-derived walk is therefore the canonical one, being identical on the data and strictly safer on the unknown.
- **The adapters are exact.** Each viewer's adapter reproduces its old decoder **bit for bit** on every model: JSTrackViewer under the MTM2, Hellbender and Terminal Velocity scales, JSPod under two, and JSTruckViewer. Every stock model walks to `MRGL_EOL` (`test/stock.test.ts`).
- **Animated models are frame lists.** All 53 animated models carry a frame count, a magnify word (6,553 to 131,072), a zero vertex count and `MRGL_EOL`. Their frame names agree across decoders. JSTruckViewer's reading of them as geometry never produced any.

Thirteen face opcodes occur in the corpus: `ZXFACETTMAP` (56, `HELI.BIN`'s rotors only), `FACET` (5), `GFACET` (6), `FACETTMAP` (14), `TTFACET` (15), `FACETTTMAP` (17), `ZFACETTMAP` (24), `ZFACET` (25), `ZPFACETTMAP` (34), `ZGFACETTMAP` (41), `UZFACETTTMAP` (51), `UZFACETTMAP` (52) and `MATFACET` (64). The legacy colour-keyed transparent types are `0x11`, `0x33` and `0x38` (`BIN_TRANSPARENT_FACE_TYPES`).

## Scale

Editor units per vertex are `(raw >> 1) * 65536 / (magnify * divisor)` (`BIN_GEOMETRY_DIVISOR`):

| Games | Divisor | World units per 64-unit editor cell |
|---|---|---|
| MTM1, MTM2, CPR | 64 | |
| Hellbender | 4096 | 2^19 |
| Terminal Velocity, Fury3 | 8192 | 2^20 |

The TV-family engines size a model as `world = raw * 65536 / magnify`. FuryEdit.exe computes model extents exactly that way (at `0x4053b0`). Every `.DEF` hit radius across 193 TV and Fury3 definitions equals the model's vertex radius at that scale, times 1.00 to 1.4 (median 1.15). The same derivation reproduces Hellbender's divisor. JSPod used `10922.667` (2^15 / 3, the vertical height step), which drew TV and Fury3 models at 75% of their width. It now uses 8192.

## Texture coordinates

A mapped face's `u` and `v` are 16.16 texel coordinates in a **256-texel square, whatever the texture's own size**, so one texture across is `BIN_UV_SCALE` = 2^24. Traxx draws a 64-pixel texture by shifting its corners' texels down by 2 (`TraxxView.cpp`, `tptr->w == 64`), which is the same square seen at a quarter of the resolution. The square **repeats**: a coordinate outside it wraps, so `u / BIN_UV_SCALE` is a texture coordinate to be drawn with the texture repeating, not clamped.

Evidence:

- **Retail models stay inside the square.** 1,180 models (177,874 mapped faces) in the MTM2 install's archives other than Community Patch 4's `cockpit.pod`: none leaves it, and the largest coordinate is 255.99998 texels. 5,122 faces go past 255, which a 255-texel scale would carry past the texture's edge.
- **Community content relies on the wrap.** Community Patch 4's own cockpit models place 18,661 faces whole squares away (up to texel 1,593) and stretch 592 across more than one. kf2416's converted trucks (the Masters of Metal pack, the Half-Life Black Mesa SUV) put most faces in other squares, Sudden Impact's cab at v square 117. All of them draw right in Community Patch 4.
- **0xFF0000 was wrong.** JSTrackViewer, JSTruckViewer, JSPod, OpenMTM2, OpenMetalCrush, JPod and KPod divided by 0xFF0000, which on retail models moves a corner by at most one texel but slides a face k squares away k/255 of a texture (half a texture for that cab). Those that also clamped to 0..1 drew every such face with one edge texel.

CPR's `.CMD` cars store their texture coordinates the same way (`CMD_UV_SCALE`, docs/TRUCKS.md).

How a renderer samples (nearest or filtered, snapped to texel centres) is its own business; repeating is not.

## Writing

`writeBin` takes what `parseBin` reads back: the raw vertex words, and faces grouped under the texture, facet opcode and optional `MRGL_MATERIAL`/`MRGL_MATERIAL2` they are drawn with. It writes `MRGL_MAGNIFY`, the vertex list, a `MRGL_TEXTURE` (or `MRGL_TEXTURE64` for a name over 15 bytes) whenever the texture changes, each group's materials, the facets and `MRGL_EOL`. Only the facets `parseBin` reads are accepted (`BIN_MAPPED_FACETS`, `BIN_UNMAPPED_FACETS`).

The two per-face values the format stores are derived, never taken from the caller:

- **The stored normal** (`binFaceNormal`) is the unit cross product of the first three corners' words as stored, in 16.16. On every stock model of all six games it points the same way as the stored normal on 99.9 to 100% of faces, and matches to within 1/1000 on 74 to 96%. A face with no area has no normal and is left out (`degenerateFaces` counts them).
- **The plane term** (`binPlaneTerm`), the header's fourth word, is that normal dotted with the first corner, wrapped to 32 bits. Stock files hold it on 99.96% of 21,053 faces across eight stock tracks, to within rounding.

The writer came from JSMTM2Converter, which keeps its own policy on top: how Evo `.SMF` axes and scale become vertex words, which facet and material each mesh gets for the engine's fast paths, and which repeated faces to drop. Its output is byte-identical to the converter's previous writer on all 793 distinct stock and community Evo models under every option set it uses, and every stock model this writer can express (2,211 models, 214,914 faces) comes back from a rewrite with the same geometry, textures, facets and material flags.

## MPHY: how a pushed prop moves

Community Patch 4 beta 0.56 reads a record at the very end of a model's file, after `MRGL_EOL`, so older readers never see it. `parseBin` returns it as `physics`. Found in the executable (`0x14031a920`); its author published no source code, and no model with one has been seen yet.

| int32 | Meaning |
|---|---|
| -1 | 0: the word before the record (`MRGL_EOL`, or the end of another record) |
| 0 | version, above 0 |
| 1 | flags: 1 = has a centre of gravity, 2 = has a turning factor |
| 2 to 4 | centre of gravity x, y (up), z, 1/256 ft from the model's origin |
| 5 | the factor on the box's inertias, 16.16, held to 0.25 to 4 |
| second to last | the record's size in bytes, these two words included: at least 32, a multiple of 4 |
| last | `MPHY` |

The simulation uses it under `Mtm2Rules.hitSpin` (docs/SIM_MTM2.md), measured from the middle of the model's bounds and held within 95 % of the box's half size.

## MCRU: a vehicle's crushed shape

Community Patch 4 beta 0.56 reads a second record from the end of a model's file, before an `MPHY` record when there is one. It gives every vertex of the model a second place, where it is once the vehicle has been driven flat. `parseBin` returns it as `crush`: `sink`, and `vertices` in the model's own raw words, so they take the same scale. Found in the executable (`0x140311b30`); its author published no source code, and no model with one has been seen yet.

| int32 | Meaning |
|---|---|
| -1 | 0: the word before the record |
| 0 | version, above 0 |
| 2 | how high the flattened vehicle's hard part stands, a y word |
| 7 | the number of vertices `n`, at least 3 and the model's own |
| 8 to 8 + 4n - 1 | for each vertex its crushed x, y, z, and a word the game never reads |
| third to last | the record's size in bytes, from its word 0 to its last: at least `16n + 44`, a multiple of 4 |
| second to last | `MCRU` |
| last | 0 |

Words 1 and 3 to 6 are not read. The record counts only in a file that starts with `MRGL_MAGNIFY` and a vertex list of `n` vertices. The simulation makes a car of it with `createCrushCar` (docs/SIM_MTM2.md).

## Open questions

- **Facet header:** the meaning of its fourth word ("funk", `magic`) and whether any engine uses the stored normal.
- **`MRGL_NORMALMAP`:** its layout beyond its 18-word length. It is stepped over, and no stock model uses it.
- **Non-zero values:** whether any real model carries non-zero `MRGL_MATERIAL2` reserved words.
