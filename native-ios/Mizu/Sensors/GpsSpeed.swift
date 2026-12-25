import CoreLocation

/// Speed from GPS. The accelerometer can't measure speed, only changes in it.
final class GpsSpeed: NSObject, CLLocationManagerDelegate {
    enum Status: String {
        case off, waiting, ok, noSpeed = "no speed", denied, unavailable
    }

    /// m/s, or nil until a fix with a speed arrives.
    private(set) var speed: Double?
    /// Horizontal accuracy of the last fix, m.
    private(set) var accuracy: Double?
    private(set) var status = Status.off
    var onStatus: ((Status) -> Void)?

    private let manager = CLLocationManager()
    private var wanted = false

    override init() {
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyBest
        manager.activityType = .automotiveNavigation
        manager.distanceFilter = kCLDistanceFilterNone
        manager.pausesLocationUpdatesAutomatically = false
    }

    var allowed: Bool { [.authorizedWhenInUse, .authorizedAlways].contains(manager.authorizationStatus) }

    /// Asks for location the first time; after that the answer stands until it's changed in Settings.
    func start() {
        wanted = true
        switch manager.authorizationStatus {
        case .notDetermined:
            set(.waiting)
            manager.requestWhenInUseAuthorization()
        case .authorizedWhenInUse, .authorizedAlways:
            set(.waiting)
            manager.startUpdatingLocation()
        default:
            set(.denied)
        }
    }

    func stop() {
        wanted = false
        manager.stopUpdatingLocation()
        speed = nil
        if status != .denied, status != .unavailable { set(.off) }
    }

    /// Keep updates (and so the whole app) running with the screen off or another app open.
    var inBackground: Bool {
        get { manager.allowsBackgroundLocationUpdates }
        set {
            manager.allowsBackgroundLocationUpdates = newValue
            manager.showsBackgroundLocationIndicator = newValue
        }
    }

    private func set(_ s: Status) {
        guard s != status else { return }
        status = s
        onStatus?(s)
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        if wanted { start() }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard let l = locations.last else { return }
        accuracy = l.horizontalAccuracy >= 0 ? l.horizontalAccuracy : nil
        // A negative speed means iOS doesn't know it
        speed = l.speed >= 0 ? l.speed : nil
        set(speed == nil ? .noSpeed : .ok)
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: any Error) {
        // "Location unknown" is temporary: iOS keeps trying
        if (error as? CLError)?.code == .locationUnknown { return }
        speed = nil
        set((error as? CLError)?.code == .denied ? .denied : .unavailable)
    }
}
