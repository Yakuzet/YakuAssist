# Updater (`com.yaku.assist.update`)

The updater's code lives only under `app/src/main/java/com/yaku/assist/update/`:

| File | Contents |
|---|---|
| `Releases.kt` | The list of tracked apps (`UpdateApps.all`), reading GitHub Releases, version comparison |
| `Installer.kt` | Download, signature check, `PackageInstaller` session, `InstallResultReceiver` |
| `Updater.kt` | Public interface: `check`, `update`, `checkAndInstallAll` |
| `UpdatesScreen.kt` | The Apps tab: installed and latest versions, install, update, open, backup |

Each app is downloaded from the Releases page of its own public GitHub repository (Yakuzet/lamp-control, magicube, sTV-remote, YakuAssist). Release tags look like `v<version>` and each release contains an `.apk` file.

## Network

The Apps tab is the only part of the assistant that uses the internet. Its only traffic is `api.github.com` and GitHub's APK download addresses. Voice and commands never leave the phone.

## Manifest entries

```xml
<uses-permission android:name="android.permission.INTERNET" />
<uses-permission android:name="android.permission.REQUEST_INSTALL_PACKAGES" />
<!-- Android 12+: update apps the assistant installed without asking (needed when targeting API 33+) -->
<uses-permission android:name="android.permission.UPDATE_PACKAGES_WITHOUT_USER_ACTION" />
```

Under `<queries>`, so Android 11+ lets the assistant see the other apps' versions and installers:

```xml
<package android:name="com.lamba.app" />
<package android:name="com.magicube.app" />
<package android:name="io.github.stvremote.stv_remote" />
```

Under `<application>`:

```xml
<receiver
    android:name=".update.InstallResultReceiver"
    android:exported="false" />
```

No FileProvider is needed: the APK is written straight into the `PackageInstaller` session and kept temporarily under `cacheDir/updates/`.

No extra dependencies: Compose material3, coroutines, and Android's own `org.json` and `HttpURLConnection`. Release builds must be signed with the same key as the other apps, because the updater only installs APKs signed with the assistant's key.

## Usage
- **Apps tab:** shows each app, installs missing ones, updates installed ones and shows download progress.
- **Voice command** ("uygulamaları güncelle", "update the apps"): calls `checkAndInstallAll(context)` and reads the returned sentence aloud. It only updates installed apps; it does not install new ones. If the assistant itself is being updated, it says so and the install starts 6 seconds later.
- To track a new app, add a line to `UpdateApps.all` and a `<package>` to `<queries>`.

## Confirmation behavior (Android rules)
- For each app the assistant installs or updates for the first time, Android asks for confirmation **once**: the app may have been installed by another installer before, and the user must allow "Install unknown apps" once.
- After that, the assistant is the app's installer of record. On Android 12+, `setRequireUserAction(USER_ACTION_NOT_REQUIRED)` lets updates install **without confirmation**, including the assistant's own updates.
- The confirmation screen opens directly when the assistant is in the foreground. From the background (for example after a voice command) Android may block it; the result is then "waiting for confirmation" and it stops waiting after 5 minutes.
- An app should not be managed by two updaters at once (for example Obtainium and the assistant). Silent updates only work for whichever installed it last; the other gets a confirmation every time.
