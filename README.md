# Passkey QR Direct

A minimal Android app that removes the single intermediate **"Use passkey"** tap
in the PC-login passkey QR flow.

日本語の説明は下部にあります。

## The problem

1. A PC login page shows a passkey QR code.
2. You scan it with the phone's stock camera.
3. The camera shows a "Use passkey" （パスキーを使用） chip/button — you must tap it.
4. Only then does the system fingerprint-unlock screen appear.

Step 3 is a pure relay tap. This app removes it.

## How it works

- The app is its own QR scanner (CameraX + ML Kit Barcode Scanning, QR only).
- The PC passkey QR payload is a `FIDO:/…` URI (FIDO CTAP hybrid transport, formerly caBLE).
- When a scanned payload starts with `FIDO:/` (case-insensitive), the app **immediately**
  fires `Intent(ACTION_VIEW, Uri.parse(payload))` — exactly the handoff the stock camera
  performs *after* the tap — plus a short vibration and a status message.
- The same payload is not fired twice within 15 seconds (passkey QRs are single-use and
  short-lived); the rescan button resets that window manually.
- Non-FIDO QR codes are never auto-opened: the decoded text is only displayed
  (http/https links get an optional manual "open" button).
- The app never touches the passkey itself, the CTAP protocol, or biometrics.
  The fingerprint step remains, untouched, in the OS flow — only the relay tap is removed.

## Privacy

- The app has **no INTERNET permission** and makes no network requests.
- Camera frames are processed on-device for QR decoding and are never stored or sent anywhere.
- No analytics, no ads, no accounts, no data collection of any kind.
- See [PRIVACY.md](PRIVACY.md) for the full privacy policy.

## Build

Requirements: JDK 17, Android SDK (platform android-36, build-tools 36.x).

```
./gradlew assembleDebug
```

Output: `app/build/outputs/apk/debug/app-debug.apk`

- Package: `jp.convly.passkeyqrdirect` · Min SDK 24 · Target SDK 36
- AGP 9.5.3 (built-in Kotlin 2.2.10) / Gradle 9.9.4 (via the wrapper)

## 日本語

PCのログイン画面に表示されるパスキー用QRコードをスマホの標準カメラで読むと、
「パスキーを使用」という中継ボタンをタップしないと指紋認証の画面に進めません。
このアプリは専用のQRスキャナーでそのタップを省略し、QRを読むだけで直接、
OSのパスキー／指紋認証フローへ進みます。

- パスキー自体、CTAP、生体認証には一切触れません。OSへ `FIDO:/` リンクを渡すだけです
- インターネット権限はなく、通信しません。カメラ映像は端末内でQR解析に使うだけで、
  保存も送信もしません。解析・広告・データ収集はありません
- パスキー用でないQRは自動で開かず、テキスト表示のみです

## Support

This is a small free project maintained on a best-effort basis. Issue reports are
welcome; please include your device model, Android version, and which service's
login QR you scanned.

## License

MIT License — see [LICENSE](LICENSE).
