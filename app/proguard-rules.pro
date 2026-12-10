# YAMNet's engine (LiteRT, from Play services) reaches its Java side from native code, by name: keep it whole,
# but for its model download from Google Play, which the app leaves out (app/build.gradle.kts).
-keep class !com.google.ai.edge.litert.deployment.**, com.google.ai.edge.litert.** { *; }
-dontwarn com.google.android.play.**
-dontwarn androidx.work.**
