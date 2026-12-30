/// Niio chat support (your Niio chat agent) inside Flutter apps.
///
/// ```dart
/// await NiioChat.configure(
///   deploymentId: 'YOUR_WIDGET_ID',
///   tokenProvider: () => myBackend.fetchNiioSessionToken(),
/// );
/// await NiioChat.open();
/// ```
///
/// Android and iOS: check [NiioChat.isSupported] before showing a chat
/// button. Elsewhere (web, desktop) [NiioChat.configure] and [NiioChat.reset]
/// do nothing and [NiioChat.open] throws [UnsupportedError].
library niio_chat;

import 'dart:async';

import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';

/// Gets a Niio session token for the signed-in customer from YOUR server, which
/// mints it with `POST /v1/client/session-token/` and your API key. Never put
/// the API key in the app.
///
/// Called before the chat opens and again shortly before each token expires.
/// Throw if no token can be had.
typedef NiioTokenProvider = Future<String> Function();

/// Which of the widget's colour sets the chat uses.
enum NiioChatTheme { light, dark, system }

enum NiioChatEventType {
  /// The chat screen opened.
  opened,

  /// The customer closed the chat.
  closed,

  /// A token came from the token provider ([NiioChatEvent.refresh] for a later one).
  tokenReceived,

  /// The token provider failed. The first time, the chat closes.
  tokenFailed,

  /// A new chat was started: see [NiioChatEvent.chatId], [NiioChatEvent.source]
  /// and [NiioChatEvent.context].
  chatStarted,

  /// The customer tapped something your app handles, such as a product: see
  /// [NiioChatEvent.name] and [NiioChatEvent.data].
  action,

  /// The widget page couldn't load.
  pageFailed,

  /// This phone is registered with Niio for push notifications.
  pushRegistered,

  /// Registering for push notifications failed (tried again on the next configure).
  pushRegistrationFailed,
}

/// Something that happened in the chat, for logging or analytics.
@immutable
class NiioChatEvent {
  const NiioChatEvent(
    this.type, {
    this.refresh = false,
    this.message,
    this.chatId,
    this.source,
    this.context = const {},
    this.name,
    this.data = const {},
  });

  final NiioChatEventType type;

  /// For token events: whether it was a refresh rather than the first token.
  final bool refresh;

  /// For failures: what went wrong.
  final String? message;

  /// For [NiioChatEventType.chatStarted]: the new chat. Keep it with your order
  /// or ticket if you want to open that chat again by its id.
  ///
  /// For [NiioChatEventType.action]: the chat it was tapped in.
  final String? chatId;

  /// For [NiioChatEventType.chatStarted]: the [NiioChatOptions.source] it was
  /// opened with.
  final String? source;

  /// For [NiioChatEventType.chatStarted]: the [NiioChatOptions.context] it was
  /// opened with.
  final Map<String, String> context;

  /// For [NiioChatEventType.action]: which screen of your app to open. Set in
  /// the Niio portal, on the agent, with its [data].
  ///
  /// The chat has closed by now, unless the portal says to leave it open.
  /// [NiioChat.open] with its [chatId] brings the customer back to it as they
  /// left it.
  final String? name;

  /// For [NiioChatEventType.action]: what to open it with, such as a product id.
  final Map<String, String> data;

  @override
  String toString() => 'NiioChatEvent(${type.name}'
      '${refresh ? ', refresh' : ''}${message != null ? ', $message' : ''}'
      '${chatId != null ? ', $chatId' : ''}${source != null ? ', $source' : ''}'
      '${context.isNotEmpty ? ', $context' : ''}'
      '${name != null ? ', $name' : ''}${data.isNotEmpty ? ', $data' : ''})';
}

/// What to open the chat on: which of your customer's chats, and what to tell
/// the agent about where they came from.
///
/// ```dart
/// await NiioChat.open(options: NiioChatOptions(
///   source: 'order',
///   context: {'order_id': order.id},
///   initialMessage: 'Hi, I want help with my order #${order.number}',
/// ));
/// ```
///
/// With a [source] or [context], the chat opens on the customer's latest chat
/// from that same place about that same thing, and starts one if there is none.
@immutable
class NiioChatOptions {
  const NiioChatOptions({
    this.source,
    this.context = const {},
    this.newChat = false,
    this.initialMessage,
    this.chatId,
    this.title,
  });

  /// Where in your app the chat is opened from: 'order', 'ticket', 'search'...
  /// The agent reads it. Up to 50 letters, digits, `-`, `_` and `.`; upper and
  /// lower case are the same.
  final String? source;

  /// What it is about, for the agent to read, such as an order id: up to 20
  /// texts or numbers. The agent treats it as unverified: anyone can change
  /// what an app sends.
  final Map<String, Object?> context;

  /// Start another chat even if the customer has one from there.
  final bool newChat;

  /// Sent as the customer's own first message, once, and only if nothing has
  /// been said in the chat yet.
  final String? initialMessage;

  /// Open this chat (one you kept from [NiioChatEventType.chatStarted]). If it
  /// isn't this customer's any more, the other options decide.
  final String? chatId;

  /// The chat's heading this time, in place of the one set in the Niio portal.
  /// Up to 80 characters.
  final String? title;
}

class NiioChat {
  NiioChat._();

  static const String defaultWidgetUrl = 'https://app.niio.ai';

  @visibleForTesting
  static const MethodChannel channel = MethodChannel('ai.niio.chat');

  static NiioTokenProvider? _tokenProvider;
  static bool _listening = false;

  /// Hears what happens in the chat.
  static void Function(NiioChatEvent event)? onEvent;

  /// Whether Niio chat works on this platform (Android and iOS).
  static bool get isSupported =>
      !kIsWeb &&
      (defaultTargetPlatform == TargetPlatform.android ||
          defaultTargetPlatform == TargetPlatform.iOS);

  /// Sets the widget and how to get tokens. Call it once the customer is
  /// signed in, and again to change widget or customer.
  ///
  /// [deploymentId] is the widget's id from the Niio portal: an Android widget
  /// (Deploy → Android) on Android, an iOS widget (Deploy → iOS) on iOS. Pick
  /// it with `defaultTargetPlatform`. Throws an [ArgumentError] for a bad id or URL.
  static Future<void> configure({
    required String deploymentId,
    required NiioTokenProvider tokenProvider,
    String widgetUrl = defaultWidgetUrl,
    String? apiUrl,
    NiioChatTheme theme = NiioChatTheme.system,
  }) async {
    if (!isSupported) return;
    _listen();
    _tokenProvider = tokenProvider;
    try {
      await channel.invokeMethod<void>('configure', <String, Object?>{
        'deploymentId': deploymentId,
        'widgetUrl': widgetUrl,
        'apiUrl': apiUrl,
        'theme': theme.name,
      });
    } on PlatformException catch (e) {
      _tokenProvider = null;
      if (e.code == 'invalid_config') throw ArgumentError(e.message);
      rethrow;
    }
  }

  /// Opens the chat: [chatId], or the customer's newest; or from a place in
  /// your app, with [options]. [configure] first.
  ///
  /// Throws an [ArgumentError] for options the server would refuse.
  static Future<void> open({String? chatId, NiioChatOptions? options}) =>
      _show('open', chatId: chatId, options: options);

  /// Says [text] in the chat as the customer, and shows the chat: after they
  /// changed their address on your screen, for example, so the agent goes on
  /// from there. The agent answers it like any other message.
  ///
  /// Without [options] it is said in the chat on screen, or in the customer's
  /// newest; with them, in the chat they lead to: pass the
  /// [NiioChatEvent.chatId] a tapped card came with. Unlike
  /// [NiioChatOptions.initialMessage] it is said however long the chat is. It
  /// waits for a chat that is loading and for a reply that is being written. Up
  /// to 4000 characters; a blank text only opens the chat. Throws as [open] does.
  static Future<void> sendMessage(String text, {NiioChatOptions? options}) =>
      _show('sendMessage', text: text, options: options);

  static Future<void> _show(String method, {String? text, String? chatId, NiioChatOptions? options}) async {
    if (!isSupported) {
      throw UnsupportedError('Niio chat works on Android and iOS only');
    }
    try {
      await channel.invokeMethod<void>(method, <String, Object?>{
        if (text != null) 'text': text,
        'chatId': chatId ?? options?.chatId,
        if (options != null) ...{
          'source': options.source,
          'context': {
            for (final entry in options.context.entries)
              if (entry.value != null) entry.key: entry.value.toString(),
          },
          'newChat': options.newChat,
          'initialMessage': options.initialMessage,
          'title': options.title,
        },
      });
    } on PlatformException catch (e) {
      if (e.code == 'invalid_options') throw ArgumentError(e.message);
      if (e.code == 'not_configured') throw StateError(e.message ?? 'Call NiioChat.configure first');
      rethrow;
    }
  }

  /// Closes the chat if it is open.
  static Future<void> close() async {
    if (!isSupported) return;
    await channel.invokeMethod<void>('close');
  }

  /// The phone's Firebase Cloud Messaging token (from `firebase_messaging`).
  /// Pass it at start-up and on `onTokenRefresh`; it is registered with Niio
  /// for the configured widget and customer.
  static Future<void> setPushToken(String? token) async {
    if (!isSupported) return;
    await channel.invokeMethod<void>('setPushToken', <String, Object?>{'token': token});
  }

  /// Whether a Firebase message's data is a Niio reply notification.
  static bool isNiioPush(Map<String, dynamic> data) => data['niio'] == '1';

  /// A Firebase message that arrived while the app is open
  /// (`FirebaseMessaging.onMessage`): shows it, unless its chat is on screen.
  /// Returns false for messages that aren't Niio's, for you to handle.
  ///
  /// On iOS, firebase_messaging shows the notification itself (set its
  /// foreground presentation options); if its chat is on screen, this takes
  /// it straight back off.
  ///
  /// Taps: on Android the plugin opens the chat a tapped notification is for
  /// by itself. On iOS pass taps to [handleNotificationTap].
  static Future<bool> handlePush(Map<String, dynamic> data) async {
    if (!isSupported || !isNiioPush(data)) return false;
    return await channel.invokeMethod<bool>('handlePush', <String, Object?>{
          'data': data.map((key, value) => MapEntry(key, value?.toString())),
        }) ??
        false;
  }

  /// A tapped notification (from `FirebaseMessaging.onMessageOpenedApp`, and
  /// `getInitialMessage()` when the tap started the app): opens its chat
  /// (after [configure], if the app hasn't configured yet). Returns false for
  /// messages that aren't Niio's.
  ///
  /// Needed on iOS; on Android the plugin already opens tapped notifications,
  /// so this only says whether the message is Niio's.
  static Future<bool> handleNotificationTap(Map<String, dynamic> data) async {
    if (!isSupported || !isNiioPush(data)) return false;
    if (defaultTargetPlatform != TargetPlatform.iOS) return true;
    return await channel.invokeMethod<bool>('handleNotificationTap', <String, Object?>{
          'data': data.map((key, value) => MapEntry(key, value?.toString())),
        }) ??
        false;
  }

  /// Forgets the configuration and what the widget stored on the phone, and
  /// stops push notifications to this phone for the customer. Call it when
  /// the customer signs out.
  static Future<void> reset() async {
    _tokenProvider = null;
    if (!isSupported) return;
    await channel.invokeMethod<void>('reset');
  }

  /// Whether [configure] was called (and [reset] not since).
  static Future<bool> get isConfigured async {
    if (!isSupported) return false;
    return await channel.invokeMethod<bool>('isConfigured') ?? false;
  }

  /// The version of the Niio Android or iOS SDK underneath.
  static Future<String?> get nativeVersion async {
    if (!isSupported) return null;
    return channel.invokeMethod<String>('version');
  }

  static void _listen() {
    if (_listening) return;
    _listening = true;
    channel.setMethodCallHandler(_handle);
  }

  static Future<Object?> _handle(MethodCall call) async {
    switch (call.method) {
      case 'fetchToken':
        final provider = _tokenProvider;
        if (provider == null) {
          throw PlatformException(code: 'no_provider', message: 'Call NiioChat.configure first');
        }
        try {
          return await provider();
        } catch (e) {
          throw PlatformException(code: 'token_failed', message: e.toString());
        }
      case 'onEvent':
        final args = Map<Object?, Object?>.from(call.arguments as Map);
        final type = NiioChatEventType.values
            .where((t) => t.name == args['type'])
            .firstOrNull;
        if (type != null) {
          onEvent?.call(NiioChatEvent(
            type,
            refresh: args['refresh'] == true,
            message: args['message'] as String?,
            chatId: args['chatId'] as String?,
            source: args['source'] as String?,
            context: Map<String, String>.from(args['context'] as Map? ?? const {}),
            name: args['name'] as String?,
            data: Map<String, String>.from(args['data'] as Map? ?? const {}),
          ));
        }
        return null;
    }
    throw MissingPluginException('Unknown call ${call.method}');
  }
}
