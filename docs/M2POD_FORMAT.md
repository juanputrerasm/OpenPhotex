# MTM2 Pack ".m2pod" archive format (clean-room description)

Subject: archives written by MTM2 Pack v1.0.0 (`mtm2pack.exe`, x86-64 Windows).
Method: static analysis of the binary (Ghidra 12.2). This document states facts about the
format (layouts, field meanings, algorithms, parameters, limits). It contains no code from the
program. Function addresses are given only so open points can be checked.

Conventions

- All integers are little endian unless stated otherwise.
- u8/u16/u32/u64 are unsigned. Offsets are given as `0xHEX (decimal)`.
- "varint" means unsigned LEB128: 7 data bits per byte, least significant group first, bit 7
  set on every byte except the last; the reader rejects more than 64 bits (10 bytes).
- SHA-256 means the standard FIPS 180-4 hash; the 32-byte digest is stored in its normal byte
  order (big-endian words, as printed by `sha256sum`).
- "LZMA2 blob" (coder 1 format, section 3): 1 property byte followed by a raw LZMA2 stream.

## 0. Big picture

An archive holds a list of files and folders. Every file is described by a "recipe" record in
an index. The recipe splits the file's bytes into up to 18 typed "streams" (for example all POD
directories go into one stream, all PNG pixels into another, all BIN vertex coordinates into
another). Each stream is compressed on its own by one of three coders:

| coder id | name in binary | used by mode |
|---|---|---|
| 1 | `Lzma2Backend` | Normal and Best (index, Normal streams, side tables) |
| 2 | `PaqBackend` (paq8px predictor, run in `--paq-worker` child processes) | Best |
| 3 | `ImgBackend` (image context-mixing coder, run on threads in the main process) | Best |

There is no "stored" coder: coder 1 is always used at minimum.

Unpacking = verify trailer hash, decode the index (coder 1), decode each stream with its coder
and check its SHA-256, then walk the file records in order, pulling bytes from the streams
sequentially, rebuild each file (POD directory rebuild, PNG re-deflate, TGA re-RLE, BIN
re-interleave), check each file's SHA-256 and write it.

## 1. Container

### 1.1 File layout

```
+-------------------------------+ 0x00
| fixed header (28 bytes)       |
+-------------------------------+ 0x1C
| [v2 only] u64 listingLen      |
| [v2 only] listing block       |  0x24 .. 0x24+listingLen
+-------------------------------+ indexStart = 0x1C (v1) or 0x24+listingLen (v2)
| index blob (coder 1)          |  indexCompSize bytes
+-------------------------------+
| stream 0 compressed bytes     |  in index order, back to back, no padding
| stream 1 compressed bytes     |
| ...                           |
+-------------------------------+ fileSize - 32
| trailer: SHA-256 (32 bytes)   |
+-------------------------------+ fileSize
```

### 1.2 Fixed header

| offset | size | field | rules |
|---|---|---|---|
| 0x00 (0) | 8 | magic `MTM2PACK` (4D 54 4D 32 50 41 43 4B) | else "not an MTM2 Pack archive" |
| 0x08 (8) | u16 | format version | 1 or 2 accepted. 0 = damaged. >2 = "made with a newer MTM2 Pack". v1.0.0 writes 2 |
| 0x0A (10) | u8 | mode: 1 = Normal, 2 = Best | must be 1 or 2. Informational (shown as "Packed with Normal/Best"); does not select coders |
| 0x0B (11) | u8 | unpack-time hint, units of 5 s on an "average PC"; 0 = no estimate; 0xFF = "21 minutes or more" | display and progress estimate only |
| 0x0C (12) | u64 | indexRawSize | 1 .. 0x10000000 (256 MiB) |
| 0x14 (20) | u64 | indexCompSize | must fit between indexStart and fileSize-32 |
| 0x1C (28) | u64 | v2 only: listingLen | <= 0x10000000 and <= fileSize-0x44 |
| 0x24 (36) | listingLen | v2 only: listing block (1.4) | must parse exactly |

Minimum file size: 0x3C (60) for v1, 0x44 (68) for v2.

### 1.3 Trailer

Last 32 bytes = SHA-256 of all preceding bytes `[0, fileSize-32)`. Checked first; mismatch =
"damaged (incomplete download?)".

### 1.4 Listing block (version 2 only, stored uncompressed)

A plain file list so tools can show contents without decoding anything. It must agree exactly
with the index (checked per file during unpack).

```
u32 count                      (<= 1,000,000; count*44 <= listingLen-4)
count x {
  u8   flags                   bit0 = directory; bits 1..7 must be 0
  u64  size                    file size; must be 0 for a directory
  u8   sha256[32]              SHA-256 of the file content; all zero for a directory
  u16  nameLen                 1 .. 0x7FFF
  u8   name[nameLen]           UTF-8 path, '/' separated (same string as in the index)
}
```
The entries end exactly at the end of the block. Entry i corresponds to index file record i;
flags.bit0, size, sha256 and name must all match, and the index file count must equal `count`.

### 1.5 Index blob

`indexCompSize` bytes at `indexStart`, an LZMA2 blob (coder 1) that decodes to exactly
`indexRawSize` bytes. Decoded layout:

```
u8  streamCount
streamCount x {                 (64 bytes in memory, 50 bytes on disk)
  u8   kind                     0..17 (table 1.6); strictly increasing across entries
  u8   coder                    1, 2 or 3
  u64  rawSize                  1 .. 0x80000000; sum of all rawSize <= 0x200000000 (8 GiB)
  u64  compSize                 >= 1
  u8   sha256[32]               SHA-256 of the decoded (raw) stream bytes
}
u32 fileCount                   (v2: must equal listing count)
fileCount x file record (section 2.1)
```
Stream data starts right after the index blob; stream k starts where stream k-1 ends. The end of
the last stream must be exactly `fileSize - 32`.

Each stream's decoded bytes are checked against its SHA-256 before use.

### 1.6 Stream kinds

| id | name | content |
|---|---|---|
| 0 | Meta | TGA header and TGA trailer bytes |
| 1 | Text | files recorded as type 6 (text) |
| 2 | Other | files of type 0 and 5; PNG pixels when not in 7..9 |
| 3 | PodMeta | POD header + directory, and POD gap bytes |
| 4 | PngSkeleton | PNG without IDAT payloads (2.5) |
| 5 | PngFilters | one filter-type byte per PNG row |
| 6 | PngRecipe | preflate reconstruction data |
| 7 | PngPix8 | PNG pixels, 1 stored channel |
| 8 | PngPix24 | PNG pixels, 3 stored channels |
| 9 | PngPix32 | PNG pixels, 4 stored channels |
| 10 | TgaPix | TGA pixels, uncompressed |
| 11 | BinRaw | BIN files not split (type 4) |
| 12 | BinOps | BIN opcode bytes |
| 13 | BinVerts | BIN vertex deltas |
| 14 | BinNormals | BIN 12-byte normals / face headers |
| 15 | BinUvs | BIN UVs / face tails |
| 16 | BinFaces | BIN first-index deltas |
| 17 | BinOther | all other BIN bytes |

Names are the strings in the binary's table at 0x14017E240. The stream-id meanings for 7/8/9 are
from the names; a decoder only needs the id given in each record. A kind absent from the stream
table behaves as an empty stream (a request for 0 bytes from it succeeds, any other request
fails).

### 1.7 Stream consumption order

Each stream is a FIFO. Records take bytes from the front of a stream in the exact order the
index lists them: file 0's record (and, for a POD, its directory, gaps, then entry 0, 1, ...),
then file 1, etc. Within one record the order of pulls is the order the fields are listed in
section 2. A pull larger than what is left in the stream = damaged.

## 2. The index records ("recipe")

### 2.1 File record

```
u32  nameLen
u8   name[nameLen]              UTF-8, '/' separators, relative path
u8   type                       0 = file, 1 = directory, other = damaged
if type == 0:
  u8 sha256[32]                 SHA-256 of the rebuilt file
  container record (2.2)
```
Directories carry nothing more.

### 2.2 Container record

First byte decides:

- `0x01`: POD record (2.3). The first byte is consumed.
- anything else: a single leaf record (2.4); the byte is NOT consumed here (it is the leaf's
  type byte).

### 2.3 POD record (type 1)

Rebuilds a POD1-format archive (Monster Truck Madness 2 / CPR style: `u32 count, char[80]
comment, count x {char[32] name, u32 size, u32 offset}`).

```
u8   0x01
u64  podSize                    <= 0x100000000
u64  podSize2                   must equal podSize
u64  dirSize                    must equal 0x54 + 40*count
u64  gapSize
u32  count                      <= 1,000,000; also count <= remainingIndexBytes/9
count x leaf record (2.4)       one per directory entry, in directory order
```
Pulls from PodMeta (stream 3), in this order: `dirSize` bytes (POD header + directory, verbatim),
then `gapSize` bytes (gap bytes). The u32 at offset 0 of the directory bytes must equal `count`.

Directory entry i is at `0x54 + 40*i`: size u32 at +0x20 (absolute 0x74+40i), offset u32 at +0x24
(absolute 0x78+40i).

Validation: for each entry with size > 0: `offset >= dirSize` and `offset + size <= podSize`.
Non-empty entries sorted by offset must not overlap. `dirSize + sum(sizes) <= podSize` and
`gapSize == podSize - dirSize - sum(sizes)`.

Child records: entry i is described by leaf record i whose own size field must equal the entry
size (entries of size 0 still have a leaf record, with size 0). A child cannot be another POD
(type 1 is not a valid leaf type).

Rebuild:
1. Allocate `podSize` bytes.
2. Copy the `dirSize` directory bytes to offset 0.
3. Copy each non-empty entry's rebuilt bytes to its `offset`.
4. Walk the non-empty entries in ascending offset order; every byte range not covered (from
   `dirSize` to the first entry, between entries, after the last entry up to `podSize`) is filled
   from the gap bytes, consumed front to back in ascending file-offset order.

### 2.4 Leaf record

```
u8   type
u64  size                       the rebuilt size of this file/entry
...  type-specific fields
```

| type | meaning | fields after size | streams pulled (in order) |
|---|---|---|---|
| 0 | plain bytes | none | Other(2): size |
| 4 | BIN kept whole | none | BinRaw(11): size |
| 5 | plain bytes (second class) | none | Other(2): size |
| 6 | text | none | Text(1): size |
| 2 | PNG | see 2.5 | Skeleton(4), Filters(5), Pix(7/8/9/2), Recipe(6) |
| 3 | TGA | see 2.6 | Meta(0), TgaPix(10), Meta(0) |
| 7 | TRI BIN model | see 2.7 | BinOps(12), BinVerts(13), BinNormals(14), BinUvs(15), BinFaces(16), BinOther(17) |

Types 0/4/5/6: the output is exactly the pulled bytes.

### 2.5 PNG (type 2)

Record fields after `size`:

| order | field | meaning |
|---|---|---|
| 1 | u8 channels | 1, 2, 3 or 4 |
| 2 | u8 bitDepth | 1, 2, 4, 8 or 16 |
| 3 | u8 colorType | 0 (1 ch), 2 (3 ch), 3 (1 ch), 4 (2 ch), 6 (4 ch); must match channels |
| 4 | u32 width | 1 .. 0x10000000 |
| 5 | u32 height | 1 .. 0x10000000 |
| 6 | u8 constMask | bit c set = channel c was constant over the whole image and is not stored |
| 7..10 | u8 constValue[4] | value of channel c when its mask bit is set |
| 11 | u8 unfiltered | 0 = pixel stream holds the inflated (still filtered) IDAT data; non-zero = pixel stream holds unfiltered pixels |
| 12 | u8 pixStream | 7, 8, 9 or 2 |
| 13 | u64 skelLen | bytes pulled from PngSkeleton (4) |
| 14 | u64 filtersLen | bytes pulled from PngFilters (5) |
| 15 | u64 pixLen | bytes pulled from stream `pixStream` |
| 16 | u64 recipeLen | bytes pulled from PngRecipe (6) |

Pulled in the order skeleton, filters, pixels, recipe.

Consistency rules (any failure = damaged):
- unfiltered == 0: `filtersLen == 0` and `pixLen` equals the filtered image size: for interlace
  none `height * (1 + ceil(width*channels*bitDepth/8))`, or the Adam7 sum of the same formula over
  the 7 passes (pass grid: start x 0,4,0,2,0,1,0; start y 0,0,4,0,2,0,1; step x 8,8,4,4,2,2,1;
  step y 8,8,8,4,4,2,2; passes with no columns or no rows contribute 0).
- unfiltered != 0: `filtersLen == height` and `pixLen == width*height*keptChannels`, where
  keptChannels = channels minus the count of set constMask bits among channel bits 0..channels-1.
  (The packer only uses this form for bitDepth 8, non-interlaced images.)
- `size <= recipeLen + skelLen + 5*(filtersLen+pixLen) + 0x10000`.
- `filteredSize <= size*1032 + 0x100000`.
- `size <= (filteredSize >> 2) + filteredSize + skelLen + 0x10000`.
- memory ceiling: `recipeLen + 4*(size + 2*filteredSize + recipeLen + pixLen + filtersLen + skelLen) + 0x10000000 + pixLen + filtersLen + skelLen <= 0x40000000`.

Skeleton layout:
```
u8  zlibHeader[2]     the 2-byte zlib header (CMF, FLG) of the IDAT zlib stream
u8  adler32[4]        the last 4 bytes of the zlib stream (Adler-32, as stored)
u8  png[]             the original PNG with every IDAT chunk's data removed:
                      8-byte signature; every non-IDAT chunk copied whole
                      (length, type, data, CRC); every IDAT chunk reduced to its
                      8-byte length+type header followed by its 4-byte CRC;
                      after the IEND chunk, any trailing bytes of the file
```
Rebuild:
1. Filtered data:
   - unfiltered == 0: the pixel bytes are the filtered data.
   - unfiltered != 0: for each row y, rebuild `width*channels` sample bytes by interleaving the
     stored channels with the constant channels (constValue for masked channels), then apply PNG
     filter type `filters[y]` (0 None, 1 Sub, 2 Up, 3 Average, 4 Paeth; bytes-per-pixel =
     channels, the previous row is the rebuilt unfiltered row above, zero for row 0) and emit
     `filters[y]` followed by the filtered row.
2. Raw deflate stream = preflate re-encode of (filtered data, recipe). The recipe is the
   reconstruction-difference blob of the preflate library by Dirk Steinke (C++, Apache 2.0):
   the packer calls its `preflate_decode(unpacked, diff, deflate_raw, metaBlockSize)` with
   metaBlockSize = 0x7FFFFFFF and the unpacker the matching `preflate_reencode`. The Rust crate
   `preflate-rs` writes a different format and is not a drop-in.
3. zlib stream = zlibHeader + raw deflate + adler32.
4. Walk the skeleton PNG part: copy the signature and each chunk; for an IDAT chunk header
   with length L, output the header, then the next L bytes of the zlib stream, then the 4 CRC
   bytes from the skeleton. After IEND, copy the rest of the skeleton.

The packer verifies this round trip before writing a type 2 record, so a correct decoder gets
the original bytes. IDAT payloads are split exactly as in the original (lengths are kept in the
skeleton).

### 2.6 TGA (type 3)

Record fields after `size`: `u8 rle`, `u64 headLen`, `u64 pixLen`, `u64 tailLen`. Pulls:
Meta(0) headLen, TgaPix(10) pixLen, Meta(0) tailLen. Check:
`size <= headLen + 2*(pixLen + 0x800) + tailLen`.

The header bytes are a TGA header: byte 1 (colour map type) 0 or 1; byte 2 (image type) one of
1,2,3,9,10,11; if a colour map is present its entry size (byte 7) is 15,16,24 or 32; width = u16
at 12, height = u16 at 14, both non-zero; pixel depth (byte 16) is 8,15,16,24 or 32,
bytesPerPixel = (depth+7)/8. headLen must equal `18 + idLength(byte 0) + mapLength(u16 at 5) *
ceil(entrySize/8)`. `rle` must equal (imageType > 8). `pixLen == width*height*bytesPerPixel`,
<= 0x40000000.

Output = header + pixels (re-encoded if rle) + tail. Pixels are compared as whole
bytesPerPixel-byte units; N = width*height. RLE re-encoding (exact, greedy):
```
i = 0
while i < N:
  run = 1
  while run < 128 and i+run < N and p[i+run] == p[i]: run = run + 1
  if run >= 2:
    emit byte 0x80 | (run-1), then pixel p[i]
    i = i + run
  else:
    n = 1
    if i+1 < N:
      while n < 128:
        k = i + n
        if k+1 < N and p[k] == p[k+1]: stop        (p[k] is left to start a run)
        n = n + 1                                   (p[k] joins the raw packet)
        if k+1 >= N: stop                           (last pixel absorbed)
    emit byte (n-1), then pixels p[i .. i+n-1]
    i = i + n
```
(Loop shape taken from 0x140024C40.)

### 2.7 TRI BIN model (type 7)

Record fields after `size`: six u64 `nOps, nVerts, nNormals, nUvs, nFaces, nOther`. Rules:
nOps != 0, each value <= size, and `4*nOps + nVerts + nNormals + nUvs + nFaces + nOther ==
size`. Pulls those many bytes from streams 12..17 in that order.

The BIN file is a sequence of records, each starting with a u32 opcode. MTM2 Pack knows these
opcodes; each has a header length H (bytes, including the 4-byte opcode), and for counted
records a count field (i32 at offset C) and an element size E; record length = H + count*E
(count must be >= 0):

| opcodes | class | H | C | E |
|---|---|---|---|---|
| 0x00 (end) | fixed | 4 | | |
| 0x01 | fixed | 16 | | |
| 0x02 | 1 (vertices) | 12 | 8 | 12 |
| 0x03 | 2 | 12 | 8 | 12 |
| 0x04 | 3 | 12 | 8 | 8 |
| 0x05 0x06 0x07 0x08 0x0F 0x15 0x19 0x1A 0x1B 0x21 | 7 | 24 | 4 | 4 |
| 0x09 0x42 | fixed | 32 | | |
| 0x0A 0x0B 0x12 0x14 0x3D | fixed | 8 | | |
| 0x0C | fixed | 28 | | |
| 0x0D | fixed | 24 | | |
| 0x0E 0x11 0x18 0x1E 0x22 0x29 0x33 0x34 0x38 0x40 | 8 | 24 | 4 | 12 |
| 0x10 | fixed | 20 | | |
| 0x16 | 5 | 8 | 4 | 4 |
| 0x17 | fixed | 12 | | |
| 0x1D | 6 | 28 | 8 | 32 |
| 0x1F | 4 | 12 | 8 | 4 |
| 0x20 | fixed | 344 | | |
| 0x3E | fixed | 72 | | |
| 0x3F | fixed | 48 | | |
| 0x41 | fixed | 4376 | | |

Any other opcode: not splittable (the packer then stores the file as type 4 or 0).

Split (packer) / join (unpacker). `zz(d) = (d << 1) ^ (d >> 31)` on 32-bit values; inverse
`d = (z >>> 1) ^ -(z & 1)`. Every zigzag value is stored as 4 bytes LE. Running "previous"
values start at 0 for every file and persist across records of that file: (px, py, pz) for
class 1, and pf shared by classes 7 and 8. Deltas are 32-bit wrapping.

For each record in file order:
- BinOps gets 1 byte: the opcode (the 3 high opcode bytes are 0).
- fixed: BinOther gets bytes [4, H).
- class 1: BinOther gets bytes [4, 12) (includes the count). For each 12-byte element (x,y,z
  i32): BinVerts gets zz(x-px), zz(y-py), zz(z-pz); then px,py,pz = x,y,z.
- class 2: BinOther gets [4, 12); BinNormals gets the count*12 element bytes verbatim.
- class 3: BinOther gets [4, 12); BinUvs gets the count*8 element bytes verbatim.
- classes 4, 5, 6: BinOther gets the whole record except the opcode ([4, H+count*E)).
- classes 7 and 8: BinOther gets [4, 8) (the count); BinNormals gets [8, 24) (16 bytes). For
  each element: its first i32 v goes to BinFaces as zz(v-pf), pf = v; for class 8 the other 8
  element bytes go to BinUvs.
- After opcode 0x00 the rest of the file (any trailing bytes) is appended to BinOther and the
  split ends. A file that does not reach opcode 0 is not splittable ("no EOL").

Join reverses this: read an opcode byte from BinOps, write it as u32, take the class's header
bytes from BinOther (for counted classes 1/2/3/7/8 the count is inside those header bytes; for
classes 4/5/6 the count is at record offset C, i.e. BinOther offset C-4 of the record), then
the element data from the other streams, until opcode 0x00 is written; then append the
remaining bytes of this file's BinOther slice. Output must be exactly `size` bytes.

## 3. Coder 1: Normal / LZMA2 (`Lzma2Backend`)

Blob format: `u8 prop` + raw LZMA2 chunk stream (as in 7-Zip/xz LZMA2 chunks, ending with the
0x00 end control byte). No xz or 7z container, no filters (no BCJ, no delta).

- prop is the standard LZMA2 dictionary byte: must be <= 40 (0x28); 40 means 0xFFFFFFFF, else
  dictSize = (2 | (prop & 1)) << (prop/2 + 11).
- The decoder must produce exactly rawSize bytes, consume all compSize bytes, and the LZMA
  decoder must not report "needs more input". lc/lp/pb travel inside the LZMA2 chunk headers.
- Packer settings (LZMA SDK `Lzma2EncProps`): level 9, dictSize 0x10000000 (256 MiB; reduced
  with a note if memory is short), reduceSize = input size, blockSize 0x10000000, lc/lp/pb left
  at SDK defaults (3/0/2), multithreaded (numTotalThreads >= 1). End marker not forced.
- The same blob format is used for the index, Normal streams, and the side tables inside coder 2
  and coder 3 blobs.

## 4. Coder 2: Best / paq8px (`PaqBackend`)

### 4.1 Blob layout

| offset | size | field | rules |
|---|---|---|---|
| 0x00 (0) | u8 | format = 1 | |
| 0x01 (1) | u8 | paq8px level | 1..4 |
| 0x02 (2) | u32 | nSeg (segments) | 1 .. 0x400000 and <= rawSize |
| 0x06 (6) | u32 | nGroup (independent paq streams) | 1 .. nSeg and <= rawSize/65536 + 16 |
| 0x0A (10) | u32 | tableRaw | 1 .. 0x4000000; >= 2*(nGroup + 2*nSeg); <= 21*nSeg + 15*nGroup |
| 0x0E (14) | u32 | tableComp | <= blobLen - 0x12 |
| 0x12 (18) | tableComp | segment table, LZMA2 blob (coder 1 format) decoding to tableRaw bytes | |
| 0x12+tableComp | rest | group data, groups back to back | total = blobLen - 0x12 - tableComp |

Segment table (decoded), must be consumed exactly:
```
nSeg   x { u8 type; varint info; varint length }       (original order)
nSeg   x varint perm                                     (coded order -> original index)
nGroup x varint groupSegCount                            (1 .. 0x400000)
nGroup x varint groupCompSize                            (1 .. 0xFFFFFF)
```
- Segment rules: type 0..5; length >= 1; types 0 and 1 need info == 0; type 2 and 3 need
  1 <= info <= 0x40000; type 4 needs info a multiple of 3, type 5 a multiple of 4 (3..0x40000,
  4..0x40000); info <= length. info is the image row stride in bytes.
- Sum of lengths == stream rawSize. Segment original offsets are the running sum of lengths in
  original index order.
- perm is a permutation of 0..nSeg-1 (each index exactly once).
- Sum of groupSegCount == nSeg. Sum of groupCompSize == group-data length.
- Group g covers coded positions [sum(count[0..g-1]), +count[g]) and its compressed bytes start
  at the running sum of groupCompSize. Its raw total (sum of its segments' lengths) must be
  <= 0x1000000 (16 MiB).

### 4.2 Decoding one group

Each group is an independent paq8px arithmetic-coded bitstream (fresh model per group; the
program runs one `--paq-worker` child process per group). There is no paq8px archive header
and no block-detection header inside it: block types are given from the segment table.

- Model: paq8px predictor, `Shared::init(level)` with level = blob[1] (mem = 65536 << level,
  history buffer = min(0x80000 << level, 256 MiB) bytes). Options = 0: no text or x86
  pre-training (`-t`/`-e` off, so `english.dic/exp/emb` are never loaded), no LSTM, no adaptive
  learning rate, no RGB-transform skip. SIMD field set to 1 (SSE2); paq8px's integer paths are
  meant to be SIMD-independent, but an independent decoder should confirm.
- Arithmetic coder: the paq8px `Encoder` (32-bit x1/x2 range, decompressor primes x with the
  first 4 bytes; compressor flush writes one byte, x1>>24).
- For each segment in coded order: set the model's block type and block info, then code
  `length` bytes:

| MTM2 segment type | paq8px block type value | meaning (inferred) | blockInfo |
|---|---|---|---|
| 0 | 0 | DEFAULT | 0xFFFFFFFF |
| 1 | 20 (0x14) | TEXT | 0xFFFFFFFF |
| 2 | 5 | IMAGE8 | info (stride) |
| 3 | 6 | IMAGE8GRAY | info |
| 4 | 7 | IMAGE24 | info |
| 5 | 8 | IMAGE32 | info |

  A third block field is set to 0xFFFFFFFF on each switch. Before each segment of type >= 2
  that does not start the group, one 0x00 byte is appended to the model's history ring buffer
  without being coded.
- Output bytes of the group are the concatenation of its segments in coded order; each
  segment's bytes are copied to that segment's original offset in the stream (via perm).

### 4.3 paq8px build identity

The binary contains paq8px code with: `Shared` options bits 2 = train EXE, 4 = train text;
block-type enumeration without FILECONTAINER (DEFAULT=0, JPEG=1, HDR=2, IMAGE1=3, IMAGE4=4,
IMAGE8=5, IMAGE8GRAY=6, IMAGE24=7, IMAGE32=8, EXE=11, TEXT=20, TEXT_EOL=21; 26 is also treated
as text); LSTM model (`LSTM: ByteModelToBitModel::p()`), MRB support (`Unexpected colorBits for
MRB`), `english.emb` word embeddings. No version string is present. Exact release: open
(section 7).

### 4.4 Worker protocol (internal, for reference)

Parent and child talk over pipes; this is not part of the file. Request header 18 bytes:
u32 magic 0x31575150 ("PQW1"), u8 direction (1 compress, 2 decompress), u8 level (1..4),
u32 nSeg, u64 byte count (raw for compress, compressed for decompress, <= 16 MiB raw), then
nSeg x 13-byte {u8 type, u32 info, u64 length}, then payload. The child writes the result.
The PNG worker uses magic 0x31574750 ("PGW1").

## 5. Coder 3: Best / image coder (`ImgBackend`)

### 5.1 Blob layout

| offset | size | field | rules |
|---|---|---|---|
| 0x00 (0) | u8 | format = 1 | |
| 0x01 (1) | u8 | nGroups | 1 .. 64 |
| 0x02 (2) | u32 | nItems | 1 .. 0x400000 and <= rawSize |
| 0x06 (6) | u32 | tableRaw | 1 .. 0x4000000; >= nGroups + 2*nItems; <= 32*nItems + 10*nGroups |
| 0x0A (10) | u32 | tableComp | 1 .. blobLen - 0x1E |
| 0x0E (14) | u64 | residualRaw | <= rawSize |
| 0x16 (22) | u64 | residualComp | zero exactly when residualRaw is zero |
| 0x1E (30) | tableComp | item table, LZMA2 blob | |
| 0x1E+tableComp | residualComp | residual bytes, LZMA2 blob (decodes to residualRaw) | |
| then | rest | image group data, groups back to back | |

Item table (decoded), consumed exactly:
```
nItems x item:
  u8 kind
  kind 0 (raw run):   varint len                (>= 1; two kind-0 items may not be adjacent)
  kind 1 (image):     varint width              (1 .. 0x10000)
                      varint height             (1 .. 0x10000)
                      u8     channels           (1, 3 or 4)
                      varint group              (< nGroups)
                      varint ref                (0 = none, else 1-based index of an earlier item
                                                 that is an image with the same width, height,
                                                 channels and group)
nGroups x varint groupCompSize                  (>= 1; every group must hold at least one image)
```
- Image item size = width*height*channels (<= 0x4000000). Sum of all item sizes == stream
  rawSize; sum of kind-0 lengths == residualRaw; sum of groupCompSize == group-data length.
- Output: items are laid out back to back in table order. Kind-0 items take their bytes, in
  order, from the decoded residual. Image items are decoded by the group's coder; groups are
  independent (one thread each), images of one group in table order; an image with `ref` uses
  the earlier decoded image as extra context.
- Work limit: per group W = sum over its images of (size + 4096); cost = 2*max(0.25*sum(W),
  max(W)) / 819200 seconds; the blob is refused if cost > 3600.

### 5.2 Pixel model

Not settled (section 7). It is a context-mixing coder with paq-style hashing (multiplier
0x9E3779B97F4A7C15 and others), run in-process, not paq8px's own block mode.

## 6. Limits and validation rules

Archive / unpack:
- Version 1 or 2; mode byte 1 or 2.
- indexRawSize 1..256 MiB; listing <= 256 MiB; fileCount <= 1,000,000 (v2 listing); stream
  rawSize <= 2 GiB each, <= 8 GiB total; at most 18 streams, kinds strictly increasing.
- Best unpack-time budget: let R = total raw stream bytes in MiB, budget = 4 * clamp(R, 5, 900)
  seconds. Estimated cost of every coder-2 and coder-3 stream (from their blob headers) is
  summed; if it exceeds the budget the archive is refused ("asks for more Best-mode unpack work
  than MTM2 Pack allows"). Coder 2 cost = 0.5 * (nGroup + sum(length/speed)), speed = 5120 B/s
  for types 0 and 1, 30720 B/s for types 2 and 3, 11264 B/s for types 4 and 5. Coder 3 cost as
  in 5.1. Coder 2 costs are weighted by 1.3 in the progress estimate only.
- A wall-clock stop ("Unpacking took too long") exists at run time; it is not a format rule.
- Memory pool for concurrent stream decoding 0x30000000 bytes; per-file rebuild ceiling
  0x40000000 (PNG formula in 2.5, `record-beyond-child-ceiling`). Best decoding of paq levels
  needs several GiB in total (one worker per group in parallel).
- Every stream SHA-256, every file SHA-256 and the trailer SHA-256 must match; nothing is
  written unless all files rebuild and verify.

Names (unpack check, function 0x140048D90): byte length 1..30000; split on '/'; every component
must be non-empty, not "." or "..", contain no byte < 0x20 and none of `< > : " | ? * \`, not
end in '.' or ' ', and not be a reserved device name (part before the first '.', ASCII
upper-cased, trailing spaces removed, compared with CON, PRN, AUX, NUL, CONIN$, CONOUT$ and
the rest of the table at 0x140138FB0). The same path twice is refused; two paths equal under
Windows case-insensitive comparison are refused ("differ only in case"); a file and a folder
with the same name are refused. Directories are explicit records (type 1).

Pack side (messages): at most 1,000,000 files; stored names 1..32767 bytes; reserved names,
trailing dot or space, or invalid characters refused; inputs that would map to the same name
refused; symbolic-link folders skipped; names must be valid Unicode.

## 7. Open questions

1. Exact paq8px release (needed for bit-exact Best decoding). Look at the predictor
   construction 0x1400BA270, Shared init 0x1400BB7D0/0x1400BBA00, encoder 0x1400AD820 /
   0x1400AD910 (compress byte) / 0x1400AD9C0 (decompress byte), the SSE stage switch near
   0x1400BC9D7, and compare model sets against paq8px tags v19x..v20x. Also confirm that
   blockType 26 is a text type in that release and what the third field set by 0x1400ADA90
   (Shared+0x2074) is.
2. ImgBackend pixel model and group bitstream layout (how images of a group are concatenated in
   one arithmetic-coded stream, use of `ref`). Decode driver 0x14005BC20, thread start
   0x140060CB0, group worker lambdas reached from there; large model functions 0x140063BD0,
   0x1400674B0, 0x140069A40; encoder 0x140059AC0; cost 0x1400654E0.
3. preflate version and diff format version used (search inside 0x140094140 = preflate_decode
   and the re-encoder used by the PNG worker 0x140080390 / joinPngChunk). Confirm the exact
   C++ preflate release so a TS/Rust port reproduces the recipe format.
4. Which PNGs get pixStream 2 versus 7/8/9 (encoder choice in 0x140023570 and its caller); does
   not affect decoding.
5. Whether every stream must be consumed to its end after all records are parsed (a final
   check probably exists in 0x14004AB20; a strict decoder can require it).
6. Full reserved device-name list (table near 0x140138FB0, checker 0x140048240): COM1-9 and
   LPT1-9 presence not confirmed.
7. TGA raw-packet loop: confirm the last-pixel boundary against 0x140024C40 with a real
   RLE TGA.
8. Leaf types 0 and 5 both use Other; what distinguishes them on the pack side (classifier
   0x14003E840) is unknown and irrelevant for decoding.
9. Header byte 0x0B exact rounding (pack side 0x140042D10) and how mode byte 0x0A is set when
   Best falls back to Normal for all streams.
