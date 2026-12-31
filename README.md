# CustomTTS Gmaps

Experimental Android navigation speech integration for [AniTTS](https://github.com/Noah-DxD/AniTTS). The client asks AniTTS for prepared voice recordings matching Japanese directions. Missing recordings leave playback to the navigation client.

## Source snapshot

This repository tracks the Coverage11 adapter for Maps 26.44.06.1006895251. The Kotlin patch updates an existing Phase 9 research client. The Java extension handles playback requests, upcoming instructions and departure caching. Building requires the separate compatible research client and Morphe build environment. This snapshot cannot patch a stock installation on its own.

No Google Maps APK, signing keys, route captures or voice libraries are included. Installing AniTTS alone does not change stock Maps.

## Compatibility

- The owner confirmed custom speech over factory wired Android Auto in a 2021 Audi Q2 with a Galaxy S25 Ultra and the private AniTTS build.
- Wireless Android Auto on an aftermarket receiver remains unconfirmed after the installation change. The earlier configuration was rejected.
- The separate AniTTS public beta identity still needs integration testing.

Configure and test while parked. Generated instructions can be wrong or late. Follow traffic rules, signs and road conditions.

## Attribution

See [LICENSE](LICENSE) and [NOTICE](NOTICE) for the Morphe-based source. This independent project is not affiliated with Google.
