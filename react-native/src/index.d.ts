export type NiioChatThemeName = 'light' | 'dark' | 'system';

export declare const NiioChatTheme: {
  readonly LIGHT: 'light';
  readonly DARK: 'dark';
  readonly SYSTEM: 'system';
};

/**
 * Gets a Niio session token for the signed-in customer from YOUR server, which
 * mints it with `POST /v1/client/session-token/` and your API key. Never put
 * the API key in the app. Called before the chat opens and again shortly
 * before each token expires. Throw if no token can be had.
 */
export type NiioTokenProvider = () => Promise<string>;

export interface NiioChatConfigureOptions {
  /** The Android widget's id from the Niio portal (Deploy → Android). */
  deploymentId: string;
  tokenProvider: NiioTokenProvider;
  /** Defaults to https://app.niio.ai */
  widgetUrl?: string;
  /** Only for a non-default Niio API. */
  apiUrl?: string | null;
  theme?: NiioChatThemeName;
}

export interface NiioChatEvent {
  type: 'opened' | 'closed' | 'tokenReceived' | 'tokenFailed' | 'pageFailed';
  /** For token events: a refresh rather than the first token. */
  refresh?: boolean;
  /** For failures: what went wrong. */
  message?: string;
}

export interface NiioChatApi {
  /** Whether Niio chat works here (Android for now). */
  readonly isSupported: boolean;
  /** The version of the Niio Android SDK underneath, or null. */
  readonly nativeVersion: string | null;
  /** Call once the customer is signed in, and again to change widget or customer. */
  configure(options: NiioChatConfigureOptions): Promise<void>;
  /** Opens the chat. Configure first. */
  open(): Promise<void>;
  /** Forgets the configuration and the widget's stored data. Call on sign-out. */
  reset(): Promise<void>;
  isConfigured(): Promise<boolean>;
  /** Returns a function that stops listening. */
  onEvent(listener: ((event: NiioChatEvent) => void) | null): () => void;
}

export declare const NiioChat: NiioChatApi;
export default NiioChat;
