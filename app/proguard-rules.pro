# YAMNet's engine (LiteRT, from Play services) reaches its Java side from native code, by name: keep it whole.
-keep class com.google.ai.edge.litert.** { *; }
