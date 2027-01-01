import Shared
import SwiftUI

/// All screens are in Kotlin, in shared/src/commonMain. This file only puts them into a window.
@main
struct SightlineApp: App {
    /// Kotlin writes it: by night, the white clock goes away.
    @AppStorage("night") private var night = false

    var body: some Scene {
        WindowGroup {
            Screens().ignoresSafeArea().persistentSystemOverlays(.hidden).statusBarHidden(night)
        }
    }
}

private struct Screens: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController { Main_iosKt.screens() }
    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
