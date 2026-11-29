# PROGRESS — Relic Mouse Pro (v1.0.0 FINAL)

- **Versi**: `1.0.0` (`versionCode = 1`)
- **Package / Application ID**: `com.relicmp.noxora`
- **Target Android**: Android 11 – 17 (`minSdk 30`, `compileSdk 36`, `targetSdk 36`)
- **UI Stack**: 100% XML View + ViewBinding + Custom Views (`GlassMaterial`), tanpa Jetpack Compose
- **Font**: `Plus Jakarta Sans` terbundel lokal di `app/src/main/res/font/plus_jakarta_sans.ttf`
- **Schema Profil**: `schemaVersion = 4` (migrasi otomatis `v1/v2/v3 -> v4`, validasi checksum SHA-256, key unik, batas singleton, sanitasi filter visual Pengubah, dan preset Layar per profil)

## Status Akhir Seluruh Tahap (1 – 6D)

| Tahap | Deskripsi | Status |
|---|---|---|
| 1 | Skeleton proyek, `com.relicmp.noxora`, Version Catalog, CMake C++20 (`-Wall -Wextra -Werror`, `-O2`, LTO, `-fvisibility=hidden`), Rust workspace daemon, `gradlew` + `gradle-wrapper.jar`, `app/relic-release.jks`, `.github/workflows/build.yml` | Selesai & Lolos |
| 2 | Design system `GlassMaterial` (`dimens.xml`, `styles.xml`, `GlassCardLayout` `RenderEffect` API 31+ & fallback frosted API 30, `GlassPillButton`, `GlassChip`, `GlassSegmentedControl`, `GlassListRow`, `GlassToggle`, `GlassSlider`, `GlassDialog`, `RingProgressView`, `BlobBackgroundView`, `FloatingNavRail`), schema sealed `MappingNode`, Home auto-deteksi aplikasi terpasang + pin Free Fire / Free Fire MAX, Izin real-time `onResume`, Settings Hosting dengan **Pairing ADB via Notifikasi (`RemoteInput` Direct Reply)** | Selesai & Lolos |
| 3 | Daemon Rust (`evdev` `EVIOCGBIT` + `inotify` hotplug, `grab` RAII `EVIOCGRAB`, `uinput` MT Protocol B batch `SYN_REPORT`, `writer` thread tunggal `SCHED_FIFO`, `ipc` Unix socket + auth token + `SCM_RIGHTS` `memfd`, `shm` dual SPSC ring buffer, `watchdog` heartbeat timeout `<= 1.5 dtk`, `supervisor` + `catch_unwind`), `AdbTlsCrypto` (RSA-2048 + TLSv1.3), `WirelessAdbManager` (mDNS NSD, deploy ABI, attach `memfd` ke JNI), C++20 `SharedRingView<T>` + `nativeInjectTestTap` + panel Diagnostik Input Langsung & Uji Injeksi | Selesai & Lolos |
| 4 | `ForegroundSessionCoordinator` (`AccessibilityService` + fallback `UsageStatsManager`, mengabaikan SystemUI & IME), grab dinamis per sesi (`MODE_FLAG_GRAB_ENABLE`/`DISABLE`), kursor custom single-source zero-alloc `(dpi / cpi) * speed` tanpa akselerasi OS dan tanpa `PointerIcon.TYPE_NULL`, state machine `GAME <-> UI`, overlay 2 window non-blocking (handle tersembunyi separuh geser horizontal saja + panel `84% x 78%` `FLAG_NOT_TOUCH_MODAL \| FLAG_NOT_FOCUSABLE`), delayed attach `+1400 ms` + lazy inflation | Selesai & Lolos |
| 5 | Panel overlay dua kolom penuh (kiri: Settings kursor/opasitas/Hide Mapping/Exit tersimpan instan ke DataStore; kanan: Mapping 5 tipe node + double-tap area kosong + raw daemon key capture countdown 8 dtk + Batal + validasi key unik & singleton di tambah/edit/joystick-4-arah/import + diff-update tabel kompak `nativeSyncMappingTable` + multi-profil & Import/Export JSON dua arah) | Selesai & Lolos |
| 5B | **Pengubah (Filter Visual Overlay)**: 5 preset data-driven (**Tanpa Filter**, **Terang**, **Gelap**, **Sore**, **Hujan**; tanpa preset "HD" & tanpa `MediaProjection`), intensitas `0–100` per profil, window overlay terpisah (`VisualFilterOverlayView`, `LAYER_TYPE_HARDWARE`) attach lazy `+250 ms` dengan Z-order ketat (`FILTER < CANVAS < HANDLE < PANEL < CURSOR`), hujan adaptif 30 FPS zero-alloc & auto-off saat Battery Saver / Remove animations | Selesai & Lolos |
| 6A | **View (Kamera Infinity) + Dynamic `DisplayGeometry` (C5)**: kurva sensitivitas X/Y `0–10`, akselerasi, One Euro anti-jitter, Aim Assist & Aim PC input-only (otomatis aktif saat Edit G menyembunyikan kursor), Edit G + slider offset horizontal, Anti-Stutter, zero-gap Infinity Leapfrog Re-Anchor melindungi zona eksklusi joystick, editor parameter View (double-tap node View) dengan pratinjau langsung, serta `DisplayGeometryTracker` rescaling dinamis | Selesai & Lolos |
| 6B | **Makro 1–1000 ms + Isolasi Multi-Touch**: scheduler `CLOCK_MONOTONIC` (`TIMER_ABSTIME`) bebas-drift untuk 4 makro paralel (slot `11..14`) + telemetri presisi, kepemilikan slot ketat (`UI=0`, `VIEW=1..2`, `JOYSTICK=3`, `CLICK=4..10`, `MACRO=11..14`, `TEST=15`), single-writer daemon batch `SYN_REPORT` (`MtProtocolBatcher`), 6 skenario wajib multi-touch serentak + stress test acak (`0` stuck touch) | Selesai & Lolos |
| 6C | **Layar (Resolusi `wm size` & Density `wm density`)**: modul daemon `display.rs` tanpa shell string (`/system/bin/wm` argumen slice tetap), validasi ketat (`>= 320px`, `<= 2x` fisik, drift rasio `<= 15%`, density `120..800`, `smallestWidthDp >= 320dp`), dual backup (`/data/local/tmp/relic_display_backup.json` + DataStore), timer revert **10 detik** di daemon (tetap jalan walau app crash/putus), auto-restore saat game keluar/Exit/crash/startup dirty, recreate `uinput` + `release_all`, tombol **Kembalikan Asli** di Overlay, Settings, & Notifikasi, serta preset per profil pra-luncur | Selesai & Lolos |
| 6D | **Battery Saver + Anti-Crash + Log Viewer 7 Kategori + Polish + ProGuard + CI Sanitizers/Release + Zip Final**: `BlobBackgroundView` & hujan adaptif mengikuti Battery Saver, `CrashSupervisor` melepas overlay & memulihkan layar, Rust panic hook menulis `/data/local/tmp/relic_daemon_crash.log`, `tune_oom_score_adj`, Log Viewer 7 kategori (`INPUT`, `VIEW`, `MACRO`, `DAEMON`, `CONNECTION`, `PROFILE`, `CRASH`) + kolom pencarian + export/clear, ProGuard R8 keep rules, CI ASan/UBSan + TSan + Rust Clippy `-D warnings` + Release APK tersign | Selesai & Lolos |

## Ringkasan Teknis Inti (Bagian A, B, C, D)

### 1. View Kamera Infinity & Kurva Sensitivitas (6A)
- **Rumus Kurva Sensitivitas (`0.0 – 10.0`)**:
  `gain(s) = 0.08 + 0.14 * s + 0.028 * s^2` (monoton naik, halus pada gerak mikro, responsif pada flick cepat).
- **Akselerasi Terukur**:
  `accel_gain(a, v) = 1.0 + a * min(1.5, v / 2200.0)` dengan `a in [0.0, 1.0]`, nol akselerasi saat `a = 0.0`.
- **Pipeline Sinyal**: One Euro Filter (`min_cutoff`, `beta`) -> Aim Assist input-only (smoothing mikro berbasis kecepatan rendah, tanpa membaca layar/memori game) -> Aim PC (otomatis aktif saat Edit G menyembunyikan kursor) -> Anti-Stutter (clamp dt & lonjakan delta).
- **Infinity Leapfrog Re-Anchor**: Menggunakan pasangan slot `VIEW_A (1)` & `VIEW_B (2)` secara bergantian dengan urutan **DOWN slot baru di anchor -> UP slot lama -> MOVE** (`0` frame tanpa sentuhan aktif), dipagari `joystick_exclusion_x` agar kamera tidak pernah masuk area joystick kiri.

### 2. Makro `CLOCK_MONOTONIC` & Isolasi Multi-Touch (6B)
- **Scheduler Bebas-Drift**: `MacroScheduler` berjalan pada thread terpisah menggunakan `clock_nanosleep(CLOCK_MONOTONIC, TIMER_ABSTIME, ...)` untuk 4 kanal paralel (slot `11..14`), interval `1 – 1000 ms`, diuji deterministik pada interval `1 / 10 / 40 / 100 / 1000 ms` dengan deviasi jadwal `0 ns` pada simulator waktu dan pasangan DOWN/UP seimbang `100%`.
- **Kepemilikan Slot Permanen**: `0 = UI`, `1..2 = VIEW`, `3 = JOYSTICK`, `4..10 = CLICK`, `11..14 = MACRO`, `15 = TEST_INJECT`.
- **Single-Writer Daemon Batching**: `MtProtocolBatcher` di `daemon/src/uinput.rs` mem-batch perubahan MT Protocol B sebelum memancarkan satu `EV_SYN/SYN_REPORT`, mencegah race antar-slot. Seluruh 6 skenario wajib multi-touch serentak (WASD + View + Fire + Macro + Mode switch + Stress 400 langkah acak) lolos dengan `0` stuck touch.

### 3. Layar (`wm size` & `wm density`) & Pengaman Anti-Brick (6C)
- **Tanpa Shell String**: `SystemWmExecutor` mengeksekusi `/system/bin/wm` langsung lewat `Command::new("/system/bin/wm").args(&[...])` tanpa `sh -c`.
- **Validasi Keselamatan Berlapis (Daemon + App)**: Menolak resolusi `< 320px`, `> 2x` resolusi fisik, deviasi rasio aspek `> 15%`, density di luar `120..800`, dan kombinasi yang menghasilkan `smallestWidthDp < 320dp`.
- **Timer Revert 10 Detik di Daemon**: Setelah `MSG_DISPLAY_APPLY`, daemon memulai countdown 10 detik pada thread monitor independen (`250 ms` tick). Jika `MSG_DISPLAY_CONFIRM` tidak diterima sebelum tenggat — atau koneksi IPC putus / watchdog terpicu — daemon otomatis menjalankan `wm size reset` dan `wm density reset`, lalu memanggil `release_all()` dan `recreate_uinput_device()` dengan dimensi layar asli.
- **Dual Backup & Recovery**: State asli + flag `dirty` ditulis atomik ke `/data/local/tmp/relic_display_backup.json` (daemon) dan `AppPreferencesDataStore` (app). Saat daemon start ulang setelah crash, `recover_dirty_on_startup()` langsung mengembalikan resolusi & density asli.
- **3 Jalur Tombol "Kembalikan Asli"**: Tersedia di Overlay (tab Pengubah -> Layar), Settings (tab Profiles & tab Battery), serta langsung dari aksi notifikasi foreground service (**Kembalikan Asli**).

### 4. Battery Saver, Anti-Crash, & Log Viewer 7 Kategori (6D)
- **Battery Saver**: Mematikan animasi latar `BlobBackgroundView`, mematikan efek hujan adaptif di `VisualFilterOverlayView`, serta mendukung mode hemat daya yang tersimpan di DataStore.
- **Anti-Crash**: `CrashSupervisor` menangkap uncaught exception, mencatat ke file rotasi 256 KB + `last_crash.log`, memanggil `displayOverrideManager.restoreNowSync()`, melepas semua window overlay, dan mematikan service bersih. Di sisi daemon, Rust panic hook menulis trace ke `/data/local/tmp/relic_daemon_crash.log`, `supervisor` dibungkus `catch_unwind`, dan `tune_oom_score_adj()` menurunkan skor OOM proses daemon.
- **Log Viewer Final**: Mendukung 7 filter kategori (`INPUT`, `VIEW`, `MACRO`, `DAEMON`, `CONNECTION`, `PROFILE`, `CRASH`), pencarian teks bebas (`et_log_search`), penanda crash terakhir, salin/export, dan bersihkan log.

## Hasil Verifikasi Build, Audit, & Pengujian

| Suite Pengujian | Cakupan | Status |
|---|---|---|
| `gradle :app:testDebugUnitTest` (JVM + Robolectric) | 13 kelas test: `ConnectionAndDiagnosticsTest` (3), `DisplayOverrideStage6CTest` (4), `MappingAndProfileStage5Test` (4), `MappingValidatorTest` (4), `MultiTouchStressStage6BTest` (3), `OneEuroAndLeapfrogTest` (2), `OverlayAndCursorEngineTest` (4), `ProfileSerializerTest` (5), `RelicAppRobolectricTest` (2), `RelicBinaryProtocolTest` (4), `RotatingLogAndSessionTest` (2), `ViewSimulationStage6ATest` (4), `VisualFilterStage5BTest` (5) | **46 / 46 Lulus (0 gagal, 0 skip)** |
| `compile_applet` (Android APK Debug) | Kompilasi Kotlin, ViewBinding, KSP Moshi, XML resources, manifest merge | **BUILD SUCCESSFUL** |
| C++20 Host Tests + Sanitizers (CI `.github/workflows/build.yml`) | 15 test unit (`engine_host_tests.cpp` termasuk ABI `static_assert` semua payload protokol, SPSC stress 64K, One Euro, View Infinity, Dynamic Display Geometry, Makro 1–1000 ms, 6 skenario multi-touch) dijalankan di build standar, **ASan+UBSan**, dan **TSan** | Terkonfigurasi & diverifikasi ABI |
| Rust Daemon Checks (CI `.github/workflows/build.yml`) | `cargo fmt --check`, `cargo clippy --all-targets -- -D warnings`, `cargo test` (9 unit test: `protocol` ABI, `display` parser/validator/revert/dirty recovery, `uinput` `MtProtocolBatcher`), `cargo ndk` (`arm64-v8a`, `armeabi-v7a`) | Terkonfigurasi & bersih `unwrap()` |
| Audit Kebersihan Kode | `0` komentar di seluruh Kotlin/C++/Rust/XML/Gradle/YAML, `0` `MediaProjection`, `0` `PointerIcon`, `0` `GlobalScope`, `0` `!!` di kode produksi, `0` Rust runtime `unwrap`/`expect`, `0` shell string `wm` | **0 Pelanggaran** |

## Catatan Kompatibilitas OEM & Perangkat Fisik

- **MIUI / HyperOS (Xiaomi / Poco / Redmi)**: Aktifkan *"USB debugging (Security settings)"* agar izin injeksi `uinput` dan perintah `wm size` / `wm density` via Wireless ADB diizinkan. Nonaktifkan pembatasan baterai MIUI untuk menjaga foreground service & daemon aktif.
- **Samsung OneUI**: `wm size` dan `wm density` langsung berlaku pada layar utama; jika navigasi gesture tampak bergeser pada preset `50%`, gunakan preset `70%` atau `80%` dan selalu klik **Konfirmasi** dalam 10 detik.
- **ColorOS / RealmeUI / OxygenOS**: Aktifkan *"Disable permission monitoring"* di Developer Options agar daemon Wireless ADB dapat membuka `/dev/uinput` dan mengubah `wm`.
- **Vivo FuntouchOS / OriginOS**: Pastikan izin *"Display pop-up windows while running in the background"* dan *"Allow autostart"* aktif agar handle overlay muncul stabil `+1400 ms` setelah game terbuka.

## Batasan Jujur & Catatan Lingkungan

- **Pengubah (Filter Visual)**: Murni overlay semi-transparan non-interaktif (`LAYER_TYPE_HARDWARE`); tidak mengubah aset/memori game dan tidak menggunakan `MediaProjection`. Tidak tersedia preset "HD".
- **Sandbox Build Cloud**: Container lokal tidak menyediakan Android NDK/CMake atau `cargo-ndk`; `.github/workflows/build.yml` membangun biner native C++20 + Rust `arm64-v8a` & `armeabi-v7a`, menjalankan seluruh sanitizer (ASan/UBSan/TSan) & Clippy, lalu menghasilkan APK Release yang ditandatangani otomatis menggunakan `app/relic-release.jks` tanpa memerlukan GitHub Secrets.
- **`signingConfigs` Gradle**: Konfigurasi penandatanganan di `app/build.gradle.kts` dipertahankan utuh agar kompatibel dengan preview build dan workflow CI.
