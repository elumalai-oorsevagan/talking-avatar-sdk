import { NativeEventEmitter, NativeModules, Platform } from 'react-native';
import type { EmitterSubscription } from 'react-native';

export type AvatarState = 'idle' | 'listening' | 'thinking' | 'speaking' | 'happy' | 'confused' | 'error' | 'stopped';
export type AvatarEmotion = 'neutral' | 'happy' | 'sad' | 'surprised' | 'confused' | 'concerned' | 'excited';
export type AvatarGesture = 'greeting' | 'wave' | 'nod' | 'headShake' | 'point' | 'shrug' | 'thumbsUp' | 'explain';
export type AvatarCorner = 'topStart' | 'topEnd' | 'bottomStart' | 'bottomEnd';
/** Oculus-style visemes used for precise lip sync. */
export type Viseme = 'SIL' | 'PP' | 'FF' | 'TH' | 'DD' | 'KK' | 'CH' | 'SS' | 'NN' | 'RR' | 'AA' | 'E' | 'IH' | 'OH' | 'OU';

export interface AvatarSize {
  widthDp: number;
  heightDp?: number;
}

/** A colour: '#RRGGBB', '#AARRGGBB', or an ARGB number. */
export type Color = string | number;

/**
 * Appearance parameters. Which ones a model supports comes from its descriptor ("appearance");
 * `getAppearanceSlots()` lists them. Unknown parameters are ignored.
 */
export interface AvatarAppearance {
  skinColor?: Color;
  hairColor?: Color;
  eyeColor?: Color;
  outfitColor?: Color;
  /** Any colour slot by name, e.g. { lips: '#B5534F' }. */
  colors?: Record<string, Color>;
  /** Shape sliders 0..1, e.g. { faceWidth: 0.4 }. */
  shapes?: Record<string, number>;
  /** Variant choices, e.g. { hairStyle: 'bun' }. */
  options?: Record<string, string>;
}

export interface AvatarPreset {
  id: string;
  name: string;
  /** Descriptor asset path or absolute file path. */
  model: string;
  appearance?: AvatarAppearance;
}

export interface AppearanceSlots {
  model: string | null;
  colors: string[];
  shapes: string[];
  options: Record<string, string[]>;
}

export interface InitializeOptions {
  /**
   * Avatar descriptor: an Android asset path (for example "avatars/me/me.avatar.json" under
   * android/app/src/main/assets) or an absolute file path to a downloaded descriptor.
   */
  model: string;
  /** Initial look. */
  appearance?: AvatarAppearance;
  size?: AvatarSize;
  expandedSize?: AvatarSize;
  position?: AvatarCorner;
  marginDp?: number;
  draggable?: boolean;
  snapToEdges?: boolean;
  enableGestures?: boolean;
  enableEmotions?: boolean;
  enableIdleMotion?: boolean;
  /** Shifts lip sync against audio (positive = mouth later). */
  lipSyncOffsetMs?: number;
  maxFrameRate?: number;
  debugLogging?: boolean;
  /** How long a JS audio provider may take per request (default 60 000 ms). */
  providerTimeoutMs?: number;
}

export type AudioInput =
  | { uri: string; headers?: Record<string, string> } // https://… (needs INTERNET) or file://…
  | { path: string }
  | { base64: string }; // WAV, MP3, AAC/M4A, Ogg/Opus

export interface VisemeEvent {
  timeMs: number;
  viseme: Viseme;
  weight?: number;
}

export interface EmotionCue {
  timeMs: number;
  emotion: AvatarEmotion;
  intensity?: number;
}

export interface SpeechInput {
  audio: AudioInput;
  /** Viseme timings from your TTS (Azure, Polly, …). Without them, lip sync follows loudness. */
  visemes?: VisemeEvent[];
  /** Emotions applied when the audio reaches each time. */
  emotions?: EmotionCue[];
}

export interface SpeakOptions {
  /** Stop the current utterance first (default true). */
  interrupt?: boolean;
  emotion?: AvatarEmotion;
}

export type SpeechOutcome = 'completed' | 'interrupted';

export interface SpeechRequest {
  text: string;
  emotion?: AvatarEmotion;
  locale?: string;
}

/** Your text-to-speech: turn text into audio (and ideally viseme timings). */
export type AudioProvider = (request: SpeechRequest) => Promise<SpeechInput>;

export type AvatarEvent =
  | { type: 'initialized' }
  | { type: 'stateChanged'; from: AvatarState; state: AvatarState }
  | { type: 'emotionChanged'; emotion: AvatarEmotion; intensity: number }
  | { type: 'speakingStarted'; speechId: string }
  | { type: 'speakingCompleted'; speechId: string; interrupted: boolean }
  | { type: 'listeningStarted' }
  | { type: 'listeningStopped' }
  | { type: 'gestureStarted'; gesture: AvatarGesture }
  | { type: 'gestureEnded'; gesture: AvatarGesture; interrupted: boolean }
  | { type: 'clicked' }
  | { type: 'expandedChanged'; expanded: boolean }
  | { type: 'rendererState'; state: 'idle' | 'loading' | 'ready' | 'failed'; model?: string; gestureClips?: AvatarGesture[]; code?: string; message?: string }
  | { type: 'avatarChanged'; model: string }
  | { type: 'error'; code: string; message: string };

const LINKING_ERROR =
  "react-native-talking-avatar: the native module isn't linked. Rebuild the Android app after installing " +
  '(autolinking), and note that only Android is supported.';

const Native = NativeModules.TalkingAvatar
  ? NativeModules.TalkingAvatar
  : new Proxy(
      {},
      {
        get() {
          throw new Error(Platform.OS === 'android' ? LINKING_ERROR : 'react-native-talking-avatar supports Android only.');
        },
      },
    );

let emitter: NativeEventEmitter | null = null;
function events(): NativeEventEmitter {
  if (!emitter) emitter = new NativeEventEmitter(NativeModules.TalkingAvatar);
  return emitter;
}

let providerSubscription: EmitterSubscription | null = null;

function installProvider(provider: AudioProvider): void {
  providerSubscription?.remove();
  providerSubscription = events().addListener('TalkingAvatarSpeechRequest', async (req: SpeechRequest & { requestId: string }) => {
    try {
      const result = await provider({ text: req.text, emotion: req.emotion, locale: req.locale });
      Native.resolveSpeechRequest(req.requestId, result);
    } catch (e) {
      Native.rejectSpeechRequest(req.requestId, e instanceof Error ? e.message : String(e));
    }
  });
}

/**
 * TalkingAvatar: an in-app floating, talking 3D avatar (Android).
 *
 * ```ts
 * await TalkingAvatar.initialize({ model: 'avatars/me/me.avatar.json' }, myTts);
 * await TalkingAvatar.show();
 * await TalkingAvatar.speak('Hello!');
 * ```
 */
const TalkingAvatar = {
  /**
   * Creates the avatar (once per app process; later calls reuse it). Pass `audioProvider` to make
   * `speak(text)` work through your TTS.
   */
  async initialize(options: InitializeOptions, audioProvider?: AudioProvider): Promise<void> {
    if (audioProvider) installProvider(audioProvider);
    await Native.initialize({ ...options, useJsAudioProvider: !!audioProvider });
  },

  /** Replaces the TTS provider (only effective if one was passed to initialize). */
  setAudioProvider(provider: AudioProvider): void {
    installProvider(provider);
  },

  /** Shows the floating avatar over the current screen. */
  show(options?: { style?: 'transparent' | 'bubble' }): Promise<void> {
    return Native.show(options ?? null);
  },
  hide(): Promise<void> {
    return Native.hide();
  },
  destroy(): Promise<void> {
    providerSubscription?.remove();
    providerSubscription = null;
    return Native.destroy();
  },

  setSize(widthDp: number, heightDp: number = widthDp): Promise<void> {
    return Native.setSize(widthDp, heightDp);
  },
  setPosition(corner: AvatarCorner, marginDp = -1): Promise<void> {
    return Native.setPosition(corner, marginDp);
  },
  setDraggable(draggable: boolean): Promise<void> {
    return Native.setDraggable(draggable);
  },
  expand(): Promise<void> {
    return Native.expand();
  },
  collapse(): Promise<void> {
    return Native.collapse();
  },

  /** Switches avatar at runtime; resolves with the new model's name once it's showing. */
  setAvatar(model: string | AvatarPreset, appearance?: AvatarAppearance): Promise<string> {
    if (typeof model === 'string') return Native.setAvatar(model, appearance ?? null);
    return Native.setAvatar(model.model, model.appearance ?? appearance ?? null);
  },
  /** Changes colours, shape sliders and variant options of the current avatar immediately. */
  setAppearance(appearance: AvatarAppearance): Promise<void> {
    return Native.setAppearance(appearance);
  },
  /** What the loaded avatar can change. */
  getAppearanceSlots(): Promise<AppearanceSlots> {
    return Native.getAppearanceSlots();
  },

  setState(state: AvatarState): Promise<void> {
    return Native.setState(state);
  },
  setEmotion(emotion: AvatarEmotion, intensity = 1): Promise<void> {
    return Native.setEmotion(emotion, intensity);
  },
  /** Resolves false if a higher-priority gesture is playing. */
  playGesture(gesture: AvatarGesture, priority = -1): Promise<boolean> {
    return Native.playGesture(gesture, priority);
  },
  stopGesture(): Promise<void> {
    return Native.stopGesture();
  },

  /** Speaks text through the audio provider. Resolves when speech ends; rejects with an E_* code on failure. */
  speak(text: string, options?: SpeakOptions): Promise<SpeechOutcome> {
    return Native.speak(text, options ?? null);
  },
  /** Plays audio you already have, with optional visemes and emotion cues. */
  speakAudio(speech: SpeechInput, options?: SpeakOptions): Promise<SpeechOutcome> {
    return Native.speakAudio(speech, options ?? null);
  },
  pauseSpeaking(): Promise<void> {
    return Native.pauseSpeaking();
  },
  resumeSpeaking(): Promise<void> {
    return Native.resumeSpeaking();
  },
  stopSpeaking(): Promise<void> {
    return Native.stopSpeaking();
  },

  /** Subscribes to avatar events. Call `.remove()` on the result to unsubscribe. */
  addListener(listener: (event: AvatarEvent) => void): EmitterSubscription {
    return events().addListener('TalkingAvatarEvent', listener);
  },
};

export default TalkingAvatar;
export { TalkingAvatar };
