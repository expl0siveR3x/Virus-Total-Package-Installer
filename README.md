# VT Installer

An Android app that sits in the APK "install with" chooser, checks the file
against VirusTotal, shows the verdict, and then installs it. It **warns but
never blocks**: even a file with detections can still be installed after you
see the result.

## What it does

- Appears in the chooser when you tap an APK (also accepts `INSTALL_PACKAGE`,
  `SEND` and `SEND_MULTIPLE`), and can be set as the default APK handler.
- Hashes the APK locally (SHA-256) and looks the hash up on VirusTotal first, so
  known files never get uploaded and don't use upload quota.
- If VirusTotal has never seen the file, you're asked before it is uploaded —
  nothing leaves the phone without consent unless you enable auto-upload.
- Caches reports per SHA-256, so re-installing the same file is instant.
- Installs through one of three backends:
  - **Android installer** (`PackageInstaller`): no setup, but Android always
    shows its own confirmation dialog.
  - **Shizuku**: silent install via a user service running `pm install`, no
    dialog, no root.
  - **Root**: silent install via `su -c pm install`.
  - "Automatic" picks Shizuku → root → Android dialog, in that order.

## Build

Requirements: JDK 17, Android SDK with platform 35 and build-tools 35.0.0.

```bash
echo "sdk.dir=/path/to/android-sdk" > local.properties
./gradlew :app:assembleRelease
```

The APK is written to `app/build/outputs/apk/release/app-release.apk`.

`app/build.gradle.kts` signs release builds with `keystore.jks` using the
passwords in `keystore.properties`. Those files are committed on purpose so
every build (and your future updates) keeps the same signing identity. If you
publish this app anywhere, replace them with your own keystore and keep the
passwords out of version control.

The Gradle settings in `gradle.properties` are tuned for a phone-sized machine
(1.2 GB heap, one worker); raise them on a normal desktop.

## First run

1. Open the app, go to **Settings**.
2. Paste a free VirusTotal API key (virustotal.com → profile → API key) and
   press **Save key** → **Test key**.
3. To make it the default: open any APK, choose **VT Installer**, then pick
   "Always" (or set it under Android Settings → Apps → Default apps).
4. Optional: install [Shizuku](https://shizuku.rikka.app/), start it via
   wireless debugging, then grant VT Installer permission in Settings. Silent
   installs then work without root.

## Limitations

- Without Shizuku or root, Android's own install confirmation **cannot** be
  skipped by any third-party app; VT Installer can only remove its own extra
  tap.
- The free VirusTotal tier allows 4 requests/minute and 500/day, and uploads
  are capped at 32 MB. Uploaded files are stored by VirusTotal and shared with
  their partners; hash lookups upload nothing.
- A clean verdict means no engine flagged the file — it is not a guarantee.
  APK installers are a common malware vector, so stay sceptical of files from
  outside your usual sources.
- The API key is stored encrypted with an Android Keystore AES/GCM key in the
  app's private preferences.
