# niio_chat (Flutter)

Your Niio chat agent as in-app chat support in a Flutter app, on Android and iOS. It
wraps the [Niio Android SDK](../README.md) and the
[Niio iOS SDK](https://github.com/devsy-tech/niio-ios-sdk), so the chat is the same
widget you set up in the Niio portal.

On web and desktop `NiioChat.isSupported` is false, `configure` and `reset` do
nothing, and `open` throws, so your app still builds and runs there. Hide the chat
button where it isn't supported.

**What each part does** is explained once, in the Android SDK guide, and is the same here on both
platforms: [how it works](../README.md#how-it-works),
[every button the customer sees](../README.md#what-the-customer-sees),
[every setting in the portal](../README.md#what-you-set-in-the-portal),
[what happens when...](../README.md#what-happens-when) and
[if something doesn't work](../README.md#if-something-doesnt-work). This guide has what is
particular to Flutter; its [reference](#reference) lists every function and event.

## 1. Set up the widget and tokens

Do steps 1 and 2 of the [Android SDK guide](../README.md): create a widget in
**Deploy → Android** and one in **Deploy → iOS** (each platform has its own widget
ID), and give your server an endpoint that makes session tokens for either. The API
key stays on your server.

## 2. Add the plugin

```yaml
# pubspec.yaml
dependencies:
  niio_chat:
    git:
      url: https://github.com/devsy-tech/niio-android-sdk.git
      path: flutter
      ref: 1.7.0
```

The SDK needs Android 8.0 or newer, so in `android/app/build.gradle` (or
`build.gradle.kts`) set:

```groovy
minSdk = 26        // instead of flutter.minSdkVersion
```

The plugin adds the JitPack repository to your Android build. If your build is set up
to refuse that (`repositoriesMode` `FAIL_ON_PROJECT_REPOS`), add
`maven { url = uri("https://jitpack.io") }` to your repositories yourself.

**iOS** needs iOS 15 or newer: in `ios/Podfile` set `platform :ios, '15.0'` (and the
Runner target's iOS Deployment Target to 15.0). Add to `ios/Runner/Info.plist` (voice
notes, talk mode and photo attachments):

```xml
<key>NSMicrophoneUsageDescription</key>
<string>Record voice notes and talk to support in the chat.</string>
<key>NSCameraUsageDescription</key>
<string>Take photos to send in the chat.</string>
```

## 3. Open the chat

```dart
import 'package:niio_chat/niio_chat.dart';

// Once the customer is signed in:
await NiioChat.configure(
  // Each platform has its own widget (Deploy → Android, Deploy → iOS).
  deploymentId: defaultTargetPlatform == TargetPlatform.iOS ? 'YOUR_IOS_WIDGET_ID' : 'YOUR_ANDROID_WIDGET_ID',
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

**The panel.** The chat comes up on a panel over your app. How the customer closes it is
set in the portal (your widget → Appearance → **Chat window**): the chat's X, a bar at the
top edge to drag, or both; and whether it opens over the whole screen or at a smaller
size. Dragged up it takes the whole screen, dragged down it gets small and then closes.
A phone on its side has no small size.

Events, for logging or analytics:

```dart
NiioChat.onEvent = (event) => debugPrint('$event');
```

They are listed in the [reference](#reference).

## Open it from an order, a ticket, search... (optional)

Say where the chat is opened from and what it is about, and each place gets its own
chat:

```dart
await NiioChat.open(options: NiioChatOptions(
  source: 'order',
  context: {'order_id': order.id},
  initialMessage: 'Hi, I want help with my order #${order.number}',
));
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

```dart
NiioChat.onEvent = (event) {
  if (event.type == NiioChatEventType.chatStarted && event.source == 'order') {
    myBackend.linkChat(orderId: event.context['order_id'], chatId: event.chatId);
  }
};
```

## Open your screens from the chat (optional)

What the agent shows can open a screen of your app: a product or restaurant card when it
is tapped, and the buttons on its other cards, such as *Change address* or an order's
*View details*. In the portal, open the agent → **Tools → Tool Display**:

- **Carousels** → *When a customer taps a card*, for products and restaurants;
- **Cards** → a card's **Buttons**, for each button.

Choose *Send an event* there, and set:

- **Event name**, such as `open_product` or `change_address`: your app decides which screen
  that is.
- **Data**: names of your choosing, each filled from a field of the item (its id, its
  restaurant's id...) or with the same text every time. Values arrive as text.

Your app hears it as an event (`NiioChat.onEvent` holds one listener, so handle every event you use in
the same one):

```dart
NiioChat.onEvent = (event) {
  if (event.type == NiioChatEventType.action) {
    switch (event.name) {
      case 'open_product':
        openProduct(event.data['product_id']);
      case 'open_restaurant':
        openRestaurant(event.data['restaurant_id']);
    }
  }
};
```

- **The chat closes first**, then your app gets the event, with its own screen back in
  front. Turn *Close the chat first* off in the portal if your app shows its screen over
  the chat.
- **Going back.** Open the event's `chatId` and the customer is back in that chat as they
  left it, without loading it again. The SDK keeps a closed chat for ten minutes, unless
  the phone runs short of memory. After that the same chat loads afresh.
- **Names you don't know.** Ignore them: more can be added in the portal without an app
  update.
- **Values come from the chat page.** Look the item up by its id, as you would for any
  link into your app; don't take a price or a permission from them.
- A card or button can also open a link instead: a web page, a phone number (`tel:`) or
  your app's own scheme. Those need no code here.

### Say something in the chat for the customer

When the customer has finished on your screen, tell the chat. It comes back, and the agent
answers the text as the customer's own message:

```dart
await NiioChat.sendMessage(
  'I changed my address',
  options: NiioChatOptions(chatId: event.chatId),
);
```

- **Which chat.** The one your options lead to; here, the one the customer came from.
  Without options it is the chat on screen, or the customer's newest.
- **When.** At once. If the chat is still loading, or the agent is writing a reply, it is
  sent as soon as that is done.
- It is sent every time, however long the chat is. `initialMessage` is only for a chat where
  nothing has been said yet.
- Up to 4000 characters. A blank text only opens the chat.

## Push notifications (optional)

When support or the AI replies while the customer is out of the chat, their phone
gets a notification; tapping it opens that chat. It needs Firebase Cloud Messaging in
your app (`firebase_messaging`) and your Firebase key uploaded in the portal (Deploy →
Android → your widget → Notifications), where **Send test notification** checks it.

```dart
// After NiioChat.configure:
await NiioChat.setPushToken(await FirebaseMessaging.instance.getToken());
FirebaseMessaging.instance.onTokenRefresh.listen(NiioChat.setPushToken);

// While the app is open, Firebase hands messages to Dart instead of showing them.
FirebaseMessaging.onMessage.listen((message) async {
  if (await NiioChat.handlePush(message.data)) return;   // shown unless that chat is on screen
  // ...your own messages
});
```

On Android taps need no code: the plugin opens the chat a tapped notification is for
(once you've called `configure`, if the app starts from the tap).

**On iOS** upload your APNs key to Firebase (Project settings → Cloud Messaging →
Apple app configuration), let firebase_messaging show notifications while the app is
open, and pass taps to the plugin:

```dart
await FirebaseMessaging.instance.setForegroundNotificationPresentationOptions(
    alert: true, badge: true, sound: true);

FirebaseMessaging.onMessageOpenedApp.listen((message) => NiioChat.handleNotificationTap(message.data));
final initial = await FirebaseMessaging.instance.getInitialMessage();   // a tap that started the app
if (initial != null) await NiioChat.handleNotificationTap(initial.data);
```

`handleNotificationTap` does nothing on Android (it only says whether the message is
Niio's), so the same code serves both.
`NiioChat.reset()` (sign-out) stops notifications to this phone for the customer.
Android 13+ needs the notification permission: `FirebaseMessaging.instance.requestPermission()`.

## Good to know

- The chat is a native screen (Android or iOS) on top of your Flutter app. Your app
  keeps running underneath, and the token provider runs in your app's Dart code.
- If the token provider doesn't answer within 60 seconds, the chat closes with a
  `tokenFailed` event.
- If Android kills your app while the chat is open, the chat closes when it comes back,
  because your Dart code has to configure it again. Call `configure` on start-up if the
  customer stays signed in.

## Reference

| | |
|---|---|
| `NiioChat.isSupported` | Whether the chat works here (Android and iOS). |
| `NiioChat.configure(deploymentId:, tokenProvider:, theme:, widgetUrl:, apiUrl:)` | Once the customer is signed in, and again to change widget or customer. `theme` picks the widget's Light or Dark colours; `system` follows the phone. `widgetUrl` and `apiUrl` are only for a non-default Niio. Throws `ArgumentError` for a wrong ID or URL. |
| `NiioChat.open()` | The customer's newest chat. Throws `StateError` before `configure`. |
| `NiioChat.open(chatId: id)` | That chat. |
| `NiioChat.open(options: NiioChatOptions(...))` | From a place in your app. Throws `ArgumentError` for a `source` or `context` name that isn't letters, digits, `-`, `_` and `.`. |
| `NiioChat.sendMessage(text, options: ...)` | Says `text` in the chat as the customer, and shows the chat. `options` are optional: the chat to say it in. |
| `NiioChat.close()` | Closes the chat if it is open. |
| `NiioChat.reset()` | For sign-out: forgets the customer and what the chat stored on the phone, and stops their notifications. On Android it doesn't close a chat that is on screen: call `close()` too. |
| `NiioChat.setPushToken(token)` | The phone's Firebase token. |
| `NiioChat.isNiioPush(data)` | Whether a Firebase message is Niio's. |
| `NiioChat.handlePush(data)` | A Firebase message while the app is open. False if it isn't Niio's. |
| `NiioChat.handleNotificationTap(data)` | Opens the chat a tapped notification is for (iOS; on Android the plugin does it). |
| `NiioChat.isConfigured`, `NiioChat.nativeVersion` | Futures: whether `configure` was called, and the version of the SDK underneath. |
| `NiioChat.onEvent` | Hears the events below. One listener. |

**Events**

| `event.type` | When | What it carries |
|---|---|---|
| `opened` | The chat came on screen. | |
| `closed` | The chat closed: its X, a drag, Back, or your app. | |
| `chatStarted` | A new chat was started: by your options, by the New chat button, or because the customer had none. | `chatId`, `source`, `context` |
| `action` | The customer tapped a card or button set to send an event. | `name`, `data`, `chatId` |
| `tokenReceived` | Your token provider gave a token. | `refresh`: false for the first one of an opening |
| `tokenFailed` | Your token provider failed. The first time, the chat closes. | `refresh`, `message` |
| `pageFailed` | The chat page couldn't load. | `message` |
| `pushRegistered` | This phone gets the customer's notifications. | |
| `pushRegistrationFailed` | It couldn't be registered. Tried again on the next `configure`. | `message` |

## Example app

`example/` opens the chat with a widget link from the portal (**Deploy → Android
(or iOS) → Show QR code**, then copy the link). To run it:

```bash
cd flutter/example
flutter create --platforms=android,ios .
# Android: set minSdk = 26 in android/app/build.gradle(.kts)
# iOS: platform :ios, '15.0' in ios/Podfile (after the first build writes it)
flutter run
```
