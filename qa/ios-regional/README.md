# Bobuy isolated iPhone QA

This handoff is for the single registered iPhone 13 Pro. It uses iOS c4eb8ba2dba7fda06641969da7e4a451e796fefb and regional web/backend fe295cc5c53dc40e142ba44e4fe0ab1dc096a6b5. It creates a disposable source project for PM signing, using the existing development identity cc.bobuy.app. The generated app displays BoBuy QA and only supports local Debug builds. The scheme excludes archiving and the build script rejects installation actions used for archives. Never archive, export, upload or submit the temporary build. Connection uses normal TLS validation. No account, private key, signing material or token belongs in this branch, in the preview or in evidence.

## Isolated node

Use an approved disposable Linux node with Docker, Python 3.12+, Node/npm and Java 17/Maven. PM enables HTTPS certificates and grants access from the single test device to this node's TCP 443 under the existing minimal ACL. Confirm there is no existing Serve mapping on that port and no Funnel mapping on the node. Use a neutral node name. Keep its actual DNS name out of this repository.

On the approved node, start from a clone of sunshaoxuan/bobuy and use a fresh worktree.

    git worktree add --detach /tmp/bobuy-regional-node fe295cc5c53dc40e142ba44e4fe0ab1dc096a6b5
    (cd /tmp/bobuy-regional-node/frontend && npm ci && npm run build)
    (cd /tmp/bobuy-regional-node/backend && mvn -DskipTests package)
    jar=/tmp/bobuy-regional-node/backend/target/bobbuy-backend-0.1.0.jar
    digest=$(sha256sum "$jar" | cut -d' ' -f1)
    python3 qa/ios-regional/preview.py --repo /tmp/bobuy-regional-node --jar "$jar" --jar-sha256 "$digest" --serve

Record the source and JAR hashes, temporary database container ID, loopback gateway port and time-limited lease shown by the runner. The pinned preview allocates disposable PostgreSQL in tmpfs, a loopback API and loopback web service. The additional gateway serves only the built web assets and selected read-only synthetic API routes and never forwards authentication headers. External links and network traffic from the QA app are blocked. Synthetic fixture 589778 is unrelated to production records except for the requested test SKU.

After the preview prints its read-only ingress target, the node operator uses **foreground** Tailscale Serve for that exact loopback URL. Set the local shell value from the runner's printed target.

    tailscale serve --https=443 "$QA_LOOPBACK_URL"

Check the status from a second operator terminal and confirm the DNS name and HTTPS listener. Verify that Funnel is empty and access from an unapproved tailnet identity is denied. Verify the endpoint from the registered device before signing. Keep the preview and Serve terminals open only for the supervised window. A failed preflight stops before signing.

[Tailscale Serve CLI](https://tailscale.com/docs/reference/tailscale-cli/serve)

## Signing follow-up scope

The existing development profile covers the original app identifier and registered iPhone. This update changes only the generated project's identity, build restrictions and signing instructions. Rerun the generator's positive case and targeted rejection checks. Reuse the loopback API and Chromium results below.

## Mac signing handoff

Use Python 3.12+, XcodeGen and the candidate's documented Xcode 26.3. Fetch the pinned iOS source commit into the local clone before running the generator. Set QA_HOST locally to the sole approved lowercase Serve DNS hostname. Supply a hostname only. The generator rejects production domains, arbitrary origins, credentials, port, path, wildcard, literal IP and absent or malformed configuration. A pre-build check revalidates host consistency and Debug QA identity. The output directory must be new.

    python3 qa/ios-regional/prepare.py --repo . --host "$QA_HOST" --output /tmp/bobuy-ios-device-qa
    curl --proto '=https' --fail --silent --show-error --head "https://$QA_HOST/products"
    cd /tmp/bobuy-ios-device-qa
    xcodegen generate
    xcodebuild -project Bobuy.xcodeproj -scheme Bobuy -configuration Debug -sdk iphoneos CODE_SIGNING_ALLOWED=NO build
    open Bobuy.xcodeproj

Before installation, retain build 1's passed evidence and the local signed candidate or other verified reinstall source. Its source is [iOS candidate c4eb8ba](https://github.com/sunshaoxuan/bobuy/tree/c4eb8ba2dba7fda06641969da7e4a451e796fefb/ios).

Under Signing & Capabilities for the Bobuy target's Debug configuration, turn off automatic signing and select the existing team, existing explicit development provisioning profile for cc.bobuy.app, and existing Apple Development certificate. Select the original registered iPhone 13 Pro as the run destination and use Run. The QA app can replace build 1 during the test since they share the same bundle identifier. Record the QA commit, build number, OS and signing result. The unsigned compile command checks the project before signing.

## Device test order

Enable location explicitly in the app. First capture the actual device region result as country or unknown with an observation time and device/OS. Record it as **physical observation**. Do not record coordinates. A GPS simulation in Xcode is **injected**, even on a real handset. Use the approved Xcode location simulation path for Japan, Taiwan and US, and categorize unknown from disabled or denied location. Clear simulation when finished. Keep each case distinct, and allow the documented geocoder pacing before classifying results.

Japan must show synthetic SKU 589778 in the catalog, search and the QA menu direct link. With the Japan detail open, switch to Taiwan, US and unknown in separate trials. The old detail and regional content must clear. Try Back, QA Reload and QA Open SKU 589778 after each switch. None should restore the Japan detail. Reload uses the shell's real visit path. Save only synthetic screenshots, country-level result, injection mode, and UTC timestamps. Do not enter credentials on the device during this run.

## Revoke and clean up

First stop foreground Serve with Ctrl+C and check that this listener is absent. Stop the preview with Ctrl+C or TERM, which stops its processes, deletes the tmpfs database container and clears scratch files. The runner also expires automatically. Confirm that the recorded container and loopback listeners are gone. PM revokes the temporary ACL and removes temporary tailnet devices or tags as coordinated. Clear Xcode location simulation and delete the QA app from the registered iPhone. Reinstall build 1 from the retained candidate, confirm that the regular BoBuy build launches, then remove the generated QA project. Keep only redacted receipts and the synthetic result table. Use the scoped resources above for cleanup and preserve unrelated Serve mappings.

## Cloud validation receipt

The published Linux environment had only an SSH portal. Tailscale, a TUN device, and Xcode were unavailable. No tailnet or public endpoint was provisioned.

- Four targeted generator and gateway tests passed. The deployed frontend and backend were built from the pinned regional commit. The backend JAR used for this run had SHA256 35018d4641f0e11dc2871badbee1255f15566ccfb5a43f2143b4300234d7c297.
- Loopback API probes checked Japan, Tokyo, Taiwan, US, unknown and expiry. All six matched expected catalog, SKU search and direct detail visibility. Login access returned 403 and a write to the gateway returned 405.
- Chromium received synthetic region values through the web bridge function. Japan search and detail showed the fixture. Taiwan, US and unknown cleared the old content and could not restore it through Back, refresh or a direct URL. The detail shell can show a 404 state. The gateway blocked click telemetry. Chromium is web evidence only.
- TERM removed the temporary database container and stopped the loopback ingress. TLS, Xcode compilation of the generated project, signing, WKWebView behavior and physical/injected location on iPhone remain for the Mac and device session.

[Existing iOS simulator CI](https://github.com/sunshaoxuan/bobuy/actions/runs/47478710388) · [Existing regional CI](https://github.com/sunshaoxuan/bobuy/actions/runs/47477590962)
