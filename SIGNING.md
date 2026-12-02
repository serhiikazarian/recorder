# Release signing

Android only installs an update over an existing app if both are signed with the
**same key**. Recorder therefore uses one permanent release key for every build.
This repository is public, so the key and its password are **never committed**:
`keystore.properties`, `*.jks`, `*.keystore` and `*.p12` are git-ignored, and the
build reads the key from outside the repo.

## The key

The key already exists. Do **not** generate another one: an APK signed with a
different key will not install over the current app without uninstalling it first.

| | |
|---|---|
| Keystore | `recorder-release.jks`, alias `recorder` |
| Created | 2026-12-02, valid until 2126 |
| Certificate SHA-256 | `D8:2A:98:60:A8:3D:17:61:5D:88:E8:34:E7:AA:A1:DA:02:49:65:ED:39:1E:BA:56:04:57:5F:A4:DE:EE:3F:AF` |

The fingerprint is public information (anyone can read it from the APK). It lets
you check that an APK was signed with the right key.

The keystore file and its `keystore.properties` (which holds the password) are kept
in the Claude project's private files, folder `signing/`.

## How a build picks up the key

`app/build.gradle.kts` looks for each setting in an environment variable first,
then in a properties file. The properties file is the one named by
`RECORDER_KEYSTORE_PROPERTIES`, or else `keystore.properties` in the project root.

| Environment variable | Property | Meaning |
|---|---|---|
| `RECORDER_KEYSTORE_PROPERTIES` | | Path to a `keystore.properties` file kept elsewhere |
| `RECORDER_KEYSTORE_FILE` | `storeFile` | Path to the keystore (`~/` allowed) |
| `RECORDER_KEYSTORE_BASE64` | `storeBase64` | The keystore itself as base64 text, for machines without the file |
| `RECORDER_KEYSTORE_PASSWORD` | `storePassword` | Keystore password |
| `RECORDER_KEY_ALIAS` | `keyAlias` | Defaults to `recorder` |
| `RECORDER_KEY_PASSWORD` | `keyPassword` | Defaults to the keystore password |

If no key is found, the release build falls back to the machine's debug key and
prints a warning. Add `-Precorder.requireReleaseKey` to turn that into an error,
which is what you want for any APK that goes on the phone.

### In a Claude cloud session of this project

```bash
RECORDER_KEYSTORE_PROPERTIES=/mnt/project-files/signing/keystore.properties \
  ./gradlew assembleRelease -Precorder.requireReleaseKey
```

### On your own computer

Download `recorder-release.jks` and `keystore.properties` from the project's
`signing/` folder into a folder **outside** the repo, for example
`~/recorder-signing/`. Edit `storeFile` in `keystore.properties` to the new path:

```properties
storeFile=/home/you/recorder-signing/recorder-release.jks
```

Then either copy that `keystore.properties` into the project root (it is
git-ignored), or point to it:

```bash
RECORDER_KEYSTORE_PROPERTIES=~/recorder-signing/keystore.properties \
  ./gradlew assembleRelease -Precorder.requireReleaseKey
```

### In CI (e.g. GitHub Actions)

Store these as encrypted secrets and pass them as environment variables:
`RECORDER_KEYSTORE_BASE64` (output of `base64 -w0 recorder-release.jks`) and
`RECORDER_KEYSTORE_PASSWORD`. The build decodes the keystore into `app/build/`,
which is never committed.

## Checking an APK

```bash
$ANDROID_HOME/build-tools/36.0.0/apksigner verify --print-certs \
  app/build/outputs/apk/release/app-release.apk
```

The `SHA-256 digest` line must match the fingerprint above. Also:
`./gradlew signingReport` shows which key each build type will use.

## Backing up the key

If the key is lost, the app can never be updated again in place: every future
version would need an uninstall first, and the app's list loses older recordings
(they stay on the phone in `Recordings/Recorder/`). If the key leaks, someone could
sign an "update" that your phone would accept.

Keep **at least two copies outside Claude**, each with both files
(`recorder-release.jks` and `keystore.properties`):

1. Your password manager, as an attachment (or a secure note with the password,
   plus the `.jks` file in encrypted storage).
2. An offline copy: an encrypted USB stick, or an encrypted archive
   (`7z a -p -mhe=on recorder-key.7z recorder-release.jks keystore.properties`)
   in personal cloud storage such as Google Drive.

Never put the key or password in this repository, an issue, a chat message, or
an unencrypted shared folder.

## Making a new key (only if the old one is lost)

A new key means uninstalling the app once on every device. Generate it outside
the repo:

```bash
keytool -genkeypair -v -storetype PKCS12 -keystore ~/recorder-signing/recorder-release.jks \
  -alias recorder -keyalg RSA -keysize 4096 -validity 36500 -dname "CN=Recorder"
```

Then update the fingerprint in this file and back the new key up as above.
