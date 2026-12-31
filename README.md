# CustomTTS Gmaps

Play prepared Japanese navigation instructions in a custom voice using [AniTTS](https://github.com/Noah-DxD/AniTTS). When a recording matches a direction, the client plays it. Otherwise, Maps handles the instruction using its own fallback voice. The voice library works offline. Maps may still require an internet connection.

**Private research build · Coverage11**
Keep this repository and its release files private. Public distribution is pending permission from Google. Do not mirror the APK or share it outside the authorized test group.

## What you need

| Component | Tested configuration |
| --- | --- |
| Phone | Samsung Galaxy S25 Ultra, Android 17, ARM64 |
| Maps client | Coverage11 based on Maps 26.44.06.1006895251 |
| Voice player | Private AniTTS navigation build with a Japanese `.anv` library |
| Supporting services | Compatible MicroG-RE setup, version 7.3.0 on the test phone |
| Optional car display | Factory wired Android Auto in a 2021 Audi Q2 |

The APK contains the modified Maps client only. It does not include AniTTS, MicroG-RE or a voice library. The separate AniTTS 0.10.0 public beta still needs end-to-end testing with this client.

## Set up the phone

1. **Get the client.** Sign in with an authorized GitHub account and open the [Coverage11 release](https://github.com/Noah-DxD/CustomTTS-Gmaps/releases/tag/coverage11). Download `CustomTTS-Gmaps-Coverage11.apk` and `SHA256SUMS.txt`. The source archives do not contain the APK.
2. **Verify the file.** In PowerShell, run `Get-FileHash .\CustomTTS-Gmaps-Coverage11.apk -Algorithm SHA256` and compare the result with the checksum file. Stop if the values differ.
3. **Install the APK** using the Android installer on an authorized test device. Keep Android security checks enabled. If Android reports a signing conflict, stop and check the existing build before removing anything. The client uses `app.morphe.android.apps.maps` and can appear under the same Maps label as the official app.
4. **Prepare a voice.** Use an existing Japanese `.anv` file or make one with [AniTTS Studio for Windows](https://github.com/Noah-DxD/AniTTS-Studio/releases). Use only recordings you have permission to reproduce. In AniTTS, choose **Navigation → Voices → Add from a file**. Select the library, activate it and preview a recording.
5. **Connect the apps.** Stay in Navigation mode. If your AniTTS build offers **Home → Maps integration → Allow Maps access**, verify the client before granting access. The earlier private build identifies the client by package name.
6. **Check guidance.** Open the modified Maps client. Set the app language and guidance voice to Japanese, keep speech speed at 100% and enable spoken directions. While parked, check a familiar instruction with a known recording. Keep the fallback voice available.

## Android Auto

First confirm playback on the phone. While parked, connect the phone to the vehicle, open the car launcher and select the modified Maps client if available. If two apps share the Maps label, check the package in the phone’s app information. Confirm a known custom recording through the car speakers before relying on the setup.

The owner confirmed custom speech over wired Android Auto in the Audi Q2. An earlier installation was absent from both car launchers. Wireless playback on the aftermarket receiver remains unconfirmed. Phone installation alone does not guarantee Android Auto eligibility.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| AniTTS cannot find Maps | Confirm the package name and that both apps use the same Android profile. Stock Maps alone cannot use this library. |
| Map, location or search fails | Check the compatible services setup, connectivity and location permission before diagnosing speech. |
| Preview works but directions use the standard voice | Check the active library, Navigation mode, Japanese guidance and client access. An instruction missing from the library can use fallback. |
| Client missing from the car | Use supported navigation. Record the phone, Android Auto version and connection type. A desktop emulator result does not guarantee physical compatibility. |
| Wrong, delayed or silent guidance | Stop using the custom voice and return to standard navigation. Review the recording while parked. |

To revert, select official Maps and revoke access in AniTTS where available. Back up any local data before uninstalling the modified client. Do not post personal routes, account details, recordings or device identifiers in reports.

## Source and distribution

The Kotlin adapter updates an existing Phase 9 research client. The Java extension handles recording requests, upcoming instructions and departure caching. This snapshot requires the separate research build environment and cannot rebuild the client from stock Maps on its own.

[LICENSE](LICENSE) and [NOTICE](NOTICE) cover the applicable patch source. They do not grant rights to Google Maps. This independent project is not affiliated with or endorsed by Google. Before any future public launch, confirm the scope of written permissions for all components and review the release assets separately. Keep this archive private.

Generated speech can be inaccurate or incomplete. Follow road signs, traffic laws and actual conditions. Configure and troubleshoot only while parked.
