plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}
android {
    namespace = "com.fatix.faticode"
    compileSdk = 35
    defaultConfig {
        applicationId = "com.fatix.faticode"
        minSdk = 26
        targetSdk = 35
        ndk { abiFilters += "arm64-v8a" }
        versionCode = 13
        versionName = "0.11.0"
    }
    sourceSets["main"].assets.srcDir(layout.buildDirectory.dir("sdkAssets"))
    packaging { jniLibs { useLegacyPackaging = true; keepDebugSymbols += "**/libaapt2.so" }; resources { excludes += setOf("META-INF/*", "plugin.properties", "about.html", "OSGI-INF/**", "META-INF/versions/**") } }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation("org.bouncycastle:bcprov-jdk18on:1.78.1")
    implementation("org.bouncycastle:bcpkix-jdk18on:1.78.1")
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.0.4")
    implementation("org.eclipse.jdt:ecj:3.26.0")
    implementation("com.android.tools:r8:8.7.18")
    implementation("com.android.tools.build:apksig:8.7.3")
    implementation("org.eclipse.jgit:org.eclipse.jgit:5.13.3.202401111512-r")
    implementation(platform("io.github.Rosemoe.sora-editor:bom:0.23.4"))
    implementation("io.github.Rosemoe.sora-editor:editor")
    implementation("io.github.Rosemoe.sora-editor:language-textmate")
}

// android.jar is taken from the builder's SDK. API 34 matches the bundled aapt2 34.0.4.
val copyAndroidJar = tasks.register<Copy>("copyAndroidJar") {
    val jar = File(System.getenv("ANDROID_HOME") ?: "", "platforms/android-34/android.jar")
    doFirst { require(jar.isFile) { "Butuh Android SDK platform 34: $jar" } }
    from(jar)
    into(layout.buildDirectory.dir("sdkAssets"))
}
tasks.named("preBuild") { dependsOn(copyAndroidJar) }
