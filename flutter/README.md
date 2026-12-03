# niio_chat (Flutter)

Your Niio chat agent as in-app chat support in a Flutter app. It wraps the
[Niio Android SDK](../README.md), so the chat is the same widget you set up in the
Niio portal.

**Android only for now.** On iOS and web, `NiioChat.isSupported` is false,
`configure` and `reset` do nothing, and `open` throws, so your app still builds and
runs there. Hide the chat button where it isn't supported.

## 1. Set up the widget and tokens

Do steps 1 and 2 of the [Android SDK guide](../README.md): create an Android widget
in **Deploy → Android**, and give your server an endpoint that makes session tokens.
The API key stays on your server.

## 2. Add the plugin

```yaml
# pubspec.yaml
dependencies:
  niio_chat:
    git:
      url: https://github.com/devsy-tech/niio-android-sdk.git
      path: flutter
      ref: 1.1.0
```

The SDK needs Android 8.0 or newer, so in `android/app/build.gradle` (or
`build.gradle.kts`) set:

```groovy
minSdk = 26        // instead of flutter.minSdkVersion
```

The plugin adds the JitPack repository to your Android build. If your build is set up
to refuse that (`repositoriesMode` `FAIL_ON_PROJECT_REPOS`), add
`maven { url = uri("https://jitpack.io") }` to your repositories yourself.

## 3. Open the chat

```dart
import 'package:niio_chat/niio_chat.dart';

// Once the customer is signed in:
await NiioChat.configure(
  deploymentId: 'YOUR_WIDGET_ID',
  theme: NiioChatTheme.system,           // or light / dark
  tokenProvider: () async {
    // Runs before the chat opens and again before each token expires.
    // Return a token from YOUR server.
    return await myBackend.fetchNiioSessionToken();
  },
);

// Your "Chat with us" button:
if (NiioChat.isSupported) {
  await NiioChat.open();
}

// When the customer signs out:
await NiioChat.reset();
```

Events, for logging or analytics:

```dart
NiioChat.onEvent = (event) => debugPrint('$event');
// event.type: opened, closed, tokenReceived, tokenFailed, pageFailed
```

## Good to know

- The chat is a native Android screen on top of your Flutter app. Your app keeps
  running underneath, and the token provider runs in your app's Dart code.
- If the token provider doesn't answer within 60 seconds, the chat closes with a
  `tokenFailed` event.
- If Android kills your app while the chat is open, the chat closes when it comes back,
  because your Dart code has to configure it again. Call `configure` on start-up if the
  customer stays signed in.

## Example app

`example/` opens the chat with a widget link from the portal (**Deploy → Android →
Show QR code**, then copy the link). To run it:

```bash
cd flutter/example
flutter create --platforms=android .
# set minSdk = 26 in android/app/build.gradle(.kts)
flutter run
```
