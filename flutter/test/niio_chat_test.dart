import 'package:flutter/foundation.dart';
import 'package:flutter/services.dart';
import 'package:flutter_test/flutter_test.dart';
import 'package:niio_chat/niio_chat.dart';

const _widgetId = '3f1c2b9e-8a7d-4c21-9b0e-5d6f7a8b9c0d';

void main() {
  TestWidgetsFlutterBinding.ensureInitialized();
  final messenger = TestDefaultBinaryMessengerBinding.instance.defaultBinaryMessenger;
  final calls = <MethodCall>[];

  setUp(() {
    calls.clear();
    messenger.setMockMethodCallHandler(NiioChat.channel, (call) async {
      calls.add(call);
      switch (call.method) {
        case 'configure':
          final id = (call.arguments as Map)['deploymentId'] as String;
          if (id.length != 36) {
            throw PlatformException(code: 'invalid_config', message: 'deploymentId must be a UUID');
          }
          return null;
        case 'isConfigured':
          return true;
        case 'open':
        case 'sendMessage':
        case 'reset':
        case 'setPushToken':
          return null;
        case 'handlePush':
        case 'handleNotificationTap':
          return true;
      }
      return null;
    });
  });

  tearDown(() {
    messenger.setMockMethodCallHandler(NiioChat.channel, null);
    NiioChat.onEvent = null;
  });

  /// Sends a call from "Android" to Dart, the way the plugin does.
  Future<Object?> fromAndroid(String method, [Object? args]) async {
    const codec = StandardMethodCodec();
    ByteData? reply;
    await messenger.handlePlatformMessage(
      NiioChat.channel.name,
      codec.encodeMethodCall(MethodCall(method, args)),
      (data) => reply = data,
    );
    return codec.decodeEnvelope(reply!);
  }

  test('configure sends the widget settings to Android', () async {
    await NiioChat.configure(
      deploymentId: _widgetId,
      tokenProvider: () async => 'tok',
      apiUrl: 'https://api.example.test',
      theme: NiioChatTheme.dark,
    );
    expect(calls.single.method, 'configure');
    expect(calls.single.arguments, {
      'deploymentId': _widgetId,
      'widgetUrl': 'https://app.niio.ai',
      'apiUrl': 'https://api.example.test',
      'theme': 'dark',
    });
  });

  test('open takes nothing, a chat id, or options', () async {
    await NiioChat.open();
    await NiioChat.open(chatId: 'chat-1');
    await NiioChat.open(
      options: const NiioChatOptions(
        source: 'order',
        context: {'order_id': 5, 'note': null},
        newChat: true,
        initialMessage: 'Hi',
        title: 'Order 5',
      ),
    );
    expect(calls.map((c) => c.arguments), [
      {'chatId': null},
      {'chatId': 'chat-1'},
      {
        'chatId': null,
        'source': 'order',
        'context': {'order_id': '5'},
        'newChat': true,
        'initialMessage': 'Hi',
        'title': 'Order 5',
      },
    ]);
  });

  test('sendMessage takes the words, and where to say them', () async {
    await NiioChat.sendMessage('I changed my address');
    await NiioChat.sendMessage('Hi', options: const NiioChatOptions(source: 'order', context: {'order_id': 5}));
    expect(calls.map((c) => c.method), ['sendMessage', 'sendMessage']);
    expect(calls.map((c) => c.arguments), [
      {'text': 'I changed my address', 'chatId': null},
      {
        'text': 'Hi',
        'chatId': null,
        'source': 'order',
        'context': {'order_id': '5'},
        'newChat': false,
        'initialMessage': null,
        'title': null,
      },
    ]);
  });

  test('a started chat arrives with where it was opened from', () async {
    NiioChatEvent? got;
    await NiioChat.configure(deploymentId: _widgetId, tokenProvider: () async => 'tok');
    NiioChat.onEvent = (event) => got = event;
    await fromAndroid('onEvent', {
      'type': 'chatStarted',
      'chatId': 'chat-1',
      'source': 'order',
      'context': {'order_id': '5'},
    });
    expect(got?.type, NiioChatEventType.chatStarted);
    expect(got?.chatId, 'chat-1');
    expect(got?.source, 'order');
    expect(got?.context, {'order_id': '5'});
  });

  test('a tapped card arrives with its name and data', () async {
    NiioChatEvent? got;
    await NiioChat.configure(deploymentId: _widgetId, tokenProvider: () async => 'tok');
    NiioChat.onEvent = (event) => got = event;
    await fromAndroid('onEvent', {
      'type': 'action',
      'name': 'open_product',
      'data': {'product_id': '42'},
      'chatId': 'chat-1',
    });
    expect(got?.type, NiioChatEventType.action);
    expect(got?.name, 'open_product');
    expect(got?.data, {'product_id': '42'});
    expect(got?.chatId, 'chat-1');
  });

  test('close closes the chat', () async {
    await NiioChat.close();
    expect(calls.single.method, 'close');
  });

  test('a bad widget id is an ArgumentError', () async {
    expect(
      () => NiioChat.configure(deploymentId: 'nope', tokenProvider: () async => 'tok'),
      throwsArgumentError,
    );
  });

  test('Android gets tokens from the Dart token provider', () async {
    var asked = 0;
    await NiioChat.configure(
      deploymentId: _widgetId,
      tokenProvider: () async => 'token-${++asked}',
    );
    expect(await fromAndroid('fetchToken'), 'token-1');
    expect(await fromAndroid('fetchToken'), 'token-2');
  });

  test('a failing token provider becomes an error for Android', () async {
    await NiioChat.configure(
      deploymentId: _widgetId,
      tokenProvider: () async => throw Exception('server down'),
    );
    expect(
      () => fromAndroid('fetchToken'),
      throwsA(isA<PlatformException>().having((e) => e.message, 'message', contains('server down'))),
    );
  });

  test('after reset Android gets no token', () async {
    await NiioChat.configure(deploymentId: _widgetId, tokenProvider: () async => 'tok');
    await NiioChat.reset();
    expect(() => fromAndroid('fetchToken'), throwsA(isA<PlatformException>()));
  });

  test('chat events reach onEvent', () async {
    await NiioChat.configure(deploymentId: _widgetId, tokenProvider: () async => 'tok');
    final events = <NiioChatEvent>[];
    NiioChat.onEvent = events.add;
    await fromAndroid('onEvent', {'type': 'opened'});
    await fromAndroid('onEvent', {'type': 'tokenFailed', 'refresh': true, 'message': 'boom'});
    expect(events.map((e) => e.type), [NiioChatEventType.opened, NiioChatEventType.tokenFailed]);
    expect(events.last.refresh, isTrue);
    expect(events.last.message, 'boom');
  });

  test('open and isConfigured go to Android', () async {
    await NiioChat.open();
    await NiioChat.open(chatId: 'chat-1');
    expect(await NiioChat.isConfigured, isTrue);
    expect(calls.map((c) => c.method), ['open', 'open', 'isConfigured']);
    expect(calls[1].arguments, {'chatId': 'chat-1'});
  });

  test('the Firebase token goes to Android', () async {
    await NiioChat.setPushToken('fcm-token');
    expect(calls.single.method, 'setPushToken');
    expect(calls.single.arguments, {'token': 'fcm-token'});
  });

  test('only Niio messages are handed to Android, as strings', () async {
    expect(await NiioChat.handlePush({'other': 'app'}), isFalse);
    expect(calls, isEmpty);
    expect(await NiioChat.handlePush({'niio': '1', 'niioChatId': 'c1', 'n': 2}), isTrue);
    expect(calls.single.arguments, {
      'data': {'niio': '1', 'niioChatId': 'c1', 'n': '2'},
    });
  });

  test('supported on Android and iOS only', () {
    debugDefaultTargetPlatformOverride = TargetPlatform.iOS;
    expect(NiioChat.isSupported, isTrue);
    debugDefaultTargetPlatformOverride = TargetPlatform.macOS;
    expect(NiioChat.isSupported, isFalse);
    debugDefaultTargetPlatformOverride = TargetPlatform.android;
    expect(NiioChat.isSupported, isTrue);
    debugDefaultTargetPlatformOverride = null;
  });

  test('taps: iOS hands them to the plugin, Android opens them itself', () async {
    debugDefaultTargetPlatformOverride = TargetPlatform.iOS;
    expect(await NiioChat.handleNotificationTap({'niio': '1', 'niioChatId': 'c1'}), isTrue);
    expect(calls.last.method, 'handleNotificationTap');
    expect((calls.last.arguments as Map)['data'], {'niio': '1', 'niioChatId': 'c1'});
    calls.clear();
    expect(await NiioChat.handleNotificationTap({'other': 'x'}), isFalse);
    debugDefaultTargetPlatformOverride = TargetPlatform.android;
    expect(await NiioChat.handleNotificationTap({'niio': '1'}), isTrue);
    expect(calls, isEmpty);
    debugDefaultTargetPlatformOverride = null;
  });
}
