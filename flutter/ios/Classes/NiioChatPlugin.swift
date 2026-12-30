import Flutter
import UIKit

/// The iOS side of the niio_chat plugin: passes Dart's calls to the Niio iOS
/// SDK (compiled in from NiioChatSDK/), asks Dart for session tokens, and
/// sends the chat's events back to Dart. The same channel and calls as the
/// Android side.
public final class NiioChatPlugin: NSObject, FlutterPlugin {
    private static weak var current: NiioChatPlugin?
    private let channel: FlutterMethodChannel

    private init(channel: FlutterMethodChannel) {
        self.channel = channel
        super.init()
    }

    public static func register(with registrar: FlutterPluginRegistrar) {
        let channel = FlutterMethodChannel(name: "ai.niio.chat", binaryMessenger: registrar.messenger())
        let instance = NiioChatPlugin(channel: channel)
        registrar.addMethodCallDelegate(instance, channel: channel)
        current = instance
    }

    public func handle(_ call: FlutterMethodCall, result: @escaping FlutterResult) {
        let method = call.method
        let args = call.arguments as? [String: Any] ?? [:]
        Task { @MainActor in
            self.handle(method, args, result)
        }
    }

    @MainActor
    private func handle(_ method: String, _ args: [String: Any], _ result: @escaping FlutterResult) {
        switch method {
        case "configure":
            do {
                let widgetURL = try Self.url(args["widgetUrl"], default: NiioChatConfig.defaultWidgetURL,
                                             error: .invalidWidgetURL)
                let apiText = args["apiUrl"] as? String ?? ""
                let apiURL: URL? = apiText.isEmpty ? nil : try Self.url(apiText, default: nil, error: .invalidAPIURL)
                let config = try NiioChatConfig(
                    deploymentId: args["deploymentId"] as? String ?? "",
                    widgetURL: widgetURL,
                    apiURL: apiURL,
                    theme: NiioChatTheme(rawValue: args["theme"] as? String ?? "") ?? .system
                )
                NiioChat.configure(config) { try await NiioChatPlugin.fetchTokenFromDart() }
                NiioChat.onEvent = { event in NiioChatPlugin.current?.send(event) }
                result(nil)
            } catch {
                result(FlutterError(code: "invalid_config", message: error.localizedDescription, details: nil))
            }
        case "open", "sendMessage":
            guard NiioChat.isConfigured else {
                result(FlutterError(code: "not_configured", message: "Call NiioChat.configure first", details: nil))
                return
            }
            let options: NiioChatOptions
            do {
                options = try NiioChatOptions(
                    source: args["source"] as? String,
                    context: args["context"] as? [String: String] ?? [:],
                    newChat: args["newChat"] as? Bool ?? false,
                    initialMessage: args["initialMessage"] as? String,
                    chatId: args["chatId"] as? String,
                    title: args["title"] as? String
                )
            } catch {
                result(FlutterError(code: "invalid_options", message: error.localizedDescription, details: nil))
                return
            }
            let shown = method == "open"
                ? NiioChat.open(options: options)
                : NiioChat.sendMessage(args["text"] as? String ?? "", options: options)
            if shown {
                result(nil)
            } else {
                result(FlutterError(code: "niio_error", message: "No screen to show the chat on", details: nil))
            }
        case "close":
            NiioChat.close()
            result(nil)
        case "reset":
            NiioChat.reset()
            result(nil)
        case "isConfigured":
            result(NiioChat.isConfigured)
        case "version":
            result(niioIOSSDKVersion)
        case "setPushToken":
            NiioChat.setPushToken(args["token"] as? String)
            result(nil)
        case "handlePush":
            // A Firebase message while the app is open. firebase_messaging shows
            // it (with the app's foreground presentation options); if its chat
            // is on screen, the SDK takes it straight back off.
            let data = args["data"] as? [String: Any] ?? [:]
            guard NiioChat.isNiioNotification(data) else { return result(false) }
            _ = NiioChat.presentationOptions(for: data)
            result(true)
        case "handleNotificationTap":
            let data = args["data"] as? [String: Any] ?? [:]
            result(NiioChat.handleNotificationTap(data))
        default:
            result(FlutterMethodNotImplemented)
        }
    }

    private static func url(_ value: Any?, default fallback: URL?, error: NiioChatError) throws -> URL {
        guard let text = value as? String, !text.isEmpty else {
            if let fallback { return fallback }
            throw error
        }
        guard let url = URL(string: text) else { throw error }
        return url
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
        channel.invokeMethod("onEvent", arguments: data)
    }

    // MARK: - Tokens

    struct TokenError: LocalizedError {
        let errorDescription: String?
    }

    private static let tokenTimeout: TimeInterval = 60

    /// Asks Dart's token provider (platform channels live on the main thread).
    @MainActor
    private static func fetchTokenFromDart() async throws -> String {
        guard let channel = current?.channel else { throw TokenError(errorDescription: "The Flutter app isn't running") }
        return try await withCheckedThrowingContinuation { continuation in
            // Dart's answer or the timeout, whichever comes first (both on the main thread).
            let once = Once(continuation)
            let finish = once.finish
            channel.invokeMethod("fetchToken", arguments: nil) { value in
                if let error = value as? FlutterError {
                    finish(.failure(TokenError(errorDescription: error.message ?? error.code)))
                } else if (value as AnyObject?) === FlutterMethodNotImplemented {
                    finish(.failure(TokenError(errorDescription: "No token provider in Dart (call NiioChat.configure)")))
                } else if let token = (value as? String)?.trimmingCharacters(in: .whitespacesAndNewlines), !token.isEmpty {
                    finish(.success(token))
                } else {
                    finish(.failure(TokenError(errorDescription: "The token provider returned no token")))
                }
            }
            DispatchQueue.main.asyncAfter(deadline: .now() + tokenTimeout) {
                finish(.failure(TokenError(errorDescription: "The token provider took longer than \(Int(tokenTimeout)) seconds")))
            }
        }
    }

    /// Resumes a continuation once; later outcomes are dropped.
    private final class Once {
        private var continuation: CheckedContinuation<String, Error>?

        init(_ continuation: CheckedContinuation<String, Error>) {
            self.continuation = continuation
        }

        func finish(_ outcome: Result<String, Error>) {
            continuation?.resume(with: outcome)
            continuation = nil
        }
    }
}
