# Cine Realm · 映界

[简体中文](README.md) · [Download APK](https://github.com/theores/cine-realm/releases/latest) · [Customize](https://github.com/theores/EcoHub/tree/cine-realm#readme)

Cine Realm is an independent Android client for self-hosted [EcoHub](https://github.com/theores/EcoHub) servers. One APK supports phones, tablets and Android TV running Android 5.0 (API 21) or later on 32-bit or 64-bit ARM. The app interface is in Chinese.

The standard build ships without servers, accounts or media. Use an instance you trust and only access material you are authorized to use. This project is unaffiliated with the EcoHub maintainers.

## Getting started

1. Install the APK from the latest stable release.
2. Enter the base URL of your server, such as `https://media.example.org`. On TV, a phone on the same trusted network can scan the sign-in code.
3. Sign in or choose guest access if the server permits it.

Browse movies and series, filter the library, search with a remote, resume playback and view channel schedules. Playback controls include speed, aspect ratio, on-screen comments, intro and outro skipping, and optional seek previews. Phones and tablets can cast to compatible DLNA receivers. Availability depends on the server, source and device.

<p><img src="docs/screenshots/setup.png" width="21%" alt="Connect to a server"> <img src="docs/screenshots/search.png" width="75%" alt="T9 keyboard on TV"></p>

## Development

Use JDK 17, Android SDK 35 and Build Tools 35.0.0. Run `./gradlew :app:assembleDebug` from the repository root. Release builds require a persistent signing key for updates. The Cine Realm branch of EcoHub builds branded clients via GitHub Actions and signs them locally. Never embed secrets in an APK.

[Build and release](docs/building.md) · [Customization](docs/customization.md) · [Privacy](docs/privacy.md) · [Contributing](CONTRIBUTING.md)

Licensed under [GPL-3.0-only](LICENSE). See [third-party notices](THIRD_PARTY_NOTICES.md) for bundled software.
