package sgl.bazel.android;

import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.List;

public final class AndroidTypedAssetsManifestTest {
    public static void main(String[] args) throws Exception {
        Path runfiles = Paths.get(System.getenv("TEST_SRCDIR"));
        Path manifest;
        try (var paths = Files.walk(runfiles)) {
            manifest = paths
                .filter(path -> path.toString().endsWith("typed-assets-test-debug_project/typed-assets.tsv"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Generated typed-assets.tsv was not in runfiles"));
        }

        List<String> lines = Files.readAllLines(manifest);
        requireDestination(lines, "assets/text/sample.txt");
        requireDestination(lines, "res/drawable-mdpi/sample.png");
        requireDestination(lines, "res/drawable-xhdpi/sample.png");
        requireDestination(lines, "res/drawable-mdpi/player_icon.png");
        rejectDestination(lines, "res/drawable-xhdpi/player_icon.png");

        Path mainActivity;
        try (var paths = Files.walk(runfiles)) {
            mainActivity = paths
                .filter(path -> path.toString().endsWith("typed-assets-test-debug_project/app/src/main/java/sgl/bazel/android/test/MainActivity.kt"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Generated MainActivity.kt was not in runfiles"));
        }
        String activity = Files.readString(mainActivity);
        requireText(activity, "SystemBarsMode = AndroidSystemBarsMode.Immersive");
        requireText(activity, "SystemBarsBehavior = AndroidSystemBarsBehavior.TransientBySwipe");
        requireText(activity, "NavigationBarContrastEnforced = false");

        Path project = manifest.getParent();
        String appBuild = Files.readString(project.resolve("app/build.gradle.kts"));
        requireText(appBuild, "compileSdk = 37");
        requireText(appBuild, "minSdk = 26");
        requireText(appBuild, "targetSdk = 37");
        requireText(appBuild, "isMinifyEnabled = true");
        requireText(appBuild, "isShrinkResources = true");
        requireText(appBuild, "proguard-android-optimize.txt");
        requireText(appBuild, "compilerOptions {");
        requireText(appBuild, "JvmTarget.JVM_1_8");
        requireText(appBuild, "resValues = true");
        // The game jar's copies of the typed assets stay out of the APK.
        requireText(appBuild, "excludes += \"/drawable-mdpi/*\"");
        requireText(appBuild, "excludes += \"/drawable-xhdpi/*\"");
        requireText(appBuild, "excludes += \"/text/*\"");
        rejectText(appBuild, "org.jetbrains.kotlin.android");
        rejectText(appBuild, "kotlinOptions");
        String rootBuild = Files.readString(project.resolve("build.gradle.kts"));
        requireText(rootBuild, "version \"9.2.1\"");
        requireText(rootBuild, "version \"4.1.1\"");
        rejectText(rootBuild, "org.jetbrains.kotlin.android");
        String properties = Files.readString(project.resolve("gradle.properties"));
        rejectText(properties, "android.builtInKotlin=false");
        rejectText(properties, "android.newDsl=false");
        rejectText(properties, "suppressUnsupportedCompileSdk");
        String resourceKeep = Files.readString(project.resolve("app/src/main/res/raw/sgl_keep.xml"));
        requireText(resourceKeep, "tools:keep=\"@drawable/*,@string/sgl_admob_*,@bool/sgl_admob_*\"");
        String androidManifest = Files.readString(project.resolve("app/src/main/AndroidManifest.xml"));
        rejectText(androidManifest, "firebase_analytics_collection_enabled");
        rejectText(androidManifest, "google_analytics_default_allow_");
        requireText(androidManifest, "android:theme=\"@android:style/Theme.Material.NoActionBar\"");
        if (androidManifest.contains("Fullscreen")) {
            throw new AssertionError("System-bar visibility must be controlled by the selected mode");
        }

        requireText(activity, "useOpenGL = false");
        rejectText(androidManifest, "glEsVersion");
        Path glProject = project.resolveSibling("gles-test-debug_project");
        rejectText(appBuild, "sgl-gameobject.jar");
        String glBuild = Files.readString(glProject.resolve("app/build.gradle.kts"));
        requireText(glBuild, "/engines/sgl-gameobject.jar");
        requireText(glBuild, "/modules/ui/ui.jar");
        String glAssets = Files.readString(glProject.resolve("typed-assets.tsv"));
        requireText(glAssets, "\tassets/drawable-mdpi/Player Icon.png");
        requireText(glAssets, "\tassets/drawable-xhdpi/sample.png");
        requireText(glAssets, "\tassets/atlas/");
        requireText(glAssets, "/mdpi/page-000.png");
        requireText(Files.readString(glProject.resolve(project.relativize(mainActivity))), "useOpenGL = true");
        requireText(Files.readString(glProject.resolve("app/src/main/AndroidManifest.xml")),
            "android:glEsVersion=\"0x00030000\" android:required=\"true\"");

        Path generatedAssets;
        try (var paths = Files.walk(runfiles)) {
            generatedAssets = paths
                .filter(path -> path.toString().endsWith("typed-assets-test-provider/Assets.scala"))
                .findFirst()
                .orElseThrow(() -> new AssertionError("Generated Assets.scala was not in runfiles"));
        }
        String assets = Files.readString(generatedAssets);
        requireText(assets, "AssetFactory.drawable(Vector(\"mdpi\" -> \"drawable-mdpi/sample.png\", \"xhdpi\" -> \"drawable-xhdpi/sample.png\"))");
        requireText(assets, "AssetFactory.drawable(Vector(\"mdpi\" -> \"drawable-mdpi/Player Icon.png\"))");
    }

    private static void requireText(String text, String expected) {
        if (!text.contains(expected)) {
            throw new AssertionError("Generated file is missing: " + expected);
        }
    }

    private static void rejectText(String text, String unexpected) {
        if (text.contains(unexpected)) {
            throw new AssertionError("Generated file contains: " + unexpected);
        }
    }

    private static void requireDestination(List<String> lines, String destination) {
        boolean found = lines.stream().anyMatch(line -> line.endsWith("\t" + destination));
        if (!found) throw new AssertionError("Missing Android asset destination " + destination + " in " + lines);
    }

    private static void rejectDestination(List<String> lines, String destination) {
        boolean found = lines.stream().anyMatch(line -> line.endsWith("\t" + destination));
        if (found) throw new AssertionError("Unexpected Android asset destination " + destination + " in " + lines);
    }
}
