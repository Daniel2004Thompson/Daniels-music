import SwiftUI

extension Color {
    init(hex: UInt, alpha: Double = 1) {
        self.init(
            .sRGB,
            red: Double((hex >> 16) & 0xFF) / 255.0,
            green: Double((hex >> 8) & 0xFF) / 255.0,
            blue: Double(hex & 0xFF) / 255.0,
            opacity: alpha
        )
    }
}

enum Theme {
    static let background = Color(hex: 0x0A0713)
    static let card = Color(hex: 0x161022)
    static let cardHigh = Color(hex: 0x1E1630)
    static let textPrimary = Color(hex: 0xEFE9FF)
    static let textMuted = Color(hex: 0xB9AEDA)
    static let accent = Color(hex: 0xC9B4FF)
    static let accentPink = Color(hex: 0xFFA8C8)
    static let orange = Color(hex: 0xFF8A65)
    static let violet = Color(hex: 0x7C4DFF)
    static let magenta = Color(hex: 0xD94FFF)
    static let brandGradient = LinearGradient(
        colors: [violet, magenta, orange],
        startPoint: .topLeading,
        endPoint: .bottomTrailing
    )
}
