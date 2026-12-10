# YAMNet's engine (LiteRT) reaches its Java side from native code, by name: keep it whole.
-keep class org.tensorflow.lite.** { *; }
