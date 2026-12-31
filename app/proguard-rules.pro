# Nitrogen Tunnel
# Engine diagnostics/logs are reached reflectively (see EngineDiagnostics.kt)
-keep class mobile.Mobile { public static java.lang.String diagnostics(); public static java.lang.String logs(); }

# OpenVPN3 SWIG bindings (v0.8.48): JNI names must survive R8.
-keep class net.openvpn.** { *; }
-dontwarn net.openvpn.**
-dontwarn com.tim.openvpn.**

# SSH (JSch): algorithms are instantiated by class-name
# strings from config, and our Ed25519 providers are
# registered the same way — keep both reachable.
-keep class com.jcraft.jsch.** { *; }
-keep class com.trigco.nitrogen.core.NitrogenSignatureEd25519 { *; }
-keep class com.trigco.nitrogen.core.NitrogenKeyPairGenEd25519 { *; }
-keep class com.trigco.nitrogen.core.NitrogenXdh { *; }
-dontwarn com.jcraft.jsch.**
