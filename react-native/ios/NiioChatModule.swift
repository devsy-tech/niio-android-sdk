import Foundation
import React
import UIKit

/// The iOS side of react-native-niio-chat: passes JavaScript's calls to the
/// Niio iOS SDK (compiled in from NiioChatSDK/), asks JavaScript for session
/// tokens, and sends the chat's events back. The same methods and events as
/// the Android module.
@objc(NiioChat)
final class NiioChatModule: RCTEventEmitter {
    private static weak var current: NiioChatModule?

    private static let eventName = "NiioChatEvent"
    private static let tokenRequestName = "NiioChatTokenRequest"
    private static let tokenTimeout: TimeInterval = 60

    override func supportedEvents() -> [String]! {
        [Self.eventName, Self.tokenRequestName]
    }

    /// The SDK's version (JavaScript reads `nativeVersion` from Android's constants).
    @objc(version:rejecter:)
    func version(_ resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        resolve(niioIOSSDKVersion)
    }

    // MARK: - Methods

    @objc(configure:resolver:rejecter:)
    func configure(_ options: NSDictionary, resolver resolve: @escaping RCTPromiseResolveBlock,
                   rejecter reject: @escaping RCTPromiseRejectBlock) {
        let deploymentId = options["deploymentId"] as? String ?? ""
        let widgetText = options["widgetUrl"] as? String ?? ""
        let apiText = options["apiUrl"] as? String ?? ""
        let themeText = options["theme"] as? String ?? ""
        NiioChatModule.current = self
        Task { @MainActor in
            do {
                let widgetURL: URL
                if widgetText.isEmpty {
                    widgetURL = NiioChatConfig.defaultWidgetURL
                } else if let url = URL(string: widgetText) {
                    widgetURL = url
                } else {
                    throw NiioChatError.invalidWidgetURL
                }
                var apiURL: URL?
                if !apiText.isEmpty {
                    guard let url = URL(string: apiText) else { throw NiioChatError.invalidAPIURL }
                    apiURL = url
                }
                let config = try NiioChatConfig(
                    deploymentId: deploymentId,
                    widgetURL: widgetURL,
                    apiURL: apiURL,
                    theme: NiioChatTheme(rawValue: themeText) ?? .system
                )
                NiioChat.configure(config) { try await NiioChatModule.fetchTokenFromJS() }
                NiioChat.onEvent = { event in NiioChatModule.current?.send(event) }
                resolve(nil)
            } catch {
                reject("invalid_config", error.localizedDescription, error)
            }
        }
    }

    @objc(open:resolver:rejecter:)
    func open(_ target: NSDictionary, resolver resolve: @escaping RCTPromiseResolveBlock,
              rejecter reject: @escaping RCTPromiseRejectBlock) {
        show(target, resolve, reject) { NiioChat.open(options: $0) }
    }

    @objc(sendMessage:target:resolver:rejecter:)
    func sendMessage(_ text: String, target: NSDictionary, resolver resolve: @escaping RCTPromiseResolveBlock,
                     rejecter reject: @escaping RCTPromiseRejectBlock) {
        show(target, resolve, reject) { NiioChat.sendMessage(text, options: $0) }
    }

    private func show(_ target: NSDictionary, _ resolve: @escaping RCTPromiseResolveBlock,
                      _ reject: @escaping RCTPromiseRejectBlock,
                      on: @escaping @MainActor (NiioChatOptions) -> Bool) {
        let options: NiioChatOptions
        do {
            options = try NiioChatOptions(
                source: target["source"] as? String,
                context: target["context"] as? [String: String] ?? [:],
                newChat: target["newChat"] as? Bool ?? false,
                initialMessage: target["initialMessage"] as? String,
                chatId: target["chatId"] as? String,
                title: target["title"] as? String
            )
        } catch {
            return reject("invalid_options", error.localizedDescription, error)
        }
        Task { @MainActor in
            guard NiioChat.isConfigured else {
                reject("not_configured", "Call NiioChat.configure first", nil)
                return
            }
            if on(options) {
                resolve(nil)
            } else {
                reject("niio_error", "No screen to show the chat on", nil)
            }
        }
    }

    @objc(close:rejecter:)
    func close(_ resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        Task { @MainActor in
            NiioChat.close()
            resolve(nil)
        }
    }

    @objc(reset:rejecter:)
    func reset(_ resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        Task { @MainActor in
            NiioChat.reset()
            resolve(nil)
        }
    }

    @objc(setPushToken:resolver:rejecter:)
    func setPushToken(_ token: String?, resolver resolve: @escaping RCTPromiseResolveBlock,
                      rejecter reject: @escaping RCTPromiseRejectBlock) {
        Task { @MainActor in
            NiioChat.setPushToken(token)
            resolve(nil)
        }
    }

    /// A Firebase message while the app is open. @react-native-firebase shows
    /// it (with the app's foreground presentation options); if its chat is on
    /// screen, the SDK takes it straight back off.
    @objc(handlePush:resolver:rejecter:)
    func handlePush(_ data: NSDictionary, resolver resolve: @escaping RCTPromiseResolveBlock,
                    rejecter reject: @escaping RCTPromiseRejectBlock) {
        let info = data as? [AnyHashable: Any] ?? [:]
        Task { @MainActor in
            guard NiioChat.isNiioNotification(info) else { return resolve(false) }
            _ = NiioChat.presentationOptions(for: info)
            resolve(true)
        }
    }

    /// A tapped notification: opens its chat (after configure, if not yet).
    @objc(handleNotificationTap:resolver:rejecter:)
    func handleNotificationTap(_ data: NSDictionary, resolver resolve: @escaping RCTPromiseResolveBlock,
                               rejecter reject: @escaping RCTPromiseRejectBlock) {
        let info = data as? [AnyHashable: Any] ?? [:]
        Task { @MainActor in
            resolve(NiioChat.handleNotificationTap(info))
        }
    }

    @objc(isConfigured:rejecter:)
    func isConfigured(_ resolve: @escaping RCTPromiseResolveBlock, rejecter reject: @escaping RCTPromiseRejectBlock) {
        Task { @MainActor in
            resolve(NiioChat.isConfigured)
        }
    }

    /// JavaScript's answer to a token request.
    @objc(provideToken:token:error:)
    func provideToken(_ requestId: String, token: String?, error: String?) {
        let trimmed = token?.trimmingCharacters(in: .whitespacesAndNewlines) ?? ""
        Task { @MainActor in
            if !trimmed.isEmpty {
                Self.finish(requestId, .success(trimmed))
            } else {
                Self.finish(requestId, .failure(TokenError(errorDescription: error ?? "The token provider returned no token")))
            }
        }
    }

    // MARK: - Events

    @MainActor
    private func send(_ event: NiioChatEvent) {
        var data: [String: Any] = [:]
        switch event {
        case .opened: data["type"] = "opened"
        case .closed: data["type"] = "closed"
        case .tokenReceived(let refresh):
            data["type"] = "tokenReceived"
            data["refresh"] = refresh
        case .tokenFailed(let refresh, let error):
            data["type"] = "tokenFailed"
            data["refresh"] = refresh
            data["message"] = error.localizedDescription
        case .chatStarted(let chatId, let source, let context):
            data["type"] = "chatStarted"
            data["chatId"] = chatId
            if let source { data["source"] = source }
            data["context"] = context
        case .action(let name, let values, let chatId):
            data["type"] = "action"
            data["name"] = name
            data["data"] = values
            if let chatId { data["chatId"] = chatId }
        case .pageFailed(let description):
            data["type"] = "pageFailed"
            data["message"] = description
        case .pushRegistered:
            data["type"] = "pushRegistered"
        case .pushRegistrationFailed(let error):
            data["type"] = "pushRegistrationFailed"
            data["message"] = error.localizedDescription
        }
        sendEvent(withName: Self.eventName, body: data)
    }

    // MARK: - Tokens

    struct TokenError: LocalizedError {
        let errorDescription: String?
    }

    @MainActor private static var pending: [String: CheckedContinuation<String, Error>] = [:]

    @MainActor
    private static func finish(_ requestId: String, _ outcome: Result<String, Error>) {
        guard let continuation = pending.removeValue(forKey: requestId) else { return }
        continuation.resume(with: outcome)
    }

    /// The SDK asks for a token: send JavaScript a request event and wait for
    /// provideToken (or give up after a minute).
    @MainActor
    private static func fetchTokenFromJS() async throws -> String {
        guard let module = current else { throw TokenError(errorDescription: "The React Native app isn't running") }
        let requestId = UUID().uuidString
        return try await withCheckedThrowingContinuation { continuation in
            pending[requestId] = continuation
            module.sendEvent(withName: tokenRequestName, body: ["requestId": requestId])
            DispatchQueue.main.asyncAfter(deadline: .now() + tokenTimeout) {
                Task { @MainActor in
                    finish(requestId, .failure(TokenError(
                        errorDescription: "The token provider took longer than \(Int(tokenTimeout)) seconds")))
                }
            }
        }
    }
}
