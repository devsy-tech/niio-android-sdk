// Niio chat support (your Niio chat agent) inside React Native apps.
//
//   await NiioChat.configure({
//     deploymentId: 'YOUR_WIDGET_ID',
//     tokenProvider: () => myBackend.fetchNiioSessionToken(),
//   });
//   await NiioChat.open();
//
// Android only for now: check NiioChat.isSupported before showing a chat
// button. Elsewhere configure() and reset() do nothing and open() throws.
import { NativeEventEmitter, NativeModules, Platform } from 'react-native';

import { createNiioChat } from './core';

const NiioChat = createNiioChat({
  native: NativeModules.NiioChat,
  platform: Platform.OS,
  makeEmitter: (native) => new NativeEventEmitter(native),
});

export const NiioChatTheme = Object.freeze({ LIGHT: 'light', DARK: 'dark', SYSTEM: 'system' });
export { NiioChat };
export default NiioChat;
