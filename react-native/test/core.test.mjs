import assert from 'node:assert/strict';
import { test } from 'node:test';

import { createNiioChat } from '../src/core.js';

const WIDGET = '3f1c2b9e-8a7d-4c21-9b0e-5d6f7a8b9c0d';

function fakeNative() {
  const listeners = {};
  const native = {
    calls: [],
    answers: [],
    configure: async (o) => native.calls.push(['configure', o]),
    open: async (options) => native.calls.push(['open', options]),
    sendMessage: async (text, options) => native.calls.push(['sendMessage', text, options]),
    setPushToken: async (t) => native.calls.push(['setPushToken', t]),
    handlePush: async (d) => { native.calls.push(['handlePush', d]); return true; },
    handleNotificationTap: async (d) => { native.calls.push(['handleNotificationTap', d]); return true; },
    close: async () => native.calls.push(['close']),
    reset: async () => native.calls.push(['reset']),
    isConfigured: async () => true,
    provideToken: (id, token, error) => native.answers.push({ id, token, error }),
    getConstants: () => ({ nativeVersion: '1.1.0' }),
    // What the Kotlin module does: send an event to JavaScript.
    send: async (name, data) => {
      await Promise.all((listeners[name] || []).map((l) => l(data)));
    },
  };
  const makeEmitter = () => ({
    addListener: (name, l) => (listeners[name] ||= []).push(l),
  });
  return { native, makeEmitter };
}

test('configure passes the settings to Android', async () => {
  const { native, makeEmitter } = fakeNative();
  const chat = createNiioChat({ native, platform: 'android', makeEmitter });
  await chat.configure({ deploymentId: WIDGET, tokenProvider: async () => 't', theme: 'dark' });
  assert.deepEqual(native.calls, [
    ['configure', { deploymentId: WIDGET, widgetUrl: 'https://app.niio.ai', apiUrl: null, theme: 'dark' }],
  ]);
  assert.equal(chat.nativeVersion, '1.1.0');
});

test('open takes nothing, a chat id, or options', async () => {
  const { native, makeEmitter } = fakeNative();
  const chat = createNiioChat({ native, platform: 'ios', makeEmitter });
  const plain = { chatId: null, source: null, context: {}, newChat: false, initialMessage: null, title: null };
  await chat.open();
  await chat.open('chat-1');
  await chat.open({ source: 'order', context: { order_id: 5, note: null }, newChat: true, initialMessage: 'Hi', title: 'Order 5' });
  assert.deepEqual(native.calls, [
    ['open', plain],
    ['open', { ...plain, chatId: 'chat-1' }],
    ['open', { ...plain, source: 'order', context: { order_id: '5' }, newChat: true, initialMessage: 'Hi', title: 'Order 5' }],
  ]);
});

test('sendMessage takes the words, and where to say them', async () => {
  const { native, makeEmitter } = fakeNative();
  const chat = createNiioChat({ native, platform: 'android', makeEmitter });
  const plain = { chatId: null, source: null, context: {}, newChat: false, initialMessage: null, title: null };
  await chat.sendMessage('I changed my address');
  await chat.sendMessage('Hi', 'chat-1');
  await chat.sendMessage('Hi', { source: 'order', context: { order_id: 5 } });
  await chat.sendMessage(null);
  assert.deepEqual(native.calls, [
    ['sendMessage', 'I changed my address', plain],
    ['sendMessage', 'Hi', { ...plain, chatId: 'chat-1' }],
    ['sendMessage', 'Hi', { ...plain, source: 'order', context: { order_id: '5' } }],
    ['sendMessage', '', plain],
  ]);
});

test('token requests are answered from the token provider', async () => {
  const { native, makeEmitter } = fakeNative();
  const chat = createNiioChat({ native, platform: 'android', makeEmitter });
  let n = 0;
  await chat.configure({ deploymentId: WIDGET, tokenProvider: async () => `tok-${++n}` });
  await native.send('NiioChatTokenRequest', { requestId: 'a' });
  await native.send('NiioChatTokenRequest', { requestId: 'b' });
  assert.deepEqual(native.answers, [
    { id: 'a', token: 'tok-1', error: null },
    { id: 'b', token: 'tok-2', error: null },
  ]);
});

test('a failing or empty token provider answers with an error', async () => {
  const { native, makeEmitter } = fakeNative();
  const chat = createNiioChat({ native, platform: 'android', makeEmitter });
  await chat.configure({ deploymentId: WIDGET, tokenProvider: async () => { throw new Error('server down'); } });
  await native.send('NiioChatTokenRequest', { requestId: 'a' });
  await chat.configure({ deploymentId: WIDGET, tokenProvider: async () => '  ' });
  await native.send('NiioChatTokenRequest', { requestId: 'b' });
  await chat.reset();
  await native.send('NiioChatTokenRequest', { requestId: 'c' });
  assert.deepEqual(native.answers.map((a) => [a.id, a.token, a.error]), [
    ['a', null, 'server down'],
    ['b', null, 'The token provider returned no token'],
    ['c', null, 'Call NiioChat.configure first'],
  ]);
});

test('chat events reach onEvent until unsubscribed', async () => {
  const { native, makeEmitter } = fakeNative();
  const chat = createNiioChat({ native, platform: 'android', makeEmitter });
  const seen = [];
  const stop = chat.onEvent((e) => seen.push(e.type));
  await native.send('NiioChatEvent', { type: 'opened' });
  stop();
  await native.send('NiioChatEvent', { type: 'closed' });
  assert.deepEqual(seen, ['opened']);
});

test('a tapped card arrives with its name and data', async () => {
  const { native, makeEmitter } = fakeNative();
  const chat = createNiioChat({ native, platform: 'ios', makeEmitter });
  const tapped = { type: 'action', name: 'open_product', data: { product_id: '42' }, chatId: 'chat-1' };
  let got;
  chat.onEvent((e) => { got = e; });
  await native.send('NiioChatEvent', tapped);
  assert.deepEqual(got, tapped);
});

test('close closes the chat', async () => {
  const { native, makeEmitter } = fakeNative();
  await createNiioChat({ native, platform: 'android', makeEmitter }).close();
  assert.deepEqual(native.calls, [['close']]);
});

test('on iOS it works like Android', async () => {
  const { native, makeEmitter } = fakeNative();
  const chat = createNiioChat({ native, platform: 'ios', makeEmitter });
  assert.equal(chat.isSupported, true);
  await chat.configure({ deploymentId: WIDGET, tokenProvider: async () => 't' });
  await chat.open('chat-1');
  assert.deepEqual(native.calls.map((c) => c[0]), ['configure', 'open']);
});

test('elsewhere nothing reaches native code and open() says why', async () => {
  const { native, makeEmitter } = fakeNative();
  const chat = createNiioChat({ native, platform: 'web', makeEmitter });
  assert.equal(chat.isSupported, false);
  await chat.configure({ deploymentId: WIDGET, tokenProvider: async () => 't' });
  await chat.close();
  await chat.reset();
  assert.equal(await chat.isConfigured(), false);
  assert.equal(await chat.nativeVersionAsync(), null);
  await assert.rejects(chat.open(), /Android and iOS only/);
  await assert.rejects(chat.sendMessage('Hi'), /Android and iOS only/);
  assert.deepEqual(native.calls, []);
});

test('the native version: iOS asks, Android has it as a constant', async () => {
  const ios = fakeNative();
  ios.native.version = async () => '1.0.0';
  assert.equal(await createNiioChat({ native: ios.native, platform: 'ios', makeEmitter: ios.makeEmitter }).nativeVersionAsync(), '1.0.0');
  const android = fakeNative();
  assert.equal(await createNiioChat({ native: android.native, platform: 'android', makeEmitter: android.makeEmitter }).nativeVersionAsync(), '1.1.0');
});

test('push: token and Niio messages go to Android, others do not', async () => {
  const { native, makeEmitter } = fakeNative();
  const chat = createNiioChat({ native, platform: 'android', makeEmitter });
  await chat.setPushToken('fcm');
  assert.equal(await chat.handlePush({ from: 'another sdk' }), false);
  assert.equal(chat.isNiioPush({ niio: '1' }), true);
  assert.equal(await chat.handlePush({ niio: '1', niioChatId: 'c1', n: 2 }), true);
  await chat.open('c1');
  assert.deepEqual(native.calls, [
    ['setPushToken', 'fcm'],
    ['handlePush', { niio: '1', niioChatId: 'c1', n: '2' }],
    ['open', { chatId: 'c1', source: null, context: {}, newChat: false, initialMessage: null, title: null }],
  ]);
});

test('taps: iOS hands them to native code, Android opens them itself', async () => {
  const ios = fakeNative();
  const chat = createNiioChat({ native: ios.native, platform: 'ios', makeEmitter: ios.makeEmitter });
  assert.equal(await chat.handleNotificationTap({ niio: '1', niioChatId: 'c1', n: 2 }), true);
  assert.deepEqual(ios.native.calls, [['handleNotificationTap', { niio: '1', niioChatId: 'c1', n: '2' }]]);
  assert.equal(await chat.handleNotificationTap({ other: 'x' }), false);
  const android = fakeNative();
  const achat = createNiioChat({ native: android.native, platform: 'android', makeEmitter: android.makeEmitter });
  assert.equal(await achat.handleNotificationTap({ niio: '1' }), true);
  assert.deepEqual(android.native.calls, []);
});
