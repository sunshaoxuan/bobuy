# Offline iPhone shopping handoff

Scope is the frozen f65e437ee8e4327e17fe64e824948d03e9a28ffd iOS tree, Python 3.9 offline generation, an opt-in real-device UI test target, and a data-preserving install checklist. Product #253 and previous CI evidence stay frozen. Verify the archive without Git history, generate both project modes, and distinguish source checks from Xcode compilation and device acceptance.

## Import on the original Mac

Download the `shopping-offline-source` Actions artifact using the authenticated
GitHub account, then run `shasum -a 256 -c SHA256SUMS` in the downloaded directory.
No Git objects, GitHub access after download, or Python packages are required.
The inner archive is the unmodified Git archive of the frozen `ios` tree
`7bd48bbfe3e30cb4d0d7b378c7933d4fb0f67d85`; prepare.py checks its embedded SHA256
before extracting regular files. It uses Python 3.9 APIs.

    /usr/bin/python3 prepare.py --shopping --ios-archive offline/ios-f65e437.tar.gz \
      --host "$QA_HOST" --output "$QA_PROJECT"
    cd "$QA_PROJECT"
    xcodegen generate

Use the approved private hostname. Keep it in Mac operator configuration.
Add `--device-tests` to explicitly generate the XCTest target. Both modes require
Debug and block archives. The source transport retains for three days and is
roughly 70 KB. The Linux packaging job has no application tests. The separate
macOS job compiles only the new XCTest target and checks a simulated update.
See GitHub Actions for elapsed runner time; actual account charges depend on the
repository and billing plan.

## Real device XCTest

The opt-in XCTest uses the generated app's real WKWebView, supported iOS device
location APIs, and the same isolated HTTPS shopping backend. It skips on a
simulator. Verify the original physical iPhone is available in Xcode before
starting. USB visibility alone is insufficient. Use the existing signing team,
development certificate and explicit app profile. If Xcode requests a new
test-runner identifier or provisioning profile, stop. Do not create any identity
or grant permissions. Fall back to the manual checks below with the original app
profile. The test-runner profile requirement cannot be verified without Xcode
reporting an eligible device.

Use a disposable QA buyer with exactly two synthetic addresses, with
100-0001 initially primary and 100-0002 secondary, and a cart containing
fixture SKU 589778 with quantity 2. Prepare these via the approved isolated
fixture before running. Select English in the storefront, enable native
location consent on the device as needed, and select the physical iPhone as the
Xcode destination. Start the opt-in scheme Tests from Xcode. Enter the synthetic
login by hand in the test's sign-in window from the Mac operator's protected
configuration. Do not pass secrets in Xcode environment variables, CLI
arguments, Swift sources, XCTest keystrokes, or artifacts. Keep result bundles
local and export only redacted evidence after the login screen is gone.

The acceptance sequence checks the four navigation links, a unique primary
address and persisted postal code, the existing quantity, cancel without a
write, confirm and reload to see the new quantity. The region case uses the
native location injection API for JP, TW and US, and native opt-out for unknown.
Confirm detail disappearance after each change and after Back, reload and direct
SKU opening. Log injected cases separately from a separate manual observation with
no injection in force. Capture no coordinates or credentials. If native
authorization, platform discovery, a test runner signature or an accessibility
selector is blocked, record the specific step as unverified. Manual checks use
the same sequence and add physical location with Core Location injection off.

[Apple location simulation](https://developer.apple.com/documentation/xcode/simulating-location-in-tests)

## Preserve data during install and restoration

Keep the verified signed Build 1 app and its known-good reinstall source
available locally before deployment. Ensure the QA app and Build 1 share
`cc.bobuy.app` and the existing signed application identifier/team. On the
registered iPhone use Xcode's update installation or CoreDevice's
`xcrun devicectl device install app --device "$QA_DEVICE" "$APP_PATH"` over the
installed app. Check the tool and supported flags on this Mac before the run.
Do not remove either version or its data container. The generated QA app uses nonpersistent WebKit storage and separate keys for language and location opt-in. The OS location authorization belongs to the same app identity; record its starting state and preserve it where possible. After QA, install the
verified Build 1 in place using the same command and launch it. Clear simulated
location separately. If in-place install or restore reports a signing or version
restriction, stop and preserve the installed app, data and original signed
artifact. No destructive step is necessary for this handoff.

The simulator update check uses a synthetic data-container marker and verifies
the exact same bytes after updating and restoring the app bundle. It does not
exercise physical device signing or personal device data. No physical install,
Safari, or true-device results are claimed.

[Apple testing a release build](https://developer.apple.com/documentation/xcode/testing-a-release-build)
