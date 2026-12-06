# Isolated shopping acceptance

Web and backend use integration commit 0abfeda89e7a8a783c3232bc13846984329b65ae. The device generator uses iOS f65e437ee8e4327e17fe64e824948d03e9a28ffd and the QA signing rules from e10453d4ce9c22cc18dd0d6f5373c7eec0fa18bc. The earlier read-only region command still uses its own source and loopback listener. This shopping command starts a separate, expiring instance and only accepts the shopping routes for two disposable buyers.

## Node and build

Use the existing approved single-device tailnet and the procedure in [the original README](README.md#isolated-node). Check out the exact integrated SHA on a disposable node, build its frontend and executable JAR, and hash the JAR. Put two distinct password values generated locally in an operator-owned mode 0600 JSON file outside both checkouts. The two required keys are `qa-buyer-a` and `qa-buyer-b`. Values must be 24 to 64 random letters, digits, underscores or hyphens. Keep passwords and tokens out of chat, shell arguments, Git and evidence. Enter the test passwords on the device from local protected material.

    python3 qa/ios-regional/shopping_preview.py --repo "$INTEGRATED_CHECKOUT" \
      --jar-sha256 "$JAR_DIGEST" --host "$QA_HOST" --credentials "$PROTECTED_FILE"

Set the foreground Tailscale Serve target to the returned shopping loopback listener. Confirm the original hostname is the sole approved hostname, the ACL admits the registered iPhone, the certificate validates, and Funnel is absent. Restrict access from other tailnet identities and verify denial. Keep the original read-only listener independent. The gateway removes public auth headers, refuses external destinations and login to other identities, and leaves protected operations to the isolated backend owner checks. Checkout, new account creation, merchant/admin, and voice/text requests are outside this service. The backend and PostgreSQL listen on their own loopback ports. No production origin, database, API token or email service is required.

## Device and restoration

Retain the signed original build 1 or its verified reinstall source and [pinned source](https://github.com/sunshaoxuan/bobuy/tree/c4eb8ba2dba7fda06641969da7e4a451e796fefb/ios) before replacing it. On the existing Mac use the [original signing handoff](README.md#mac-signing-handoff), adding `--shopping` to the preparation command. Use the existing team, explicit development profile, existing Apple Development certificate and the registered iPhone 13 Pro. Run the local Debug build with `cc.bobuy.app`. No archive, export or upload.

Use only synthetic data. Verify the four tabs, address and trip labels and safe area. Add or switch primary address and verify the context reflects it after reload. In the JP case open SKU 589778, cancel one quantity edit, confirm another, and re-open the cart to verify the exact target. Change the region to TW/US/unknown from an open detail, then test Back, reload and the QA direct link. Confirm the stale detail and cart line remain hidden. Record actual device region separately from any injected location and never include position, addresses beyond synthetic fixtures, login input, or tokens in evidence. Use the QA menu to invoke the real reload path.

Stop foreground Serve, stop the shopping runner and verify its container and listeners are gone. Revoke the temporary ACL, remove protected fixture configuration, clear simulation, delete the temporary QA app, and reinstall and launch build 1. Record redacted outcomes and the two source SHAs.

Deployments proceed through the existing roles after approval. Flyway retains main V62 AI settings, then applies V63 customer addresses and V64 regional shelves. For UI rollback retain the compatible address service and V63/V64 schema. Contain the affected public routes before any rollback that would restore legacy visibility. Never overwrite new order records with a historical database. The private fixture runs are independent from production release and App Store submission.

## Docker userspace node with a shared namespace

When Docker host networking is unavailable, launch the QA runtime with
`--network "container:$QA_NODE"`, where `QA_NODE` is the existing approved userspace
node container on its isolated bridge. The runtime needs the existing Docker CLI
and daemon socket access. Run inside that runtime:

    python3 qa/ios-regional/shopping_preview.py --repo "$INTEGRATED_CHECKOUT" \
      --jar-sha256 "$JAR_DIGEST" --host "$QA_HOST" --credentials "$PROTECTED_FILE" \
      --docker-network-container "$QA_NODE"

The runner checks that it shares the node's namespace. PostgreSQL uses a free
loopback port inside that namespace, with no published port. Point foreground
Serve in the approved node at the printed loopback URL. The lease and abnormal
exit cleanup apply to the disposable database. Leaving out the option preserves
the host-loopback published-port mode.

For offline handoff and evidence on the original phone, follow [Offline iPhone
shopping handoff](OFFLINE.md). Its in-place installation and restoration
procedure supersedes the removal step above for the registered phone.
