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
  /** The widget's id from the Niio portal: Deploy → Android on Android, Deploy → iOS on iOS. */
  deploymentId: string;
  tokenProvider: NiioTokenProvider;
  /** Defaults to https://app.niio.ai */
  widgetUrl?: string;
  /** Only for a non-default Niio API. */
  apiUrl?: string | null;
  theme?: NiioChatThemeName;
}

export interface NiioChatEvent {
  type:
    | 'opened'
    | 'closed'
    | 'tokenReceived'
    | 'tokenFailed'
    | 'pageFailed'
    | 'pushRegistered'
    | 'pushRegistrationFailed';
  /** For token events: a refresh rather than the first token. */
  refresh?: boolean;
  /** For failures: what went wrong. */
  message?: string;
}

export interface NiioChatApi {
  /** Whether Niio chat works here (Android and iOS). */
  readonly isSupported: boolean;
  /** The version of the Niio Android SDK underneath, or null (on iOS use nativeVersionAsync). */
  readonly nativeVersion: string | null;
  /** The version of the Niio Android or iOS SDK underneath, or null. */
  nativeVersionAsync(): Promise<string | null>;
  /** Call once the customer is signed in, and again to change widget or customer. */
  configure(options: NiioChatConfigureOptions): Promise<void>;
  /** Opens the chat: chatId, or the customer's latest. Configure first. */
  open(chatId?: string | null): Promise<void>;
  /** The phone's Firebase token; registered with Niio for the configured widget and customer. */
  setPushToken(token: string | null | undefined): Promise<void>;
  /** Whether a Firebase message's data is a Niio reply notification. */
  isNiioPush(data: Record<string, unknown> | null | undefined): boolean;
  /**
   * A Firebase message that arrived while the app is open: shows it unless its
   * chat is on screen. Resolves false for messages that aren't Niio's.
   * Taps need no code.
   */
  /** A tapped notification: opens its chat. Needed on iOS; Android opens taps itself. */
  handleNotificationTap(data: Record<string, unknown>): Promise<boolean>;
  handlePush(data: Record<string, unknown> | null | undefined): Promise<boolean>;
  /** Forgets the configuration and the widget's stored data. Call on sign-out. */
  reset(): Promise<void>;
  isConfigured(): Promise<boolean>;
  /** Returns a function that stops listening. */
  onEvent(listener: ((event: NiioChatEvent) => void) | null): () => void;
}

export declare const NiioChat: NiioChatApi;
export default NiioChat;
