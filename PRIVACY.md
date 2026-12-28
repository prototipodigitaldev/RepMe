# RepMe Privacy Policy

**Effective date:** 2026-12-28

## Summary

- RepMe **has no servers of its own**. The developer does not receive any of your data.
- Your account, your history and your settings are stored **only on your phone**.
- The app talks directly to YouTube/Google to show you videos (and to play them on your TV if you cast), to GitHub to check for updates, and to two community services (SponsorBlock and Return YouTube Dislike), which only receive the video ID.
- RepMe has no analytics of its own, no crash reports and no ads.

## What is stored on your phone

- **Your YouTube session** (if you sign in): the access keys issued by Google. They are stored in the app's private storage, encrypted (AES-256-GCM) with a key kept in your phone's Android Keystore, and are never sent to the developer. You sign in on Google's official page; RepMe never sees your password.
- **Search and watch history**, subscriptions and lists the app needs in order to work.
- **Your settings** (language, region, autoplay, etc.) and some caches (for example, channel avatars).
- **A random ID for casting**, created the first time you cast. It identifies the app to YouTube and your TV as a remote control, and contains no account or phone data.

**How to delete it:**
- Search history: RepMe Settings, "Clear search history". You can also turn off saving it.
- Sign out: remove the account from the app's account picker.
- Everything: in Android, Settings, Apps, RepMe, Storage, "Clear data". Uninstalling the app also deletes it.

**Android backups:** the app turns off Android's automatic backup (`allowBackup="false"`), so Android does not copy the app's data to Google Drive, even if backup is turned on on your phone. Your session stays on this phone only.

## Services it connects to

- **YouTube / Google** (youtube.com, googlevideo.com, i.ytimg.com and Google servers): for videos, searches, thumbnails and sign-in. Google may receive your IP address and what you watch, as with any YouTube client. [Google Privacy Policy](https://policies.google.com/privacy)
- **Casting to a TV** (Google Cast and youtube.com): if your phone has Google Play services, opening the player starts Google's Cast library, which looks for Chromecast and Google TV devices on your local network. Only when you choose a TV, RepMe sends YouTube the video ID, the playback position, the TV's screen ID and the random casting ID, so the TV's YouTube app can play the video. RepMe does not send your account with this. The Cast library belongs to Google and may collect its own usage data under the [Google Privacy Policy](https://policies.google.com/privacy).
- **GitHub** (api.github.com and github.com): to find out whether there is a new version and download it from `prototipodigitaldev/RepMe`. No account data is sent. [GitHub Privacy Statement](https://docs.github.com/site-policy/privacy-policies/github-general-privacy-statement)
- **Third-party community services** inherited from SmartTube. The app sends them **the ID of the video** you are watching (never your account):
  - [SponsorBlock](https://sponsor.ajay.app) (sponsor.ajay.app): to skip sponsors and other segments. **On by default.**
  - [Return YouTube Dislike](https://returnyoutubedislike.com) (returnyoutubedislikeapi.com): to show an estimate of the dislikes. **On by default.**
  - DeArrow (sponsor.ajay.app): alternative titles and thumbnails. **Off by default**; only used if you turn it on.

  Each service has its own policy. They can see your IP address.
- **QR code for sharing:** if you generate a QR code for a video, the video's address is sent to api.qrserver.com to draw the code.
- RepMe does not connect to VirusTotal: it only reads the scan result included in the GitHub release.

## Permissions

- **Internet** and **network state**: to connect to the services above.
- **Notifications**: for playback controls and update notices.
- **Foreground service (playback) and wake lock**: so audio keeps playing with the screen off.
- **Install packages**: to install the RepMe update you accept. Android asks you to confirm.
- **Wi-Fi multicast**: to find and communicate with devices on your local network.
- **Storage, display over other apps and Bluetooth**: declared by SmartTube's shared code. RepMe mobile does not use them to collect data, and Android does not grant them without your action.

## What RepMe does not do

- It does not use analytics of its own or Firebase/Crashlytics in the mobile version. For Google's Cast library, see "Casting to a TV" above.
- It does not show its own or third-party ads.
- It does not sell or share your data; the developer does not receive it.
- It does not read your contacts, location, camera or microphone.

## Children

RepMe is not directed at children under 13 and does not collect anyone's data. Content and minimum age are governed by YouTube and Google.

## Changes and contact

If this policy changes, the date above will be updated. For questions, open an Issue: https://github.com/prototipodigitaldev/RepMe/issues

## Notice

RepMe is an **unofficial** client, not affiliated with Google or YouTube, based on [SmartTube](https://github.com/yuliskov/SmartTube). YouTube is a trademark of Google LLC.
