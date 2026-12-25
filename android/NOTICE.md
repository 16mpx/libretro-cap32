# Third-party work in the Android app

- The emulation, and the pictures of the built-in keyboard look, are the Caprice32 core in this repository. Its emulation code is
  under the GNU General Public License version 2 or later, but its libretro files (`libretro/`,
  `cap32/lightgun/`) say that redistributions "may not be sold, nor may they be used in a commercial product
  or activity". **So this app may not be sold**, and its source has to be offered with it.
- The core contains the CPC's ROMs. Amstrad has kindly given its permission for its copyrighted material to be
  redistributed, and keeps the copyright. BASIC is copyright Locomotive Software.
- The app is based on the C64 Hobby Emulator in 16mpx/vice-libretro.
- The icons in `app/src/main/res/drawable/ic_*.xml`, and the design of the menu, icon bar,
  file browser, settings and touch joystick, and the way to find cheats, come from Zedex
  (https://github.com/dimitriuz/zedex), GNU General Public License version 2.
- Archives are read with Apache Commons Compress (Apache License 2.0) and XZ for Java (0BSD).
- The picture filters in `app/src/main/assets/filters` come from libretro's collection
  (https://github.com/libretro/glsl-shaders): `sharp-bilinear-simple` by rsn8887 (public domain),
  `zfast_crt` by Greg Hogan (GPL 2 or later), `crt-easymode` by EasyMode (GPL), `crt-geom` by cgwg,
  Themaister and DOLLS (GPL 2 or later) and `xbr-lv2` by Hyllian (MIT). In `xbr-lv2` the global
  constants were made constant expressions, which OpenGL ES asks for.
- Built with its cheats, the app contains those of WinAPE by Richard Wilson, and of four databases for CPCEMU from 1996 to 1999
  by The Ultimate Patchers, "mig", Hermol and MarchalO. **None of them states terms for passing them on**, so ask before
  you publish the app with them.
