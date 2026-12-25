import Foundation

/// The switches Mizu remembers, by their UserDefaults keys.
enum Preference {
    static let fill = "fillMl"
    static let clear = "clear"
    static let scenery = "scenery"
    static let sounds = "sounds"
    static let track = "trackInBackground"

    /// What each starts as. Read once at launch, before anything uses them.
    static func registerDefaults() {
        UserDefaults.standard.register(defaults: [
            fill: Fill.standard, clear: false, scenery: true, sounds: true, track: true,
        ])
    }

    static func isOn(_ key: String) -> Bool { UserDefaults.standard.bool(forKey: key) }
}
