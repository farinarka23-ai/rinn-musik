# Engine models are serialized with kotlinx.serialization (its own rules ship in the library).
-keepattributes *Annotation*, InnerClasses, Signature, EnclosingMethod
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**

# ONNX Runtime (poster cut-out) is called from native code by class and method name.
-keep class ai.onnxruntime.** { *; }
-dontwarn ai.onnxruntime.**

# Kuromoji (Japanese romanization of lyrics) loads its dictionary classes reflectively.
-keep class com.atilika.kuromoji.** { *; }
-dontwarn com.atilika.kuromoji.**

# ZXing (PC sync QR) is plain Java with nothing reflective: R8 keeps only the QR reader the scanner calls (the other
# barcode formats were kept whole before, about ... of dex for nothing).
