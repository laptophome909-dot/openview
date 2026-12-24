<p align="center">
  <img src="playstore-icon-512.png" width="96" height="96" alt="OpenView logo" />
</p>

<h1 align="center">OpenView</h1>

<p align="center">
  <strong>English</strong> · <a href="README.ru.md">Русский</a>
</p>

<p align="center">
  Offline-first Android file manager and universal document viewer built with Kotlin, Jetpack Compose, and Material Design 3.
</p>

## Supported Formats

| Category | Formats | Viewer |
| --- | --- | --- |
| PDF | `.pdf` | Native `PdfRenderer` with pinch-to-zoom, jump-to-page, and reading position memory |
| Documents | `.docx`, `.odt`, `.rtf` | Offline OOXML / ODT / RTF parser rendered in a sandboxed `WebView` with text search |
| Spreadsheets | `.xlsx`, `.ods`, `.csv`, `.tsv` | Native Compose data grid with sheet tabs, auto-sized columns, formula bar, and search |
| Presentations | `.pptx`, `.odp` | Slide deck pager with aspect-ratio fidelity, quick slide strip, speaker notes, and search |
| Archives | `.zip`, `.rar` (v4), `.7z`, `.tar`, `.tar.gz`, `.tgz` | In-archive browsing, open-without-extract, ZIP password prompt, extraction with free-space and zip-bomb checks |
| Books & Comics | `.epub`, `.fb2`, `.fb2.zip`, `.cbz`, `.cbr` | Book reader with table of contents, themes (Paper / Sepia / Dark), font controls, and saved chapter; comic pager |
| Text & Code | `.md`, `.txt`, `.json`, `.xml`, `.yaml`, `.kt`, `.java`, `.py`, `.js`, `.sql`, etc. | Markdown preview/source toggle, UTF-8 / Windows-1251 detection, line numbers, word wrap, and search |
| Contacts & Calendar | `.vcf`, `.ics` | Native card views for contacts and calendar events |
| Tools & Media | `.db`, `.sqlite`, `.apk`, `.ttf`, `.otf`, images, video, audio | Read-only SQLite table inspector, APK inspector (no install), font previewer, Coil 3 image viewer, Media3 ExoPlayer |

## Features

- Built-in folder browser with breadcrumbs, sorting, folder creation, rename, delete, share, favorites, and recents
- System document picker (`ACTION_OPEN_DOCUMENT`) fallback when all-files access is not granted
- Android `VIEW` intent filters ("Open with OpenView")
- Material Design 3 adaptive navigation (`NavigationBar` / `NavigationRail`)
- Bundled offline **Google Sans** typography with light, dark, and system themes plus optional Dynamic Color
- Localized in **English** (`values/strings.xml`) and **Russian** (`values-ru/strings.xml`)

## Security

- Hardened XML parsing (`SafeXml`) across all OOXML, ODT/ODS/ODP, EPUB, and FB2 parsers (XXE / DTD disabled)
- Sandboxed `OfflineHtmlWebView` (JavaScript, file/content URLs, DOM storage, network loads, and arbitrary navigation disabled)
- Archive extraction checks for Zip Slip path traversal, zip-bomb size/entry limits, and free storage space (`StatFs`)
- File name validation on create/rename operations
- `android:allowBackup="false"` and `android:usesCleartextTraffic="false"`

## Build

Requirements: JDK 17, Android SDK 36.

```bash
./gradlew assembleDebug
```

## License

[MIT](LICENSE)
