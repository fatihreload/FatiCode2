# FatiCode (tahap 1)
Upload isi folder ini ke repository GitHub (branch main), termasuk folder .github.
Tab Actions > Build FatiCode > unduh artifact faticode-debug > pasang APK.
Tema Dark/Light mengikuti pengaturan sistem.

## Local Build
Hanya proyek Java + XML tanpa library, APK Debug, perangkat arm64.
Komponen pihak ketiga: aapt2 34.0.4 (AOSP, Apache 2.0; biner dari AndroidIDEOfficial/platform-tools,
SHA-256 be2cea61814678f7a9e61bf818a6666e6097a7d67d6c19498a4d7aa690bc4151), ECJ (EPL 2.0),
D8 dan apksig (AOSP), JGit (EDL), sora-editor (LGPL 2.1).
android.jar disalin dari Android SDK saat build; periksa lisensi SDK sebelum menyebarkan APK.

Grammar: Java dan XML dari microsoft/vscode 1.95.0, Kotlin dari fwcd/vscode-kotlin (keduanya MIT).
