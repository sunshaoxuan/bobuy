import Combine
import CoreLocation
import Foundation

struct DeviceRegion: Equatable {
    static let maximumAge: TimeInterval = 600
    let areaCode: String
    let observedAt: Date

    func isCurrent(at now: Date) -> Bool {
        let age = now.timeIntervalSince(observedAt)
        return age >= -30 && age < Self.maximumAge
    }

    var webPayload: [String: String] {
        ["areaCode": areaCode, "observedAt": observedAt.ISO8601Format()]
    }
}

struct GeographicDirectory {
    struct Area: Decodable {
        let code: String
        let parent: String?
        let name: String
    }

    private let children: [String: [Area]]
    private let countries: Set<String>

    init(_ areas: [Area]) {
        children = Dictionary(grouping: areas.filter { $0.parent != nil }, by: { $0.parent ?? "" })
        countries = Set(areas.filter { $0.parent == nil }.map(\.code))
    }

    static let bundled: Self = {
        guard let url = Bundle.main.url(forResource: "GeographicAreas", withExtension: "json"),
              let data = try? Data(contentsOf: url),
              let areas = try? JSONDecoder().decode([Area].self, from: data)
        else { return Self([]) }
        return Self(areas)
    }()

    func match(country: String?, administrativeArea: String?, locality: String?, accuracy: CLLocationAccuracy, reduced: Bool) -> String? {
        guard (0...20_000).contains(accuracy), let country, countries.contains(country) else { return nil }
        guard country == "JP", !reduced, accuracy <= 500,
              let prefecture = unique(administrativeArea, under: country) else { return country }
        if accuracy <= 100, let city = unique(locality, under: prefecture.code) { return city.code }
        return prefecture.code
    }

    private func unique(_ name: String?, under parent: String) -> Area? {
        guard let name else { return nil }
        let matches = children[parent]?.filter { $0.name == name } ?? []
        return matches.count == 1 ? matches.first : nil
    }
}

@MainActor
final class ForegroundRegion: NSObject, ObservableObject, CLLocationManagerDelegate {
    enum Status: Equatable { case disabled, waiting, available, unavailable }

    @Published private(set) var status: Status = .disabled
    private let manager = CLLocationManager()
    private let geocoder = CLGeocoder()
    private let defaults: UserDefaults
    private let deliver: (DeviceRegion?) -> Void
    private let directory = GeographicDirectory.bundled
    private var foreground = false
    private var showingPermission = false
    private var lastAccuracy: CLAccuracyAuthorization?
    private var lookupGeneration = 0
    private var resolving = false
    private var lastLookup: Date?
    private var verifiedFix: CLLocation?
    private var pendingFix: CLLocation?
    private var nextLookup: Task<Void, Never>?
    private var expiry: Task<Void, Never>?
    private var region: DeviceRegion?
    private let minimumLookupInterval: TimeInterval = 60
    private static let optIn = "bobuy.foregroundRegionalAvailability"

    init(defaults: UserDefaults = .standard, deliver: @escaping (DeviceRegion?) -> Void) {
        self.defaults = defaults
        self.deliver = deliver
        super.init()
        manager.delegate = self
        manager.desiredAccuracy = kCLLocationAccuracyKilometer
        manager.distanceFilter = 500
    }

    func enable() {
        defaults.set(true, forKey: Self.optIn)
        updateAuthorization(ask: true)
    }

    func disable() {
        defaults.set(false, forKey: Self.optIn)
        stop(status: .disabled)
    }

    func setForeground(_ active: Bool) {
        guard active != foreground else { return }
        foreground = active
        if active { updateAuthorization(ask: false) }
        else { stop(status: defaults.bool(forKey: Self.optIn) ? .waiting : .disabled) }
    }

    func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        if manager.authorizationStatus != .notDetermined { showingPermission = false }
        updateAuthorization(ask: false)
    }

    private func updateAuthorization(ask: Bool) {
        guard defaults.bool(forKey: Self.optIn), foreground else { return }
        switch Self.authorizationAction(manager.authorizationStatus, explicitlyRequested: ask && !showingPermission) {
        case .start:
            let accuracy = manager.accuracyAuthorization
            if let lastAccuracy, accuracy != lastAccuracy {
                invalidateLookup()
                publish(nil, waiting: true)
            }
            lastAccuracy = accuracy
            if region == nil { status = .waiting }
            manager.startUpdatingLocation()
        case .request:
            showingPermission = true
            status = .waiting
            manager.requestWhenInUseAuthorization()
        case .idle:
            if !showingPermission { status = .disabled }
        case .clear:
            stop(status: .unavailable)
        }
    }

    enum AuthorizationAction: Equatable { case idle, request, start, clear }

    static func authorizationAction(_ authorization: CLAuthorizationStatus, explicitlyRequested: Bool) -> AuthorizationAction {
        switch authorization {
        case .authorizedAlways, .authorizedWhenInUse: .start
        case .notDetermined: explicitlyRequested ? .request : .idle
        default: .clear
        }
    }

    func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard foreground, defaults.bool(forKey: Self.optIn), let fix = locations.last else { return }
        guard Self.usable(fix, now: Date()) else {
            invalidateLookup()
            publish(nil)
            return
        }
        if let verifiedFix, Self.requiresRecheck(fix, against: verifiedFix, region: region) {
            invalidateLookup()
            publish(nil, waiting: true)
        }
        pendingFix = fix
        scheduleLookup()
    }

    static func usable(_ fix: CLLocation, now: Date) -> Bool {
        let age = now.timeIntervalSince(fix.timestamp)
        return CLLocationCoordinate2DIsValid(fix.coordinate) && (0...20_000).contains(fix.horizontalAccuracy)
            && age >= -30 && age < DeviceRegion.maximumAge
    }

    static func requiresRecheck(_ fix: CLLocation, against old: CLLocation, region: DeviceRegion?) -> Bool {
        let granularity = region?.areaCode.count ?? 2
        let limit: CLLocationDistance = granularity == 8 ? 100 : granularity == 5 ? 500 : 1_000
        return fix.distance(from: old) >= limit
            || (granularity > 2 && fix.horizontalAccuracy > limit)
            || fix.horizontalAccuracy > max(1_000, old.horizontalAccuracy * 2)
    }

    func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        invalidateLookup()
        publish(nil)
    }

    private func scheduleLookup() {
        guard nextLookup == nil, !resolving else { return }
        let delay = max(0, minimumLookupInterval - (lastLookup.map { Date().timeIntervalSince($0) } ?? minimumLookupInterval))
        nextLookup = Task { [weak self] in
            do { try await Task.sleep(for: .seconds(delay)) }
            catch { return }
            guard let self else { return }
            self.nextLookup = nil
            self.resolvePending()
        }
    }

    private func resolvePending() {
        guard foreground, let fix = pendingFix else { return }
        pendingFix = nil
        guard Self.usable(fix, now: Date()) else { publish(nil); return }
        resolving = true
        lastLookup = Date()
        lookupGeneration += 1
        let generation = lookupGeneration
        let reduced = manager.accuracyAuthorization == .reducedAccuracy
        geocoder.reverseGeocodeLocation(fix, preferredLocale: Locale(identifier: "ja_JP")) { [weak self] places, _ in
            Task { @MainActor in
                guard let self, self.foreground, self.lookupGeneration == generation else { return }
                self.resolving = false
                defer { if self.pendingFix != nil { self.scheduleLookup() } }
                guard Self.usable(fix, now: Date()), let place = places?.first,
                      let code = self.directory.match(country: place.isoCountryCode, administrativeArea: place.administrativeArea,
                          locality: place.locality, accuracy: fix.horizontalAccuracy, reduced: reduced)
                else { self.publish(nil); return }
                let next = DeviceRegion(areaCode: code, observedAt: fix.timestamp)
                if let pending = self.pendingFix, Self.requiresRecheck(pending, against: fix, region: next) {
                    self.publish(nil, waiting: true)
                    return
                }
                self.verifiedFix = fix
                self.publish(next)
            }
        }
    }

    private func invalidateLookup() {
        lookupGeneration += 1
        resolving = false
        geocoder.cancelGeocode()
        nextLookup?.cancel()
        nextLookup = nil
        pendingFix = nil
    }

    private func stop(status: Status) {
        manager.stopUpdatingLocation()
        invalidateLookup()
        publish(nil)
        self.status = status
    }

    private func publish(_ next: DeviceRegion?, waiting: Bool = false) {
        expiry?.cancel()
        region = next
        if next == nil { verifiedFix = nil }
        status = next != nil ? .available : waiting ? .waiting : .unavailable
        deliver(next)
        guard let next else { return }
        let remaining = max(0, next.observedAt.addingTimeInterval(DeviceRegion.maximumAge).timeIntervalSinceNow)
        expiry = Task { [weak self] in
            do { try await Task.sleep(for: .seconds(remaining)) }
            catch { return }
            guard let self, self.foreground else { return }
            self.invalidateLookup()
            self.publish(nil, waiting: true)
            self.manager.stopUpdatingLocation()
            self.manager.startUpdatingLocation()
        }
    }
}
