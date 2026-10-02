# v0.1 validation record

Verified 2026-10-03 (Asia/Taipei).

| Check | Result |
|---|---|
| Debug APK + instrumentation APK | Built successfully with JDK 17, Gradle 8.14, AGP 8.9.2 and SDK 35 |
| JVM unit suite | 11 passed; 0 failures/errors |
| Android Lint | Passed; 0 errors, 8 warnings (older dependency/target versions and newer manifest attributes) |
| Android UI instrumentation | 1 passed on an isolated Android API 36 x86_64 emulator |
| Portrait light/dark | Inspected onboarding, portfolio and settings at 1080×2400 px |
| Languages | Inspected Traditional Chinese, Simplified Chinese and English |
| Small display + large text | Inspected at 320×720 px / mdpi with font scale 1.6; lists scroll and asset values wrap |
| Landscape | Inspected at 1280×800 px / mdpi; central content limited to 840 dp |
| Motion disabled | Screens inspected with system window/transition/animator scales set to 0 |
| Physical Ledger Flex USB/BLE | **Pending hardware test** |
| Real four-chain holdings + provider credentials | **Pending account/key and device verification** |
| API 26–35 device runtime | **Pending**; min-SDK compatibility checked by Lint, runtime UI tested on API 36 |

The UI test exercises empty onboarding, scrolling to the demo action, the explicit demo notice, preview exit, English selection and return to the portfolio. The preview now scrolls to the top so its notice appears when entered from a scrolled onboarding page. Dark-mode system-bar contrast was corrected and re-inspected.

JVM evidence includes published BIP84 receive/change vectors, IOHK Cardano BIP32 V2 public derivation vector, Ethereum/TRON address conversion from a public curve point, HID/BLE fragmentation and out-of-order rejection, signing-command rejection, APDU path/status handling, precise zero filtering, contract identity pricing and decimal serialization.

Screenshots contain **demo data only**, not real account balances or current prices:

- [Traditional Chinese onboarding](screenshots/01-onboarding-zh-TW.png)
- [Light portfolio](screenshots/02-portfolio-light-zh-TW.png)
- [Dark settings](screenshots/03-settings-dark-zh-TW.png)
- [English dark portfolio](screenshots/04-portfolio-dark-en.png)
- [Simplified Chinese dark portfolio](screenshots/05-portfolio-dark-zh-CN.png)
- [Small display, large text](screenshots/06-small-large-text.png)
- [Landscape portfolio](screenshots/07-landscape.png), [scrolled landscape assets](screenshots/08-landscape-assets.png)
- [Small display asset rows](screenshots/09-small-large-text-assets.png)

SHA-256 of the supplied local debug APK:

`222951e908403f1f81ef151ea688278381680e9b4f1df2c2572836682bc270da`

This is a debug build for testing, not a production-signed release. A build from another machine will use its own debug signing key and can have a different hash. No physical hardware, security audit or end-to-end balance verification is implied by these results.
