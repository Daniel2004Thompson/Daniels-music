import Foundation

enum AppConfig {
    static let fallbackVersion = "15.0.0"

    static var appVersion: String {
        let raw = (Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if raw.isEmpty || raw.contains("$(") {
            return fallbackVersion
        }
        return raw
    }

    static var userAgent: String {
        "DanielsMusic/\(appVersion)"
    }

    static let neonAuthURL: String = infoValue("NeonAuthURL")
    static let neonDataAPIURL: String = infoValue("NeonDataAPIURL")

    private static func infoValue(_ key: String) -> String {
        let raw = (Bundle.main.object(forInfoDictionaryKey: key) as? String ?? "")
            .trimmingCharacters(in: .whitespacesAndNewlines)
        if raw.contains("$(") {
            return ""
        }
        return raw
    }
}
