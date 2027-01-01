# CustomTTS Gmaps

A modified Google Maps client that plays Japanese directions in a voice you made with [AniTTS](https://github.com/Noah-DxD/AniTTS).

**[Download the Coverage11 APK](https://github.com/Noah-DxD/CustomTTS-Gmaps/releases/download/coverage11/CustomTTS-Gmaps-Coverage11.apk)** · [Installation](#installation) · [AniTTS for Android](https://github.com/Noah-DxD/AniTTS#installation) · [AniTTS Studio for Windows](https://github.com/Noah-DxD/AniTTS-Studio#installation) · [Releases](https://github.com/Noah-DxD/CustomTTS-Gmaps/releases)

**Coverage11** · [Download SHA256SUMS.txt](https://github.com/Noah-DxD/CustomTTS-Gmaps/releases/download/coverage11/SHA256SUMS.txt) · [Android Auto setup](#android-auto)

You'll need [AniTTS](https://github.com/Noah-DxD/AniTTS#installation) and a Japanese voice pack on your phone. If you can already play a sample, [skip to installing Maps](#2-install-coverage11).

## Why I built it

I could play a whole library of directions in AniTTS, but the moment I started a route, Google Maps went back to its own voice. Changing the default speech engine on Android didn't change that.

This is the part that connects the two apps. When Maps asks for a direction, AniTTS looks for a recording in the active voice pack. If it finds one, you hear your custom voice. If it doesn't, Maps can still give you the direction in its usual voice.

## Features

- Play prepared Japanese directions without waiting for a speech model at each turn.
- Look up upcoming instructions and keep departure audio ready.
- Switch packs or change how often the wording varies in AniTTS without reinstalling Maps.

The recordings work offline. Maps may still need an internet connection for the route.

## What I've tested

| Component | Tested configuration |
| --- | --- |
| Phone | Samsung Galaxy S25 Ultra, Android 17, ARM64 |
| Maps client | Coverage11 based on Maps 26.44.06.1006895251 |
| Voice player | Private AniTTS navigation build with a Japanese `.anv` library |
| Supporting services | Compatible MicroG-RE setup, version 7.3.0 on the test phone |
| Optional car display | Factory wired Android Auto in a 2021 Audi Q2 |

I heard the custom voice through the Audi's speakers with this setup. I haven't verified the public AniTTS 1.0.0 build end to end with Coverage11 or confirmed wireless playback on the aftermarket receiver.

## Installation

Install AniTTS and a Japanese voice pack on the same Android profile as Maps. Windows is optional.

- **CustomTTS-Gmaps-Setup.apk** bundles MicroG RE and Maps. If you have this installer, use the [Setup guide](installer/README.md) instead of step 2 below. Skip an app if Setup already shows it as verified.
- **CustomTTS-Gmaps-Coverage11.apk** is the standalone Maps client linked above. Use it if you have compatible services installed already.

### 1. Get a voice playing in AniTTS

1. If your private AniTTS build already works, keep it. It can conflict with the public build because both use the same Android provider. Read the [upgrade notes](https://github.com/Noah-DxD/AniTTS/blob/main/docs/SETUP.md#moving-from-an-earlier-version) before changing anything.
2. On a new phone, follow the [AniTTS installation guide](https://github.com/Noah-DxD/AniTTS#installation). If you already have a Japanese `.anv` file, put it in **Downloads** and skip to step 4.
3. To make a pack, use [Studio on your phone](https://github.com/Noah-DxD/AniTTS/blob/main/docs/SETUP.md#make-a-library-on-android) or [AniTTS Studio on Windows](https://github.com/Noah-DxD/AniTTS-Studio#create-your-first-voice-pack). Use a voice you have permission to reproduce. Review the directions. On Android, choose **Install** and **Use this voice in Navigation**. On Windows, choose **Export approved .anv** and [copy the file to your phone](https://github.com/Noah-DxD/AniTTS-Studio#play-the-pack-on-android).
4. If you already activated a pack on the phone, skip to step 5. Otherwise, in AniTTS, tap **Set up Navigation** or **Home → Switch to Navigation**. Open **Voices → Add from a file → Choose a file**. Pick the `.anv` file from **Downloads**, choose an edition and tap **Install**.
5. Check the active voice on **Home**. To change it, tap **Voices → Manage → Use this voice**. Try **Home → Play a sample**. Once you hear the right voice, leave AniTTS in Navigation mode.

### 2. Install Coverage11

**Using Android Auto?** Read the [Android Auto installation notes](#android-auto) before choosing how to install the verified APK. The regular installer in step 4 worked for phone playback but the client didn't appear in my car.

1. Confirm your phone has the compatible services listed [above](#what-ive-tested). Download [CustomTTS-Gmaps-Coverage11.apk](https://github.com/Noah-DxD/CustomTTS-Gmaps/releases/download/coverage11/CustomTTS-Gmaps-Coverage11.apk) and [SHA256SUMS.txt](https://github.com/Noah-DxD/CustomTTS-Gmaps/releases/download/coverage11/SHA256SUMS.txt) into the same folder. You can also find both under **Assets** on the [Coverage11 release page](https://github.com/Noah-DxD/CustomTTS-Gmaps/releases/tag/coverage11).
2. To check the download on Windows, open the folder in File Explorer, type **powershell** in the address bar and press Enter. Run `Get-FileHash .\CustomTTS-Gmaps-Coverage11.apk -Algorithm SHA256`. Compare the hash with the APK entry in `SHA256SUMS.txt`. Stop if they differ.
3. If you downloaded the APK on a PC, unlock the phone, connect a USB data cable and select **File transfer** on the phone. Copy the APK to **Internal storage → Download**.
4. On the phone, open **Files → Downloads**, tap the APK and choose **Install**. Keep Android security checks enabled. If Android reports a signing conflict, stop and check the existing build before removing anything.
5. Make sure you're opening the right app. Both clients can appear as **Maps**. The package for Coverage11 is `app.morphe.android.apps.maps`.

### 3. Connect the apps

1. Open **AniTTS → Home → Maps integration** and look for **Client detected**. Verify the source, package and signing fingerprint with the provider before choosing **Allow Maps access**. The older private build identifies the client by package name and may lack this button.
2. In Coverage11, set the app language and guidance voice to Japanese. Set speech speed to **100%**, unmute spoken directions and keep the fallback voice available.
3. While parked, use a preview or a supported simulated route to try a direction you know is in your pack. Check playback on AniTTS Home if available. Hearing the usual Maps voice for a missing recording is expected.

## Android Auto

AniTTS runs on your phone. The app you're looking for on the car screen is **CustomTTS Gmaps**. You don't install an APK on the car itself.

When I installed the modified Maps APK with the normal Android installer, it worked on my phone but **only the official Maps app appeared in Android Auto**. I used **UnknownAuto** for the Maps APK in the setup that worked over USB in my 2021 Audi Q2.

**[Installation guide](https://github.com/GitMag/UnknownAuto#install-unknownauto)** · UnknownAuto on GitHub

The guide covers UnknownAuto and [Shizuku](https://github.com/RikkaApps/Shizuku). Review the permissions they request before proceeding. AniTTS itself needs neither tool.

1. On your phone, check that the custom voice plays in the modified Maps app.
2. With the car parked, connect the phone and open the Android Auto app launcher. Look for the modified Maps app.
3. If it appears, open it and check that you hear a familiar instruction through the car speakers. If you only see the official Maps app, use a supported navigation app.

I used a private AniTTS build on a Galaxy S25 Ultra. I haven't verified this with public AniTTS 1.0.0 or a wireless connection.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| AniTTS cannot find Maps | Confirm the package name and that both apps use the same Android profile. Stock Maps alone cannot use this library. |
| Map, location or search fails | Check the compatible services setup, connectivity and location permission before diagnosing speech. |
| Preview works but directions use the standard voice | Check the active library, Navigation mode, Japanese guidance and client access. An instruction missing from the library can use fallback. |
| Client missing from the car | Use supported navigation. Record the phone, Android Auto version and connection type. A desktop emulator result does not guarantee physical compatibility. |
| Wrong, delayed or silent guidance | Stop using the custom voice and return to standard navigation. Review the recording while parked. |

To revert, select official Maps and revoke access in AniTTS where available. Back up any local data before uninstalling the modified client. Do not post personal routes, account details, recordings or device identifiers in reports.

## Special thanks

- **Maps integration** · [FangKampanat’s gmaps-patches](https://github.com/fangkampanat/gmaps-patches), [Morphe](https://github.com/MorpheApp/morphe-patches), [bearinmindcat](https://github.com/bearinmindcat/morphe-patches) and [JohninNL’s Dutch App Patches](https://codeberg.org/JohninNL/nl-morphe-patches)
- **Google services compatibility** · [microG](https://github.com/microg/GmsCore), [ReVanced GmsCore](https://github.com/ReVanced/GmsCore) and [Morphe microG, formerly MicroG-RE](https://github.com/MorpheApp/morphe-microg)
- **Android Auto testing** · [GitMag’s UnknownAuto](https://github.com/GitMag/UnknownAuto) and [Shizuku](https://github.com/RikkaApps/Shizuku)

## Source and distribution

The Kotlin adapter updates an existing Phase 9 research client. The Java extension handles recording requests, upcoming instructions and departure caching. This snapshot requires the separate research build environment and cannot rebuild the client from stock Maps on its own.

[LICENSE](LICENSE) and [NOTICE](NOTICE) cover the applicable patch source. They do not grant rights to Google Maps. This independent project is not affiliated with or endorsed by Google.

Generated speech can be inaccurate or incomplete. Follow road signs, traffic laws and actual conditions. Configure and troubleshoot only while parked.
