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
/// Android only for now: check [NiioChat.isSupported] before showing a chat
/// button. Elsewhere [NiioChat.configure] and [NiioChat.reset] do nothing and
/// [NiioChat.open] throws [UnsupportedError].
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

  /// The widget page couldn't load.
  pageFailed,
}

/// Something that happened in the chat, for logging or analytics.
@immutable
class NiioChatEvent {
  const NiioChatEvent(this.type, {this.refresh = false, this.message});

  final NiioChatEventType type;

  /// For token events: whether it was a refresh rather than the first token.
  final bool refresh;

  /// For failures: what went wrong.
  final String? message;

  @override
  String toString() => 'NiioChatEvent(${type.name}'
      '${refresh ? ', refresh' : ''}${message != null ? ', $message' : ''})';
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

  /// Whether Niio chat works on this platform (Android for now).
  static bool get isSupported =>
      !kIsWeb && defaultTargetPlatform == TargetPlatform.android;

  /// Sets the widget and how to get tokens. Call it once the customer is
  /// signed in, and again to change widget or customer.
  ///
  /// [deploymentId] is the Android widget's id from the Niio portal
  /// (Deploy → Android). Throws an [ArgumentError] for a bad id or URL.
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

  /// Opens the chat. [configure] first.
  static Future<void> open() async {
    if (!isSupported) {
      throw UnsupportedError('Niio chat works on Android only for now');
    }
    try {
      await channel.invokeMethod<void>('open');
    } on PlatformException catch (e) {
      if (e.code == 'not_configured') throw StateError(e.message ?? 'Call NiioChat.configure first');
      rethrow;
    }
  }

  /// Forgets the configuration and what the widget stored on the phone. Call
  /// it when the customer signs out.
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

  /// The version of the Niio Android SDK underneath.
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
          ));
        }
        return null;
    }
    throw MissingPluginException('Unknown call ${call.method}');
  }
}
