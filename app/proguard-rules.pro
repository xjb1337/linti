# Keep enum values()/valueOf() used in serialization and Room/JSON codecs
-keepclassmembers enum com.xjb.linti.** {
    public static **[] values();
    public static ** valueOf(java.lang.String);
}

# PDFBox-Android uses reflection for font/color/crypt providers and ignores optional desktop AWT classes
-keep class com.tom_roush.pdfbox.** { *; }
-keep class com.tom_roush.fontbox.** { *; }
-dontwarn com.tom_roush.pdfbox.**
-dontwarn com.tom_roush.fontbox.**
-dontwarn org.bouncycastle.**
-dontwarn java.awt.**
-dontwarn javax.imageio.**
-dontwarn javax.naming.**
-dontwarn javax.xml.bind.**
-dontwarn org.slf4j.**
-dontwarn org.conscrypt.**
-dontwarn org.openjsse.**
-dontwarn org.codehaus.mojo.animal_sniffer.**

# Compile-time-only annotations referenced by Tink (androidx.security:security-crypto)
-dontwarn com.google.errorprone.annotations.**
