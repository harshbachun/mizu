import SwiftUI

struct SettingsView: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL
    @AppStorage(Preference.track) private var track = true
    @AppStorage(Preference.sounds) private var sounds = true
    @AppStorage(Preference.scenery) private var scenery = true
    @State private var drives: [SavedDrive] = []

    private let engine = Engine.shared

    var body: some View {
        NavigationStack {
            List {
                history
                tracking
                driving
                Section("Diagnostics") {
                    NavigationLink { LiveLogView() } label: {
                        Row("Live log", "Everything since Mizu started, with sensor readings", "waveform.path.ecg")
                    }
                }
                Section {
                    LabeledContent("Mizu 水", value: Engine.version)
                } header: {
                    Text("About")
                } footer: {
                    Text("水 · keep every drop. Drive smoothly: the cup only spills when you don't.")
                }
            }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) { Button("Done") { dismiss() } }
            }
            .navigationDestination(for: SavedDrive.self) { DriveView(drive: $0) }
            .onAppear { drives = engine.recorder.list().filter { $0.id != engine.recorder.current?.id } }
        }
    }

    private var history: some View {
        Section {
            // A drive going on now: refreshed every other second
            TimelineView(.periodic(from: .now, by: 2)) { _ in
                if let current = engine.recorder.current {
                    Row("Drive in progress", Format.oneLine(engine.drive.summary), "car.fill")
                        .id(current.id)
                } else if drives.isEmpty {
                    Row("No drives yet", "Drive with Mizu on and they'll show here.", "car")
                } else {
                    Text("\(drives.count) drive\(drives.count == 1 ? "" : "s")").foregroundStyle(.secondary)
                }
            }
            ForEach(drives) { drive in
                NavigationLink(value: drive) {
                    Row(Format.when(drive.start) + (drive.finished ? "" : " · unfinished"), Format.oneLine(drive.summary), "car")
                }
            }
            .onDelete { rows in
                for i in rows { engine.recorder.delete(drives[i].id) }
                drives.remove(atOffsets: rows)
            }
        } header: {
            Text("Drive history")
        } footer: {
            Text("A drive starts above 10 km/h and ends after a minute stopped. Each keeps its own log from a minute before it started: open one to share or save it.")
        }
    }

    private var tracking: some View {
        Section {
            Toggle(isOn: $track) { Row("Keep tracking in the background", "Watch the cup and record drives with Mizu closed", "location.fill") }
                .onChange(of: track) { engine.trackingChanged(track) }
            if engine.gps.status == .denied {
                Button("Allow location") {
                    if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                }
            }
        } header: {
            Text("Tracking")
        } footer: {
            Text("With another app open or the screen off, Mizu keeps watching the cup and recording drives, and iOS shows its location sign while it does. It stops by itself after 10 minutes parked, or when you swipe Mizu away.")
        }
    }

    private var driving: some View {
        Section("While driving") {
            Toggle(isOn: $sounds) { Row("Warning chime", "When water spills, and every second or so above \(SpeedWarning.limit) km/h", "speaker.wave.2.fill") }
                .onChange(of: sounds) { engine.diag.log("Warning chime \(sounds ? "on" : "off") in Settings") }
            Toggle(isOn: $scenery) { Row("Scenery", "The sky, road and windscreen behind the cup. Off: a plain background", "mountain.2.fill") }
                .onChange(of: scenery) { engine.diag.log("Scenery \(scenery ? "on" : "off") in Settings") }
            Row("Controls dim above 10 km/h", "The buttons fade and ignore taps until you've stopped for 5 seconds.", "hand.raised.fill")
        }
    }
}

private struct Row: View {
    private let title: String
    private let detail: String
    private let icon: String

    init(_ title: String, _ detail: String, _ icon: String) {
        self.title = title
        self.detail = detail
        self.icon = icon
    }

    var body: some View {
        Label {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                Text(detail).font(.footnote).foregroundStyle(.secondary)
            }
        } icon: {
            Image(systemName: icon)
        }
    }
}

/// One saved drive: its numbers, and its log to share or save.
private struct DriveView: View {
    let drive: SavedDrive
    @Environment(\.dismiss) private var dismiss
    @State private var log: [LogLine] = []
    @State private var file: URL?
    @State private var asksToDelete = false

    var body: some View {
        let s = drive.summary
        List {
            Section {
                LabeledContent("Distance", value: String(format: "%.1f km", s.km))
                LabeledContent("Time driving", value: Format.duration(s.seconds))
                LabeledContent("Hardest braking", value: String(format: "%.2f g", s.brake))
                LabeledContent("Hardest acceleration", value: String(format: "%.2f g", s.accel))
                LabeledContent("Hardest cornering", value: String(format: "%.2f g", s.side))
                LabeledContent("Sloshing", value: Format.duration(s.sloshing))
                LabeledContent("Spills", value: s.spills == 0 ? "none" : "\(s.spills) · \(Format.ml(s.ml)) lost")
                LabeledContent("Water in the cup", value: "\(drive.fillMl) ml")
            } footer: {
                Text(drive.finished
                    ? "g is the force the cup felt: 1 g is its own weight."
                    : "Mizu stopped before this drive ended, so its last half minute may be missing.")
            }
            Section {
                if let file { ShareLink("Share or save the log", item: file) }
                Button("Delete this drive", role: .destructive) { asksToDelete = true }
            }
            LogSection(lines: log)
        }
        .navigationTitle(Format.when(drive.start))
        .navigationBarTitleDisplayMode(.inline)
        .confirmationDialog("Delete this drive?", isPresented: $asksToDelete, titleVisibility: .visible) {
            Button("Delete", role: .destructive) {
                Engine.shared.recorder.delete(drive.id)
                Engine.shared.diag.log("Deleted the drive of \(Format.when(drive.start))")
                dismiss()
            }
        } message: {
            Text("Its summary and log are removed from this phone. This can't be undone.")
        }
        .task {
            let text = Engine.shared.recorder.log(of: drive.id)
            log = LogLine.last(2000, of: text)
            file = write(text)
        }
    }

    /// The whole log as a text file for the share sheet.
    private func write(_ log: String) -> URL? {
        let stamp = drive.start.formatted(.verbatim("\(year: .defaultDigits)-\(month: .twoDigits)-\(day: .twoDigits)-\(hour: .twoDigits(clock: .twentyFourHour, hourCycle: .zeroBased))\(minute: .twoDigits)", timeZone: .current, calendar: .current))
        let url = URL.temporaryDirectory.appending(path: "mizu-drive-\(stamp).txt")
        let text = "Mizu \(Engine.version) · drive of \(drive.start.formatted(date: .long, time: .shortened))\n\(drive.summary)\n\n\(log)"
        do {
            try text.write(to: url, atomically: true, encoding: .utf8)
            return url
        } catch {
            Engine.shared.diag.log("Couldn't write the log to share: \(error.localizedDescription)", .error)
            return nil
        }
    }
}

/// Live readings and everything logged since Mizu started.
private struct LiveLogView: View {
    var body: some View {
        TimelineView(.periodic(from: .now, by: 1)) { _ in
            let engine = Engine.shared
            let lines = engine.diag.entries.map { LogLine(id: $0.id, text: $0.line) }
            let readings = engine.readings
            List {
                Section("Now") {
                    ForEach(readings, id: \.name) { LabeledContent($0.name, value: $0.value).monospacedDigit() }
                }
                Section {
                    ShareLink("Share the log", item: "Mizu diagnostics\n" + readings.map { "\($0.name): \($0.value)\n" }.joined()
                        + "\n" + lines.map(\.text).joined(separator: "\n"))
                }
                LogSection(lines: lines.reversed())
            }
        }
        .navigationTitle("Live log")
        .navigationBarTitleDisplayMode(.inline)
    }
}

private struct LogLine: Identifiable {
    let id: Int
    let text: String

    static func last(_ n: Int, of text: String) -> [LogLine] {
        let lines = text.split(separator: "\n")
        return lines.suffix(n).enumerated().map { LogLine(id: $0.offset, text: String($0.element)) }
    }
}

private struct LogSection: View {
    let lines: [LogLine]

    var body: some View {
        Section("Log") {
            ForEach(lines) { line in
                Text(line.text)
                    .font(.system(.caption2, design: .monospaced))
                    .listRowSeparator(.hidden)
                    .listRowInsets(EdgeInsets(top: 1, leading: 16, bottom: 1, trailing: 16))
            }
        }
        .environment(\.defaultMinListRowHeight, 1)
    }
}
