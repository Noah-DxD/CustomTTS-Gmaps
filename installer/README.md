# CustomTTS Setup

One offline installer for MicroG RE 7.3.0 and CustomTTS Gmaps Coverage11. The wrapper only asks Android to install the apps you need. Each app keeps its original package, signature and data. AniTTS and the voice pack are separate.

## Install on your phone

1. Use Android 10 or later. Allow about 2 GB of free space for the download, installation and temporary files. Android may need more space on some devices.
2. Check the SHA-256 of **CustomTTS-Gmaps-Setup.apk** against **SHA256SUMS.txt** supplied with the same build. Install Setup and open it. If you have the working car setup, leave it installed.
3. Review both cards. If you see **Both apps are installed**, skip to step 6. If the car display matters, read the [Android Auto notes](../README.md#android-auto) first. Phone installation alone cannot guarantee car recognition.
4. If prompted, tap **Open install settings**. Check the source says **CustomTTS Setup**. Allow this source temporarily and return to Setup. Keep Android security scanning enabled.
5. Tap **Install MicroG RE** and confirm the Android dialog. Wait for verification. Tap **Install CustomTTS Gmaps**, then confirm **Maps**. Keep the wizard open during preparation. If you cancel, you can reopen Setup to resume from the first missing app.
6. Once both cards are checked, turn off the temporary install permission under **Review install permission**, if shown. You may uninstall **CustomTTS Setup** to free space. Keep **MicroG RE** and **Maps** installed. Revoke any temporary install permission for your browser or file manager as well.
7. Open [AniTTS](https://github.com/Noah-DxD/AniTTS#installation), activate a Japanese voice pack, play a sample and follow [Connect the apps](../README.md#3-connect-the-apps). This installer doesn't include a voice, install a speech engine or change the Android Auto launcher.

## What Setup checks

- The wizard verifies the expected signer and version of each installed package. For the bundled version it checks the APK digest too. This matters because different Maps patches can have the same version code.
- The [pinned metadata](app/src/main/assets/payload.properties) includes the smaller official 7.3.0 microG variants for detection only. The installer always carries the universal APK with an icon.
- An older app signed by the expected key gets an explicit update option. Setup keeps newer signed versions. They may require separate compatibility testing.
- If an app has a different signer, an unrecognized build at the same version, or is disabled or unreadable, Setup stops. Check the installation before changing anything. Do not remove a working copy just to clear a warning.
- Each APK streams into a separate Android installation session. Setup checks its size and SHA-256 before committing it and requests Android confirmation. No background downloader, root, account or network permission is needed by Setup. External links open in your browser.

## Rebuild

Use JDK 17, Android SDK Platform 35, Build Tools 35.0.0 and the included Gradle 8.7 wrapper. Run commands from this directory. Keep both inputs out of Git.

| Source | Save as |
| --- | --- |
| [microg-7.3.0.apk from the upstream 7.3.0 release](https://github.com/MorpheApp/morphe-microg/releases/download/7.3.0/microg-7.3.0.apk) | `payload/microg.apk` |
| [CustomTTS-Gmaps-Coverage11.apk from v1.0.0](https://github.com/Noah-DxD/CustomTTS-Gmaps/releases/download/v1.0.0/CustomTTS-Gmaps-Coverage11.apk) | `payload/maps.apk` |

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:lintRelease :app:assembleRelease
```

The build refuses missing or mismatched inputs. The release output is `app/build/outputs/apk/release/app-release-unsigned.apk`. Sign with the dedicated Setup key using Android Build Tools. Never sign the nested APKs again. The debug build has an independent package ID ending in `.debug`.

Run the verifier with Python 3.9+ and the trusted SHA-256 fingerprint of the **Setup signing certificate**. This is different from the file checksum. The initial local signing certificate fingerprint is `f14727ad78582159a4a9778a253c70bb1cd56336c8aabfc4850224d983282ac3`.

```powershell
python verify_bundle.py .\CustomTTS-Gmaps-Setup.apk "$env:ANDROID_HOME\build-tools\35.0.0" f14727ad78582159a4a9778a253c70bb1cd56336c8aabfc4850224d983282ac3
Get-FileHash .\CustomTTS-Gmaps-Setup.apk -Algorithm SHA256
```

Before updating an input, verify the upstream release, supported package, signing key, version code and notices. Update the pins and tests together. Keep the standalone client available for existing installations.

## Verification record

- Five JVM tests cover valid and corrupt streams, installed variants, version rules, installation order and conflicts.
- A clean Android 14 emulator completed both installs. The debug run covered cancellation and retry. The signed release resumed after a restart between steps. Removing Setup left both APKs byte-identical to their inputs and Maps opened.
- The signed installer on the Android 15 Galaxy A54 recognized both existing packages without requesting installation access. The S25 Ultra was checked by package hashes only.
- Still unverified with this installer are physical Android Auto, live route playback, upgrades from older signed packages, and clean installation on a Samsung phone. Preserve the existing working car setup until a separate test phone is available.

## Distribution

The installer contains the full Maps APK. Keep it private pending distribution permission.

| Component | Source and notices |
| --- | --- |
| Coverage11 | The signed client is unchanged. The [license](../LICENSE) and [Morphe notice](../NOTICE) for the applicable patch source are under `assets/notices/maps/`. |
| MicroG RE 7.3.0 | The unmodified [upstream APK](https://github.com/MorpheApp/morphe-microg/releases/tag/7.3.0) retains its own notices. Setup includes the [Apache 2.0 license](app/src/main/assets/notices/microg/LICENSE) and the [additional license texts](app/src/main/assets/notices/microg) from that tag. |
| Gradle 8.7 | Build tooling only. The wrapper ships with this repository. See the [distribution license](gradle/LICENSE) and [notice](gradle/NOTICE). |

The [bundle verifier](verify_bundle.py) checks the embedded notices against their source copies, in addition to the package names, signatures, versions and file hashes. Verify an older signed bundle from the corresponding source revision.
