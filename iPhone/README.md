# Sukut for iPhone

Opens YouTube, Instagram, TikTok and other websites like apps, removes the music from them and blocks ads. It also plays the videos on the phone, or any video or sound file, with the music removed, and saves filtered copies of them. English and Arabic, light and dark.

An iPhone app cannot filter the sound of other apps, so these websites open inside Sukut.

- **Home.** Only the apps, in the order and size you like. Hold one to move, rename or remove it. "Add" offers known apps and searches for any other website.
- **Inside an app.** Back, س and Apps at the bottom. The س shows what is heard. A tap opens the modes with Off, Reload, Main page, Share and Block ads. Holding it turns Sukut off or on. Each app continues where it was left. Sound from web pages is filtered on the phone and never kept.
- **Gallery.** A video from Photos or Files plays filtered in Apple's player. A filtered copy can be saved.
- **Files.** A list of videos and recordings, each with its own mode, amplification, start and end. The copies are made one after the other. The originals are not changed.
- **Modes.** One mode counts for everything, and Sukut remembers it. Music Filter keeps speech and background. Custom Mix sets the background from −20 to +10 dB. Strict keeps speech only.

## Building

You need a Mac with Xcode 26 or newer. The app runs on iOS 26 or newer.

These files are not in this repository. The maintainer supplies them:

| Path | What it is |
| --- | --- |
| `Windows/assets/engine/separator.tflite`, `window_576_q15.bin`, `window_960_q15.bin` | Sukut's separation model and its two window tables |
| `Windows/src/model/AssetSeal.h` | The loader for these files |
| `Windows/deps/dependency-sources` | The sources that TensorFlow Lite 2.16.1 fetches for itself, as the Windows build uses them. Only needed to build the libraries |

1. Build TensorFlow Lite and KissFFT once. This writes `iPhone/Libraries/SukutLibraries.xcframework` and takes about 15 minutes. The first run downloads CMake and the pinned sources and checks their SHA-256.

   ```sh
   bash iPhone/scripts/build-libraries.sh
   ```

2. Open `iPhone/Sukut.xcodeproj`, choose your team under **Signing & Capabilities** and run the app. Without signing:

   ```sh
   xcodebuild -project iPhone/Sukut.xcodeproj -scheme Sukut -configuration Release \
     -destination "generic/platform=iOS" -derivedDataPath iPhone/build/app CODE_SIGNING_ALLOWED=NO build
   ```

Without the libraries, Xcode says that `SukutLibraries.xcframework` was not found. When another file is missing, the build stops before compiling and names it (`scripts/check-inputs.sh`). Keep the whole repository together, because the engine comes from `Windows/src`.

## How it works

**Web pages**

1. `filter.js` starts before the page, in every frame, and mutes each player.
2. It copies the compressed sound that the page gives to its player, or reads the video file.
3. The sound is decoded about 8 seconds ahead and sent to the engine inside the app (`PageFilter.swift`).
4. The filtered sound plays in step with the picture.

**Videos and files** go through `SukutVideo` in `Engine`, which the Mac app shares.

1. A background thread reads the file's sound, filters it about 8 seconds ahead of the picture and keeps it in a ring buffer.
2. An audio tap replaces the sound that Apple's player is about to play with the filtered sound for the same place. The player keeps picture and sound in step.
3. A saved copy keeps the picture as it is and gets a new sound track. Slow motion is encoded again.

Sound that is not ready is silent. Sound that cannot be filtered, such as copy-protected sound, stays muted until the person turns Sukut off. The original is never played while Sukut says that it is on.

**Ads.** `AdBlocker.swift` turns `ads.txt` into WebKit content rules. `ads.js` removes the ads that YouTube, TikTok and Instagram deliver themselves. These sites change often, so some ads can get through. Add a domain to `ads.txt` on a line of its own.

## Folders

| Folder | Contents |
| --- | --- |
| `App/Core` | The shared switch and mode, sound states, saved choices, the apps on Home |
| `App/Design` | Colors, cards, buttons, the mode picker, Sukut's marks, app logos and the glow behind Home |
| `App/Home`, `App/Browser` | Home, adding and arranging apps, their pages, the glass bar and the Sukut control |
| `App/Gallery`, `App/Player` | Videos in Photos, the player and its filtered copy |
| `App/Files` | "Filter a file": the list, the settings of one file, its preview and the queue of copies |
| `App/Settings`, `App/Intro` | Settings, help, app icons and the tour |
| `Engine` | `SukutFilter`, a small C interface to the engine in `Windows/src`, and `SukutVideo`, the video player. The `Shared*.cpp` files compile the engine sources for the iPhone |
| `Tests`, `scripts` | Test pages and checks, and the scripts that build and test |

## Working on it

- Texts stand together as `L("English", "العربية")`, so both languages change at the same time.
- Every page has its own `PageFilter`. `Sukut` passes the switch and the mode to all of them, and `SoundState` turns their states into words. Show a sound state only through it.
- Apps behind Home are paused, and only the last two keep their page in memory (`AppStore`). `AppShelf` remembers the page, history and scroll position of each app. These files stay on the phone, outside its backup, and "Sign out of all apps" deletes them.
- Windows that a page opens itself, for example to sign in, lie above it, and Back closes them.
- Nothing needs a hidden gesture. Whatever holding, dragging or swiping does also has a button or a VoiceOver action.
- In the tour, every page plays by itself. "Continue" stays in one place. On the first page it comes when the picture has ended.
- `FileList` makes one copy at a time. Finished copies wait in `Application Support/Copies`, outside iCloud's backup, until they are shared or removed.
- A debug build can open one screen directly, for example with the arguments `-show panel -url https://example.org` (`App/Core/Showcase.swift`). `-fresh YES` forgets every choice, like a new installation.
- `scripts/draw-icons.swift` draws the app icons from Android's vector marks.

## Tests

`scripts/test-simulator.sh` builds the app with its checks, runs them in a simulator with iOS 26 or newer and prints the result of each one. They cover the engine, different kinds of web players, ad blocking, videos and Photos. Give names to run only some:

```sh
bash iPhone/scripts/test-simulator.sh
bash iPhone/scripts/test-simulator.sh engine home ads webm
```

- They use a stand-in engine that treats sound above 3 kHz as music, so test tones show whether "music" is removed. It belongs in `iPhone/Tests/standin` (`engine/separator.tflite`, `engine/window_576_q15.bin`, `engine/window_960_q15.bin` and `model/AssetSeal.h`), is not in this repository and is supplied by the maintainer.
- `Tests/videos/make-clips.sh` makes the video clips with ffmpeg the first time. The tones in `Tests/pages` are part of the repository.
- The tones are heard on the Mac.
- `SUKUT_SIMULATOR` chooses a simulator by its identifier. `SUKUT_SKIP_BUILD=1` uses the last build.

`Tests/ui/SukutTaps.xcodeproj` uses the installed app with real taps. Install a debug build in the simulator, allow Photos, keep a few videos there and one named `sukut-sample.mov` in "On My iPhone". Then:

```sh
bash iPhone/Tests/videos/make-clips.sh
python3 iPhone/Tests/serve.py &
TEST_RUNNER_SUKUT_LANGUAGE=en xcodebuild test -project iPhone/Tests/ui/SukutTaps.xcodeproj -scheme SukutTaps \
  -destination "platform=iOS Simulator,name=iPhone 17"
```

`TEST_RUNNER_SUKUT_LANGUAGE=ar` runs the same steps in Arabic.

## Limits

- Videos and files must be in a format that the iPhone can play, such as MP4 or MOV. WebM and MKV files do not open.
- Copy-protected sound stays muted.
- AirPlay video to a television is off, because it would send the original sound. Headphones and speakers work.
- The app needs iOS 26, because older versions cannot decode the copied sound.
- After a jump or a new start there can be a short silence until the filtered sound is ready.
- Copies continue behind another app only as long as iOS allows it, and go on when Sukut is open again.
- Apple's Photos app does not offer Sukut in its share sheet. The same videos are in Sukut's Gallery.
- Google may refuse to sign in inside another app's browser. YouTube works without signing in.
