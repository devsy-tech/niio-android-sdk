# react-native-niio-chat

Your Niio chat agent as in-app chat support in a React Native app. It wraps the
[Niio Android SDK](../README.md), so the chat is the same widget you set up in the
Niio portal.

**Android only for now.** On iOS, `NiioChat.isSupported` is false, `configure` and
`reset` do nothing, and `open` throws, so your app still builds and runs there. Hide
the chat button where it isn't supported.

Works with React Native 0.71 and newer, old and new architecture. For Expo, use a
development build (it has native code, so it doesn't run in Expo Go).

## 1. Set up the widget and tokens

Do steps 1 and 2 of the [Android SDK guide](../README.md): create an Android widget
in **Deploy → Android**, and give your server an endpoint that makes session tokens.
The API key stays on your server.

## 2. Add the package

```bash
npm install https://github.com/devsy-tech/niio-android-sdk/releases/download/1.2.1/react-native-niio-chat-1.2.1.tgz
```

It links itself. The SDK needs Android 8.0 or newer, so in `android/build.gradle` set:

```groovy
minSdkVersion = 26
```

The package adds the JitPack repository to your Android build. If your build is set
up to refuse that, add `maven { url "https://jitpack.io" }` to your repositories
yourself.

## 3. Open the chat

```js
import NiioChat from 'react-native-niio-chat';

// Once the customer is signed in:
await NiioChat.configure({
  deploymentId: 'YOUR_WIDGET_ID',
  theme: 'system',                        // or 'light' / 'dark'
  tokenProvider: async () => {
    // Runs before the chat opens and again before each token expires.
    // Return a token from YOUR server.
    return await myBackend.fetchNiioSessionToken();
  },
});

// Your "Chat with us" button:
if (NiioChat.isSupported) {
  await NiioChat.open();
}

// When the customer signs out:
await NiioChat.reset();
```

Events, for logging or analytics:

```js
const stop = NiioChat.onEvent((event) => console.log(event));
// event.type: 'opened' | 'closed' | 'tokenReceived' | 'tokenFailed' | 'pageFailed'
//             | 'pushRegistered' | 'pushRegistrationFailed'
```

TypeScript types are included.


## Push notifications (optional)

When support or the AI replies while the customer is out of the chat, their phone
gets a notification; tapping it opens that chat. It needs Firebase Cloud Messaging in
your app (`@react-native-firebase/messaging`) and your Firebase key uploaded in the
portal (Deploy → Android → your widget → Notifications), where **Send test
notification** checks it.

```js
import messaging from '@react-native-firebase/messaging';

// After NiioChat.configure:
await NiioChat.setPushToken(await messaging().getToken());
messaging().onTokenRefresh((token) => NiioChat.setPushToken(token));

// While the app is open, Firebase hands messages to JavaScript instead of showing them.
messaging().onMessage(async (message) => {
  if (await NiioChat.handlePush(message.data)) return;   // shown unless that chat is on screen
  // ...your own messages
});
```

Taps need no code: the package opens the chat a tapped notification is for (once
you've called `configure`, if the app starts from the tap). Don't also open it from
`onNotificationOpenedApp` for Niio messages (`NiioChat.isNiioPush(message.data)`).
`NiioChat.reset()` (sign-out) stops notifications to this phone for the customer.
Android 13+ needs the notification permission (`PermissionsAndroid` /
`messaging().requestPermission()`).

## Good to know

- The chat is a native Android screen on top of your app. Your app keeps running
  underneath, and the token provider runs in your JavaScript.
- If the token provider doesn't answer within 60 seconds, the chat closes with a
  `tokenFailed` event.
- If Android kills your app while the chat is open, the chat closes when it comes back,
  because your JavaScript has to configure it again. Call `configure` on start-up if
  the customer stays signed in.

## Example app

[`example/`](example/) opens the chat with a widget link from the portal.
