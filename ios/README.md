# Bobuy iPhone pilot

The iPhone target uses iOS 17.0 or later and bundle ID `cc.bobuy.app`. Generate the project with XcodeGen from this directory. GitHub Actions uses Xcode 26.3 with the iOS 26.2 simulator SDK and an iPhone SE (3rd generation). The repository version is 1.0. CI overrides the build number with its workflow run number. See the iOS pilot job log for the installed Xcode build, SDK version and build number, and download the result bundles and screenshot attachments from its artifact.

Run on a Mac with Xcode 26 and XcodeGen:

```sh
cd ios
xcodegen generate
open Bobuy.xcodeproj
```

The scoped simulator checks use local, synthetic pages and never enter credentials. The second XCTest invocation visits the real public catalog and captures the product drawer. It uses a fresh simulator app session and performs read-only navigation. A network or site failure is recorded separately from the synthetic test run.

## PM signing and upload handoff

1. Generate the project from the exact candidate SHA. In Xcode, select the existing Apple team for the `cc.bobuy.app` target using automatic signing. PM holds the signing setup. Confirm which signed build number is next in the existing 1.0 record and set it for the archive. The unsigned simulator build is evidence only.
2. Run the signed build on an iPhone. With a PM-approved, existing customer account, verify email login, profile, persistence across app restart, logout and relaunch. Use a guest session to verify search, detail, sharing and retry after switching airplane mode off. Check registration availability without submitting a real registration, and check the account page for the deletion entry. Record exact device, OS, SHA and build. Keep account data and tokens out of screenshots and logs.
3. When PM approves the build and account/privacy gates, archive on a Generic iOS Device in Xcode. Validate the archive in Organizer, then select App Store Connect distribution for the existing app and confirm the uploaded build number in the 1.0 draft. PM owns optional TestFlight and submission. The pilot workflow uses no team or signing credentials and has no upload step.

The iOS asset catalog includes the 1024×1024 opaque AppIcon generated from the repository favicon. CI inspects the packaged icon metadata and four display-name resources. The iOS Home Screen name follows the OS or per-app language. Within the container, the public website language selector drives the native controls and persists through app restart. The Shopping category is configured in App Store Connect. There is no equivalent iPhone target metadata for the store listing category.

The Apple identifier, Primary Sign In with Apple selection, and App Store Connect 1.0 draft were reported by PM. This candidate has no native provider integration or provider-specific signing entitlements. See the [pilot requirements](../docs/requirements/PROD-06-iOS商品与账号试点.md) for the account and privacy gates.

## Costs

As checked 2026-12-05, GitHub lists standard hosted runner compute for public repositories as free. The workflow uses no larger runner or paid service. Artifact storage is subject to the repository's billing and retention terms. Apple membership, signing and device testing are managed by PM. [GitHub Actions billing](https://docs.github.com/en/billing/concepts/product-billing/github-actions)

## Regional shelves and signed-device handoff

The app implements the WebView bridge documented at [the #243 contract commit](https://github.com/sunshaoxuan/bobuy/blob/c3616a9bc43d357711ca462225b0cb4cd03db38a/docs/plans/BOBUY-REGIONAL-SHELVES.md). Production still depends on the released first-party website and API from #243, its forwarding/cache rules, and the PM's supplier and trip configuration. Delivery ranges and product overrides are resolved on the server. The iPhone supplies the shopper's observation only.

- Location is off until the shopper chooses to use it. The app uses When In Use with reduced accuracy by default and stops updates on background entry. The preference survives relaunch. Region codes, timestamps and coordinates are not stored on disk by the native location logic. A foreground refresh may take up to the 60-second system-geocoder pacing interval after a recent request.
- Core Location fixes are held in memory and passed to Apple's system reverse geocoder. BoBuy receives only the matched directory code and the observation time in UTC. The main document on the exact HTTPS origin receives the values as WebKit arguments and exposes them to the regional API headers. Missing, expired or unresolved data clears the context. No background location mode or separate signing entitlement is needed.
- The bundled directory is a snapshot of `V34__geographic_master.sql` at #243 commit `c3616a9bc43d357711ca462225b0cb4cd03db38a`. It contains codes, parent codes and names only. Approximate observations use a recognized country. Fine observations can use a Japanese prefecture or municipality only when the Japanese geocoder name matches exactly in the proper parent. If precision or name matching cannot establish the finer region, only the verified ancestor is sent, so a shelf limited to the finer region stays unavailable. Device location and request headers are client inputs. The app does not certify geopolitical or administrative boundaries. Country results near a border and exact boundary movements require verification on the signed device. On a meaningful movement or reduced precision, the existing region is discarded before resolving again.
- Verify both regional headers are excluded from infrastructure logs and review any other downstream use. If a recipient retains app-derived region data beyond servicing the request, reassess Apple's coarse location disclosure, linkage, purpose and retention. Include the website and hosting behavior in the same assessment. [Apple App Privacy Details](https://developer.apple.com/app-store/app-privacy-details/)

### Controlled integration

Use a disposable #243 stack with V62, the regional flag enabled only in that stack, and synthetic supplier, product, trip and destination data. Use the #243 browser and API cases to distinguish sales region from delivery destination. For API-only probes, set `X-Bobuy-Region` to the fixture code and `X-Bobuy-Region-Observed-At` to a fresh UTC ISO 8601 timestamp. Omit both headers for unknown region and use a timestamp over ten minutes old for expiry. Check unchanged supplier inheritance, explicit empty override, restored inheritance, and delivery destination enforcement. The signed iPhone app only connects to `https://bobuy.cc`. The local preview does not replace that origin. Use the isolated #243 preview for HTTP, shipping and browser checks before release. Before the public first-party contract is available, isolated HTTPS device integration would require a separately authorized test build whose bound origin is the PM-approved isolated host. No preview traffic should be routed to the public domain or production database.

### Same signed build checklist for 汤猴

1. On a PM Mac generate the project, retain `cc.bobuy.app`, select the Apple team and set the next available 1.0 archive build number. Archive using Generic iOS Device. Validate the icon, four permission strings, reduced accuracy key, and absence of background location modes in the signed archive. Use the same archive/build for all subsequent checks. Keep the artifact within the PM's authorized signing and device workflow.
2. Install on iPhone. Check the four explanation and system permission strings, no request on first launch, explicit authorization only, denial, reduced accuracy and full accuracy if allowed. Background the app, change the controlled location, and relaunch or return to foreground. Record build and device OS, without coordinates or account data.
3. With a released or isolated #243 fixture, start in Japan with a city and country scoped product in directory, search and an open detail. Switch to Taiwan, US, unknown and expired contexts. Verify old Japanese content and direct product links disappear without a manual cache reset, including back and reload. Verify the shipping rules through the #243 fixture, keeping cart and checkout outside the iPhone shell. Check that the region disappears when location permission is removed or the user stops using it.
4. PM coordinates signed-device sign-off, distribution and submission after controlled checks. The draft PR does not change production flags, sign builds or upload.

Ordinary PR runs use simulator unit tests, synthetic pages and packaged-resource checks. Existing public storefront screenshot tests are available via the `live_catalog` workflow input after the workflow is available for manual dispatch.
