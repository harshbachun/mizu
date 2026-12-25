import SwiftUI

/// The interface's colours over the scene, for dark and light.
struct Palette {
    let ink: Color
    let glass: Color
    let panel: Color
    let accent: Color
    /// A button that's on, and the gauge over the speed limit.
    let on = Color(red: 90 / 255, green: 200 / 255, blue: 250 / 255).opacity(0.42)
    let fast = Color(red: 1, green: 59 / 255, blue: 48 / 255)
    let slider = Color(red: 90 / 255, green: 200 / 255, blue: 250 / 255)

    static func of(_ scheme: ColorScheme) -> Palette { scheme == .light ? day : night }

    private static let night = Palette(
        ink: .white,
        glass: Color(red: 70 / 255, green: 82 / 255, blue: 110 / 255).opacity(0.32),
        panel: Color(red: 22 / 255, green: 27 / 255, blue: 38 / 255).opacity(0.7),
        accent: Color(red: 159 / 255, green: 214 / 255, blue: 245 / 255)
    )
    private static let day = Palette(
        ink: Color(red: 20 / 255, green: 26 / 255, blue: 40 / 255),
        glass: .white.opacity(0.42),
        panel: Color(red: 246 / 255, green: 246 / 255, blue: 248 / 255).opacity(0.8),
        accent: Color(red: 47 / 255, green: 134 / 255, blue: 200 / 255)
    )
}

extension View {
    /// Liquid Glass on iOS 26; a tinted blur before that.
    @ViewBuilder
    func glass(_ tint: Color, in shape: some Shape, interactive: Bool = false) -> some View {
        if #available(iOS 26, *) {
            glassEffect(.regular.tint(tint).interactive(interactive), in: shape)
        } else {
            background(tint, in: shape)
                .background(.ultraThinMaterial, in: shape)
                .overlay(shape.stroke(.white.opacity(0.18), lineWidth: 0.5))
        }
    }
}

/// Lets neighbouring pieces of glass be drawn together on iOS 26.
struct GlassGroup<Content: View>: View {
    @ViewBuilder let content: Content

    var body: some View {
        if #available(iOS 26, *) {
            GlassEffectContainer(spacing: 0) { content }
        } else {
            content
        }
    }
}

/// Gives a little under the finger (iOS 26's glass does that by itself).
struct PressStyle: ButtonStyle {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func makeBody(configuration: Configuration) -> some View {
        if #available(iOS 26, *) {
            configuration.label
        } else {
            configuration.label
                .scaleEffect(configuration.isPressed && !reduceMotion ? 0.93 : 1)
                .animation(.easeOut(duration: configuration.isPressed ? 0.08 : 0.2), value: configuration.isPressed)
        }
    }
}
