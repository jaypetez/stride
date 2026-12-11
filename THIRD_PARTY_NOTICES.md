# Third-party notices

Stride is licensed under the Apache License 2.0 (see [`LICENSE`](LICENSE) and [`NOTICE`](NOTICE)). It bundles the third-party assets below, each under its own permissive licence. Every vendored file is listed with its pinned upstream version and SHA-256 in [`assets/brand/manifest.json`](assets/brand/manifest.json); `scripts/brand-tokens.test.ts` keeps this file, the manifest and the files on disk in step.

npm and Gradle dependencies are not listed here; their licences ship with the packages themselves (the Android app shows them on its Licences screen).

The route maps (web RACE-006, Android MAP-011) bundle no map data: they load vector tiles at runtime from [OpenFreeMap](https://openfreemap.org/)'s keyless public styles, built from OpenStreetMap data under the [Open Database License](https://www.openstreetmap.org/copyright), and always show the "© OpenStreetMap contributors" credit over the map. The Android map is drawn with MapLibre Compose (BSD-3-Clause) on MapLibre Native's FFI build (BSD-2-Clause), with Spatial K (MIT), JavaCPP (Apache-2.0) and Compose HTML converter (Apache-2.0) as runtime dependencies; MapLibre Native ships native libraries for arm64-v8a, armeabi-v7a, x86 and x86_64. All of these are listed on the app's Licences screen.

The Android app ships copies derived from these assets by `scripts/brand-android.mjs`: the Inter and Barlow Condensed TTFs unmodified in `android/core/designsystem/src/main/res/font/`, Phosphor icons converted to vector drawables (`res/drawable/ph_*.xml`) and Fluent Emoji rendered to PNG (`res/drawable-nodpi/art_*.png`). The app's Licences screen credits all four.

The iOS app ships copies derived from these assets by `scripts/brand-ios.mjs`: the Inter and Barlow Condensed TTFs unmodified in `ios/Stride/Resources/Fonts/`, and Phosphor icons reduced to single-path template SVGs in `ios/Stride/Assets.xcassets/Icons/ph-*.imageset/`.

| Asset | Version | Licence | Files |
|---|---|---|---|
| [Inter](#inter) | 4.1 | OFL-1.1 | 7 |
| [Barlow Condensed](#barlow-condensed) | 1.422 | OFL-1.1 | 5 |
| [Phosphor Icons (core)](#phosphor-icons) | 2.0.8 | MIT | 36 |
| [Microsoft Fluent Emoji](#fluent-emoji) | `1ffb34c752ec` | MIT | 9 |

## Inter

<a id="inter"></a>

- **Name:** Inter
- **Version:** 4.1
- **Upstream ref:** v4.1 (e3a3d4c57d5ecc01453a575621882a384c1995a3)
- **Homepage:** https://github.com/rsms/inter
- **Source:** https://github.com/rsms/inter/releases/download/v4.1/Inter-4.1.zip
- **Licence:** OFL-1.1
- **Vendored under:** `assets/brand/fonts/inter/`
- **Files:**
  - `assets/brand/fonts/inter/Inter-Bold.ttf`
  - `assets/brand/fonts/inter/Inter-Bold.woff2`
  - `assets/brand/fonts/inter/Inter-Regular.ttf`
  - `assets/brand/fonts/inter/Inter-Regular.woff2`
  - `assets/brand/fonts/inter/Inter-SemiBold.ttf`
  - `assets/brand/fonts/inter/Inter-SemiBold.woff2`
  - `assets/brand/fonts/inter/OFL.txt`

### Licence text

```text
Copyright (c) 2016 The Inter Project Authors (https://github.com/rsms/inter)

This Font Software is licensed under the SIL Open Font License, Version 1.1.
This license is copied below, and is also available with a FAQ at:
http://scripts.sil.org/OFL

-----------------------------------------------------------
SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007
-----------------------------------------------------------

PREAMBLE
The goals of the Open Font License (OFL) are to stimulate worldwide
development of collaborative font projects, to support the font creation
efforts of academic and linguistic communities, and to provide a free and
open framework in which fonts may be shared and improved in partnership
with others.

The OFL allows the licensed fonts to be used, studied, modified and
redistributed freely as long as they are not sold by themselves. The
fonts, including any derivative works, can be bundled, embedded,
redistributed and/or sold with any software provided that any reserved
names are not used by derivative works. The fonts and derivatives,
however, cannot be released under any other type of license. The
requirement for fonts to remain under this license does not apply
to any document created using the fonts or their derivatives.

DEFINITIONS
"Font Software" refers to the set of files released by the Copyright
Holder(s) under this license and clearly marked as such. This may
include source files, build scripts and documentation.

"Reserved Font Name" refers to any names specified as such after the
copyright statement(s).

"Original Version" refers to the collection of Font Software components as
distributed by the Copyright Holder(s).

"Modified Version" refers to any derivative made by adding to, deleting,
or substituting -- in part or in whole -- any of the components of the
Original Version, by changing formats or by porting the Font Software to a
new environment.

"Author" refers to any designer, engineer, programmer, technical
writer or other person who contributed to the Font Software.

PERMISSION AND CONDITIONS
Permission is hereby granted, free of charge, to any person obtaining
a copy of the Font Software, to use, study, copy, merge, embed, modify,
redistribute, and sell modified and unmodified copies of the Font
Software, subject to the following conditions:

1) Neither the Font Software nor any of its individual components,
in Original or Modified Versions, may be sold by itself.

2) Original or Modified Versions of the Font Software may be bundled,
redistributed and/or sold with any software, provided that each copy
contains the above copyright notice and this license. These can be
included either as stand-alone text files, human-readable headers or
in the appropriate machine-readable metadata fields within text or
binary files as long as those fields can be easily viewed by the user.

3) No Modified Version of the Font Software may use the Reserved Font
Name(s) unless explicit written permission is granted by the corresponding
Copyright Holder. This restriction only applies to the primary font name as
presented to the users.

4) The name(s) of the Copyright Holder(s) or the Author(s) of the Font
Software shall not be used to promote, endorse or advertise any
Modified Version, except to acknowledge the contribution(s) of the
Copyright Holder(s) and the Author(s) or with their explicit written
permission.

5) The Font Software, modified or unmodified, in part or in whole,
must be distributed entirely under this license, and must not be
distributed under any other license. The requirement for fonts to
remain under this license does not apply to any document created
using the Font Software.

TERMINATION
This license becomes null and void if any of the above conditions are
not met.

DISCLAIMER
THE FONT SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO ANY WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT
OF COPYRIGHT, PATENT, TRADEMARK, OR OTHER RIGHT. IN NO EVENT SHALL THE
COPYRIGHT HOLDER BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
INCLUDING ANY GENERAL, SPECIAL, INDIRECT, INCIDENTAL, OR CONSEQUENTIAL
DAMAGES, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
FROM, OUT OF THE USE OR INABILITY TO USE THE FONT SOFTWARE OR FROM
OTHER DEALINGS IN THE FONT SOFTWARE.
```

## Barlow Condensed

<a id="barlow-condensed"></a>

- **Name:** Barlow Condensed
- **Version:** 1.422
- **Upstream ref:** 1.422 (697600fcece1685b0ba409eb82868546def9a84e)
- **Homepage:** https://github.com/jpt/barlow
- **Source:** https://github.com/jpt/barlow/archive/refs/tags/1.422.tar.gz
- **Licence:** OFL-1.1
- **Vendored under:** `assets/brand/fonts/barlow-condensed/`
- **Files:**
  - `assets/brand/fonts/barlow-condensed/BarlowCondensed-Bold.ttf`
  - `assets/brand/fonts/barlow-condensed/BarlowCondensed-Bold.woff2`
  - `assets/brand/fonts/barlow-condensed/BarlowCondensed-SemiBold.ttf`
  - `assets/brand/fonts/barlow-condensed/BarlowCondensed-SemiBold.woff2`
  - `assets/brand/fonts/barlow-condensed/OFL.txt`

### Licence text

```text
Copyright 2017 The Barlow Project Authors (https://github.com/jpt/barlow)

This Font Software is licensed under the SIL Open Font License, Version 1.1.
This license is copied below, and is also available with a FAQ at:
http://scripts.sil.org/OFL


-----------------------------------------------------------
SIL OPEN FONT LICENSE Version 1.1 - 26 February 2007
-----------------------------------------------------------

PREAMBLE
The goals of the Open Font License (OFL) are to stimulate worldwide
development of collaborative font projects, to support the font creation
efforts of academic and linguistic communities, and to provide a free and
open framework in which fonts may be shared and improved in partnership
with others.

The OFL allows the licensed fonts to be used, studied, modified and
redistributed freely as long as they are not sold by themselves. The
fonts, including any derivative works, can be bundled, embedded, 
redistributed and/or sold with any software provided that any reserved
names are not used by derivative works. The fonts and derivatives,
however, cannot be released under any other type of license. The
requirement for fonts to remain under this license does not apply
to any document created using the fonts or their derivatives.

DEFINITIONS
"Font Software" refers to the set of files released by the Copyright
Holder(s) under this license and clearly marked as such. This may
include source files, build scripts and documentation.

"Reserved Font Name" refers to any names specified as such after the
copyright statement(s).

"Original Version" refers to the collection of Font Software components as
distributed by the Copyright Holder(s).

"Modified Version" refers to any derivative made by adding to, deleting,
or substituting -- in part or in whole -- any of the components of the
Original Version, by changing formats or by porting the Font Software to a
new environment.

"Author" refers to any designer, engineer, programmer, technical
writer or other person who contributed to the Font Software.

PERMISSION & CONDITIONS
Permission is hereby granted, free of charge, to any person obtaining
a copy of the Font Software, to use, study, copy, merge, embed, modify,
redistribute, and sell modified and unmodified copies of the Font
Software, subject to the following conditions:

1) Neither the Font Software nor any of its individual components,
in Original or Modified Versions, may be sold by itself.

2) Original or Modified Versions of the Font Software may be bundled,
redistributed and/or sold with any software, provided that each copy
contains the above copyright notice and this license. These can be
included either as stand-alone text files, human-readable headers or
in the appropriate machine-readable metadata fields within text or
binary files as long as those fields can be easily viewed by the user.

3) No Modified Version of the Font Software may use the Reserved Font
Name(s) unless explicit written permission is granted by the corresponding
Copyright Holder. This restriction only applies to the primary font name as
presented to the users.

4) The name(s) of the Copyright Holder(s) or the Author(s) of the Font
Software shall not be used to promote, endorse or advertise any
Modified Version, except to acknowledge the contribution(s) of the
Copyright Holder(s) and the Author(s) or with their explicit written
permission.

5) The Font Software, modified or unmodified, in part or in whole,
must be distributed entirely under this license, and must not be
distributed under any other license. The requirement for fonts to
remain under this license does not apply to any document created
using the Font Software.

TERMINATION
This license becomes null and void if any of the above conditions are
not met.

DISCLAIMER
THE FONT SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND,
EXPRESS OR IMPLIED, INCLUDING BUT NOT LIMITED TO ANY WARRANTIES OF
MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT
OF COPYRIGHT, PATENT, TRADEMARK, OR OTHER RIGHT. IN NO EVENT SHALL THE
COPYRIGHT HOLDER BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER LIABILITY,
INCLUDING ANY GENERAL, SPECIAL, INDIRECT, INCIDENTAL, OR CONSEQUENTIAL
DAMAGES, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING
FROM, OUT OF THE USE OR INABILITY TO USE THE FONT SOFTWARE OR FROM
OTHER DEALINGS IN THE FONT SOFTWARE.
```

## Phosphor Icons (core)

<a id="phosphor-icons"></a>

- **Name:** Phosphor Icons (core)
- **Version:** 2.0.8
- **Upstream ref:** v2.0.8 (d42782b2abe747d904b971ccab48b182a1455f86)
- **Homepage:** https://phosphoricons.com
- **Source:** https://github.com/phosphor-icons/core/archive/refs/tags/v2.0.8.tar.gz
- **Licence:** MIT
- **Vendored under:** `assets/brand/icons/phosphor/`
- **Files:**
  - `assets/brand/icons/phosphor/LICENSE`
  - `assets/brand/icons/phosphor/bed.svg`
  - `assets/brand/icons/phosphor/calendar-fill.svg`
  - `assets/brand/icons/phosphor/calendar.svg`
  - `assets/brand/icons/phosphor/chart-line-up.svg`
  - `assets/brand/icons/phosphor/fire.svg`
  - `assets/brand/icons/phosphor/flag-checkered.svg`
  - `assets/brand/icons/phosphor/flag-pennant.svg`
  - `assets/brand/icons/phosphor/gauge.svg`
  - `assets/brand/icons/phosphor/heartbeat-fill.svg`
  - `assets/brand/icons/phosphor/heartbeat.svg`
  - `assets/brand/icons/phosphor/hourglass-medium.svg`
  - `assets/brand/icons/phosphor/lightning.svg`
  - `assets/brand/icons/phosphor/medal.svg`
  - `assets/brand/icons/phosphor/moon.svg`
  - `assets/brand/icons/phosphor/mountains.svg`
  - `assets/brand/icons/phosphor/path.svg`
  - `assets/brand/icons/phosphor/person-simple-run-fill.svg`
  - `assets/brand/icons/phosphor/person-simple-run.svg`
  - `assets/brand/icons/phosphor/pulse.svg`
  - `assets/brand/icons/phosphor/repeat.svg`
  - `assets/brand/icons/phosphor/road-horizon.svg`
  - `assets/brand/icons/phosphor/ruler.svg`
  - `assets/brand/icons/phosphor/sneaker-move.svg`
  - `assets/brand/icons/phosphor/sneaker.svg`
  - `assets/brand/icons/phosphor/steps.svg`
  - `assets/brand/icons/phosphor/sun-fill.svg`
  - `assets/brand/icons/phosphor/sun.svg`
  - `assets/brand/icons/phosphor/target.svg`
  - `assets/brand/icons/phosphor/thermometer.svg`
  - `assets/brand/icons/phosphor/timer.svg`
  - `assets/brand/icons/phosphor/trophy.svg`
  - `assets/brand/icons/phosphor/user-fill.svg`
  - `assets/brand/icons/phosphor/user.svg`
  - `assets/brand/icons/phosphor/watch.svg`
  - `assets/brand/icons/phosphor/wave-sine.svg`

### Licence text

```text
MIT License

Copyright (c) 2023 Phosphor Icons

Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Microsoft Fluent Emoji

<a id="fluent-emoji"></a>

- **Name:** Microsoft Fluent Emoji
- **Version:** 1ffb34c752ecf5d402f04cfb4b392c77f57c54bc
- **Upstream ref:** main @ 1ffb34c752ecf5d402f04cfb4b392c77f57c54bc (2026-08-24; upstream publishes no releases, so the commit is the pin)
- **Homepage:** https://github.com/microsoft/fluentui-emoji
- **Source:** https://github.com/microsoft/fluentui-emoji/tree/1ffb34c752ecf5d402f04cfb4b392c77f57c54bc/assets
- **Licence:** MIT
- **Vendored under:** `assets/brand/art/fluent-emoji/`
- **Files:**
  - `assets/brand/art/fluent-emoji/1st_place_medal_color.svg`
  - `assets/brand/art/fluent-emoji/2nd_place_medal_color.svg`
  - `assets/brand/art/fluent-emoji/3rd_place_medal_color.svg`
  - `assets/brand/art/fluent-emoji/LICENSE`
  - `assets/brand/art/fluent-emoji/fire_color.svg`
  - `assets/brand/art/fluent-emoji/person_running_color_default.svg`
  - `assets/brand/art/fluent-emoji/running_shoe_color.svg`
  - `assets/brand/art/fluent-emoji/sports_medal_color.svg`
  - `assets/brand/art/fluent-emoji/trophy_color.svg`

### Licence text

```text
    MIT License

    Copyright (c) Microsoft Corporation.

    Permission is hereby granted, free of charge, to any person obtaining a copy
    of this software and associated documentation files (the "Software"), to deal
    in the Software without restriction, including without limitation the rights
    to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
    copies of the Software, and to permit persons to whom the Software is
    furnished to do so, subject to the following conditions:

    The above copyright notice and this permission notice shall be included in all
    copies or substantial portions of the Software.

    THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
    IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
    FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
    AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
    LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
    OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
    SOFTWARE
```
