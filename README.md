# Pukilix PDF Reader

**Zero-permission, ad-free, tracker-free, 100% offline open-source PDF Reader for Android.**

📥 **Download APK (v1.0.0 — 775 KB):** [pukilix-pdf-reader-v1.0.0.apk](https://github.com/danijelzalacbgd-star/pukilix-pdf-reader/releases/download/v1.0.0/pukilix-pdf-reader-v1.0.0.apk) (or see [Releases](https://github.com/danijelzalacbgd-star/pukilix-pdf-reader/releases/tag/v1.0.0) / [`apk/pukilix-pdf-reader-v1.0.0.apk`](apk/pukilix-pdf-reader-v1.0.0.apk))

Built with pure Java, AndroidX, and Android's native `PdfRenderer` + Storage Access Framework (`ACTION_OPEN_DOCUMENT`) — no bloated third-party SDKs, no ads, no telemetry, and **not even the `INTERNET` permission** in `AndroidManifest.xml`.

---

## Privacy Guarantee

- **0 permissions** in `AndroidManifest.xml` (no `INTERNET`, no `READ_EXTERNAL_STORAGE`, no location, no contacts).
- **0 trackers, 0 analytics, 0 ads.**
- **100% offline** — your documents never leave your phone.

---

## Features

- Open any PDF via the built-in **Open PDF** button or directly from any file manager, WhatsApp, or Downloads (`ACTION_VIEW` for `application/pdf`).
- Crisp background-rendered continuous vertical scrolling with in-memory `LruCache`.
- **Pinch-to-zoom**, **double-tap zoom**, horizontal pan when zoomed, and one-tap **100% reset**.
- **Night reading mode** (one-tap dark/inverted page filter for reading at night).
- **Jump to page** dialog (tap the bottom `Page X / Y` pill).
- **Recent PDFs & last-page memory** stored locally on-device via `SharedPreferences`.
- **Bilingual UI:** English & Serbian (Latin).

---

## Build From Source

Requires **JDK 17** and **Android SDK 34** (`platforms;android-34`, `build-tools;34.0.0`):

```bash
./gradlew assembleRelease
```

The release APK is written to `app/build/outputs/apk/release/app-release.apk`.

---

## License

MIT License — see [LICENSE](LICENSE).
