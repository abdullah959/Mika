# Nusa dev signing (dev-only)

`nusa-dev.keystore.b64` is a public, dev-only PKCS12 keystore (alias/password
`nusa-dev`) used only for `-PdevInstall` builds (package
`com.wangzan101.mika.dev`, perf/test). It exists so every dev APK shares one
certificate and updates install over the previous build keeping data.

Never use this key for a release build. Certificate SHA-256:
`27:2B:6E:BD:10:A2:AE:19:72:6D:3B:8F:90:70:43:ED:27:B3:FA:02:0B:0D:F7:75:D1:F6:EF:45:D1:FE:7E:C2`
