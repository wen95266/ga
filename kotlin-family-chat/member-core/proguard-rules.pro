# Consumer ProGuard rules for :member-core & :shared (inherited by :admin-app)
-keepattributes *Annotation*, InnerClasses, Signature, JavascriptInterface
-keepclassmembers class * {
    @android.webkit.JavascriptInterface <methods>;
}
-keep,includedescriptorclasses class com.familychat.shared.** { *; }
-keep,includedescriptorclasses class com.familychat.**$$serializer { *; }
-keepclassmembers class com.familychat.** {
    *** Companion;
    kotlinx.serialization.KSerializer serializer(...);
}
-keepclassmembers class kotlinx.serialization.json.** { *** Companion; }
-keep class com.familychat.core.** { *; }
-keep class * extends androidx.room.RoomDatabase { *; }
-keep @androidx.room.Entity class * { *; }
-keep @androidx.room.Dao interface * { *; }
-keep class * extends androidx.lifecycle.ViewModel { *; }
-keep class io.ktor.** { *; }
-keep class io.netty.** { *; }
-keep class com.google.mediapipe.** { *; }
-keep class com.google.mlkit.** { *; }
-dontwarn io.netty.**
-dontwarn io.ktor.**
-dontwarn com.google.mediapipe.**
-dontwarn com.google.mlkit.**
-dontwarn com.google.android.gms.**
-dontwarn javax.annotation.**
-dontwarn javax.lang.model.**
-dontwarn com.google.auto.value.**
-dontwarn autovalue.shaded.**
-dontwarn com.google.errorprone.annotations.**
-dontwarn org.codehaus.mojo.animal_sniffer.**
-dontwarn reactor.blockhound.**
-dontwarn org.slf4j.**
-dontwarn org.conscrypt.**
-dontwarn org.bouncycastle.**
-dontwarn org.openjsse.**
-dontwarn kotlinx.atomicfu.**
-dontwarn java.lang.instrument.**
-dontwarn sun.misc.**
