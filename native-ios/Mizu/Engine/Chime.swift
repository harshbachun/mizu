import AVFoundation

/// Mizu's warning chime: two soft tones, high then low (B5 → G5), made in code
/// (no sound file), the same as the other apps'. Played when water spills and,
/// repeating, over the speed limit; only while Mizu is on screen, and only when
/// the Settings switch is on. It plays over music without stopping it.
final class Chime {
    static let rate = 44_100
    private static let notes = [(hz: 987.77, start: 0.0), (hz: 783.99, start: 0.22)]
    private static let decay = 0.6

    private lazy var player: AVAudioPlayer? = {
        try? AVAudioSession.sharedInstance().setCategory(.playback, options: .mixWithOthers)
        return try? AVAudioPlayer(data: Self.wav(Self.samples()))
    }()

    func play() {
        guard Preference.isOn(Preference.sounds), let player else { return }
        player.currentTime = 0
        player.play()
    }

    /// The chime as 16-bit samples: each note a pure tone with a quiet octave, a 6 ms attack, fading to −60 dB.
    static func samples() -> [Int16] {
        let rate = Double(rate)
        var out = [Double](repeating: 0, count: Int((notes[1].start + decay + 0.02) * rate))
        let k = log(1000.0) / decay
        for note in notes {
            let from = Int(note.start * rate)
            for j in 0..<min(out.count - from, Int(decay * rate)) {
                let t = Double(j) / rate
                let envelope = min(1, t / 0.006) * exp(-k * t)
                out[from + j] += envelope * (sin(2 * .pi * note.hz * t) + 0.12 * sin(4 * .pi * note.hz * t))
            }
        }
        return out.map { Int16(max(-32_767, min(32_767, $0 * 0.35 * 32_767))) }
    }

    /// The samples as a mono WAV file in memory.
    private static func wav(_ samples: [Int16]) -> Data {
        var d = Data()
        func put(_ v: some FixedWidthInteger) { withUnsafeBytes(of: v.littleEndian) { d.append(contentsOf: $0) } }
        let bytes = samples.count * 2
        d.append(contentsOf: Array("RIFF".utf8)); put(UInt32(36 + bytes))
        d.append(contentsOf: Array("WAVEfmt ".utf8)); put(UInt32(16))
        put(UInt16(1)); put(UInt16(1)) // PCM, mono
        put(UInt32(rate)); put(UInt32(rate * 2)); put(UInt16(2)); put(UInt16(16))
        d.append(contentsOf: Array("data".utf8)); put(UInt32(bytes))
        for s in samples { put(s) }
        return d
    }
}
