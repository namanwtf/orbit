import CarPlay
import OrbitKit

/// CarPlay entry point, the iPhone peer of Android's `car/OrbitCarAppService`
/// (Android Auto). CarPlay navigation apps draw the map onto a
/// `CPMapTemplate`'s window and drive the turn card through CarPlay's
/// navigation-session APIs, with the same `NavigationModel` and `PackStore`
/// behind them as the phone screen — one engine, two surfaces, as on Android.
///
/// Scaffold scope: this registers the CarPlay scene and opens a map template so
/// the path is in place and documented. The map rendering onto the CarPlay
/// window and the trip/maneuver templates are ported after the phone drive
/// screen is real on a device. Shipping CarPlay also needs the CarPlay
/// entitlement from Apple (`com.apple.developer.carplay-maps`), which a Mac
/// developer requests on the Apple Developer portal — see docs/ios.md.
final class OrbitCarPlaySceneDelegate: UIResponder, CPTemplateApplicationSceneDelegate {
    private var interfaceController: CPInterfaceController?
    private var mapTemplate: CPMapTemplate?

    func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didConnect interfaceController: CPInterfaceController,
        to window: CPWindow
    ) {
        self.interfaceController = interfaceController
        let map = CPMapTemplate()
        // The offline map (MapLibre Native) will be hosted in `window` here,
        // sharing the AppModel's region sources with the phone.
        self.mapTemplate = map
        interfaceController.setRootTemplate(map, animated: true, completion: nil)
    }

    func templateApplicationScene(
        _ templateApplicationScene: CPTemplateApplicationScene,
        didDisconnectInterfaceController interfaceController: CPInterfaceController
    ) {
        self.interfaceController = nil
        self.mapTemplate = nil
    }
}
