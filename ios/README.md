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
