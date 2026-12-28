<p align="center">
  <img src="docs/logo.png" width="96" alt="RepMe logo">
</p>

<h1 align="center">RepMe</h1>

<p align="center">
  Unofficial client for watching videos and listening to music on your Android phone.
</p>

> RepMe is an independent project. **It is not affiliated with Google or YouTube.**

## What it is

RepMe is a fork of [SmartTube](https://github.com/yuliskov/SmartTube) adapted for Android phones. [SmartTube](https://github.com/yuliskov/SmartTube) was built for TVs; here the interface is touch-based and designed for one-handed use. The app's code lives in the `smarttubemobile` module.

**RepMe focuses mainly on music:** listening, repeating and building what plays next. The rest of the app (videos, Shorts, subscriptions) keeps getting updates, but the main new features will be about music.

## Screenshots

<p align="center">
  <img src="docs/capturas/06-musica-inicio.png" width="240" alt="Music home">
  <img src="docs/capturas/01-musica.png" width="240" alt="Music search">
  <img src="docs/capturas/02-reproductor-musica.png" width="240" alt="Music player">
</p>
<p align="center">
  <img src="docs/capturas/03-inicio.png" width="240" alt="Home">
  <img src="docs/capturas/04-barra-lateral.png" width="240" alt="Side menu">
  <img src="docs/capturas/05-reproductor-video.png" width="240" alt="Video player">
</p>

## Main features

- Home screen with search (suggestions and history), a **You** tab and a side menu with Subscriptions and History.
- **Music** mode in the bottom bar, with a mini player and an "Up next" tab.
- A player that slides up and down within the home screen, with subtitles, quality, speed and audio track.
- Background playback, with controls in the notification and on the lock screen.
- **Cast** button in the player, to watch the video on your Chromecast or Google TV.
- Shorts and live chat.
- Mobile-friendly sign-in and multiple accounts.
- **Settings** screen: light, dark or system theme; video and audio quality; autoplay; double tap to seek; subtitle style; language and region; pause or clear history.
- Pull down to refresh.
- Built-in, verified updater (see below).

## RepMe, SmartTube and NewPipe

All three are free, open source and ad-free. They are made for different uses:

| | RepMe | [SmartTube](https://github.com/yuliskov/SmartTube) | [NewPipe](https://github.com/TeamNewPipe/NewPipe) |
|---|---|---|---|
| Made for | Android phones | Android TVs and TV boxes | Android phones and tablets |
| Main focus | Music, plus regular videos | Watching videos on a TV | Lightweight player for several services |
| Google account sign-in | Yes, optional | Yes, optional | No, subscriptions are kept in the app |
| SponsorBlock | Yes | Yes | No |
| Background playback | Yes | Yes | Yes |
| Casting | Sends videos to Chromecast and Google TV | Receives videos cast from a phone | Opens videos in Kodi |
| Downloads videos and audio | No | No | Yes |
| Other services | No, YouTube only | No, YouTube only | PeerTube, SoundCloud, Bandcamp, media.ccc.de |
| On F-Droid | No | Yes | Yes |

- **Watching on a TV?** Use SmartTube.
- **Want downloads, or no Google account at all?** NewPipe is a better fit.
- **Want your account, your music and SponsorBlock on your phone?** That is what RepMe is for.

## How to install

1. Open the [latest release](https://github.com/prototipodigitaldev/RepMe/releases/latest).
2. Download **only one** APK, depending on your phone:
   - `RepMe-ststable-arm64-v8a-release.apk`: for almost all current phones (64-bit processor). If you're not sure which one to pick, try this one first.
   - `RepMe-ststable-armeabi-v7a-release.apk`: for older or 32-bit phones.
3. Open the downloaded file. Android will ask you to allow installing apps from that source (for example, from your browser or from "Files"): enable the permission for that case only.
4. Confirm the installation.

If your phone says it can't install the APK, try the other one.

### With Obtainium

[Obtainium](https://github.com/ImranR98/Obtainium) installs apps straight from their releases page and tells you when there is a new version.

1. In Obtainium, tap **Add app**.
2. In **App source URL**, paste `https://github.com/prototipodigitaldev/RepMe`.
3. Tap the **+** button to the right of the address. Leave all the options below as they are: Obtainium picks the right APK for your phone.
4. The RepMe page opens. Tap **Install** there.

## How the updater works

The app checks for new versions on its own. You decide whether to install them.

- **What it checks:** only the latest release of this GitHub repository, and the `update.json` file it includes.
- **When:** at most every 12 hours, when you open the app. You can also tap "Check for updates" in Settings.
- **What it requires before offering you a version:** it must be newer than the installed one, VirusTotal must report it clean (0 malicious and 0 suspicious), and there must be an APK for your phone's processor with its sha256.
- **Allowed domains:** only `https` to `github.com`, `api.github.com`, `objects.githubusercontent.com` and `release-assets.githubusercontent.com`. Every redirect is checked; if one leaves that list, the download stops (5 redirects at most).
- **When you tap "Update":** it downloads the APK and checks its sha256 against `update.json`. Then it verifies that it is the RepMe app, that its version is newer, and that it is signed with the certificate pinned in the app (SHA-256 `07ce3d20…dfdf4e8`). Only then does it hand it to the Android installer, which asks you to confirm.
- If anything fails or doesn't match, nothing is installed.

## VirusTotal

The `scripts/publicar-release.ps1` script uploads every APK to [VirusTotal](https://www.virustotal.com) before publishing. If any engine flags it as malicious or suspicious, the release is not published. When it comes back clean, the release notes include the result and a link for each APK.

To check it yourself:

- Compute the sha256 of the downloaded APK (on Windows: `Get-FileHash file.apk -Algorithm SHA256`).
- Paste it into the search box on virustotal.com, or open `https://www.virustotal.com/gui/file/<sha256>`. You can also upload the APK from the "File" tab.
- The sha256 must match the one in `update.json`, which is attached to the release.

## Privacy

RepMe has no servers of its own and the developer receives no data from you. What is stored on your phone, which services the app connects to and what each permission is for are explained in the [privacy policy](PRIVACY.md).

## License

[MIT](LICENSE). Copyright (c) 2020-present yuliskov.

## Credits

- [SmartTube](https://github.com/yuliskov/SmartTube), by yuliskov and contributors: the foundation of this whole project.
- [ExoPlayer](https://github.com/google/ExoPlayer) for playback, [Glide](https://github.com/bumptech/glide) for thumbnails, [RxJava](https://github.com/ReactiveX/RxJava) and the AndroidX libraries.

## Support the project

RepMe is free and open source. If you find it useful and want to help it keep growing, you can support its development with a donation:

- [Ko-fi](https://ko-fi.com/prototipoimperfecto)
- [Cafecito](https://cafecito.app/clauxito)
