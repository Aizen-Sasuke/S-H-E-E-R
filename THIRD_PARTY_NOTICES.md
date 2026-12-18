# Third-Party Notices

This project adapts open-source algorithms under permissive licenses for its
offline 3D Look-Up Table (`.cube`) color-grading pipeline.

---

## 1. AndroidX Media3 (`androidx/media`)
- **Upstream repository:** https://github.com/androidx/media
- **License:** Apache License 2.0 (`Copyright 2022 The Android Open Source Project`)
- **Adapted concepts & files:**
  - `SingleColorLut` 3D RGB cube model (`CubeLut.fromCube3D` `[r][g][b]` indexing
    and dimension validation) in `app/src/main/java/com/example/imaging/CubeLut.kt`.

## 2. Android GPUImage (`cats-oss/android-gpuimage`)
- **Upstream repository:** https://github.com/cats-oss/android-gpuimage
- **License:** Apache License 2.0 (`Copyright (C) 2018 CyberAgent, Inc.`)
- **Adapted concepts & files:**
  - `GPUImageLookupFilter` 2D-tiled 3D-LUT atlas packing, half-texel center
    inset (`0.5 / texSize`), and dual-slice Z interpolation (`mix`) generalized
    to arbitrary cube sizes (`2..65`) in
    `app/src/main/java/com/example/imaging/CubeLut.kt` and
    `app/src/main/java/com/example/imaging/SheerGlPreviewProcessor.kt`.

## 3. ImageToolbox (`T8RIN/ImageToolbox`) & IRIDAS `.cube` Specification
- **Upstream repository:** https://github.com/T8RIN/ImageToolbox
- **License:** Apache License 2.0
- **Adapted concepts & files:**
  - Standard `.cube` header parsing conventions (`TITLE`, `LUT_3D_SIZE`,
    `DOMAIN_MIN`, `DOMAIN_MAX`, `#` comments, R-fastest RGB triplet ordering)
    reimplemented as a zero-boxing streaming parser in
    `app/src/main/java/com/example/imaging/CubeLut.kt`.

---

All three components above are licensed under the Apache License, Version 2.0:
http://www.apache.org/licenses/LICENSE-2.0
