# Render data, version 1

`RenderDataDumper` (`gradlew dumpRenderData`) exports what a 3D viewer needs
to draw a game scene: models, classic animation frames, the definitions that
refer to them, and the ground and objects of chosen regions. RuneLite's cache
library decodes everything; the files hold its decoded values, so a reader
needs no cache code. JSON files leave out fields the definition doesn't
set (null arrays such as recolours).

Not exported: skeletal ("maya") animations, which the library doesn't decode,
and texture images (only each texture's average colour).

## Files

| File | Holds |
|---|---|
| `models.bin` | Every model's geometry |
| `frames.bin` | Every frame a classic sequence names, and the skeletons they move |
| `sequences.json` | Every sequence: its frames, their lengths, and how it loops and blends |
| `spotanims.json` | Every spot animation (graphic): model, animation, scale, recolours |
| `kits.json` | Every body kit: body part, models, recolours |
| `textures.json` | Every texture's average colour |
| `npcs.json` | How every NPC looks: models, recolours, retextures, scale, size, stand, walk and run animations, lighting |
| `items.json` | How every item with a worn model looks on a player: male and female models and offsets, recolours, retextures, and `wearPos1` to `wearPos3`, the appearance slots it fills and hides |
| `terrain/<region id>.bin` | One per exported region: ground and placed objects |
| `objects.json` | The definitions of every object placed in the exported regions, and of the objects the game server spawns there (the Inferno's pillars), as RuneLite's `ObjectDefinition` serialises |
| `manifest.json` | Decoder, cache path, index revisions, counts, the regions and any that couldn't be decoded |

## Binary layout

All integers are **little-endian**. `u8`/`i16`/`i32` are unsigned 8-bit,
signed 16-bit and signed 32-bit. Arrays are written field by field: all
values of one field, then the next.

### `models.bin`

```
"GSMD" i32 version i32 count
count x { i32 modelId  i32 byteLength  byteLength bytes of model }
```

A model whose length is 0 couldn't be decoded. A model:

```
i32 vertexCount  i32 faceCount  u8 flags  u8 priority  i16 0
vertexX[vertexCount] vertexY[...] vertexZ[...]  i16 each, i32 each with flag 64
u8  vertexLabel[vertexCount]         flag 1: the animation label of each vertex
i16 faceA[faceCount] faceB[...] faceC[...]   vertex indices, unsigned
i16 faceColour[faceCount]            the client's 16-bit HSL
u8  faceRenderType[faceCount]        flag 2
u8  facePriority[faceCount]          flag 4
u8  faceAlpha[faceCount]             flag 8: 0 opaque, 255 invisible
i16 faceTexture[faceCount]           flag 16: texture id, -1 none
u8  faceAlphaLabel[faceCount]        flag 32: the label alpha transforms move
```

Coordinates are the client's model units, 128 to a tile, with y pointing
down. A vertex belongs to one label; the export inverts the loader's
per-label vertex lists into that.

### `frames.bin`

```
"GSFR" i32 version
i32 skeletonCount
skeletonCount x { i32 id  u8 groupCount
                  groupCount x { u8 type  u8 labelCount  u8 label[labelCount] } }
i32 frameCount
frameCount x { i32 frameId  i32 skeletonId  u8 showing  u8 transformCount
               transformCount x { u8 group  i16 x  i16 y  i16 z } }
```

`frameId` is the id sequences use: the frame archive in the high 16 bits,
the file in the low 16. A group's type is the transform it applies to its
labels: 0 sets the origin, 1 translates, 2 rotates, 3 scales, 5 changes face
alpha. 64 frames of the export cache fail to decode and are left out.

### `terrain/<region id>.bin`

```
"GSTR" i32 version i32 regionId
4 planes x {
  i32 height[65][65]            corner heights, [x][y]; the far edge is the next region's
  64 x 64 tiles, [x][y], each:
    i16 underlayHsl              blended as the client blends underlays; 0xFFFF none
    i16 overlayHsl               0xFFFF none, hidden or textured
    i16 overlayTexture           -1 none
    u8  overlayShape  u8 overlayRotation  u8 settings
}
i32 locationCount
locationCount x { i32 objectId  u8 type  u8 orientation  u8 plane  u8 x  u8 y }
```

Heights are the client's: negative going up, 128 to a tile, from the cache
or, where the cache has none, the client's height noise (RuneLite's
`Region.getTileHeight`). Where a neighbouring region is missing, the far edge
repeats the last row.

An underlay's colour blends the underlays from 4 tiles before to 5 after the
tile on each axis, across region edges, weighting hue by each underlay's hue
multiplier, as the client's sliding window does. Colours are packed as the
client packs them (`(hue / 4) << 10 | (saturation / 32) << 7 | lightness / 2`,
saturation halved above certain lightnesses).

Locations are relative to the region's south-west corner. `type` is the
object's shape (0 to 22: walls, wall decorations, scenery, roofs, ground
decoration) and `orientation` its quarter turns.
