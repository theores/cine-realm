<p align="center"><img src="app/src/main/res/drawable/brand_logo.webp" width="84" alt="Cine Realm"></p>

<h1 align="center">映界 · Cine Realm</h1>

<p align="center">Your EcoHub library and live channels on phones, tablets, TVs and projectors.</p>
<p align="center"><a href="https://github.com/theores/cine-realm/releases/latest"><b>Download for Android</b></a> · <a href="CHANGELOG.md">Release notes</a> · <a href="README.md">简体中文</a></p>

![Home on an Android projector](docs/screenshots/k4-home.png)

Cine Realm is an independent Android client for [EcoHub](https://github.com/theores/EcoHub). Sign in to the same site to pick up a film where you left off, or start directly on your last live channel. You need access to a site that provides the content. The standard app includes no servers, accounts or streams.

## Connect a device

1. Install the APK from [Releases](https://github.com/theores/cine-realm/releases/latest) on an ARM device running Android 5.0 or later. Both 32-bit and 64-bit ARM devices use the same package.
2. Enter your full site address, such as `https://media.example.org`. If you installed the client from your site's download page, the address is already bound to that site.
3. Sign in with your account or use guest access where available. For a site login QR code, scan it with your phone and confirm the device in the browser. Local network pairing requires both devices on the same LAN.

## Watching on TV

| Library | Live channels |
| --- | --- |
| ![Library filters and posters](docs/screenshots/k4-library.png) | ![Channel guide](docs/screenshots/k4-live.png) |
| Filter by category, region and year. Return from a title to resume browsing at the same position. | Switch channel groups and see what's on now. Guide availability depends on your site. |

Captured on a K4 projector running Android 5.0 at 1280 × 720 with Cine Realm v1.0.26. Titles and channels come from the connected site.

Use Up and Down to navigate the sidebar, OK to select a section and Right to enter it. Search supports T9 input. During playback you can switch sources, adjust speed, choose an aspect ratio and configure timed comments. Enable direct live startup in settings to open your last channel on launch.

## Updates and support

Check for updates in the profile tab. The app verifies the package and signing certificate before Android prompts you to install. For site-bound installs, update in the app or through the original site.

For [issue reports](https://github.com/theores/cine-realm/issues), include the device model, Android release, app version and steps to reproduce. Remove account details, tokens and sign-in codes from screenshots.

## Build

Use JDK 17, Android SDK 35 and Build Tools 35.0.0. Run `./gradlew :app:assembleDebug` from the repository root.

[Build and sign](docs/building.md) · [Contribute](CONTRIBUTING.md) · [Privacy](docs/privacy.md) · [GPL-3.0-only](LICENSE) · [Third-party notices](THIRD_PARTY_NOTICES.md)
