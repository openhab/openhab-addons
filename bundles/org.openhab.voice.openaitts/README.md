# OpenAI Text-to-Speech

The OpenAI TTS (Text-to-Speech) add-on for openHAB allows you to integrate OpenAI's Text-to-Speech capabilities into your openHAB system.
The advantage of this service over others is that one selected voice can speak different languages.
This is useful, for example, in conjunction with ChatGPT binding, which will help in learning foreign languages.
You can find the price for this service here - <https://developers.openai.com/api/docs/pricing>

The service sends WAV audio when the audio sink supports it, and MP3 otherwise.

## Configuration

To configure the OpenAI TTS, **Settings / Other Services - OpenAI Text-to-Speech** and set:

- **apiKey** - The API key to be used for the requests.
- **apiUrl** - The endpoint to use.
  The default is OpenAI's chat completions endpoint, `https://api.openai.com/v1/chat/completions`.
  For another server with an OpenAI compatible speech endpoint, enter its `/v1/audio/speech` URL.
- **model** - The ID of the model to use.
  If it is not set, the add-on uses `gpt-audio-1.5` with a chat completions endpoint and `tts-1` with a speech endpoint.
- **instructions** - How the voice should sound, for example "Speak slowly and calmly".
- **speed** - The speed of the speech, from 0.25 to 4.0.
  Chat completions endpoints do not use it. Use **instructions** instead.

### OpenAI Model Change

OpenAI shuts down `tts-1`, `tts-1-hd` and `gpt-4o-mini-tts` on January 6, 2027.
If one of them is configured with a `https://api.openai.com` URL, the add-on uses `gpt-audio-1.5` with the chat completions endpoint instead and logs a warning.
Your saved settings are not changed, so update **apiUrl** and **model** to remove the warning.

- `gpt-audio-1.5` costs more: OpenAI lists $64 per million audio output tokens, compared with $12 for `gpt-4o-mini-tts`.
- **speed** no longer has an effect with OpenAI.
- With a regional OpenAI URL, such as `https://eu.api.openai.com`, the settings are not replaced and you have to change them yourself.
- Announcements are now sent as chat completions. The add-on sets `store: false`, so OpenAI does not save the completion for later retrieval, but OpenAI keeps the generated audio for up to 24 hours.
  See [OpenAI's data controls](https://developers.openai.com/api/docs/guides/your-data#chat-completions).
- If the returned audio is a refusal or does not read the requested text, the announcement fails and nothing is cached.

### Default Text-to-Speech and Voice Configuration

You can setup your preferred default Text-to-Speech and default voice in the UI:

- Go to **Settings**.
- Edit **System Services - Voice**.
- Set **OpenAI TTS Service** as **Default Text-to-Speech**.
- Choose your preferred **Default Voice** for your setup.
