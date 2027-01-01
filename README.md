# Novex Player

Offline video player for Android 8 and newer (`com.asim.novexplayer`). Java, Media3 (ExoPlayer) 1.8, no ads, no tracking.
Until 3.0 its name was "Smooth Player"; the folder of the source and the Java package keep the old names.
Rebuilt from the 1.2 APK, because its source was not available.

| File | What it does |
| --- | --- |
| `MainActivity`, `RowAdapter`, `Library`, `Thumbs` | video library: folders, list, search, sort, thumbnails, share / rename / delete, recycle bin, playlists |
| `PlayerActivity` | the player screen, menus, life cycle, errors |
| `SettingsActivity` | the settings; `PlayerActivity.changed()` takes a change over in an open player |
| `Options`, `Panel` | lines with icons, values and switches, and the menu that slides in with them |
| `SubtitleLook` | size, color and place of subtitles, in the player and in the preview |
| `SteadyVideo` | the video renderer: keeps videos even (works around faults of Media3 1.8, see there before an update) |
| `Gestures` | swipes, double tap, hold, pinch |
| `SeekIndex`, `SeekFixer` | files that cannot seek: makes the missing index, or else a copy that has one |
| `Episode` | reads the series and the episode number from the name of a file, for the order |
| `PlaybackService` | sound in the background and the media notification |
| `AudioFx` | volume boost and equalizer |
| `SoundShaper` | night sound, mono, one side only |
| `Picture` | turned, mirrored or recoloured video |
| `Screenshot` | saves the picture of the video |
| `Saver`, `SaveService` | saves a part of the video, or only its sound, as a new file, also after the app has left the screen |
| `DelayedSound`, `DelayedText` | sound and subtitles later or earlier than the picture |
| `PrivateActivity`, `Vault`, `Finger`, `PrivatePlayerActivity` | the private folder: lock and list, files and PIN, fingerprint, its player |
| `Sealed`, `SealedSource`, `SealedPicture`, `Sealer` | Novex-only videos: the encrypted file format (described there), playing them, their thumbnails, making them |
| `Novex` | the folder "Novex videos" |
| `Copier` | copies into another folder |
| `Transfer`, `SendActivity`, `ReceiveActivity` | videos from phone to phone |
| `App` | start of the app, light or dark theme (colors: `values`, `values-night`) |
| `Store` | settings, watched positions, added subtitles, bookmarks, favourites, playlists, hidden folders, intro and credits |

## Build

Needs JDK 17+ and the Android SDK (platform 36).

    KEYSTORE=/path/smooth-player.jks KEYPASS=... gradle assembleRelease   # signed APK
    KEYSTORE=... KEYPASS=... gradle bundleRelease                         # AAB for Google Play
    gradle testDebugUnitTest                                              # tests, no phone needed

A test version that installs beside the real app: set `APP_ID` and `APP_LABEL` too.
Everything the app shows is in English.

Novex-only videos without a password also need `NOVEX_KEY` (64 hex digits, `openssl rand -hex 32`) in the environment. Without it a build has them only with a password.
It must be the same for every release, or videos made before cannot be opened any more. It is not in the repo, but whoever takes the APK apart can find it:
it keeps other players out, it does not keep a secret. For that there is the password.

The signing key is not in the repo. Keep the same key for every update, or phones refuse to install it over the old app.
Raise `versionCode` in `app/build.gradle` for every release.

## Licence

Novex Player is free software under the GNU General Public License 3.0, see `LICENSE`. It uses `org.jellyfin.media3:media3-ffmpeg-decoder` (GPL-3.0)
for sound formats that phones often lack (AC3, E-AC3, DTS, TrueHD); its version must match the Media3 version. AndroidX, Media3, ZXing (with zxing-android-embedded, for QR codes) and the Material icons
are under the Apache License 2.0. Whoever gets the app must be able to get the source code of exactly that version: publish it with every release.
