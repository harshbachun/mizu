import SwiftUI

@main
struct MizuApp: App {
    var body: some Scene {
        WindowGroup { RootView() }
    }
}

struct RootView: View {
    @State private var board = Dashboard()

    var body: some View {
        ZStack {
            Stage(board: board).ignoresSafeArea()
            Controls(board: board)
        }
        .sheet(isPresented: $board.showsSettings) { SettingsView() }
        .alert("Calibrate Mizu?", isPresented: $board.asksToCalibrate) {
            Button("Cancel", role: .cancel) {}
            Button("Calibrate") { board.engine.calibrate() }
        } message: {
            Text("Stop the car and keep the phone still in its mount for a moment. Mizu will measure how the phone sits and treat that as level.")
        }
        .persistentSystemOverlays(.hidden)
    }
}
