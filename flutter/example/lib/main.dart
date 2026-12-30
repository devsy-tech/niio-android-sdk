import 'package:flutter/material.dart';
import 'package:niio_chat/niio_chat.dart';

/// Paste the link from the Niio portal (Deploy → Android → Show QR code, or
/// "Open on phone"), then open the chat. A real app gets its tokens from its
/// own server instead -- see the README.
void main() => runApp(const ExampleApp());

class ExampleApp extends StatelessWidget {
  const ExampleApp({super.key});

  @override
  Widget build(BuildContext context) => MaterialApp(
        title: 'Niio Flutter example',
        theme: ThemeData(colorSchemeSeed: const Color(0xFF0F766E), useMaterial3: true),
        home: const HomePage(),
      );
}

class HomePage extends StatefulWidget {
  const HomePage({super.key});

  @override
  State<HomePage> createState() => _HomePageState();
}

class _HomePageState extends State<HomePage> {
  final _link = TextEditingController();
  final _events = <String>[];
  String? _error;

  @override
  void initState() {
    super.initState();
    NiioChat.onEvent = (event) {
      setState(() => _events.insert(0, event.toString()));
      // A tapped card: open the screen its name stands for.
      if (event.type == NiioChatEventType.action) {
        Navigator.of(context).push(MaterialPageRoute<void>(builder: (_) => TappedPage(event)));
      }
    };
  }

  Future<void> _openChat([NiioChatOptions? options]) async {
    setState(() => _error = null);
    final uri = Uri.tryParse(_link.text.trim());
    final token = uri?.queryParameters['token'];
    final deployment = uri?.queryParameters['deployment'];
    if (uri == null || token == null || deployment == null) {
      setState(() => _error = 'Paste the whole link from the portal');
      return;
    }
    try {
      await NiioChat.configure(
        deploymentId: deployment,
        widgetUrl: uri.origin,
        apiUrl: uri.queryParameters['apiUrl'],
        theme: NiioChatTheme.values.firstWhere(
          (t) => t.name == uri.queryParameters['theme'],
          orElse: () => NiioChatTheme.system,
        ),
        tokenProvider: () async => token,
      );
      await NiioChat.open(options: options);
    } catch (e) {
      setState(() => _error = '$e');
    }
  }

  @override
  Widget build(BuildContext context) => Scaffold(
        appBar: AppBar(title: const Text('Niio Flutter example')),
        body: ListView(
          padding: const EdgeInsets.all(16),
          children: [
            if (!NiioChat.isSupported)
              const Text('Niio chat works on Android and iOS only.'),
            TextField(
              controller: _link,
              minLines: 2,
              maxLines: 4,
              decoration: const InputDecoration(
                labelText: 'Widget link from the Niio portal',
                border: OutlineInputBorder(),
              ),
            ),
            if (_error != null)
              Padding(
                padding: const EdgeInsets.only(top: 8),
                child: Text(_error!, style: TextStyle(color: Theme.of(context).colorScheme.error)),
              ),
            const SizedBox(height: 12),
            FilledButton.icon(
              onPressed: NiioChat.isSupported ? () => _openChat() : null,
              icon: const Icon(Icons.chat_bubble_outline),
              label: const Text('Chat with us'),
            ),
            // An order's own chat.
            OutlinedButton(
              onPressed: NiioChat.isSupported
                  ? () => _openChat(const NiioChatOptions(
                        source: 'order',
                        context: {'order_id': '1001'},
                        initialMessage: 'Hi, I want help with my order #1001',
                        title: 'Order #1001',
                      ))
                  : null,
              child: const Text('Help with order #1001'),
            ),
            OutlinedButton(
              onPressed: () async {
                await NiioChat.reset();
                setState(_events.clear);
              },
              child: const Text('Reset'),
            ),
            const SizedBox(height: 16),
            Text('Events', style: Theme.of(context).textTheme.titleMedium),
            for (final e in _events) Text(e),
          ],
        ),
      );
}

/// What a tapped card opens. A real app shows its product or restaurant here;
/// this one shows the event's name and the data that arrived.
class TappedPage extends StatelessWidget {
  const TappedPage(this.event, {super.key});

  final NiioChatEvent event;

  @override
  Widget build(BuildContext context) => Scaffold(
        appBar: AppBar(title: const Text('Opened from the chat')),
        body: ListView(
          padding: const EdgeInsets.all(16),
          children: [
            Text('Event: ${event.name}', style: Theme.of(context).textTheme.titleMedium),
            for (final entry in event.data.entries) Text('${entry.key}: ${entry.value}'),
            const SizedBox(height: 16),
            // Back to the chat with a word from the customer, so the agent goes
            // on from there: "I changed my address", in a real app.
            FilledButton(
              onPressed: () {
                Navigator.of(context).pop();
                NiioChat.sendMessage('Done: ${event.name}', options: NiioChatOptions(chatId: event.chatId));
              },
              child: const Text("Tell the chat it's done"),
            ),
          ],
        ),
      );
}
