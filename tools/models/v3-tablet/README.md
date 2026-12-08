# Tablet generic-v3 production

The base remains the licensed CutiePi enclosure assembly, with a genuine removable
carrier board based on its published V2.3 fabrication data. This is a generic
repair illustration, not an exact reconstruction of an Apple or other tablet.

## Source manifest

- Penk Chen, CutiePi enclosure design, fixed commit `33b5b9ca5defda585becf66d2e1f2cc026b413a5`,
  [CC BY-SA 4.0](https://github.com/cutiepi-io/cutiepi-enclosure#copyright--license).
  Reuse the actual verified v2 Blender source and STEP (SHA-256
  `117a1c5b6d9616bb8cce23813b073089427721045c28499db7ff20f85060d787`).
- Zhang "Iron Pillar" Hogan / Raspberry Pi (Trading) Ltd.,
  [CutiePi board V2.3 source, pinned](https://github.com/cutiepi-io/cutiepi-board/tree/1c5492733812fe1ae23d3b046f65bc3c73a0dd2f),
  modified BSD license for hardware design; documentation CC BY-SA 4.0. The original
  archive obtained this round contains Gerber RS274X, Allegro `.brd`, SMT placement
  file, BOM and the original license. Original archive SHA-256
  `c418ab33a85c743df597bf6ce8fd80c1d05fcf36f9b3c92595bbc337b70d4654`.
  The generated GLB root extras retain the full original BSD notice/disclaimer.
- KiCad 9.0.0 model library, [library license and exception](https://www.kicad.org/libraries/license/).
  Shared converter emits realistic package meshes and original package material colors.
- No commercial TurboSquid asset was purchased or incorporated. No photographs
  are mapped onto the model. The two board base-color images are generated from
  actual copper, solder-mask openings, and silkscreen fabrication commands.

## Reproduction

Run from project root after preparing the v2 source per `resource/models/README.md`,
Python 3.12 + Pillow and OCP, Blender 4.5 LTS, the shared component library from
`tools/models/v3-components`, and the existing glTF Transform CLI:

```powershell
$work = '_logs/model-v3/tablet'
python tools/models/v3-tablet/prepare_board.py --out $work
python tools/models/extract-engineering.py _logs/asset-upgrade/tablet-CutiePi.step 117a1c5b6d9616bb8cce23813b073089427721045c28499db7ff20f85060d787 --recipe tools/models/v3-tablet/extra-cad.json --output "$work/extra-cad.json"
blender -b _logs/asset-upgrade/tablet-generic-v2.blend --threads 2 --python-exit-code 7 --python tools/models/v3-tablet/build.py -- --work $work --render
$cli = '_logs/product-stage1/gltf-tools/node_modules/@gltf-transform/cli/bin/cli.js'
node $cli simplify "$work/tablet-uncompressed.glb" "$work/tablet-reduced.glb" --ratio 0.67 --error 0.0008
node $cli quantize "$work/tablet-reduced.glb" "$work/tablet-quantized.glb" --quantize-position 16 --quantize-normal 12
node $cli meshopt "$work/tablet-quantized.glb" "$work/tablet-generic-v3.glb" --level high
node tools/models/verify-models.mjs _logs/product-stage1/gltf-tools "$work/tablet-generic-v3.glb"
```

`prepare_board.py` checks the source archive revision and parses 296 SMT
coordinates. It registers CAD X/Z by matching three actual port centers to within
0.2 mm. The top and bottom carrier artwork is baked at 20 px/mm onto the real
CAD board. Of 296 entries, 202 use the shared KiCad meshes, 45 use original
package-sized geometry for unavailable library footprints, 10 already exist in
the mechanical CAD, and 39 are actual CAM test-point openings. Additional CM4
passives, camera optical detail, speaker profile, battery wrap and cable routing
are original generic repair details, not a verified circuit design. CAD fasteners,
thermal spreader, USB/HDMI/card contacts and socket geometry retain the source
mechanical positions. The thermal spreader is removed with the rear-cover group
for clearer inspection. The selected 8 parent IDs are unchanged; retain metre
units and glTF Y-up. Full precision editable `.blend`, uncompressed/reduced files,
and actual renders remain in the ignored local working directory.
