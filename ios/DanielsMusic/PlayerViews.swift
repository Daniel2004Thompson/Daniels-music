import SwiftUI

struct MiniPlayerView: View {
    @ObservedObject var model: MusicModel
    let onOpen: () -> Void

    var body: some View {
        if let song = model.currentSong {
            VStack(spacing: 0) {
                GeometryReader { geometry in
                    ZStack(alignment: .leading) {
                        Rectangle()
                            .fill(Color.white.opacity(0.12))
                        Rectangle()
                            .fill(Theme.brandGradient)
                            .frame(width: geometry.size.width * progressFraction)
                    }
                }
                .frame(height: 3)

                HStack(spacing: 12) {
                    Button(action: onOpen) {
                        VStack(alignment: .leading, spacing: 1) {
                            Text(song.title)
                                .font(.subheadline.weight(.semibold))
                                .foregroundStyle(Theme.textPrimary)
                                .lineLimit(1)
                            Text(song.artist)
                                .font(.caption2)
                                .foregroundStyle(Theme.textMuted)
                                .lineLimit(1)
                        }
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    Button {
                        model.togglePlayPause()
                    } label: {
                        Image(systemName: model.isPlaying ? "pause.fill" : "play.fill")
                            .font(.title3)
                            .foregroundStyle(Theme.textPrimary)
                    }
                    .buttonStyle(.plain)

                    Button {
                        model.next()
                    } label: {
                        Image(systemName: "forward.fill")
                            .foregroundStyle(Theme.textPrimary)
                    }
                    .buttonStyle(.plain)
                }
                .padding(.horizontal, 12)
                .padding(.vertical, 9)
            }
            .background(Theme.cardHigh)
            .clipShape(RoundedRectangle(cornerRadius: 16))
            .overlay(
                RoundedRectangle(cornerRadius: 16)
                    .stroke(Color.white.opacity(0.08), lineWidth: 1)
            )
        }
    }

    private var progressFraction: Double {
        guard model.duration > 0 else { return 0 }
        return max(0, min(1, model.position / model.duration))
    }
}

struct NowPlayingView: View {
    @ObservedObject var model: MusicModel
    @Environment(\.dismiss) private var dismiss

    private let speedOptions: [Double] = [0.5, 0.75, 1.0, 1.25, 1.5, 2.0]

    var body: some View {
        ZStack {
            LinearGradient(
                colors: [Theme.background, Theme.card, Color(hex: 0x1A1030)],
                startPoint: .top,
                endPoint: .bottom
            )
            .ignoresSafeArea()

            VStack(spacing: 18) {
                HStack {
                    Button {
                        dismiss()
                    } label: {
                        Image(systemName: "chevron.down")
                            .font(.title3)
                            .foregroundStyle(Theme.textPrimary)
                    }
                    Spacer()
                    Text("Now Playing")
                        .font(.headline)
                        .foregroundStyle(Theme.textPrimary)
                    Spacer()
                    if let song = model.currentSong, !song.isRemote {
                        Button {
                            model.toggleFavorite(song)
                        } label: {
                            Image(systemName: model.favoriteIds.contains(song.id) ? "heart.fill" : "heart")
                                .foregroundStyle(
                                    model.favoriteIds.contains(song.id) ? Theme.accentPink : Theme.textMuted
                                )
                        }
                    } else {
                        Color.clear.frame(width: 24, height: 24)
                    }
                }
                .padding(.horizontal, 20)
                .padding(.top, 10)

                Spacer(minLength: 4)

                ZStack {
                    RoundedRectangle(cornerRadius: 28)
                        .fill(Theme.brandGradient)
                    Image(systemName: "music.note")
                        .font(.system(size: 72, weight: .semibold))
                        .foregroundStyle(.white.opacity(0.9))
                }
                .aspectRatio(1, contentMode: .fit)
                .frame(maxWidth: 300)
                .shadow(color: Theme.magenta.opacity(0.35), radius: 30, x: 0, y: 16)

                if let song = model.currentSong {
                    VStack(spacing: 5) {
                        Text(song.title)
                            .font(.title2.bold())
                            .foregroundStyle(Theme.textPrimary)
                            .multilineTextAlignment(.center)
                            .lineLimit(2)
                        Text(song.artist)
                            .font(.subheadline)
                            .foregroundStyle(Theme.textMuted)
                            .lineLimit(1)
                        if song.isRemote {
                            Text("Deezer preview")
                                .font(.caption2)
                                .foregroundStyle(Theme.accent)
                        }
                    }
                    .padding(.horizontal, 24)
                }

                VStack(spacing: 4) {
                    Slider(
                        value: Binding(
                            get: { min(model.position, max(model.duration, 0.01)) },
                            set: { model.seek(to: $0) }
                        ),
                        in: 0...max(model.duration, 0.01)
                    )
                    .tint(Theme.accent)
                    HStack {
                        Text(Format.duration(model.position))
                            .font(.caption2)
                            .foregroundStyle(Theme.textMuted)
                        Spacer()
                        Text(Format.duration(model.duration))
                            .font(.caption2)
                            .foregroundStyle(Theme.textMuted)
                    }
                }
                .padding(.horizontal, 22)

                HStack(spacing: 28) {
                    Button {
                        model.toggleShuffle()
                    } label: {
                        Image(systemName: "shuffle")
                            .font(.title3)
                            .foregroundStyle(model.shuffleEnabled ? Theme.accent : Theme.textMuted)
                    }
                    Button {
                        model.previous()
                    } label: {
                        Image(systemName: "backward.fill")
                            .font(.title2)
                            .foregroundStyle(Theme.textPrimary)
                    }
                    Button {
                        model.togglePlayPause()
                    } label: {
                        ZStack {
                            Circle()
                                .fill(Theme.brandGradient)
                                .frame(width: 68, height: 68)
                            Image(systemName: model.isPlaying ? "pause.fill" : "play.fill")
                                .font(.system(size: 26, weight: .bold))
                                .foregroundStyle(.white)
                        }
                    }
                    Button {
                        model.next()
                    } label: {
                        Image(systemName: "forward.fill")
                            .font(.title2)
                            .foregroundStyle(Theme.textPrimary)
                    }
                    Button {
                        model.cycleRepeat()
                    } label: {
                        Image(systemName: repeatIcon)
                            .font(.title3)
                            .foregroundStyle(model.repeatMode == .off ? Theme.textMuted : Theme.accent)
                    }
                }
                .buttonStyle(.plain)

                HStack(spacing: 10) {
                    Menu {
                        ForEach(speedOptions, id: \.self) { speed in
                            Button(speedLabel(Float(speed))) {
                                model.setPlaybackRate(Float(speed))
                            }
                        }
                    } label: {
                        Label(speedLabel(model.playbackRate), systemImage: "speedometer")
                    }
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(Theme.textPrimary)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(Theme.cardHigh)
                    .clipShape(Capsule())

                    Menu {
                        Button("Off") {
                            model.setSleepTimer(minutes: nil)
                        }
                        ForEach([5, 10, 15, 30, 60], id: \.self) { minutes in
                            Button("\(minutes) minutes") {
                                model.setSleepTimer(minutes: minutes)
                            }
                        }
                    } label: {
                        Label(
                            model.sleepTimerEndsAt == nil ? "Sleep timer" : "Sleep timer on",
                            systemImage: "moon.zzz"
                        )
                    }
                    .font(.caption.weight(.semibold))
                    .foregroundStyle(Theme.textPrimary)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(Theme.cardHigh)
                    .clipShape(Capsule())
                }

                Spacer(minLength: 12)
            }
        }
        .preferredColorScheme(.dark)
    }

    private var repeatIcon: String {
        switch model.repeatMode {
        case .off: return "repeat"
        case .all: return "repeat"
        case .one: return "repeat.1"
        }
    }

    private func speedLabel(_ speed: Float) -> String {
        var text = String(format: "%.2f", Double(speed))
        while text.hasSuffix("0") {
            text.removeLast()
        }
        if text.hasSuffix(".") {
            text.removeLast()
        }
        return text + "x"
    }
}
