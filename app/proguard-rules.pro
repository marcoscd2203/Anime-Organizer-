# ONNX Runtime usa JNI: el código nativo llama a estas clases por su nombre.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**
