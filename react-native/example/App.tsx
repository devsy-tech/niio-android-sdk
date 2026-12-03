// Paste the link from the Niio portal (Deploy → Android → Show QR code, or
// "Open on phone"), then open the chat. A real app gets its tokens from its
// own server instead -- see the README.
import React, { useEffect, useState } from 'react';
import { Button, SafeAreaView, ScrollView, StyleSheet, Text, TextInput, View } from 'react-native';
import NiioChat, { NiioChatThemeName } from 'react-native-niio-chat';

function param(link: string, name: string): string | null {
  const match = link.match(new RegExp(`[?&]${name}=([^&#]*)`));
  return match ? decodeURIComponent(match[1]) : null;
}

export default function App() {
  const [link, setLink] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [events, setEvents] = useState<string[]>([]);

  useEffect(
    () =>
      NiioChat.onEvent((e) =>
        setEvents((list) => [`${e.type}${e.refresh ? ' (refresh)' : ''}${e.message ? `: ${e.message}` : ''}`, ...list]),
      ),
    [],
  );

  async function openChat() {
    setError(null);
    const text = link.trim();
    const token = param(text, 'token');
    const deploymentId = param(text, 'deployment');
    const origin = text.match(/^https?:\/\/[^/?#]+/)?.[0];
    if (!token || !deploymentId || !origin) {
      setError('Paste the whole link from the portal');
      return;
    }
    try {
      await NiioChat.configure({
        deploymentId,
        widgetUrl: origin,
        apiUrl: param(text, 'apiUrl'),
        theme: (param(text, 'theme') as NiioChatThemeName | null) ?? 'system',
        tokenProvider: async () => token,
      });
      await NiioChat.open();
    } catch (e) {
      setError(String((e as Error)?.message ?? e));
    }
  }

  return (
    <SafeAreaView style={styles.screen}>
      <ScrollView contentContainerStyle={styles.body}>
        <Text style={styles.title}>Niio React Native example</Text>
        {!NiioChat.isSupported && <Text>Niio chat works on Android only for now.</Text>}
        <TextInput
          style={styles.input}
          value={link}
          onChangeText={setLink}
          placeholder="Widget link from the Niio portal"
          multiline
          autoCapitalize="none"
          autoCorrect={false}
        />
        {error && <Text style={styles.error}>{error}</Text>}
        <View style={styles.gap}>
          <Button title="Chat with us" color="#0F766E" onPress={openChat} disabled={!NiioChat.isSupported} />
        </View>
        <View style={styles.gap}>
          <Button
            title="Reset"
            onPress={async () => {
              await NiioChat.reset();
              setEvents([]);
            }}
          />
        </View>
        <Text style={styles.heading}>Events</Text>
        {events.map((e, i) => (
          <Text key={i}>{e}</Text>
        ))}
      </ScrollView>
    </SafeAreaView>
  );
}

const styles = StyleSheet.create({
  screen: { flex: 1, backgroundColor: '#fff' },
  body: { padding: 16 },
  title: { fontSize: 20, fontWeight: '600', marginBottom: 12, color: '#111' },
  input: { borderWidth: 1, borderColor: '#ccc', borderRadius: 8, padding: 10, minHeight: 70, color: '#111' },
  error: { color: '#b91c1c', marginTop: 8 },
  gap: { marginTop: 12 },
  heading: { fontSize: 16, fontWeight: '600', marginTop: 20, marginBottom: 6, color: '#111' },
});
