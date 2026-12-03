# Niio Android SDK

Add your Niio chat agent to an Android app as in-app chat support. The SDK shows the
same chat widget you set up in the Niio portal: its agent, permissions, colours and
empty-chat screen all come from the portal, so changes there reach your app without
an app update.

- Android 8.0 (API 26) or newer
- No dependencies beyond the Android framework
- Streaming replies, voice notes, voice calls, attachments, chat history, light and dark themes
- **Flutter** and **React Native** apps: see [flutter/](flutter/README.md) and
  [react-native/](react-native/README.md) (Android only for now)

## 1. Create an Android widget

In the Niio portal, open **Deploy → Android** and create a widget: pick its agent and
what customers may do. Copy its **widget ID**.

To see it working before you write any code, choose a customer, tap **Show QR code**
and scan it with the demo app (see [Demo app](#demo-app)).

## 2. Make session tokens on your server

The chat runs as one of your customers, with a short-lived session token. Your
**server** makes it with your Niio API key. The key must never be in the app, because
anyone can read it out of an APK.

```bash
curl -X POST "https://api.niio.ai/v1/client/session-token/" \
  -H "Content-Type: application/json" \
  -H "X-API-Key: YOUR_API_KEY" \
  -d '{
    "clientUserId": "THE_CUSTOMER_UUID",
    "deploymentId": "YOUR_WIDGET_ID",
    "expiresInMinutes": 30
  }'
# -> { "token": "eyJ...", "expiresAt": "..." }
```

Give your app an endpoint that returns a token for the signed-in customer.

## 3. Add the SDK

```kotlin
// settings.gradle.kts
dependencyResolutionManagement {
    repositories {
        google()
        mavenCentral()
        maven("https://jitpack.io")
    }
}

// app/build.gradle.kts
dependencies {
    implementation("com.github.devsy-tech:niio-android-sdk:1.1.0")
}
```

## 4. Open the chat

```kotlin
import ai.niio.chat.NiioChat
import ai.niio.chat.NiioChatConfig
import ai.niio.chat.NiioChatTheme

// Once the customer is signed in. If they stay signed in, do it in
// Application.onCreate, so a chat Android restores later still works.
NiioChat.configure(
    context = applicationContext,
    config = NiioChatConfig(
        deploymentId = "YOUR_WIDGET_ID",
        theme = NiioChatTheme.SYSTEM,     // or LIGHT / DARK
    ),
) {
    // Runs on a background thread, before the chat opens and again shortly
    // before each token expires. Return a token from YOUR server.
    myBackend.fetchNiioSessionToken()
}

// Your "Chat with us" button:
NiioChat.open(context)

// When the customer signs out:
NiioChat.reset()
```

Or use the ready-made floating button:

```xml
<ai.niio.chat.NiioChatButton
    android:layout_width="wrap_content"
    android:layout_height="wrap_content"
    android:layout_gravity="bottom|end"
    android:layout_margin="20dp"
    app:niio_text="Chat with us"
    app:niio_color="#0F766E" />
```

Without `niio_text` it is a round icon button. Set `onNotConfigured` on it to handle
a tap before `configure` (for example, to ask the customer to sign in).

### Java

```java
NiioChat.configure(context, new NiioChatConfig("YOUR_WIDGET_ID"), () -> myBackend.fetchNiioSessionToken());
NiioChat.open(context);
```

## Reference

| | |
|---|---|
| `NiioChatConfig(deploymentId, widgetUrl, apiUrl, theme)` | `widgetUrl` defaults to `https://app.niio.ai`. `apiUrl` is only for a non-default Niio API. |
| `NiioChat.configure(context, config, tokenProvider)` | Call again to change widget or customer. |
| `NiioChat.open(context)` / `NiioChat.intent(context)` | The intent is for notifications, shortcuts and home-screen widgets. |
| `NiioChat.reset()` | Forgets the configuration and the widget's stored data. |
| `NiioChat.isConfigured` | |
| `NiioChat.listener` | `NiioChatEvent`s on the main thread: `Opened`, `Closed`, `TokenReceived`, `TokenFailed`, `PageFailed`. |

**Permissions.** The SDK adds `INTERNET`, `RECORD_AUDIO` and `MODIFY_AUDIO_SETTINGS` to
your manifest. The microphone is asked for only when the customer first records a voice
note or starts a call. If you turn both off for the widget in the portal, you can remove
the microphone permission:

```xml
<uses-permission android:name="android.permission.RECORD_AUDIO" tools:node="remove" />
```

**Look.** The chat screen's colours come from the widget's settings in the portal. It
draws edge to edge and keeps clear of the status bar, navigation bar and keyboard on
every Android version. Links in replies open in the browser.

**Tokens.** If the token provider fails when the chat opens, the chat closes with a
short message and a `TokenFailed` event. If a refresh fails, the widget asks again,
and the customer sees "session expired" only if the token runs out.

## Demo app

`sample/` is **Niio Demo Mart**, a pretend shop with a *Chat with us* button built
on this SDK. Download its APK from the [latest release](../../releases/latest).

To try a widget: tap **Chat with us**, then **Scan QR**, and scan the QR code from
**Deploy → Android → Show QR code** in the portal. The QR token lasts a day.
**Disconnect** (top bar) goes back to the setup screen.

## Building

```bash
./gradlew :niio-chat:assembleRelease :sample:assembleDebug
```

The Android SDK, the Flutter plugin and the React Native package share one version.
To release one, set it in `gradle.properties`, `flutter/pubspec.yaml`,
`flutter/android/build.gradle`, `react-native/package.json` and
`react-native/android/build.gradle` (`scripts/check-versions.sh` checks them), then
push a tag: `git tag 1.1.1 && git push origin 1.1.1`. JitPack serves it as
`com.github.devsy-tech:niio-android-sdk:1.1.1`, Flutter apps install the plugin from
the tag, and the Release workflow makes a GitHub release with the demo APK and the
React Native package.
