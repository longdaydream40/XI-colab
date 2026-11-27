# Keep XIcolab client & app models safe under R8
-keep class xi.xicolab.** { *; }
-keep class app.xicolab.studio.** { *; }
-keepattributes Signature, InnerClasses, EnclosingMethod, RuntimeVisibleAnnotations
