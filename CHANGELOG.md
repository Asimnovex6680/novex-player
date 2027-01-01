# Changelog

## 3.10.4

- The privacy policy can be opened in the app: Settings > About > Privacy policy.

## 3.10.3

- The app no longer has the permission for the location. To send videos from a phone before Android 13, both phones have to be in the same Wi-Fi, or one in the hotspot of the other. Receiving, and Android 13 and newer, stay as they were.
- Videos are also received through a Wi-Fi or hotspot without internet while mobile data is on.

## 3.10.2

- The Home button goes straight to the home screen. The small window only opens with its own button, above the end of the seek bar. (Settings can bring the old way back.)
- Subtitles move up just as far as the buttons need.
- "Save audio" is as large as the icons beside it.

## 3.10.1

- The buttons of the phone (back, home, recent) appear together with those of the player, also in full screen. With a wide video on an upright phone they always stay.
- The controls are higher up still, and "Save audio" is smaller.

## 3.10.0

- The seek bar and the buttons under the video are higher up, away from the edge of the screen.

## 3.9.9

- A small button under the video saves its audio, next to "Aspect ratio". It is only there when the audio can be saved. Picture-in-picture is now in "More options", at the top.

## 3.9.8

- "Sort by" has a clear "Episode number (1, 2, 3)" and a plain "Newest first". With the first one, other videos are still the newest first.
- Many more names are understood: "Drama 3 720", "videoplayback (3)", and a series whose files are not all named the same way ("ARY Drama Ep 2", "Drama Full Ep 1").
  In "Videos", a series is together even if its files are in several folders.

## 3.9.7

- "Preparing seeking" takes moments, also for long videos: for mp4 in fragments, MKV and WebM the app makes the missing index by itself. No copy, no storage, and Novex-only videos stay as they are.
  Such a video also goes on where you stopped. Other formats (FLV, AVI) still need a copy.

## 3.9.6

- Seeking works in Novex-only videos that were made from a file without an index, too. As for ordinary videos, a repaired copy is made once; this one is encrypted like the video.
- Episodes come by their number: 1, 2, 3 ... 10, also when they were downloaded in another order. "Next" in the player follows it.
  The series stands where its newest episode would be. "Sort by" > "Newest first, always" is how it was before.

## 3.9.5

- The app opens with the list of the last time, and not with an empty screen. What has changed on the phone since then follows a moment later.
- "Folders" or "All videos" is marked from the first moment on, and pictures come faster.

## 3.9.4

- Novex-only videos are found by themselves, wherever they lie on the phone: in "Novex videos", and nowhere else in the library. Only the usual permission for videos is needed.
- For this their files are now called .novex.mp4. Whatever format is inside, and they still play only in Novex. Galleries may list them too, but cannot play them.
  Files this app made before get the new name by themselves. Other .novex files have to be renamed once: add .mp4 at the end.
- Gone: the question where a video is, and "Find Novex videos".

## 3.9.3

- When another app moved a Novex-only video, Novex asks by itself where it is now: choose the file or its folder, and it is back with its place, favorite and playlists. Asked once for each video.
- "Find Novex videos" can also add single files, from anywhere on the phone: Android does not allow choosing the main folder of the phone or all of Download.
- The first time "Novex videos" is opened it offers to add more.

## 3.9.2

- "Novex videos" shows .novex files from everywhere: those made with this app, and all that lie in a folder you choose, also in the folders inside it
  (3-dot menu > "Find Novex videos"). New ones there appear by themselves. Android lets an app see other files of this kind only in folders that the user has chosen.
- Novex-only videos that were received from another phone or opened from another app are kept in Download/Novex Player and not inside the app, so file managers see them and they survive uninstalling.
- "NOVEX" stands next to every Novex-only video.

## 3.9.1

- "Details" says where a video is, with the full file name. For Novex-only videos too: in Download/Novex Player, or inside the app, where file managers cannot look.
- "Move to Download" in the menu of a Novex-only video that is inside the app, so a file manager can see it (Android 10 and newer). It still plays only in Novex.
- Folders open and close at once. Before, the old list faded away under the new title and the screen was empty for a moment.
- A video opens the way the phone is held, and not turned to full screen at once. The rotate button makes it full screen, or turning the phone when auto-rotate is on.
  Settings > Display > "Screen orientation" > "Match the video" is how it was before.
- Back: asks before it stops a running transfer. From a video that was opened in another app, like WhatsApp, it goes back to that app and not to the library.

## 3.9

New
- "Send" and "Receive" on the main screen, for videos from phone to phone. "Send" lets you choose videos from several folders.
- Copy or move videos to another folder, also to a new one: in the menu of a video or of a folder, and under the 3 dots when several are selected.
  Android lets apps put videos only into Movies, DCIM and Pictures; copies may also go to Download. Copying needs Android 10, moving Android 11.

Changed
- Clearer library:
  - Folders with the same name say where they are: "Novex Player (Movies)" and "Novex Player (Download)". The menu of a folder shows its place on the phone.
  - A folder shows pictures of up to four of its videos. Continue watching, favorites and other lists the app makes by itself have a blue mark.
  - "Folders" and "All videos" are two buttons on top. The button next to the search changes between grid and list.
  - The menu of a video has icons, short explanations and groups.
  - Folders show their size only when sorted by size. The play button does not lie on the list any more.
  - Chosen videos have a check mark.

## 3.8

New
- Send videos to Novex Player on a phone nearby, without internet (Android 10 and newer). Menu of a video, or "Share" with several selected > "Send to Novex on a phone nearby";
  the other phone scans the QR code under 3-dot menu > "Receive from Novex nearby". Everything on the way is encrypted with a key from the QR code.
  - Ordinary videos arrive as they are, in Movies/Novex Player. Novex-only ones arrive in "Novex videos".
  - The sender makes a small Wi-Fi of its own. Where a phone does not allow that, both phones can be in the same Wi-Fi.
  - New permissions, asked for only then: camera (for the QR code), and nearby devices, or the location before Android 13, because Android wants it for a Wi-Fi of one's own.

## 3.7

New
- Novex-only videos without a password, now the normal case: they open with one tap in every Novex Player from 3.7 on, and in no other player.
  "Protect with a password" is still there for videos that not everybody with Novex Player may see. Files made with 3.6 still play.
- "Novex videos" at the top of the library: the ones made on this phone, and those opened from other apps such as WhatsApp. The latter are copied into the app,
  still encrypted, if enough storage stays free (Settings > Library > Keep Novex videos). They are there without any permission, with picture and position.
- Sharing a Novex-only video also sends the link of the app. Menu > "Share the app" sends the link alone.

## 3.6

New
- Novex-only videos (making them: Android 10 and newer). Menu of a video > "Make a Novex-only copy": an encrypted copy (`.novex`) in Download/Novex Player
  that only Novex Player can play, and only with the password chosen for it. The original stays as it is.
  - To play one: tap it in WhatsApp or a file manager, or 3-dot menu > Open file. It is decrypted in memory only and can be skipped through like any video.
  - While it is open, screenshots, screen recording (also of its sound), "Save clip" and "Save audio" are blocked. The password is asked again each time.
  - A forgotten password cannot be recovered. Versions before 3.6 cannot play these files.

## 3.5

New
- Light and dark theme. Settings > Theme: System default (changes by itself with the phone), Light, Dark.
  - Library, settings, private folder, menus and questions follow it. The player and its menus are always dark.
  - New installs and updates start with "System default", so on a phone in light mode the app is light now.
  - When the phone changes its colors, the private folder stays open and a running copy goes on.

## 3.4

New
- Private folder (Android 11 and newer): videos behind a PIN of 4 to 8 digits, and the fingerprint if the user wants it. In the library: 3-dot menu > Private folder,
  or "Move to private folder" in the menu of a video or for several selected ones. The gallery and other apps do not see these videos.
  - It locks as soon as the app leaves the screen. Five wrong PINs mean a wait, longer each time, also after a restart of the phone.
  - A video is copied completely before Android deletes the original, and the other way round when it is moved back (Movies/Novex Player).
    A move that was cut short is ended or undone the next time. Position, bookmarks, added subtitle and delays go with the video.
  - Private videos never show in "Play last video", screenshots, recent apps, the media notification, picture-in-picture or background audio.
  - A fingerprint added to the phone later does not open it: the PIN is needed once more.
  - When the app is uninstalled, Android offers to keep its data, and with it the private videos.

Fixed
- Live streams began with their oldest part, up to hours behind. They start with what is live now.
- Choosing a subtitle file while the video played turned the video into a small window.
- A video opened from another app left the menu of the video before open, and its choices went to the old video.
- With the watch history off every video was marked "NEW" for ever.
- Moving the seek bar to the end with a keyboard or TalkBack started the next video.
- Switching to the grid while pictures were loading could leave a few blurred ones.

## 3.3

New
- Settings > About > Source code: opens the public source of the app. Novex Player is free software now, under the GPL-3.0.

## 3.2

Changed
- Made ready for Google Play: application id `com.asim.novexplayer` (final), target Android 16 (API 36), an app bundle (`bundleRelease`).
  It installs beside 3.1 and older, whose ids are different; history and playlists stay in the old app.

## 3.1

Changed
- The app is called "Novex Player" now ("Smooth Player" before).
- New clips, audio files and screenshots go to folders named "Novex Player" in Movies, Music and Pictures. Files saved before stay where they are.

## 3.0

New
- Settings page with a page for each kind: Playback, Controls and gestures, Display, Audio, Subtitles, Library, Privacy and storage, About.
  An open player takes every change over at once. "Reset all settings" keeps history, playlists, favorites and hidden folders.
- New settings: resume on / off, default speed, default decoder, picture-in-picture on Home, each gesture on / off, length of a seek swipe,
  speed while holding, how long the buttons stay, screen orientation, default aspect ratio, remember brightness, remaining time, clock,
  volume limit, pause when headphones disconnect, preferred languages, "Continue watching" on / off, no watch history, clear links and temporary files.
- Subtitles: green, cyan, yellow on black, bold, and a preview in the settings.
- The menus of the player and the library slide in, with icons, sections and switches. Switches leave the menu open.

Changed
- Everything the app shows is in English.
- "SW" chosen for one video still counts for that video only; with software as the default, "HW" can be chosen for one video too.

## 2.9

New
- "Duration: ON/OFF" in the menu of the library and of the player. OFF: no lengths in the list; no times and no seek bar on the player.
  Swiping and double tapping still move the video.
- "Video ki maloomat" also says which decoder is at work, how many pictures were shown and left out, and how fast the screen is.

Fixed
- Stutter from the second video of a folder on: after one slow moment the video could not catch up with its sound any more (a fault of Media3 1.8).
- One touch on "HW" by mistake put every video on the slow SW decoder for good. SW now counts only for the video it was chosen for, and everything starts with HW again.
- Turned or recoloured videos were not even: every picture was shown up to 50 ms too early. Now each comes at its time.
- mkv, webm and ts files: the decoder is told to be quick enough for 60 pictures a second. Only mp4 files did that by themselves.
- Android 10 and 11: the decoder gets its data from a thread of its own, as on newer phones.
- 4K videos filled more than half of the app's memory. The player now reads up to 64 MB ahead, not 144.
- Thumbnails of the library are no longer made while a video plays.

## 2.8

New
- Colours of the picture: light, contrast, colour. They count for every video.
- Turn a video by quarters and mirror it, kept for each video. Screenshots come out the same way.
- Skip the intro and the credits of a series, set once for a folder. Whoever jumps into the credits still sees them.
- Skip silence.
- Night sound: quiet voices louder, bangs softer.
- Mono, only the left or right side on both ears, or both sides swapped.
- Subtitles higher or lower.
- "Agli video khud chale" can be switched off: the player then waits at the end of each video.
- Recycle bin (Android 11 and newer): deleted videos can come back for 30 days.
- Own playlists with an own order. Videos can be added one by one or several at once.

## 2.7

New
- Sound delay (audio menu): 0.05 s and 0.5 s steps, up to 5 s later or earlier, kept for each video. For Bluetooth headphones and films whose sound does not fit the lips.
- Save the part between A and B as a new video, in Movies/Smooth Player (Android 10 and newer). Nothing is encoded anew, so it is quick and as sharp
  as the video, but it begins on the key frame before A, which can be a few seconds earlier.
  Sound the phone itself cannot decode (often AC3, DTS) can be played but not saved.
- Save only the sound of a video (m4a), in Music/Smooth Player. The sound track that is playing is the one that is saved, also in a clip.
- Saving goes on when the app leaves the screen, and can be stopped from the menu.
- Bookmarks: mark places in a video and jump to them.
- Go to a typed time.
- Frame by frame, back and forth, with a screenshot button.
- Favourites: a folder of their own at the top of the library.
- "Dekhna jari rakhein": all half-watched videos in one place, the last one first.
- Library as a grid of big pictures.
- Folders can be hidden from the app and shown again (they stay in the gallery).

Changed
- Screenshots are called "Name 123.jpg", no longer "Name.mp4 123.jpg".

## 2.6

Fixed
- A stream in several parts (DASH) did not play at all with an added subtitle file. Now it plays without the file and says so.
- A subtitle file that arrived late (Drive), when another video was already playing, was lost and deleted.
- Restoring a backup on a new phone could put the remembered places on wrong videos. Only the settings are backed up now.
- Crash on phones without an app to choose files.

## 2.5

Fixed
- A subtitle file added to a stream was not there the next time.
- A link that does not say it is HLS or DASH made the player delete the added subtitle file.
- When Android closed the app in the background, the playlist (next / previous) was gone after coming back.
- Pausing while the internet was gone still said "trying again". Now it says to press play.
- A subtitle without a language was called "Unknown (und)". Now "Subtitle 1", "Subtitle 2" ...

## 2.4

New
- Playlist in the player's menu: see the folder's videos and jump to one.
- Library: hold a video to choose several, then share or delete them together.
- Screenshot of the video (Android 10 and newer), saved in Pictures/Smooth Player.
- Double tap skip can be 5, 10, 15, 30 or 60 seconds.
- Equalizer: the phone's own presets (Rock, Pop ...).
- An added subtitle file is remembered for its video, and can be removed again. Subtitle colours.
- The audio and subtitle language chosen once also counts for the next videos.
- When the internet goes away the stream is tried again by itself for about two minutes.
- The last 10 stream links are kept. Videos can be opened with "Share" from other apps.
- Folders show how many new videos they have. Brightness can go back to the phone's own.

Fixed
- Library crashed when sorting by name with many names that have Urdu or Arabic digits in them.
- When Android restarted the player screen (new font size, language, memory) it opened the first video again, not
  the current one, and played although it was paused; speed, screen size and sleep timer were lost.
- "Repeat this video" reset the zoom, the A mark and the sound choice on every round, and stopped the seek repair.
- Double tap near the end of a video jumped to the next one.
- Scraps of sound came out while dragging through a video.
- A video that had ended or failed still opened the small window on the Home button.
- Closing the small window with its X let the sound go on when background sound was on.
- After the lock or the small window, a video of the other shape stayed in the wrong orientation.
- The seek bar did nothing with a keyboard or TalkBack.
- Folders were sorted by their first video, not by their own name or size.
- The list went back to the top when leaving a folder; it was not read again after more videos were allowed in the settings.
- A length or resolution Android found out later was not shown in the list.
- One refused equalizer band switched the whole equalizer off.
- HLS links with other spellings of their type could not be opened from other apps.

## 2.3

Tested for the first time: equalizer, volume boost, sleep timer, A-B repeat, pinch zoom, network streams, rename, delete.

Fixed
- Links that go from http to https did not play.
- HLS and DASH links without .m3u8 / .mpd in the name did not play.
- Wi-Fi could fall asleep under a stream while the screen was off.
- A live stream that was paused too long stopped with an error; it now goes on live.
- The message of a video that cannot play vanished after a few seconds and left a black screen.
- Sleep timer: when it ran out while the app was away, the video started again on coming back.
- A-B repeat with B on the very end went to the next video.
- Opening a video waited several times for the system (small window settings), which could freeze a slow phone.
- "Https://" with a capital letter was refused.

## 2.2

New
- Subtitle delay (CC menu): 0.1 s and 1 s steps, up to 60 s later or earlier, changes while the video plays, kept for each video.
- Subtitle files that are not UTF-8 (old Windows Arabic / Urdu / Western files) are converted.
- Names are sorted the way people count: "Ep 2" before "Ep 10". The queue follows the same order.
- A message when the phone cannot show the picture or play the sound of a file.

Fixed
- An added subtitle file was not loaded: Media3 keeps the old source when only the subtitles of an item change.
- When only the decoder of the sound failed, the picture was switched to the software decoder.
- A broken or vanished subtitle file no longer stops the video.
- Opening a video from another app while one was playing could make a second player.
- Dragging to the end of a video jumped to the next one.
- The lock opened the controls when a video ended.
- The screen stayed on for ever on a paused video.
- "Sound off" and the automatic SW decoder of one video also stuck to the next ones.
- Hold for 2x made a video that already played faster than 2x slower.
- Pinching with a changed finger made the volume or brightness jump.
- Dialogs stayed open over the small window.
- The seek repair could fill up the phone: it now needs free space, and a copy that was replaced can be made again.
- The seek bar moved in visible steps in long films, and kept a wrong place on a file that cannot seek.
- Volume boost and equalizer could miss the first audio session.
- Library: the watched bar was one step old after closing a video, the open folder was lost when Android restarted the
  app, thumbnails of broken files were tried again on every scroll, the list was reloaded in the background,
  the permission could throw the user into the settings page without a tap.

## Version 2.1

- AC3, E-AC3, DTS and TrueHD sound on every phone: FFmpeg decodes what the phone itself cannot.

## Version 2.0

New
- Library of all videos: folders or one list, thumbnails, search, 5 sort orders, watched bar, "NAYI" mark, last video button.
- Share, info, rename and delete (the last two on Android 11 and newer).
- Continues every video where it was left. Next / previous through the folder, shuffle, repeat.
- Gestures: brightness (left), volume (right, boost up to 200%), swipe to seek, double tap to skip 10 s (adds up) or
  pause in the middle, hold for 2x speed, pinch to zoom and move.
- Seek bar, speed 0.25x to 4x, screen lock, 5 screen sizes, HW / SW decoder.
- Audio track and subtitle choice, subtitle files (srt, vtt, ass, ssa, ttml), subtitle size.
- Small window (picture in picture), sound in the background with notification, equalizer, sleep timer, A-B repeat.
- Network streams: http(s) files, HLS, DASH.

Fixed
- Controls disappeared before their time after a second touch.
- Controls flashed up on every skip and every short buffering.
- Did not go on playing after coming back to the app.
- Kept playing over calls and other players, and out loud when the headphones came out.
- After an error the play button did nothing; errors now say what is wrong, and SW decoding is tried by itself.
- When Android took the decoder away, playback died; it now goes on from the same place.

Faster
- APK 5.5 MB -> 1.7 MB (R8). The clock timer runs only while playing, and slower in the background.
- Dragging shows key frames, one seek at a time. No video decoding while only the sound is needed.
