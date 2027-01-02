# Parakeet Speech-to-Text

The Parakeet Speech-to-Text service uses [parakeet.cpp](https://github.com/mudler/parakeet.cpp) via [parakeet-ffm](https://github.com/jvoice-project/parakeet-ffm) to perform local, offline speech-to-text in openHAB using NVIDIA Parakeet and NeMo models in GGUF format.

It supports both **streaming** transcription (for streaming-capable models such as Parakeet Realtime EOU, Nemotron Speech, Sortformer, Canary, and streaming TDT/CTC models) and **offline** VAD-segmented batch transcription using built-in Silero Voice Activity Detection (VAD).

## Supported Platforms and Runtime Requirements

### Supported Platforms

Native binaries for the following platforms are included in the add-on:

- Linux `x86_64` and `aarch64` (`arm64`)
- macOS `x86_64` and `arm64` (Apple Silicon)
- Windows `x86_64`

On `x86_64`, a CPU with AVX2, FMA, F16C and BMI2 (Intel Haswell / AMD Zen or newer) is recommended.
On Linux and Windows, the add-on falls back to a considerably slower library for older CPUs, which requires SSE4.2.

### Java Runtime Requirements

This add-on requires **Java 25** or newer, as the bundled [parakeet-ffm](https://github.com/jvoice-project/parakeet-ffm) library is built for Java 25.
It cannot be installed on openHAB running on Java 21.

It uses the Java Foreign Function & Memory (FFM) API (`java.lang.foreign`) to invoke the native `parakeet.cpp` library.
Starting the openHAB JVM with `--enable-native-access=ALL-UNNAMED` (for example, via `EXTRA_JAVA_OPTS` in `/etc/default/openhab`) is recommended to avoid restricted native access warnings.

## Model Setup

The add-on automatically downloads the configured models from [Hugging Face](https://huggingface.co/mudler/parakeet-cpp-gguf) to `$OPENHAB_USERDATA/parakeet/` (for example `/var/lib/openhab/parakeet/` on Linux package installations) if they are not there yet.

Select one of the built-in options for `modelName`, or enter the name of any other file from the [repository](https://huggingface.co/mudler/parakeet-cpp-gguf/tree/main):

| Model                                       | Size   | Description                                                                      |
|---------------------------------------------|--------|----------------------------------------------------------------------------------|
| `nemotron-3.5-asr-streaming-0.6b-q8_0.gguf` | 984 MB | Multilingual streaming model, transcribes in the requested [language](#language) |
| `tdt-0.6b-v3-q8_0.gguf`                     | 941 MB | Multilingual offline model, detects the language on its own                      |

Downloads run in the background when the add-on starts or another model is configured.
Speech recognition fails until the download has finished.
If a download fails, check the openHAB log for the reason; it is retried on the next speech recognition or configuration change.
Downloaded models are neither updated nor removed automatically.

To use other models or run openHAB without Internet access, place the `.gguf` files in `$OPENHAB_USERDATA/parakeet/` yourself.
Files that exist there are never downloaded and are listed as selectable options in the UI.
Models can be converted using the conversion scripts in [parakeet.cpp](https://github.com/mudler/parakeet.cpp/blob/master/docs/conversion.md).

### VAD Model Setup

The Silero VAD model `silero-vad-f32.gguf` (2 MB) is used and downloaded by default.

- **Offline Mode (`OFFLINE`)** requires a VAD model to detect and segment speech utterances before batch transcription.
- **Streaming Mode (`STREAMING`)** feeds audio chunks directly to the streaming ASR model and stops on End-of-Utterance (`<EOU>`) events, or on silence detected by VAD.
- **Automatic Mode (`AUTO`, default)** uses streaming transcription if the configured ASR model supports it and automatically falls back to offline VAD-segmented batch transcription otherwise.

If `modelName` is a **bundle GGUF** with a `vad` component, set `vadModelName` to an empty value to use that component instead.
Without a `vad` component, an empty value disables VAD, which only streaming supports.

### Language

Multilingual models that accept a target language (such as Nemotron 3.5 ASR) always transcribe in the locale requested for the recognition instead of detecting the spoken language.
If the model has no entry for the region of the locale, its entry for the language is used, for example `de` for `de-AT`.
Recognition fails if the model declares its supported languages and the requested language is not among them.

Models without target language support (such as Parakeet TDT v3) detect the language on their own, which cannot be overridden.

## Configuration

### Model

| Parameter      | Type    | Default  | Description                                                                                              |
|----------------|---------|----------|----------------------------------------------------------------------------------------------------------|
| `modelName`    | text    | required | ASR model or bundle `.gguf` filename, downloaded if missing (the `.gguf` extension is optional).         |
| `preloadModel` | boolean | `false`  | Keep the ASR and VAD models loaded in memory across recognition sessions instead of loading on each run. |

Concurrent recognition sessions share the same loaded models.
With `preloadModel` enabled, the models are only reloaded when `modelName`, `vadModelName`, `threads` or `backends` change.

### Transcription Behavior (Advanced)

| Parameter             | Type    | Default   | Description                                                                                                      |
|-----------------------|---------|-----------|------------------------------------------------------------------------------------------------------------------|
| `mode`                | text    | `AUTO`    | Transcription mode: `AUTO` (streaming if supported, offline otherwise), `OFFLINE` (VAD + batch), or `STREAMING`. |
| `decoder`             | text    | `DEFAULT` | Decoder override for offline transcription (`DEFAULT`, `CTC`, `TRANSDUCER`).                                     |
| `singleUtteranceMode` | boolean | `true`    | Stop listening as soon as the first utterance finishes (`<EOU>` in streaming mode or speech end in VAD).         |

### Audio Stream & Stopping Limits (Advanced)

| Parameter            | Type    | Default | Description                                                                                                                |
|----------------------|---------|---------|----------------------------------------------------------------------------------------------------------------------------|
| `stepSeconds`        | decimal | `0.1`   | Audio chunk duration in seconds read from the audio stream per step.                                                       |
| `maxSeconds`         | integer | `10`    | Maximum duration in seconds of audio processed in a single recognition session.                                            |
| `initSilenceSeconds` | decimal | `5.0`   | Maximum initial silence in seconds before aborting recognition when no speech has started.                                 |
| `maxSilenceSeconds`  | decimal | `1.0`   | Silence duration in seconds after speech that marks the end of an utterance. In streaming mode, this requires a VAD model. |

### Voice Activity Detection (Advanced)

| Parameter          | Type    | Default               | Description                                                                                                                                |
|--------------------|---------|-----------------------|--------------------------------------------------------------------------------------------------------------------------------------------|
| `vadModelName`     | text    | `silero-vad-f32.gguf` | Standalone Silero VAD `.gguf` filename, downloaded if missing. If empty, the `vad` component of a bundle GGUF is used, or VAD is disabled. |
| `vadThreshold`     | decimal | `0.5`                 | Speech probability threshold (`0.05` - `0.95`) for Silero VAD.                                                                             |
| `minSpeechSeconds` | decimal | `0.25`                | Minimum speech duration in seconds required to trigger a VAD speech start event.                                                           |
| `speechPadSeconds` | decimal | `1.0`                 | Padding in seconds added around speech segments detected by VAD.                                                                           |

### CPU Performance (Advanced)

| Parameter  | Type    | Default | Description                                                                |
|------------|---------|---------|----------------------------------------------------------------------------|
| `threads`  | integer | `0`     | Number of CPU threads per backend instance (`0` uses the library default). |
| `backends` | integer | `1`     | Number of parallel CPU backend instances configured on the ASR model.      |

### Configuration via a Text File

To configure the service via a text file, create `$OPENHAB_CONF/services/parakeetstt.cfg`:

```ini
# Model
org.openhab.voice.parakeetstt:modelName=tdt-0.6b-v3-q8_0.gguf
org.openhab.voice.parakeetstt:preloadModel=true

# Transcription Behavior
org.openhab.voice.parakeetstt:mode=AUTO
org.openhab.voice.parakeetstt:decoder=DEFAULT
org.openhab.voice.parakeetstt:singleUtteranceMode=true

# Audio Stream & Stopping Limits
org.openhab.voice.parakeetstt:stepSeconds=0.1
org.openhab.voice.parakeetstt:maxSeconds=10
org.openhab.voice.parakeetstt:initSilenceSeconds=5.0
org.openhab.voice.parakeetstt:maxSilenceSeconds=1.0

# Voice Activity Detection
org.openhab.voice.parakeetstt:vadModelName=silero-vad-f32.gguf
org.openhab.voice.parakeetstt:vadThreshold=0.5
org.openhab.voice.parakeetstt:minSpeechSeconds=0.25
org.openhab.voice.parakeetstt:speechPadSeconds=1.0

# CPU Performance
org.openhab.voice.parakeetstt:threads=0
org.openhab.voice.parakeetstt:backends=1
```

### Default Speech-to-Text Configuration

You can select Parakeet as your default Speech-to-Text service in Main UI:

- Go to **Settings**.
- Edit **System Settings -> Voice**.
- Set **Parakeet** as **Speech-to-Text Service**.

Alternatively, configure it in `$OPENHAB_CONF/services/runtime.cfg`:

```ini
org.openhab.voice:defaultSTT=parakeetstt
```
