package com.fatix.faticode

import android.content.ContentResolver
import android.net.Uri
import android.provider.DocumentsContract as Docs

/** Empty Activity (Kotlin) project generator. Returns the new project's document id. */
object Template {
    fun create(resolver: ContentResolver, tree: Uri, name: String, java: Boolean): String {
        val id = name.lowercase().filter { it in 'a'..'z' || it in '0'..'9' }
        val pkg = "com.example.app$id"
        val label = name.filter { it.isLetterOrDigit() || it == ' ' }

        fun child(parent: Uri, child: String, mime: String) =
            checkNotNull(Docs.createDocument(resolver, parent, mime, child)) { "Tidak bisa membuat $child" }

        val parent = Docs.buildDocumentUriUsingTree(tree, Docs.getTreeDocumentId(tree))
        // The provider renames duplicates, so an existing folder is never overwritten.
        val root = child(parent, name, Docs.Document.MIME_TYPE_DIR)
        val dirs = HashMap<String, Uri>()

        fun file(path: String, content: String) {
            var dir = root
            var key = ""
            for (part in path.split('/').dropLast(1)) {
                key += "$part/"
                dir = dirs.getOrPut(key) { child(dir, part, Docs.Document.MIME_TYPE_DIR) }
            }
            val uri = child(dir, path.substringAfterLast('/'), "application/octet-stream")
            resolver.openOutputStream(uri)!!.use { it.write(content.encodeToByteArray()) }
        }

        file("settings.gradle.kts", """
pluginManagement { repositories { google(); mavenCentral(); gradlePluginPortal() } }
dependencyResolutionManagement { repositories { google(); mavenCentral() } }
include(":app")
""".trimStart())
        file("build.gradle.kts", """
plugins {
    id("com.android.application") version "8.7.3" apply false
${if (java) "" else "    id(\"org.jetbrains.kotlin.android\") version \"2.0.21\" apply false\n"}}
""".trimStart())
        file("app/build.gradle.kts", """
plugins {
    id("com.android.application")
${if (java) "" else "    id(\"org.jetbrains.kotlin.android\")\n"}}
android {
    namespace = "$pkg"
    compileSdk = 35
    defaultConfig {
        applicationId = "$pkg"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "1.0"
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
${if (java) "" else "    kotlinOptions { jvmTarget = \"17\" }\n"}}
""".trimStart())
        file("app/src/main/AndroidManifest.xml", """
<manifest xmlns:android="http://schemas.android.com/apk/res/android">
    <application android:label="$label">
        <activity android:name=".MainActivity" android:exported="true">
            <intent-filter>
                <action android:name="android.intent.action.MAIN" />
                <category android:name="android.intent.category.LAUNCHER" />
            </intent-filter>
        </activity>
    </application>
</manifest>
""".trimStart())
        if (java) file("app/src/main/java/com/example/app$id/MainActivity.java", """
package $pkg;

import android.app.Activity;
import android.os.Bundle;
import android.widget.TextView;

public class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        TextView view = new TextView(this);
        view.setText("Halo dari FatiCode");
        setContentView(view);
    }
}
""".trimStart())
        else file("app/src/main/java/com/example/app$id/MainActivity.kt", """
package $pkg

import android.app.Activity
import android.os.Bundle
import android.widget.TextView

class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(TextView(this).apply { text = "Halo dari FatiCode" })
    }
}
""".trimStart())
        return Docs.getDocumentId(root)
    }
}
