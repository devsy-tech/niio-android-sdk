# Niio Android SDK

Add your Niio chat agent to an Android app as in-app chat support. The SDK shows the
same chat widget you set up in the Niio portal: its agent, permissions, colours and
empty-chat screen all come from the portal, so changes there reach your app without
an app update.

- Android 8.0 (API 26) or newer
- No dependencies beyond the Android framework
- Streaming replies, voice notes, voice calls, attachments, chat history, light and dark themes
- **Flutter** and **React Native** apps: see [flutter/](flutter/README.md) and
  [react-native/](react-native/README.md). They work on iOS too, with the
  [Niio iOS SDK](https://github.com/devsy-tech/niio-ios-sdk) inside (copied in by
  `scripts/sync-ios-sdk.sh` from the version in `ios-sdk.version`)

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
    implementation("com.github.devsy-tech:niio-android-sdk:1.6.0")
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

**The panel.** The chat comes up on a panel over your app. How the customer closes it is
set in the portal (your widget → Appearance → **Chat window**): the chat's X, a bar at the
top edge to drag, or both; and whether it opens over the whole screen or at a smaller
size. Dragged up it takes the whole screen, dragged down it gets small and then closes.
A phone on its side has no small size.

### Java

```java
NiioChat.configure(context, new NiioChatConfig("YOUR_WIDGET_ID"), () -> myBackend.fetchNiioSessionToken());
NiioChat.open(context);
```

## 5. Open it from an order, a ticket, search... (optional)

Say where the chat is opened from and what it is about, and each place gets its own
chat:

```kotlin
NiioChat.open(context, NiioChatOptions(
    source = "order",
    context = mapOf("order_id" to order.id),
    initialMessage = "Hi, I want help with my order #${order.number}",
))
```

| Option | |
|---|---|
| `source` | Where in your app the chat is opened from: `order`, `ticket`, `search`... The agent sees it. |
| `context` | What it is about, such as an order id. The agent sees it. Up to 20 short values. |
| `newChat` | Start another chat even if the customer has one from there. |
| `initialMessage` | Sent as the customer's own first message, once, and only in a chat where nothing has been said yet. |
| `chatId` | Open this chat, one you kept. If it isn't this customer's any more, the other options decide. |
| `title` | The chat's heading this time, such as `Order #5`, in place of the one set in the portal. |

- **Which chat opens.** The customer's latest chat with the same `source` *and* `context`,
  so a second tap on the same order goes back to its chat. If there is none, a new one
  starts. Without options, `open` shows the customer's newest chat, wherever it was
  started from.
- **`context` isn't proof.** Anyone can change what an app sends, so the agent is told
  it is unverified. Don't let it decide what a customer may see.
- **The heading without an app update.** The portal's heading (Appearance → Heading) can
  name what you put in `context`: `Order #{order_id}`. A `title` from the app goes first.

You don't need to keep chat ids: the same `source` and `context` find the chat again. To
link the chat with your order or ticket on your side, listen for new chats:

```kotlin
NiioChat.listener = NiioChatListener { event ->
    if (event is NiioChatEvent.ChatStarted && event.source == "order") {
        myBackend.linkChat(orderId = event.context["order_id"], chatId = event.chatId)
    }
}
```

## 6. Open your screens from the chat (optional)

The product and restaurant cards the agent shows can open a screen of your app. In the
portal, open the agent → **Tools → Tool Display → Carousels → When a customer taps a
card** → *Send an event*, and set:

- **Event name**, such as `open_product`: your app decides which screen that is.
- **Data**: names of your choosing, each filled from a field of the tapped item (its id,
  its restaurant's id...) or with the same text every time. Values arrive as text.

Your app hears it as an event (`NiioChat.listener` holds one listener, so handle every event you use in
the same one):

```kotlin
NiioChat.listener = NiioChatListener { event ->
    if (event is NiioChatEvent.Action) when (event.name) {
        "open_product" -> openProduct(event.data["product_id"])
        "open_restaurant" -> openRestaurant(event.data["restaurant_id"])
    }
}
```

- **The chat closes first**, then your app gets the event, with its own screen back in
  front. Turn *Close the chat first* off in the portal if your app shows its screen over
  the chat.
- **Going back.** Open the event's `chatId` and the customer is back in that chat as they
  left it, without loading it again. The SDK keeps a closed chat for ten minutes, unless
  the phone runs short of memory or a call was going on in it. After that the same chat
  loads afresh.
- **Names you don't know.** Ignore them: more can be added in the portal without an app
  update.
- **Values come from the chat page.** Look the item up by its id, as you would for any
  link into your app; don't take a price or a permission from them.
- A card can also open a link instead: a web page, a phone number (`tel:`) or your app's
  own scheme. Those need no code here.

## 7. Push notifications (optional)

When support or the AI replies while the customer is out of the chat, their phone
gets a notification; tapping it opens that chat. Niio sends it with **your app's
Firebase project**, so your app needs Firebase Cloud Messaging (most apps already
have it).

**In the portal** (Deploy → Android → your widget → Notifications): upload your
Firebase service-account key (Firebase console → Project settings → Service accounts
→ Generate new private key), turn notifications on, and choose whether they show the
message text. **Send test notification** checks it end to end.

**In your app**, three hooks:

```kotlin
// 1. Give Niio the phone's Firebase token: at start-up, and when it changes.
FirebaseMessaging.getInstance().token.addOnSuccessListener { NiioChat.setPushToken(context, it) }

class MyMessagingService : FirebaseMessagingService() {
    override fun onNewToken(token: String) = NiioChat.setPushToken(this, token)

    // 2. While the app is open, Firebase hands messages to you instead of showing
    //    them. Niio's: shown unless that chat is on screen.
    override fun onMessageReceived(message: RemoteMessage) {
        if (NiioChat.handlePush(this, message.data)) return
        // ...your own messages
    }
}

// 3. Your launcher activity: a tapped notification opens its chat.
override fun onCreate(savedInstanceState: Bundle?) {
    super.onCreate(savedInstanceState)
    NiioChat.handleIntent(this, intent)
}
override fun onNewIntent(intent: Intent) {
    super.onNewIntent(intent)
    NiioChat.handleIntent(this, intent)
}
```

- The phone is registered for the configured widget and customer, after each
  `configure`; `reset()` (sign-out) unregisters it, so the next customer doesn't get
  the last one's replies. Call `reset()` before your app forgets the customer's
  login, so your token provider can still answer.
- A tap before `configure` (the customer isn't signed in yet) waits: the chat opens
  when you configure.
- Android 13+ needs the notification permission; ask for it as you do for your other
  notifications.
- Notifications use the channel "Support replies" (`niio_chat`). While the app is in
  the background Firebase shows them with your default notification icon
  (`com.google.firebase.messaging.default_notification_icon`); set
  `NiioChat.notificationIcon` for the ones shown while it's open.
- A later reply in the same chat replaces its notification, and opening the chat
  clears it.

## Reference

| | |
|---|---|
| `NiioChatConfig(deploymentId, widgetUrl, apiUrl, theme)` | `widgetUrl` defaults to `https://app.niio.ai`. `apiUrl` is only for a non-default Niio API. |
| `NiioChat.configure(context, config, tokenProvider)` | Call again to change widget or customer. |
| `NiioChat.open(context, chatId)` / `NiioChat.intent(context, chatId)` | `chatId` is optional (the customer's newest chat). The intent is for notifications, shortcuts and home-screen widgets. |
| `NiioChat.open(context, options)` / `NiioChat.intent(context, options)` | From a place in your app: `NiioChatOptions(source, context, newChat, initialMessage, chatId, title)`. Throws `IllegalArgumentException` for a `source` or `context` name that isn't letters, digits, `-`, `_` and `.`. |
| `NiioChat.close()` | Closes the chat if it is open. |
| `NiioChat.setPushToken(context, token)` | The phone's Firebase token. |
| `NiioChat.handlePush(context, data)` | A Firebase message while the app is open. False if it isn't Niio's. |
| `NiioChat.handleIntent(context, intent)` | Opens the chat a tapped notification is for. False if it isn't one. |
| `NiioChat.reset()` | Forgets the configuration and the widget's stored data, and unregisters the phone from push notifications. |
| `NiioChat.isConfigured` | |
| `NiioChat.listener` | `NiioChatEvent`s on the main thread: `Opened`, `Closed`, `TokenReceived`, `TokenFailed`, `ChatStarted`, `Action`, `PageFailed`, `PushRegistered`, `PushRegistrationFailed`. |

**Permissions.** The SDK adds `INTERNET`, `RECORD_AUDIO` and `MODIFY_AUDIO_SETTINGS` to
your manifest. The microphone is asked for only when the customer first records a voice
note or starts a call. If you turn both off for the widget in the portal, you can remove
the microphone permission:

```xml
<uses-permission android:name="android.permission.RECORD_AUDIO" tools:node="remove" />
```

**Look.** The chat screen's colours come from the widget's settings in the portal. It
draws edge to edge and keeps clear of the status bar, navigation bar and keyboard on
every Android version. Links in replies open in the browser. Your screen stays in view
behind the panel, so it is paused while the chat is open, not stopped. If your app
overrides the `niio_ChatTheme` style, start from the SDK's and keep it see-through
(`android:windowIsTranslucent`).

**Tokens.** If the token provider fails when the chat opens, the chat closes with a
short message and a `TokenFailed` event. If a refresh fails, the widget asks again,
and the customer sees "session expired" only if the token runs out.

## Demo app

`sample/` is the **NIIO** app, a pretend shop with a *Chat with us* button built
on this SDK. Download its APK from the [latest release](../../releases/latest).

To try a widget: tap **Chat with us**, then **Scan QR**, and scan the QR code from
**Deploy → Android → Show QR code** in the portal. The QR token lasts a day.
**Get help** on an order then opens that order's own chat, with `source = "order"`;
**Open the chat from** has the other sources, first messages and opening a chat by its
id. A tapped card that sends an event opens a screen with the event's name and data, and
**Back to the chat** returns to it as it was. **Disconnect** (top bar) goes back to the setup screen.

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
