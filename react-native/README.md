# react-native-talking-avatar

A React Native wrapper for [TalkingAvatarSDK](https://github.com/elumalai-oorsevagan/talking-avatar-sdk). It adds an in-app floating, talking 3D avatar to your app, with lip sync, emotions, gestures, runtime avatar switching and appearance parameters.

**Android only.** Requires React Native ≥ 0.81 (Kotlin 2.1+, compileSdk 36). It works with the New Architecture (through the interop layer) and with the old one. Licence: Apache-2.0.

## Install

```bash
npm install react-native-talking-avatar
```

Autolinking adds the native module, and the SDK's Android libraries ship inside the package, so there's nothing to add to Gradle. Make sure `android/build.gradle` uses `compileSdkVersion = 36` (the RN 0.81 default) and `minSdkVersion` ≥ 24.

## Add an avatar model

Put a GLB and its descriptor under `android/app/src/main/assets/`, for example `avatars/me/me.glb` and `avatars/me/me.avatar.json`.

The descriptor format, including the `"appearance"` section, is in [MODEL_AUTHORING.md](https://github.com/elumalai-oorsevagan/talking-avatar-sdk/blob/main/documentation/MODEL_AUTHORING.md). To try the package, copy the test head from `sample-app/src/main/assets/avatars/testhead/` in the SDK repository. It's a procedural stand-in, not a product avatar.

## Use

```ts
import TalkingAvatar from 'react-native-talking-avatar';

// Your TTS: return audio (and ideally viseme timings) for a piece of text.
async function myTts({ text }) {
  const { audioBase64, visemes } = await myBackend.tts(text);
  return { audio: { base64: audioBase64 }, visemes };
}

await TalkingAvatar.initialize(
  { model: 'avatars/me/me.avatar.json', size: { widthDp: 120 }, position: 'bottomEnd' },
  myTts,
);
await TalkingAvatar.show();
await TalkingAvatar.speak('Hello! How can I help?');
await TalkingAvatar.setEmotion('happy', 0.7);
await TalkingAvatar.playGesture('wave');

// Audio you already have, with Oculus visemes
await TalkingAvatar.speakAudio({
  audio: { uri: 'https://example.com/hello.mp3' }, // needs the INTERNET permission
  visemes: [{ timeMs: 0, viseme: 'SIL' }, { timeMs: 120, viseme: 'PP' }],
});
```

## Change the avatar and its look

```ts
// Switch model at runtime: resolves with the new model's name once it's showing.
await TalkingAvatar.setAvatar('avatars/alex/alex.avatar.json');
await TalkingAvatar.setAvatar({ id: 'alex-red', name: 'Alex', model: 'avatars/alex/alex.avatar.json',
  appearance: { hairColor: '#B0442A' } });

// Change the look live
await TalkingAvatar.setAppearance({
  skinColor: '#C68642',
  hairColor: '#2B1B10',
  eyeColor: '#3A7D44',
  outfitColor: '#1E3A5F',
  colors: { lips: '#B5534F' },
  shapes: { faceWidth: 0.4 },
  options: { hairStyle: 'bun' },
});
await TalkingAvatar.setAppearance({}); // back to the model as authored

// See what the model can change
const slots = await TalkingAvatar.getAppearanceSlots();
// { model: 'Alex', colors: ['eyes','hair','lips','outfit','skin'], shapes: ['faceWidth'], options: { hairStyle: ['bun','none','short'] } }
```

## Events

```ts
const sub = TalkingAvatar.addListener((e) => {
  if (e.type === 'speakingCompleted') console.log('done', e.interrupted);
  if (e.type === 'avatarChanged') console.log('now showing', e.model);
  if (e.type === 'error') console.warn(e.code, e.message);
});
sub.remove();
```

Event types:
- `initialized`, `rendererState`, `avatarChanged`, `error`
- `stateChanged`, `emotionChanged`, `expandedChanged`, `clicked`
- `speakingStarted`, `speakingCompleted`, `listeningStarted`, `listeningStopped`
- `gestureStarted`, `gestureEnded`

## API

| Area | Methods |
|---|---|
| Lifecycle | `initialize(options, audioProvider?)`, `setAudioProvider`, `show({style})`, `hide`, `destroy` |
| Layout | `setSize`, `setPosition(corner, marginDp)`, `setDraggable`, `expand`, `collapse` |
| Avatar | `setAvatar(model \| preset, appearance?)`, `setAppearance`, `getAppearanceSlots` |
| Behaviour | `setState`, `setEmotion`, `playGesture`, `stopGesture` |
| Speech | `speak(text)`, `speakAudio({audio, visemes, emotions})`, `pauseSpeaking`, `resumeSpeaking`, `stopSpeaking` |

Audio can be `{ uri }` (https or file), `{ path }` or `{ base64 }` in WAV, MP3, AAC/M4A or Ogg/Opus. Without visemes, lip sync follows loudness, which is approximate.

## Limitations

- **No iOS.** The SDK is Android-native.
- **No avatar ships.** You provide the GLB models. Realistic avatars come from character tools or artists; check their licence for redistribution.
- **No TTS ships.** You plug in your own through `audioProvider`.
