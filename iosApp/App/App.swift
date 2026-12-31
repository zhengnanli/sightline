import Shared
import SwiftUI

/// All screens are in Kotlin, in shared/src/commonMain. This file only puts them into a window.
@main
struct SightlineApp: App {
    var body: some Scene {
        WindowGroup {
            Screens().ignoresSafeArea().persistentSystemOverlays(.hidden).preferredColorScheme(.dark)
        }
    }
}

private struct Screens: UIViewControllerRepresentable {
    func makeUIViewController(context: Context) -> UIViewController { Main_iosKt.screens() }
    func updateUIViewController(_ controller: UIViewController, context: Context) {}
}
