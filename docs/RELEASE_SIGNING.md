# Release Signing

## Current identity (0.9.0 and later)

| Item | Value |
| --- | --- |
| Keystore | `E:\tools\AndroidBuild\keystore\echoplus-0.9.0-release.jks` (outside the repository) |
| Credentials file | `E:\tools\AndroidBuild\keystore\echoplus-0.9.0-credentials.txt` (outside the repository; never printed) |
| Key alias | `echoplus` |
| Certificate DN | `CN=Echo Music Plus, OU=Release, O=NovaCraft, C=US` |
| Certificate SHA-256 | `0abf62b96147664b8ddcfc45e094f2d86b736d599b2eaf0b68f9e738ab1771c5` |
| APK signer verified with | `apksigner verify --print-certs` (build-tools 35.0.0) |

The same key must be reused for every future release. Never generate a new key per APK.
Published releases with this identity: `v0.9.0` through `v0.9.4`
(`Echo-Music-Plus-<version>-release.apk` on the GitHub release page).

## Using it

The Gradle build reads these environment variables (see `app/build.gradle.kts`):

```
ECHOPLUS_KEYSTORE, ECHOPLUS_KEYSTORE_PASSWORD, ECHOPLUS_KEY_ALIAS, ECHOPLUS_KEY_PASSWORD
```

They are stored in the credentials file above and loaded locally without being echoed:

```powershell
Get-Content 'E:\tools\AndroidBuild\keystore\echoplus-0.9.0-credentials.txt' | ForEach-Object {
  $kv = $_ -split '=',2
  Set-Item -Path ("env:" + $kv[0]) -Value $kv[1]
}
```

Then `gradle assembleRelease`. Verify the result:

```powershell
& '<sdk>\build-tools\35.0.0\apksigner.bat' verify --print-certs app-release.apk
```

The printed SHA-256 must match the table above.

## Installing over existing builds

The `v0.8.1` APK was a **debug** build with the debug certificate. Android refuses to update an
app across different signing certificates, so switching to the 0.9.0 release identity requires a
**one-time uninstall** (or a data migration tool) before installing. After that, every future
release signed with this key installs as an update.

## Rules

- Never commit the keystore or the credentials file.
- Never print passwords in logs, reports or chat.
- Back up the keystore and credentials securely; losing them makes future updates impossible.
