package com.fatix.faticode

val WORKFLOW_DEBUG = """
name: FatiCode Cloud Build
on:
  push:
    branches: [faticode]
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.9'
      - run: if [ -f gradlew ]; then sh gradlew assembleDebug; else gradle assembleDebug; fi
      - uses: actions/upload-artifact@v4
        with:
          name: output
          path: '**/build/outputs/apk/debug/*.apk'
          if-no-files-found: error
"""

val WORKFLOW_RELEASE = """
name: FatiCode Cloud Build
on:
  push:
    branches: [faticode]
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.9'
      - run: if [ -f gradlew ]; then sh gradlew assembleRelease; else gradle assembleRelease; fi
      - name: Sign
        env:
          KEYSTORE_BASE64: ${'$'}{{ secrets.KEYSTORE_BASE64 }}
          KS_PASS: ${'$'}{{ secrets.KEYSTORE_PASSWORD }}
          KEY_PASS: ${'$'}{{ secrets.KEY_PASSWORD }}
          KEY_ALIAS: ${'$'}{{ secrets.KEY_ALIAS }}
        run: |
          test -n "${'$'}KEYSTORE_BASE64" || { echo "::error::Jalankan Setup signing di FatiCode dulu"; exit 1; }
          echo "${'$'}KEYSTORE_BASE64" | base64 -d > "${'$'}RUNNER_TEMP/release.ks"
          BT=${'$'}(ls -d "${'$'}ANDROID_HOME"/build-tools/* | sort -V | tail -1)
          mkdir "${'$'}RUNNER_TEMP/signed"
          find . -path '*/build/outputs/apk/release/*.apk' | while read -r f; do
            "${'$'}BT/zipalign" -f -p 4 "${'$'}f" "${'$'}RUNNER_TEMP/aligned.apk"
            "${'$'}BT/apksigner" sign --ks "${'$'}RUNNER_TEMP/release.ks" --ks-key-alias "${'$'}KEY_ALIAS" --ks-pass env:KS_PASS --key-pass env:KEY_PASS --out "${'$'}RUNNER_TEMP/signed/${'$'}(basename "${'$'}f" .apk | sed 's/-unsigned//')-signed.apk" "${'$'}RUNNER_TEMP/aligned.apk" < /dev/null
          done
          rm "${'$'}RUNNER_TEMP/release.ks"
      - uses: actions/upload-artifact@v4
        with:
          name: output
          path: '${'$'}{{ runner.temp }}/signed/*'
          if-no-files-found: error
"""

val WORKFLOW_BUNDLE = """
name: FatiCode Cloud Build
on:
  push:
    branches: [faticode]
jobs:
  build:
    runs-on: ubuntu-latest
    steps:
      - uses: actions/checkout@v4
      - uses: actions/setup-java@v4
        with:
          distribution: temurin
          java-version: '17'
      - uses: gradle/actions/setup-gradle@v4
        with:
          gradle-version: '8.9'
      - run: if [ -f gradlew ]; then sh gradlew bundleRelease; else gradle bundleRelease; fi
      - name: Sign
        env:
          KEYSTORE_BASE64: ${'$'}{{ secrets.KEYSTORE_BASE64 }}
          KS_PASS: ${'$'}{{ secrets.KEYSTORE_PASSWORD }}
          KEY_PASS: ${'$'}{{ secrets.KEY_PASSWORD }}
          KEY_ALIAS: ${'$'}{{ secrets.KEY_ALIAS }}
        run: |
          test -n "${'$'}KEYSTORE_BASE64" || { echo "::error::Jalankan Setup signing di FatiCode dulu"; exit 1; }
          echo "${'$'}KEYSTORE_BASE64" | base64 -d > "${'$'}RUNNER_TEMP/release.ks"
          BT=${'$'}(ls -d "${'$'}ANDROID_HOME"/build-tools/* | sort -V | tail -1)
          mkdir "${'$'}RUNNER_TEMP/signed"
          find . -path '*/build/outputs/bundle/release/*.aab' | while read -r f; do
            jarsigner -keystore "${'$'}RUNNER_TEMP/release.ks" -storepass:env KS_PASS -keypass:env KEY_PASS -signedjar "${'$'}RUNNER_TEMP/signed/${'$'}(basename "${'$'}f")" "${'$'}f" "${'$'}KEY_ALIAS" < /dev/null
          done
          rm "${'$'}RUNNER_TEMP/release.ks"
      - uses: actions/upload-artifact@v4
        with:
          name: output
          path: '${'$'}{{ runner.temp }}/signed/*'
          if-no-files-found: error
"""

