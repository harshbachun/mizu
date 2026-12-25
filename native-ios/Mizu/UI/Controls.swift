import SwiftUI

/// Everything over the scene: the title and two buttons across the top, the
/// speed gauge under them, the card along the bottom and the water panel.
struct Controls: View {
    let board: Dashboard
    @Environment(\.colorScheme) private var scheme

    var body: some View {
        let palette = Palette.of(scheme)
        ZStack(alignment: .topTrailing) {
            VStack(alignment: .leading, spacing: 14) {
                GlassGroup {
                    HStack(spacing: 8) {
                        TitlePill(board: board, palette: palette)
                        Spacer(minLength: 0)
                        RoundButton(name: "Water in the cup", icon: DropIcon(), on: board.showsFill, palette: palette, action: board.toggleFill)
                        RoundButton(name: "See-through cup", icon: CupIcon(), on: board.clear, palette: palette, action: board.toggleClear)
                    }
                }
                .modifier(DimWhileDriving(driving: board.driving))
                SpeedGauge(board: board, palette: palette)
                Spacer(minLength: 0)
            }
            .padding(.top, 10)
            .padding(.horizontal, 22)

            if board.showsFill {
                FillPanel(board: board, palette: palette)
                    .padding(.top, 62)
                    .padding(.trailing, 14)
                    .transition(.scale(scale: 0.94, anchor: UnitPoint(x: 0.43, y: 0)).combined(with: .opacity))
            }
        }
        .animation(.easeOut(duration: 0.2), value: board.showsFill)
        .overlay(alignment: .bottom) {
            Card(board: board, palette: palette)
                .padding(.horizontal, 16)
                .padding(.bottom, 28)
                .ignoresSafeArea()
        }
        .foregroundStyle(palette.ink)
        // The instruments keep their size: they're read at arm's length, and laid out like a dashboard
        .dynamicTypeSize(.large)
    }
}

/// While driving the controls fade and ignore taps; the gauge and the card stay.
private struct DimWhileDriving: ViewModifier {
    let driving: Bool

    func body(content: Content) -> some View {
        content
            .opacity(driving ? 0.35 : 1)
            .animation(.linear(duration: 0.35), value: driving)
            .allowsHitTesting(!driving)
    }
}

/// The app's name: opens Settings. While calibrating, a thin line fills along its bottom.
private struct TitlePill: View {
    let board: Dashboard
    let palette: Palette

    var body: some View {
        Button(action: board.openSettings) {
            HStack(spacing: 7) {
                Text("Mizu").font(.system(size: 17, weight: .semibold))
                Text("水").font(.system(size: 15, weight: .medium)).opacity(0.6)
                Image(systemName: "chevron.right").font(.system(size: 12, weight: .bold)).opacity(0.45)
            }
            .padding(.leading, 18)
            .padding(.trailing, 14)
            .frame(height: 44)
            .overlay(alignment: .bottom) { CalibrationLine(progress: board.calibrating) }
            .contentShape(.capsule)
        }
        .buttonStyle(PressStyle())
        .glass(palette.glass, in: .capsule, interactive: true)
        .accessibilityLabel(board.calibrating == nil ? "Settings" : "Settings. Calibrating, keep the phone still")
    }
}

private struct CalibrationLine: View {
    let progress: Double?

    var body: some View {
        Capsule()
            .fill(.primary.opacity(0.15))
            .overlay {
                GeometryReader { g in
                    Capsule().fill(Color(red: 10 / 255, green: 132 / 255, blue: 1)).frame(width: g.size.width * (progress ?? 1))
                }
            }
            .frame(height: 2)
            .padding(.horizontal, 16)
            .padding(.bottom, 5)
            .opacity(progress == nil ? 0 : 1)
            .animation(.easeOut(duration: 0.2), value: progress == nil)
    }
}

private struct RoundButton<Icon: View>: View {
    let name: String
    let icon: Icon
    let on: Bool
    let palette: Palette
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            icon
                .frame(width: 20, height: 20)
                .frame(width: 44, height: 44)
                .contentShape(.circle)
        }
        .buttonStyle(PressStyle())
        .foregroundStyle(on ? .white : palette.ink)
        .glass(on ? palette.on : palette.glass, in: .circle, interactive: true)
        .environment(\.iconIsOn, on)
        .accessibilityLabel(name)
        .accessibilityAddTraits(on ? .isSelected : [])
    }
}

private struct SpeedGauge: View {
    let board: Dashboard
    let palette: Palette

    var body: some View {
        let fast = (board.kmh ?? 0) >= SpeedWarning.limit
        let ink: Color = fast ? .white : palette.ink
        ZStack {
            SpeedDialView(board: board, ink: ink, accent: fast ? palette.fast : palette.accent)
            Text(board.kmh.map(String.init) ?? "–")
                .font(.system(size: 26, weight: .semibold))
                .monospacedDigit()
                .kerning(-0.8)
                .offset(y: -2)
            Text("km/h")
                .font(.system(size: 10, weight: .semibold))
                .kerning(0.4)
                .opacity(0.6)
                .offset(y: 24)
        }
        .foregroundStyle(ink)
        .frame(width: 88, height: 88)
        .glass(fast ? palette.fast.opacity(0.35) : palette.glass, in: .circle)
        .shadow(color: palette.fast.opacity(fast ? 0.65 : 0), radius: 14)
        .animation(.easeInOut(duration: 0.3), value: fast)
        .allowsHitTesting(false)
        .accessibilityElement(children: .ignore)
        .accessibilityLabel("Speed")
        .accessibilityValue(board.kmh.map { "\($0) kilometres an hour" } ?? "unknown")
    }
}

/// Forces on the cup at the left, water left at the right.
private struct Card: View {
    let board: Dashboard
    let palette: Palette

    var body: some View {
        HStack(spacing: 0) {
            ForceMeterView(board: board, ink: palette.ink, accent: palette.accent)
                .frame(width: 84, height: 60)
            VStack(alignment: .leading, spacing: 5) {
                Text("G").font(.system(size: 10, weight: .semibold)).opacity(0.6)
                Text(String(format: "%.1f", Double(board.gravity) / 10))
                    .font(.system(size: 13, weight: .semibold))
                    .monospacedDigit()
            }
            .padding(.leading, 4)
            Spacer(minLength: 12)
            VStack(alignment: .trailing, spacing: 1) {
                Text("WATER").font(.system(size: 11, weight: .semibold)).kerning(0.8).opacity(0.7)
                HStack(alignment: .firstTextBaseline, spacing: 1) {
                    Text("\(board.water)").font(.system(size: 32, weight: .semibold)).monospacedDigit().kerning(-0.8)
                    Text("%").font(.system(size: 17, weight: .semibold)).opacity(0.6)
                }
            }
            if board.canRefill {
                Button(action: board.refill) {
                    Image(systemName: "arrow.clockwise")
                        .font(.system(size: 17, weight: .semibold))
                        .frame(width: 48, height: 48)
                        .background(palette.ink.opacity(0.12), in: .circle)
                        .contentShape(.circle)
                }
                .buttonStyle(PressStyle())
                .padding(.leading, 10)
                .modifier(DimWhileDriving(driving: board.driving))
                .accessibilityLabel("Refill the cup")
                .transition(.scale(scale: 0.7).combined(with: .opacity))
            }
        }
        .padding(.leading, 14)
        .padding(.trailing, board.canRefill ? 14 : 24)
        .frame(height: 80)
        .glass(palette.glass, in: .rect(cornerRadius: 40, style: .continuous))
        .animation(.snappy(duration: 0.3), value: board.canRefill)
    }
}

/// How much water is in the cup: a slider with marks.
private struct FillPanel: View {
    let board: Dashboard
    let palette: Palette

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack(alignment: .firstTextBaseline) {
                Text("Water").font(.system(size: 15, weight: .semibold))
                Spacer()
                Text("\(board.fillMl) ml").font(.system(size: 18, weight: .semibold)).monospacedDigit()
            }
            Slider(
                value: Binding(get: { Double(board.fillMl) }, set: { board.setFill(Fill.snapped($0)) }),
                in: Double(Fill.range.lowerBound)...Double(Fill.range.upperBound)
            ) { Text("Water in the cup") } onEditingChanged: { if !$0 { board.logFill() } }
                .tint(palette.slider)
                .accessibilityValue("\(board.fillMl) millilitres")
                .accessibilityAdjustableAction { board.setFill(board.fillMl + ($0 == .increment ? Fill.step : -Fill.step)) }
            FillScale()
            Text(board.fillCaption).font(.system(size: 11.5, weight: .medium)).opacity(0.7)
        }
        .padding(.init(top: 14, leading: 16, bottom: 12, trailing: 16))
        .frame(width: 236)
        .glass(palette.panel, in: .rect(cornerRadius: 24, style: .continuous))
    }
}

/// Labels under the slider: both ends, 150, and the usual 250.
private struct FillScale: View {
    var body: some View {
        GeometryReader { g in
            // The thumb's middle travels about this far in from each end
            let inset = 12.0
            ForEach([50, 150, 250, 310], id: \.self) { ml in
                let part = Double(ml - Fill.range.lowerBound) / Double(Fill.range.count - 1)
                VStack(spacing: 2) {
                    Rectangle().frame(width: ml == Fill.standard ? 2 : 1, height: 4)
                    Text("\(ml)").font(.system(size: 10, weight: ml == Fill.standard ? .semibold : .medium)).monospacedDigit()
                }
                .opacity(ml == Fill.standard ? 0.85 : 0.5)
                .position(x: inset + part * (g.size.width - 2 * inset), y: 9)
            }
        }
        .frame(height: 18)
        .accessibilityHidden(true)
    }
}

// MARK: Icons (24-unit drawings, as in the other apps)

private extension EnvironmentValues {
    @Entry var iconIsOn = false
}

private struct Drawing: Shape {
    let draw: @Sendable (inout Path) -> Void

    nonisolated func path(in rect: CGRect) -> Path {
        var p = Path()
        draw(&p)
        return p.applying(CGAffineTransform(scaleX: rect.width / 24, y: rect.height / 24))
    }
}

private struct CupIcon: View {
    @Environment(\.iconIsOn) private var on

    var body: some View {
        ZStack {
            Drawing {
                $0.addLines([CGPoint(x: 6.1, y: 11.5), CGPoint(x: 17.9, y: 11.5), CGPoint(x: 17, y: 20), CGPoint(x: 7, y: 20)])
                $0.closeSubpath()
            }
            .fill(on ? AnyShapeStyle(Color(red: 157 / 255, green: 213 / 255, blue: 245 / 255).opacity(0.9)) : AnyShapeStyle(.foreground.opacity(0.25)))
            Drawing {
                $0.addLines([CGPoint(x: 5, y: 5), CGPoint(x: 19, y: 5), CGPoint(x: 17.4, y: 20), CGPoint(x: 6.6, y: 20)])
                $0.closeSubpath()
            }
            .stroke(style: StrokeStyle(lineWidth: 1.5, lineCap: .round, lineJoin: .round))
        }
    }
}

private struct DropIcon: View {
    @Environment(\.iconIsOn) private var on

    var body: some View {
        ZStack {
            Drawing {
                $0.addArc(center: CGPoint(x: 12, y: 13.9), radius: 5.4, startAngle: .degrees(-7), endAngle: .degrees(187), clockwise: false)
                $0.closeSubpath()
            }
            .fill(on ? AnyShapeStyle(Color(red: 157 / 255, green: 213 / 255, blue: 245 / 255).opacity(0.9)) : AnyShapeStyle(.foreground.opacity(0.25)))
            Drawing {
                $0.move(to: CGPoint(x: 12, y: 3.5))
                $0.addCurve(to: CGPoint(x: 17.6, y: 13.9), control1: CGPoint(x: 15.4, y: 7.8), control2: CGPoint(x: 17.6, y: 11.1))
                $0.addArc(center: CGPoint(x: 12, y: 13.9), radius: 5.6, startAngle: .degrees(0), endAngle: .degrees(180), clockwise: false)
                $0.addCurve(to: CGPoint(x: 12, y: 3.5), control1: CGPoint(x: 6.4, y: 11.1), control2: CGPoint(x: 8.6, y: 7.8))
                $0.closeSubpath()
            }
            .stroke(style: StrokeStyle(lineWidth: 1.5, lineCap: .round, lineJoin: .round))
        }
    }
}
