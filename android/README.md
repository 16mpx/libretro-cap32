# CPCHobby, the Android app

An Android app around the Caprice32 core of this repository: Amstrad CPC 464, 664, 6128 and 6128 Plus.

- Opens `dsk`, `cdt`, `tzx`, `sna`, `cpr` and `m3u` files, also from inside `zip` and `7z` archives.
- The keyboard is the core's own, drawn in the lower part of the picture. SHIFT and CONTROL stay down until
  the next key.
- What games save on their disks is kept inside the app; the original files are never changed.

## Building

Needs the Android SDK with platform 36 and NDK 28.2.13676358, JDK 17 or later and Gradle 8.14.

    cd android
    ANDROID_HOME=/path/to/sdk gradle assembleDebug                      # arm64-v8a
    ANDROID_HOME=/path/to/sdk gradle assembleDebug -Pabis=arm64-v8a,x86_64

This also builds the core. The APK is written to `app/build/outputs/apk/debug`.

## How it fits together

- `cpp/host.cpp` is the libretro frontend. It runs in the `:emu` process, which ends with each machine,
  because the core keeps global state.
- `retro_show_keyboard`, `retro_is_keyboard_shown`, `retro_reset_to_basic` and `retro_save_disk` at the end of
  `libretro/libretro-core.c` are extra calls that only this app uses.
- Light guns are not supported by the app, so their settings are hidden.

See [NOTICE.md](NOTICE.md) for licences. The app may not be sold.
