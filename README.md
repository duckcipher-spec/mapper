# Relic Mouse Pro

Mapper mouse dan keyboard latensi rendah untuk Free Fire. UI XML View, engine JNI C++20, daemon evdev/uinput berbasis Rust.

## Build

1. Buka folder ini di Android Studio (JDK 17, NDK 27, CMake 3.22.1).
2. Jalankan `./gradlew assembleDebug`.

Daemon Rust dibangun otomatis lewat `cargo-ndk` kalau tersedia. Detail tahapan ada di `PROGRESS.md`.
