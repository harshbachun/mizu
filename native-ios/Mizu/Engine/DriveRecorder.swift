import Foundation

/// A drive kept on disk.
struct SavedDrive: Codable, Identifiable, Hashable {
    /// Its start in ms since 1970, which also names its files.
    let id: Int
    var end: Date
    var finished: Bool
    var fillMl: Int
    var summary: DriveSummary

    var start: Date { Date(timeIntervalSince1970: Double(id) / 1000) }
}

/// Keeps each drive on disk with its own log. A drive's log starts a minute
/// before the drive (to catch the mount measurement and setup) and ends with
/// its summary.
///
/// Files: `drives/<id>.json` (summary, small, read for the history list) and
/// `drives/<id>.log` (the log, read when a drive is opened). A drive in
/// progress is saved every 30 s, so a crash or a killed app loses at most that
/// much; it then shows as unfinished. Log lines are only ever appended, so a
/// save costs the same after two hours as after two minutes.
final class DriveRecorder {
    struct Current {
        let id: Int
        let fillMl: Int
        var lines: [String]
        /// How many of `lines` are on disk already.
        var saved = 0
    }

    private static let maxLines = 20_000
    private static let keep = 200

    private(set) var current: Current?
    private let folder: URL
    private let disk = DispatchQueue(label: "mizu.drives", qos: .utility)
    private var preRoll: [(time: Date, line: String)] = []
    private var lastSave = Date.distantPast
    private let clock: DateFormatter = {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.dateFormat = "HH:mm:ss"
        return f
    }()

    init(folder: URL = .documentsDirectory.appending(path: "drives")) {
        self.folder = folder
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    func add(_ kind: Diag.Kind, _ message: String) {
        let now = Date()
        let line = clock.string(from: now) + "  " + kind.rawValue.padding(toLength: 5, withPad: " ", startingAt: 0) + "  " + message
        if let count = current?.lines.count {
            if count < Self.maxLines { current?.lines.append(line) }
            return
        }
        preRoll.append((now, line))
        let stale = preRoll.prefix { now.timeIntervalSince($0.time) > 60 }.count
        preRoll.removeFirst(max(stale, preRoll.count - 400))
    }

    func begin(_ summary: DriveSummary, fillMl: Int) {
        let now = Date()
        current = Current(id: Int(now.timeIntervalSince1970 * 1000), fillMl: fillMl, lines: preRoll.map(\.line))
        preRoll.removeAll()
        lastSave = now
    }

    /// Call often; saves the drive in progress every 30 s.
    func tick(_ summary: DriveSummary) {
        guard current != nil, Date().timeIntervalSince(lastSave) >= 30 else { return }
        save(summary, finished: false)
    }

    func saveNow(_ summary: DriveSummary) { save(summary, finished: false) }

    func finish(_ summary: DriveSummary) {
        save(summary, finished: true)
        current = nil
    }

    /// Snapshot here, write on the disk queue.
    private func save(_ summary: DriveSummary, finished: Bool) {
        guard var c = current else { return }
        let now = Date()
        lastSave = now
        let drive = SavedDrive(id: c.id, end: now, finished: finished, fillMl: c.fillMl, summary: summary)
        guard let json = try? JSONEncoder().encode(drive) else { return }
        let new = c.lines[c.saved...].map { $0 + "\n" }.joined()
        c.saved = c.lines.count
        current = c
        disk.async { [folder, id = c.id, keep = Self.keep] in
            Self.append(new, to: Self.logFile(id, in: folder))
            try? json.write(to: Self.summaryFile(id, in: folder), options: .atomic)
            if finished { Self.prune(folder, keep: keep) }
        }
    }

    /// Saved drives, newest first.
    func list() -> [SavedDrive] {
        disk.sync {} // anything being saved right now counts
        let decoder = JSONDecoder()
        return Self.ids(in: folder).compactMap { id in
            guard let data = try? Data(contentsOf: Self.summaryFile(id, in: folder)) else { return nil }
            return try? decoder.decode(SavedDrive.self, from: data)
        }
    }

    func log(of id: Int) -> String {
        disk.sync {}
        return (try? String(contentsOf: Self.logFile(id, in: folder), encoding: .utf8)) ?? ""
    }

    func delete(_ id: Int) {
        disk.sync { [folder] in Self.remove(id, in: folder) }
    }

    // MARK: Files (on the disk queue)

    private nonisolated static func summaryFile(_ id: Int, in folder: URL) -> URL { folder.appending(path: "\(id).json") }
    private nonisolated static func logFile(_ id: Int, in folder: URL) -> URL { folder.appending(path: "\(id).log") }

    private nonisolated static func append(_ text: String, to file: URL) {
        let data = Data(text.utf8)
        guard let handle = try? FileHandle(forWritingTo: file) else {
            try? data.write(to: file)
            return
        }
        defer { try? handle.close() }
        _ = try? handle.seekToEnd()
        try? handle.write(contentsOf: data)
    }

    /// Every drive's id, newest first.
    private nonisolated static func ids(in folder: URL) -> [Int] {
        let files = (try? FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: nil)) ?? []
        return files.filter { $0.pathExtension == "json" }
            .compactMap { Int($0.deletingPathExtension().lastPathComponent) }
            .sorted(by: >)
    }

    private nonisolated static func remove(_ id: Int, in folder: URL) {
        try? FileManager.default.removeItem(at: summaryFile(id, in: folder))
        try? FileManager.default.removeItem(at: logFile(id, in: folder))
    }

    private nonisolated static func prune(_ folder: URL, keep: Int) {
        for id in ids(in: folder).dropFirst(keep) { remove(id, in: folder) }
    }
}
