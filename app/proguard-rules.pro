# Nitrogen Tunnel
# Engine diagnostics/logs are reached reflectively (see EngineDiagnostics.kt)
-keep class mobile.Mobile { public static java.lang.String diagnostics(); public static java.lang.String logs(); }

# OpenVPN3 SWIG bindings (v0.8.48): JNI names must survive R8.
-keep class net.openvpn.** { *; }
-dontwarn net.openvpn.**
-dontwarn com.tim.openvpn.**
