# Third-Party Notices

This project adapts open-source algorithms under the **Apache License, Version 2.0**
for its 3D Look-Up Table (`.cube`) color-grading engine.

---

## 1. AndroidX Media3 (`androidx/media`)
- **Upstream repository:** https://github.com/androidx/media
- **Verified source file:** `libraries/effect/src/main/java/androidx/media3/effect/SingleColorLut.java`
- **Copyright notice:** `Copyright 2022 The Android Open Source Project`
- **License:** Apache License, Version 2.0
- **Adapted scope & modifications:**
  - Adapted the 3D RGB cube model (`CubeLut.fromCube3D` `[r][g][b]` ARGB integer array indexing and dimension validation) in `app/src/main/java/com/example/imaging/CubeLut.kt` for OpenGL ES 2.0 / CPU parity without depending on `androidx.media3:media3-effect`.

## 2. Android GPUImage (`cats-oss/android-gpuimage`)
- **Upstream repository:** https://github.com/cats-oss/android-gpuimage (and `wasabeef/android-gpuimage`)
- **Verified source file:** `library/src/main/java/jp/co/cyberagent/android/gpuimage/filter/GPUImageLookupFilter.java`
- **Copyright notice:** `Copyright (C) 2018 CyberAgent, Inc.`
- **License:** Apache License, Version 2.0
- **Adapted scope & modifications:**
  - Adapted the 2D-tiled 3D-LUT atlas packing, half-texel inset clamp, and dual-slice blue-axis interpolation (`mix`) in `app/src/main/java/com/example/imaging/CubeLut.kt` and `app/src/main/java/com/example/imaging/SheerGlPreviewProcessor.kt`.
  - Generalized the fixed `8×8` (`512×512`, `64³`) layout to support arbitrary validated cube dimensions `2..65` using normalized `[0, 1]` UV tile parameters.

## 3. Research Note: IRIDAS `.cube` Parser & `T8RIN/ImageToolbox`
- `CubeLutParser` in `app/src/main/java/com/example/imaging/CubeLut.kt` is an original zero-boxing Kotlin parser implemented directly against the public IRIDAS / Adobe Cube LUT Specification 1.0 (`TITLE`, `LUT_3D_SIZE`, `DOMAIN_MIN`, `DOMAIN_MAX`).
- `T8RIN/ImageToolbox` (https://github.com/T8RIN/ImageToolbox, Apache License 2.0, Copyright Malik Mukhametzyanov / T8RIN) was reviewed during Phase 2.2 open-source research; **no source code or algorithms from `ImageToolbox` are adapted or redistributed in this repository**.

## 4. Phase 6A Virtual Camera Collection, Dependencies & Assets
- **Open-source libraries bundled via Gradle:**
  - AndroidX CameraX (`camera-core`, `camera-camera2`, `camera-lifecycle`, `camera-view`), Jetpack Compose & Material 3, AndroidX Navigation Compose, AndroidX DataStore Preferences, AndroidX Lifecycle & Core KTX — Apache License 2.0 (The Android Open Source Project).
  - Coil Compose (`io.coil-kt:coil-compose`) — Apache License 2.0 (Coil Contributors).
  - Kotlinx Coroutines (`kotlinx-coroutines-core`, `kotlinx-coroutines-android`) — Apache License 2.0 (JetBrains s.r.o.).
  - Robolectric (`org.robolectric:robolectric`, test-only) — MIT License.
- **UI & Camera Reference Note:**
  - `google/jetpack-camera-app` (https://github.com/google/jetpack-camera-app, Apache License 2.0) was consulted conceptually for Compose camera-mode selector ergonomics; **no source code, layouts, or assets were copied or imported**.
  - No proprietary assets, LUTs, logos, brand names, or source code from commercial camera apps are included in SHEER.
- **Open-Source 3D/Asset Research Note:**
  - Reviewed **Poly Haven** (https://polyhaven.com, CC0 1.0), **Sketchfab CC0 filter** (CC0 1.0), and **3dicons** (https://3dicons.co, CC0 1.0) during asset research. No external 3D models or downloads were imported into this build; all 13 camera renders are original unbranded studio images authored specifically for SHEER.
- **Original Bundled Camera & Sample Drawables:**
  - `app/src/main/res/drawable/img_cam_{nokia,june,mabel,frankie,mono,pico_04,pocket_c,street_28,quick_400,amber_30,moody_x,square_600,toy_120}.jpg` (13 total) are original, unbranded studio camera-body renders created specifically for SHEER (zero trademarks, logos, or manufacturer affiliation claims).
  - `app/src/main/res/drawable/img_sample_original.jpg` is an original ungraded daylight reference image.
  - `app/src/main/assets/luts/*.cube` (12 total: `nokia`, `june`, `mabel`, `frankie`, `pico_04`, `pocket_c`, `street_28`, `quick_400`, `amber_30`, `moody_x`, `square_600`, `toy_120`) are original 33³ IRIDAS `.cube` LUTs authored specifically for SHEER.
  - `app/src/main/res/drawable/img_sample_{nokia,june,mabel,frankie,mono,pico_04,pocket_c,street_28,quick_400,amber_30,moody_x,square_600,toy_120}.jpg` are deterministically generated from `img_sample_original.jpg` using SHEER's own `.cube` LUT files and `SheerToneMath` equations (including the unified `computePixelGrid` model for `pico_04`).
- **Bundled Typeface:** Manrope (SIL Open Font License 1.1).

---

## Apache License, Version 2.0

```text
                                 Apache License
                           Version 2.0, January 2004
                        http://www.apache.org/licenses/

   TERMS AND CONDITIONS FOR USE, REPRODUCTION, AND DISTRIBUTION

   1. Definitions.

      "License" shall mean the terms and conditions for use, reproduction,
      and distribution as defined by Sections 1 through 9 of this document.

      "Licensor" shall mean the copyright owner or entity authorized by
      the copyright owner that is granting the License.

      "Legal Entity" shall mean the union of the acting entity and all
      other entities that control, are controlled by, or are under common
      control with that entity. For the purposes of this definition,
      "control" means (i) the power, direct or indirect, to cause the
      direction or management of such entity, whether by contract or
      otherwise, or (ii) ownership of fifty percent (50%) or more of the
      outstanding shares, or (iii) beneficial ownership of such entity.

      "You" (or "Your") shall mean an individual or Legal Entity
      exercising permissions granted by this License.

      "Source" form shall mean the preferred form for making modifications,
      including but not limited to software source code, documentation
      source, and configuration files.

      "Object" form shall mean any form resulting from mechanical
      transformation or translation of a Source form, including but
      not limited to compiled object code, generated documentation,
      and conversions to other media types.

      "Work" shall mean the work of authorship, whether in Source or
      Object form, made available under the License, as indicated by a
      copyright notice that is included in or attached to the work
      (an example is provided in the Appendix below).

      "Derivative Works" shall mean any work, whether in Source or Object
      form, that is based on (or derived from) the Work and for which the
      editorial revisions, annotations, elaborations, or other modifications
      represent, as a whole, an original work of authorship. For the purposes
      of this License, Derivative Works shall not include works that remain
      separable from, or merely link (or bind by name) to the interfaces of,
      the Work and Derivative Works thereof.

      "Contribution" shall mean any work of authorship, including
      the original version of the Work and any modifications or additions
      to that Work or Derivative Works thereof, that is intentionally
      submitted to Licensor for inclusion in the Work by the copyright owner
      or by an individual or Legal Entity authorized to submit on behalf of
      the copyright owner. For the purposes of this definition, "submitted"
      means any form of electronic, verbal, or written communication sent
      to the Licensor or its representatives, including but not limited to
      communication on electronic mailing lists, source code control systems,
      and issue tracking systems that are managed by, or on behalf of, the
      Licensor for the purpose of discussing and improving the Work, but
      excluding communication that is conspicuously marked or otherwise
      designated in writing by the copyright owner as "Not a Contribution."

      "Contributor" shall mean Licensor and any individual or Legal Entity
      on behalf of whom a Contribution has been received by Licensor and
      subsequently incorporated within the Work.

   2. Grant of Copyright License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      copyright license to reproduce, prepare Derivative Works of,
      publicly display, publicly perform, sublicense, and distribute the
      Work and such Derivative Works in Source or Object form.

   3. Grant of Patent License. Subject to the terms and conditions of
      this License, each Contributor hereby grants to You a perpetual,
      worldwide, non-exclusive, no-charge, royalty-free, irrevocable
      (except as stated in this section) patent license to make, have made,
      use, offer to sell, sell, import, and otherwise transfer the Work,
      where such license applies only to those patent claims licensable
      by such Contributor that are necessarily infringed by their
      Contribution(s) alone or by combination of their Contribution(s)
      with the Work to which such Contribution(s) was submitted. If You
      institute patent litigation against any entity (including a
      cross-claim or counterclaim in a lawsuit) alleging that the Work
      or a Contribution incorporated within the Work constitutes
      direct or contributory patent infringement, then any patent licenses
      granted to You under this License for that Work shall terminate
      as of the date such litigation is filed.

   4. Redistribution. You may reproduce and distribute copies of the
      Work or Derivative Works thereof in any medium, with or without
      modifications, and in Source or Object form, provided that You
      meet the following conditions:

      (a) You must give any other recipients of the Work or
          Derivative Works a copy of this License; and

      (b) You must cause any modified files to carry prominent notices
          stating that You changed the files; and

      (c) You must retain, in the Source form of any Derivative Works
          that You distribute, all copyright, patent, trademark, and
          attribution notices from the Source form of the Work,
          excluding those notices that do not pertain to any part of
          the Derivative Works; and

      (d) If the Work includes a "NOTICE" text file as part of its
          distribution, then any Derivative Works that You distribute must
          include a readable copy of the attribution notices contained
          within such NOTICE file, excluding those notices that do not
          pertain to any part of the Derivative Works, in at least one
          of the following places: within a NOTICE text file distributed
          as part of the Derivative Works; within the Source form or
          documentation, if provided along with the Derivative Works; or,
          within a display generated by the Derivative Works, if and
          wherever such third-party notices normally appear. The contents
          of the NOTICE file are for informational purposes only and
          do not modify the License. You may add Your own attribution
          notices within Derivative Works that You distribute, alongside
          or as an addendum to the NOTICE text file from the Work,
          provided that such additional attribution notices cannot be
          construed as modifying the License.

      You may add Your own copyright notice to Your modifications and
      may provide additional or different license terms and conditions
      for use, reproduction, or distribution of Your modifications, or
      for any such Derivative Works as a whole, provided Your use,
      reproduction, and distribution of the Work otherwise complies with
      the conditions stated in this License.

   5. Submission of Contributions. Unless You explicitly state otherwise,
      any Contribution intentionally submitted for inclusion in the Work
      by You to the Licensor shall be under the terms and conditions of
      this License, without any additional terms or conditions.
      Notwithstanding the above, nothing herein shall supersede or modify
      the terms of any separate license agreement you may have executed
      with Licensor regarding such Contributions.

   6. Trademarks. This License does not grant permission to use the trade
      names, trademarks, service marks, or product names of the Licensor,
      except as required for reasonable and customary use in describing the
      origin of the Work and reproducing the copyright notice in Section 4(d).

   7. Disclaimer of Warranty. Unless required by applicable law or
      agreed to in writing, software distributed under the License is
      distributed on an "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF
      ANY KIND, either express or implied, including, without limitation,
      any warranties or conditions of title, non-infringement,
      merchantability, or fitness for a particular purpose. You are
      solely responsible for determining the appropriateness of using or
      redistributing the Work and assume any risks associated with Your
      use of this License.

   8. Limitation of Liability. In no event and under no legal theory,
      whether in tort (including negligence), contract, or otherwise,
      unless required by applicable law (such as deliberate intent or
      grossly negligent acts) or agreed to in writing, shall any
      Contributor or Legal Entity be liable to You for damages, including
      any direct, indirect, special, incidental, or consequential
      damages of any character arising as a result of this License or
      out of the use or inability to use the Work (including but not limited
      to damages for loss of goodwill, work stoppage, computer failure or
      malfunction, or any and all other commercial damages or losses),
      even if such Contributor or Legal Entity has been advised of the
      possibility of such damages.

   9. Accepting Warranty or Additional Liability. While redistributing
      the Work or Derivative Works thereof, You may choose to offer,
      and charge a fee for, acceptance of support, warranty, indemnity,
      or other liability obligations and/or rights consistent with this
      License. However, in accepting such obligations, You may act only
      on Your own behalf and on Your own responsibility, and not on behalf
      of any other Contributor, and only if You agree to indemnify,
      defend, and hold each Contributor harmless for any liability
      incurred by, or claims asserted against, such Contributor by reason
      of your accepting any such warranty or additional liability.

   END OF TERMS AND CONDITIONS
```
