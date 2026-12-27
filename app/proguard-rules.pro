# Voxlink R8 rules.
#
# The native engine (libvoxlink.so) reaches Kotlin two ways that R8 cannot
# see statically:
#   1. JNI export names are derived from the class name — nativeStart etc.
#      are INSTANCE members of the VoxlinkNative object, so the class name and
#      member names must survive unrenamed.
#   2. The engine looks up seven static callbacks BY NAME via
#      GetStaticMethodID (onNativeRoomState, onNativeSpeaking, ...) — see
#      app/src/main/cpp/jni/voxlink_jni.cpp. Those must keep their exact
#      names, signatures and enclosing class.
-keep class com.example.core.VoxlinkNative {
    # JNI entry points (called from C by mangled name)
    private void native*(...);
    # Static callbacks looked up by name via GetStaticMethodID
    public static void onNativeRoomState(java.lang.String[]);
    public static void onNativeSpeaking(java.lang.String, boolean, float);
    public static void onNativeKicked(boolean);
    public static void onNativeHostLost();
    public static void onNativeJoinResult(boolean, int);
    public static void onNativeHostMute(boolean);
    public static void onNativePing(long);
    # Kotlin object instances have a static INSTANCE field; keep it too.
    static com.example.core.VoxlinkNative INSTANCE;
    static ** Companion;
}

# RoomStateParser is only referenced from the keep'd callback above, so its
# members reachable from there are kept implicitly — no extra rule needed.

# Compose previews/tooling reference composables reflectively in debug
# builds; harmless to keep the annotation surface.
-dontwarn org.jetbrains.annotations.**

# Robolectric/androidTest sources are not minified; silence their missing
# class warnings if any leak into the release classpath.
-dontwarn org.robolectric.**
-dontwarn org.junit.**
-dontwarn org.mockito.**

# Kotlin metadata: strip for release size, standard for Android.
# (Default rules already handle kotlinx-metadata-jvm if present.)

-keep class com.example.core.VoxlinkNative { *; }
