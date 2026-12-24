<sub><sup><i>made by AI</i></sup></sub>

# YakuAssist

A Turkish voice assistant for Android that runs entirely on the phone (offline). When it hears the wake word, it listens to the command and passes it to the right app:

> "köle, televizyonu aç sonra netflixi başlat, sesi dokuza indir, lambamı da loş moda al"
> ("köle, turn on the TV then start Netflix, turn the volume down to nine, and set my lamp to dim mode")

<sub>⚠️ The app and the assistant currently understand and speak Turkish only. English is coming soon.</sub>

## Demo

<p align="center">
  <a href="docs/media/demo.mp4"><img src="docs/media/demo.gif" width="300" alt="YakuAssist demo: setting alarms and asking for the time and date in Turkish"></a>
</p>

<p align="center"><sub>Setting alarms and asking for the time and date, using the built-in rules only (no language model). Commands are typed here; the wake word is set to "asistan". <a href="docs/media/demo.mp4">Full video (MP4, no sound)</a></sub></p>

<p align="center">🎬 <a href="docs/media/intro.mp4"><b>Watch the intro video</b></a> (MP4, 21 s, in Turkish, with music)<br><sub>Music: "Happy Beats / Business Moves Vol. 1" by Sascha Ende, <a href="https://ende.app/en">ende.app</a>, <a href="https://creativecommons.org/licenses/by/4.0/">CC BY 4.0</a> (shortened, with sound effects added)</sub></p>

The assistant does not control devices itself. Each app (Lamba, magiCube, sTV-remote…) opens a command entry point for the assistant and **declares what it can do**. Because of this:

- When the assistant changes something, the app's own screen and widget show the correct state.
- Adding a new mode or command to an app does not require updating the assistant, and updating the assistant does not require updating the apps.

Contract: [docs/assist-contract-v1.md](docs/assist-contract-v1.md).

## How it works

| Layer | What it uses | File |
|---|---|---|
| Wake word | Vosk with a small grammar that only recognizes the wake phrase (plus common words, so random speech does not wake it). The phrase can be changed in settings. | [voice/Listener.kt](app/src/main/java/com/yaku/assist/voice/Listener.kt) |
| Speech recognition | The phone's own on-device recognizer (Android `createOnDeviceSpeechRecognizer` with the Turkish language pack). Audio never leaves the phone. Falls back to the small Vosk Turkish model if the phone has none. | [voice/DeviceRecognizer.kt](app/src/main/java/com/yaku/assist/voice/DeviceRecognizer.kt), [voice/Listener.kt](app/src/main/java/com/yaku/assist/voice/Listener.kt) |
| Custom commands | The user's own shortcuts, e.g. "ışık tam açık" → "beyaz modu aç". They match even when phrased a little differently. Settings → Custom commands. | [nlu/Shortcuts.kt](app/src/main/java/com/yaku/assist/nlu/Shortcuts.kt) |
| Backup | Settings of the assistant and the apps (custom commands, alarms, lamp network, TV pairing) are written automatically to Downloads/YakuAssist/YakuAssist-yedek.json. On a new phone: Apps → Restore from backup. The file contains connection keys, so do not share it. | [backup/](app/src/main/java/com/yaku/assist/backup/) |
| Language model | Gemma 4 (E2B or E4B), running on the phone with Google's LiteRT-LM. When the rules cannot understand a sentence ("karartsana", "a soft fade between red and blue"), it turns it into the apps' commands and asks a question if unsure. It can only choose commands the apps declared. | [brain/](app/src/main/java/com/yaku/assist/brain/) |
| Command parsing | Rule-based: verb + target + parameter. Fuzzy matching, Turkish suffixes and consonant softening are handled. One sentence can contain several commands. | [nlu/Parser.kt](app/src/main/java/com/yaku/assist/nlu/Parser.kt) |
| Language data | Conjunctions, filler words, verb synonyms, common recognition errors | [assets/lexicon.json](app/src/main/assets/lexicon.json) |
| Actions | Commands from the apps ([ProviderSkill](app/src/main/java/com/yaku/assist/actions/ProviderSkill.kt)) and the assistant's own commands ([AssistantSkill](app/src/main/java/com/yaku/assist/actions/AssistantSkill.kt)). All implement the common `Action` interface. | [actions/](app/src/main/java/com/yaku/assist/actions/) |
| Voice replies | Android's own text-to-speech engine (Samsung or Google) with its offline Turkish voice | [voice/Speaker.kt](app/src/main/java/com/yaku/assist/voice/Speaker.kt) |
| Background | A microphone-type foreground service; its status shows in the notification | [service/AssistService.kt](app/src/main/java/com/yaku/assist/service/AssistService.kt) |

Voice and commands never leave the phone. The only place the app connects to the internet is the **Apps** tab: it reads the release list on GitHub and downloads apps that are not installed and the updates you choose (network code lives only in the `update/` package).

## Setup

1. **Install the assistant-enabled versions of the apps:** Lamba, magiCube and sTV-remote. Ready-made APKs are on the Releases page of each app's own repository ([lamp-control](https://github.com/Yakuzet/lamp-control/releases), [magicube](https://github.com/Yakuzet/magicube/releases), [sTV-remote](https://github.com/Yakuzet/sTV-remote/releases)); once YakuAssist is installed they can also be downloaded from its **Apps** tab.
2. **Install YakuAssist** from [Releases](https://github.com/Yakuzet/YakuAssist/releases), or build it. It must be signed with the same key as the other apps.
   ```powershell
   $env:JAVA_HOME='<JDK 17+ folder>'; .\gradlew.bat assembleDebug
   ```
   APK: `app\build\outputs\apk\debug\app-debug.apk`. If the phone is connected over USB (without `--user 0` it is also installed into Samsung's Dual Messenger space and a second icon appears):
   ```powershell
   adb install -r --user 0 app\build\outputs\apk\debug\app-debug.apk
   ```
3. **Turkish speech recognition:** add Turkish as a phone language once so the on-device recognizer downloads its Turkish pack. Without it, download `vosk-model-small-tr-0.3.zip` (~35 MB) from [alphacephei.com/vosk/models](https://alphacephei.com/vosk/models) and pick it under **Speech model** in the app.
4. **Language model (optional, recommended):** download one of the Gemma models below (see [Models](#models)), then pick it under **Language model**, or copy it from a computer:
   ```powershell
   adb push gemma-4-E2B-it.litertlm /sdcard/Android/data/com.yaku.assist/files/models/
   ```
5. **Turkish voice:** in the phone's Settings → General management → Text-to-speech, download the Turkish voice data for the Samsung or Google engine.
6. **Battery:** in YakuAssist, remove the battery restriction. Otherwise Samsung's battery saver can stop the assistant while the screen is off.
7. **Alarms:** the assistant has its own alarms and does not touch the phone's clock app. What happens on the phone when an alarm goes off (sound, vibration, notification) is chosen in settings; all three are off by default, and the cube plays its own alarm.
8. Tap the orb to start, and grant the microphone and notification permissions.

After the phone restarts, the assistant needs to be started from the app once. Android 14 and later does not allow a service that uses the microphone to start by itself at boot.

The setup wizard walks through these steps on the first start:

| Permissions | Wake word model | Turkish recognition | Language model (optional) |
| :---: | :---: | :---: | :---: |
| <img src="docs/media/setup-permissions.png" width="200" alt="Setup wizard: microphone and notification permissions"> | <img src="docs/media/setup-wake-model.png" width="200" alt="Setup wizard: installing the Vosk Turkish model"> | <img src="docs/media/setup-recognizer.png" width="200" alt="Setup wizard: on-device Turkish recognizer status"> | <img src="docs/media/setup-language-model.png" width="200" alt="Setup wizard: choosing a Gemma model"> |

## Models

Everything runs on the phone. These files are downloaded once; after that no internet connection is needed.

| Model | Used for | Size | Download |
|---|---|---|---|
| Gemma 4 E2B (LiteRT-LM) | Language model, fast (answers in about 1–4 s on a Galaxy Z Fold 6) | 2.6 GB | [gemma-4-E2B-it.litertlm](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm) · [model page](https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm) |
| Gemma 4 E4B (LiteRT-LM) | Language model, smarter but much slower (about 20–30 s per answer on the same phone) | 3.7 GB | [gemma-4-E4B-it.litertlm](https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm/resolve/main/gemma-4-E4B-it.litertlm) · [model page](https://huggingface.co/litert-community/gemma-4-E4B-it-litert-lm) |
| Vosk small Turkish | Wake word, and speech recognition if the phone has no on-device Turkish recognizer | 35 MB | [vosk-model-small-tr-0.3.zip](https://alphacephei.com/vosk/models/vosk-model-small-tr-0.3.zip) · [all Vosk models](https://alphacephei.com/vosk/models) |

The Gemma models are released under the Apache 2.0 license.

## Adding commands

- **To a device app:** add the command to that app's `describe` response. Nothing changes in the assistant.
- **The assistant's own commands (alarm, time…):** write a file that implements the `Skill` interface like [AssistantSkill.kt](app/src/main/java/com/yaku/assist/actions/AssistantSkill.kt) and add it to the `Assistant.local` list.
- **Synonyms or recognition errors:** without changing code, create `Android/data/com.yaku.assist/files/lexicon.json` on the phone. It is merged on top of the default. Example:
  ```json
  { "verbSynonyms": { "aç": ["yandır"] }, "replacements": { "tivi": "televizyon" } }
  ```

## Unit tests

```powershell
$env:JAVA_HOME='<JDK 17+ folder>'; .\gradlew.bat testDebugUnitTest
```

## Known limits

- Continuous listening uses battery. Vosk's wake-word-only mode is light but not free.
- The assistant understands Turkish only for now.

## Interface
- **Assistant:** the orb in the middle shows the assistant's state (waiting, listening, thinking, speaking, loading the model). Tapping it starts the assistant; while running, tapping it listens without the wake word. Below it are the words being spoken, the conversation bubbles and a text input.
- **Apps:** installed and latest versions of the assistant and the apps, downloading missing apps, and backup.
- **Settings:** name (the assistant addresses you by it), wake word, custom commands, which apps are installed, models, sounds, alarms, battery and a test area.

| Waiting | Listening | Conversation |
| :---: | :---: | :---: |
| <img src="docs/media/home-idle.png" width="200" alt="Assistant tab waiting for the wake word"> | <img src="docs/media/home-listening.png" width="200" alt="Assistant tab listening for a command"> | <img src="docs/media/home-chat.png" width="200" alt="Assistant tab after setting two alarms"> |

| Apps | Settings: alarms | "Gece" (night) theme |
| :---: | :---: | :---: |
| <img src="docs/media/apps.png" width="200" alt="Apps tab listing the companion apps"> | <img src="docs/media/settings-alarms.png" width="200" alt="Settings tab showing the saved alarms"> | <img src="docs/media/home-dark.png" width="200" alt="Assistant tab in the dark purple theme"> |

## Understanding order
1. **Rules** (instant): the commands the apps declared, color names (`nlu/Colors.kt`), common phrases (`lexicon.json` → `valueSynonyms`: "loş", "karart" → dim).
2. **Language model** (when the rules are unsure): only the relevant app's commands and the device's current state are given to the model. The model can ask questions and have short conversations. Commands the model writes in a broken form are recovered by `Tools.parseLoose`.
