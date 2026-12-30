// The platform-independent part, kept apart from 'react-native' so it can be
// tested with plain Node.
export const DEFAULT_WIDGET_URL = 'https://app.niio.ai';
const TOKEN_REQUEST = 'NiioChatTokenRequest';
const EVENT = 'NiioChatEvent';

// What native code takes: a chat id, or a place in the app.
function chatTarget(target) {
  const options = target !== null && typeof target === 'object' ? target : { chatId: target };
  const context = {};
  for (const [key, value] of Object.entries(options.context ?? {})) {
    if (value != null) context[key] = String(value);
  }
  return {
    chatId: options.chatId ?? null,
    source: options.source ?? null,
    context,
    newChat: options.newChat === true,
    initialMessage: options.initialMessage ?? null,
    title: options.title ?? null,
  };
}

export function createNiioChat({ native, platform, makeEmitter }) {
  const isSupported = (platform === 'android' || platform === 'ios') && native != null;
  let tokenProvider = null;
  let eventListener = null;
  let emitter = null;

  function listen() {
    if (emitter) return;
    emitter = makeEmitter(native);
    emitter.addListener(TOKEN_REQUEST, async ({ requestId }) => {
      const provider = tokenProvider;
      if (!provider) {
        native.provideToken(requestId, null, 'Call NiioChat.configure first');
        return;
      }
      try {
        const token = await provider();
        if (typeof token !== 'string' || !token.trim()) {
          native.provideToken(requestId, null, 'The token provider returned no token');
        } else {
          native.provideToken(requestId, token, null);
        }
      } catch (e) {
        native.provideToken(requestId, null, String((e && e.message) || e));
      }
    });
    emitter.addListener(EVENT, (event) => {
      if (eventListener) eventListener(event);
    });
  }

  return {
    /** Whether Niio chat works here (Android and iOS). */
    isSupported,

    /** The version of the Niio Android SDK underneath, or null (iOS: see nativeVersionAsync). */
    nativeVersion: isSupported ? (native.getConstants?.().nativeVersion ?? native.nativeVersion ?? null) : null,

    async configure({ deploymentId, tokenProvider: provider, widgetUrl = DEFAULT_WIDGET_URL, apiUrl = null, theme = 'system' }) {
      if (typeof provider !== 'function') throw new TypeError('tokenProvider must be a function');
      if (!isSupported) return;
      listen();
      tokenProvider = provider;
      try {
        await native.configure({ deploymentId, widgetUrl, apiUrl, theme });
      } catch (e) {
        tokenProvider = null;
        throw e;
      }
    },

    /**
     * open(): the customer's newest chat. open('chat-id'): that chat. Or from a
     * place in your app: open({ source, context, newChat, initialMessage, chatId, title }).
     */
    async open(target = null) {
      if (!isSupported) throw new Error('Niio chat works on Android and iOS only');
      await native.open(chatTarget(target));
    },

    /**
     * Says text in the chat as the customer, and shows the chat: after they
     * changed their address on your screen, for example. Said in the chat on
     * screen, or in the customer's newest; with a target (as open takes it), in
     * that chat: pass the chatId a tapped card came with. A blank text only opens the chat.
     */
    async sendMessage(text, target = null) {
      if (!isSupported) throw new Error('Niio chat works on Android and iOS only');
      await native.sendMessage(String(text ?? ''), chatTarget(target));
    },

    /** Closes the chat if it is open. */
    async close() {
      if (!isSupported) return;
      await native.close();
    },

    /**
     * The phone's Firebase Cloud Messaging token (@react-native-firebase/messaging
     * getToken / onTokenRefresh). Registered with Niio for the configured
     * widget and customer.
     */
    async setPushToken(token) {
      if (!isSupported) return;
      await native.setPushToken(token ?? null);
    },

    /** Whether a Firebase message's data is a Niio reply notification. */
    isNiioPush(data) {
      return !!data && data.niio === '1';
    },

    /**
     * A Firebase message that arrived while the app is open (onMessage): shows
     * it, unless its chat is on screen. Resolves false for messages that
     * aren't Niio's. On iOS @react-native-firebase shows it (set its foreground
     * presentation options); if its chat is on screen, this takes it back off.
     * Taps: on Android the package opens them itself; on iOS pass them to
     * handleNotificationTap.
     */
    async handlePush(data) {
      if (!isSupported || !data || data.niio !== '1') return false;
      const strings = {};
      for (const [key, value] of Object.entries(data)) {
        if (value != null) strings[key] = String(value);
      }
      return native.handlePush(strings);
    },

    /**
     * A tapped notification (onNotificationOpenedApp, and getInitialNotification
     * when the tap started the app): opens its chat (after configure, if not
     * yet). Resolves false for messages that aren't Niio's. Needed on iOS; on
     * Android the package opens tapped notifications itself.
     */
    async handleNotificationTap(data) {
      if (!isSupported || !data || data.niio !== '1') return false;
      if (platform !== 'ios') return true;
      const strings = {};
      for (const [key, value] of Object.entries(data)) {
        if (value != null) strings[key] = String(value);
      }
      return native.handleNotificationTap(strings);
    },

    async reset() {
      tokenProvider = null;
      if (!isSupported) return;
      await native.reset();
    },

    /** The version of the Niio Android or iOS SDK underneath, or null. */
    async nativeVersionAsync() {
      if (!isSupported) return null;
      if (typeof native.version === 'function') return native.version();
      return native.getConstants?.().nativeVersion ?? native.nativeVersion ?? null;
    },

    async isConfigured() {
      if (!isSupported) return false;
      return native.isConfigured();
    },

    /**
     * Hears what happens in the chat: { type: 'opened' | 'closed' |
     * 'tokenReceived' | 'tokenFailed' | 'pageFailed', refresh?, message? }, or
     * { type: 'chatStarted', chatId, source, context } for a new chat, or
     * { type: 'action', name, data, chatId } when the customer tapped something
     * your app handles, such as a product.
     * Returns a function that stops listening.
     */
    onEvent(listener) {
      if (isSupported) listen();
      eventListener = listener;
      return () => {
        if (eventListener === listener) eventListener = null;
      };
    },
  };
}
