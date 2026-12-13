# YakuAssist app contract, v1

This contract is the only connection between the YakuAssist assistant and the apps it controls (Lamba, magiCube, sTV-remote and any added later).

**Goal:** apps should not need updating when the assistant is updated. Commands, synonyms and parameters (lamp modes, TV apps and so on) are declared by **the app itself**. The assistant reads them at runtime instead of hard-coding them. Because the app always makes the state change, its own screen and widget stay correct.

Spoken words in this contract (verbs, names, examples, replies) are Turkish, because the assistant understands Turkish.

## 1. What the app adds (manifest)

```xml
<permission
    android:name="com.yaku.assist.permission.CONTROL"
    android:protectionLevel="signature" />

<provider
    android:name=".assist.AssistProvider"
    android:authorities="${applicationId}.yakuassist"
    android:exported="true"
    android:permission="com.yaku.assist.permission.CONTROL">
    <intent-filter>
        <action android:name="com.yaku.assist.PROVIDER" />
    </intent-filter>
</provider>
```

- `signature` permission: only apps signed with the same key (that is, the assistant) can send commands. All apps and the assistant must be built with **the same signing key**. Each app must make sure its build tool (Gradle or Briefcase) uses that key.
- The assistant finds the apps with `queryIntentContentProviders(Intent("com.yaku.assist.PROVIDER"))`. Its manifest lists the same action under `<queries>` for this.
- `ContentProvider.call()` is not checked against the provider permission automatically, so each method verifies the caller holds `com.yaku.assist.permission.CONTROL`.

## 2. Methods: `ContentProvider.call(method, arg, extras)`

All values travel in a `Bundle`. JSON fields are carried as plain UTF-8 text.

### `describe`
Returns: `v` (Int, 1) and `json` (String, the capability list below).
The list is rebuilt on every call. If the user adds a new mode in Lamba, the assistant sees it on the next `describe` call.

### `execute`
Sends: `command` (String, an `id` from the capability list) and `params` (String, a JSON object; may be empty).
Returns:
- `ok` (Boolean)
- `speech` (String, optional): a short Turkish reply the assistant reads aloud, e.g. "Lamba akşam moduna alındı" ("The lamp is set to evening mode").
- `error` (String, optional): a short Turkish error that can be read to the user, e.g. "Televizyona ulaşılamadı" ("Couldn't reach the TV").

Rules:
- The work is done **synchronously** inside the call and returns within **25 seconds** at most. The assistant makes the call from its own background thread. The app's process is kept alive during the call, so the app does not need to start a foreground service.
- The app updates its state as if the action came from its own screen or widget: storage, widget and notification go through the same path.
- An unknown `command` returns `ok=false` with an `error`; the app does not crash.

### `state` (optional)
Returns: `json`, the current state (e.g. `{"lamp":{"on":true,"mode":"Akşam"}}`). The assistant uses it for questions such as "is the light on?".

### `backup` / `restore` (optional)
`backup` returns `json` with the app's settings; `restore` takes the same `json` back and applies it. The assistant writes these into its backup file so everything can be restored on a new phone.

## 3. Capability list (`describe` → `json`)

```json
{
  "v": 1,
  "app": "Lamba",
  "targets": [
    { "id": "lamp", "names": ["lamba", "ışık", "ampul", "lambam", "ışığı"] }
  ],
  "commands": [
    { "id": "lamp.on",  "target": "lamp", "verbs": ["aç", "yak"],      "examples": ["ışığı aç"] },
    { "id": "lamp.off", "target": "lamp", "verbs": ["kapat", "söndür"], "examples": ["lambayı kapat"] },
    { "id": "lamp.mode", "target": "lamp", "verbs": ["al", "geç", "yap"],
      "params": [
        { "name": "mode", "type": "enum", "required": true,
          "values": [ { "id": "a1b2c3d4", "names": ["akşam"] }, { "id": "e5f6", "names": ["loş"] } ] }
      ],
      "examples": ["lambayı loş moda al"] }
  ]
}
```

| Field | Meaning |
|---|---|
| `targets[].names` | How the target is spoken. Stripping suffixes and fuzzy matching are the assistant's job, but listing common suffixed forms improves matching. |
| `commands[].verbs` | Verb stems / imperatives. |
| `params[].type` | `enum` (fixed `values`), `int` (with `min` and `max`), `time` (`"HH:MM"`), `days` (`[0..6]`, 0 = Monday), `text`. |
| `enum.values[].names` | Names the user will say. For Lamba modes, the mode name the user gave. |
| `examples` | Example sentences for testing and help. |

Values go into the `params` JSON as: `values[].id` for `enum`, a number for `int`, `"07:30"` for `time`, an array for `days`.

## 3a. Additions for the language model (v1, additive)

The assistant hands sentences it cannot parse to an on-device language model ("karartsana" → `dim` mode, "a soft fade between red and blue" → the fade command). The model picks commands only from this list, so **everything that can be done must already exist in the app**; the model only chooses the right command and parameters. These fields are added for that. All are optional and older assistants ignore them:

| Field | Meaning |
|---|---|
| `commands[].description` | What the command does, one short sentence. |
| `params[].description` | What the parameter means, e.g. the duration of one fade cycle in seconds. |
| `enum.values[].description` | What the option is; especially useful when its name is not Turkish or is ambiguous, e.g. `dim` = dimmed soft white light. |
| `params[].type: "color"` | A color, sent as `"#RRGGBB"`. Turning a color name into a code is the assistant's job. |
| `params[].type: "number"` | A decimal number (with `min`, `max`). |
| `params[].list: true` | The parameter takes several values, sent as a JSON array, e.g. fade colors `["#FF0000", "#0000FF"]`. |
| `params[].default` | The value used when none is said. |

If the app gets an unknown or out-of-range value, it returns `ok=false` with a clear `error`, which the assistant reads aloud.

## 4. Versioning rules
- Changes are always **additive**. The assistant ignores fields it doesn't know; the app ignores parameters it doesn't know.
- If a breaking change is ever needed, `v` becomes 2. The assistant keeps supporting v1.
- Apps are not updated just because the assistant's parser, voice replies or wake word changed.

## 5. Privacy
- Voice data never leaves the assistant. Apps receive only the command id and parameters.
- Tokens, keys or IP addresses are **never** returned through `describe`, `execute` or `state`. Each app stores them itself. Only `backup` carries them, into the user's own backup file.
