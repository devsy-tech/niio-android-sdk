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
    | 'chatStarted'
    | 'action'
    | 'pageFailed'
    | 'pushRegistered'
    | 'pushRegistrationFailed';
  /** For token events: a refresh rather than the first token. */
  refresh?: boolean;
  /** For failures: what went wrong. */
  message?: string;
  /**
   * For chatStarted: the new chat. Keep it with your order or ticket to open
   * that chat again by its id. For action: the chat it was tapped in.
   */
  chatId?: string;
  /** For chatStarted: the source it was opened with. */
  source?: string | null;
  /** For chatStarted: the context it was opened with. */
  context?: Record<string, string>;
  /**
   * For action: which screen of your app to open. Set in the Niio portal, on
   * the agent, with its data. The chat has closed by now, unless the portal
   * says to leave it open; open({ chatId }) brings the customer back to it as
   * they left it.
   */
  name?: string;
  /** For action: what to open it with, such as a product id. */
  data?: Record<string, string>;
}

/**
 * What to open the chat on: which of your customer's chats, and what to tell
 * the agent about where they came from. With a source or context, the chat
 * opens on the customer's latest chat from that same place about that same
 * thing, and starts one if there is none.
 */
export interface NiioChatOpenOptions {
  /**
   * Where in your app the chat is opened from: 'order', 'ticket', 'search'... The
   * agent reads it. Up to 50 letters, digits, '-', '_' and '.'; upper and
   * lower case are the same.
   */
  source?: string | null;
  /**
   * What it is about, for the agent to read, such as an order id: up to 20
   * texts or numbers. The agent treats it as unverified: anyone can change what
   * an app sends.
   */
  context?: Record<string, string | number | boolean | null | undefined> | null;
  /** Start another chat even if the customer has one from there. */
  newChat?: boolean;
  /** Sent as the customer's own first message, once, and only if nothing has been said in the chat yet. */
  initialMessage?: string | null;
  /** Open this chat (kept from a chatStarted event). If it isn't this customer's any more, the other options decide. */
  chatId?: string | null;
  /** The chat's heading this time, in place of the one set in the Niio portal. Up to 80 characters. */
  title?: string | null;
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
  /** Opens the chat: that chat id, or the customer's newest; or from a place in your app. Configure first. */
  open(target?: string | NiioChatOpenOptions | null): Promise<void>;
  /**
   * Says `text` in the chat as the customer, and shows the chat: after they
   * changed their address on your screen, for example, so the agent goes on
   * from there. The agent answers it like any other message.
   *
   * Without a `target` it is said in the chat on screen, or in the customer's
   * newest; with one, in the chat it leads to: pass the `chatId` a tapped card
   * came with. Unlike
   * `initialMessage` it is said however long the chat is. It waits for a chat
   * that is loading and for a reply that is being written. Up to 4000
   * characters; a blank text only opens the chat. Rejects as open() does.
   */
  sendMessage(text: string, target?: string | NiioChatOpenOptions | null): Promise<void>;
  /** Closes the chat if it is open. */
  close(): Promise<void>;
  /** The phone's Firebase token; registered with Niio for the configured widget and customer. */
  setPushToken(token: string | null | undefined): Promise<void>;
  /** Whether a Firebase message's data is a Niio reply notification. */
  isNiioPush(data: Record<string, unknown> | null | undefined): boolean;
  /** A tapped notification: opens its chat. Needed on iOS; Android opens taps itself. */
  handleNotificationTap(data: Record<string, unknown>): Promise<boolean>;
  /**
   * A Firebase message that arrived while the app is open: shows it unless its
   * chat is on screen. Resolves false for messages that aren't Niio's.
   */
  handlePush(data: Record<string, unknown> | null | undefined): Promise<boolean>;
  /** Forgets the configuration and the widget's stored data. Call on sign-out. */
  reset(): Promise<void>;
  isConfigured(): Promise<boolean>;
  /** Returns a function that stops listening. */
  onEvent(listener: ((event: NiioChatEvent) => void) | null): () => void;
}

export declare const NiioChat: NiioChatApi;
export default NiioChat;
