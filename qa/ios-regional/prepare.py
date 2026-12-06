"""Generate a disposable, origin-pinned iOS QA project from the exact pilot source."""
import argparse
import hashlib
import io
import plistlib
import re
from pathlib import Path
import shutil
import subprocess
import tarfile
import tempfile

IOS_SHA = "c4eb8ba2dba7fda06641969da7e4a451e796fefb"
SHOPPING_IOS_SHA = "f65e437ee8e4327e17fe64e824948d03e9a28ffd"
HOST = re.compile(r"[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.[a-z0-9](?:[a-z0-9-]{0,61}[a-z0-9])?\.ts\.net", re.ASCII)


def checked_host(host):
    if not HOST.fullmatch(host):
        raise ValueError("Enter the approved node's exact lowercase Tailscale DNS hostname, without a scheme, port or path")
    return host


def replace_once(text, old, new):
    if text.count(old) != 1:
        raise ValueError("Pinned source no longer matches QA generator")
    return text.replace(old, new)


def rewrite(path, transform):
    path.write_text(transform(path.read_text()))


def configure(root, host, shopping=False, device_tests=False):
    host = checked_host(host)
    origin = "https://" + host
    app = root / "Bobuy"

    def policy(text):
        text = text.replace("https://bobuy.cc", origin)
        if shopping:
            text = replace_once(text, '["/", "/products", "/account", "/account/addresses", "/cart", "/login", "/register", "/forgot-password", "/reset-password"]',
                                '["/", "/products", "/account", "/account/addresses", "/cart", "/login"]')
        else:
            text = replace_once(text, '["/", "/products", "/account", "/login", "/register", "/forgot-password", "/reset-password"]',
                                '["/", "/products"]')
        text = replace_once(text, 'if host == "bobuy.cc"', f'if host == "{host}"')
        start = text.index("        guard !isIdentityProvider")
        end = text.index("    static func shareURL", start)
        text = text[:start] + "        return .blocked\n    }\n\n" + text[end:]
        pattern = "^https://bobuy[.]cc/api/"
        if text.count(pattern) != (2 if shopping else 1):
            raise ValueError("Unexpected number of pinned network rules")
        text = text.replace(pattern, "^https://" + host.replace(".", "[.]") + "/api/")
        return replace_once(text, 'let rules = filters.map', '''let isolation = [
            ["trigger": ["url-filter": ".*"], "action": ["type": "block"]],
            ["trigger": ["url-filter": "^ORIGIN/"], "action": ["type": "ignore-previous-rules"]]
        ]
        let rules = isolation + filters.map'''.replace("ORIGIN", "https://" + host.replace(".", "[.]")))

    rewrite(app / "SitePolicy.swift", policy)
    for name in ("RegionPageBridge.swift", "SiteLanguage.swift"):
        path = app / name
        rewrite(path, lambda text: text.replace("bobuy.cc", host))
    rewrite(app / "SiteLanguage.swift", lambda text: replace_once(text,
        f'message.frameInfo.securityOrigin.host == "{host}",',
        f'message.frameInfo.securityOrigin.host == "{host}",\n'
        '              [0, 443].contains(message.frameInfo.securityOrigin.port),'))
    rewrite(app / "SiteLanguage.swift", lambda text: replace_once(text, "      const known =",
        f"      if (window !== window.top || location.origin !== '{origin}') return;\n      const known ="))
    def app_shell(text):
        text = text.replace('ProcessInfo.processInfo.arguments.contains("--web-fixtures")', 'false')
        text = replace_once(text, 'configuration.websiteDataStore = .default()', 'configuration.websiteDataStore = .nonPersistent()')
        text = replace_once(text, '"bobuy-pilot-v1"', '"bobuy-isolated-qa-v1"')
        start = text.index("                ShareLink(")
        end = text.index('                .accessibilityIdentifier("share")', start)
        return text[:start] + """                Menu {
                    Button("QA: Open SKU 589778") {
                        let url = SitePolicy.products.appending(queryItems: [.init(name: "product", value: "preview-costco-jp")])
                        browser.visit(url)
                    }
                    Button("QA: Reload", action: browser.retry)
                } label: {
                    Label("QA", systemImage: "ellipsis.circle")
                        .frame(maxWidth: .infinity, minHeight: 44)
                }
                .accessibilityIdentifier("qa-controls")""" + text[end + len('                .accessibilityIdentifier("share")'):]

    rewrite(app / "BobuyApp.swift", app_shell)
    if shopping:
        rewrite(app / "BobuyApp.swift", lambda text: replace_once(
            text, '"bobuy.lastSiteLanguage"', '"bobuy.isolatedQA.lastSiteLanguage"'))
        rewrite(app / "DeviceRegion.swift", lambda text: replace_once(
            text, '"bobuy.foregroundRegionalAvailability"', '"bobuy.isolatedQA.foregroundRegionalAvailability"'))
    else:
        rewrite(app / "BobuyApp.swift", lambda text: replace_once(text,
            '                tool("account", symbol: "person.crop.circle", id: "account") { browser.visit(SitePolicy.account) }\n', ''))
    for display in app.glob("*.lproj/InfoPlist.strings"):
        rewrite(display, lambda text: re.sub(r'("CFBundleDisplayName" = "[^"]+)";', r'\1 QA";', text))
    info = root / "AppInfo.plist"
    values = plistlib.loads(info.read_bytes())
    if values.get("WKAppBoundDomains") != ["bobuy.cc"] or "NSAppTransportSecurity" in values:
        raise ValueError("Unexpected source trust policy")
    values["WKAppBoundDomains"] = [host]
    info.write_bytes(plistlib.dumps(values))

    project = root / "project.yml"
    text = project.read_text().split("  BobuyTests:", 1)[0]
    text = replace_once(text, "INFOPLIST_KEY_CFBundleDisplayName: BoBuy", "INFOPLIST_KEY_CFBundleDisplayName: BoBuy QA")
    text = replace_once(text, "    sources: [Bobuy]", '''    sources: [Bobuy]
    preBuildScripts:
      - name: Require isolated QA build
        basedOnDependencyAnalysis: false
        inputFiles:
          - $(SRCROOT)/verify_qa.py
          - $(SRCROOT)/AppInfo.plist
          - $(SRCROOT)/project.yml
          - $(SRCROOT)/Bobuy/SitePolicy.swift
          - $(SRCROOT)/Bobuy/RegionPageBridge.swift
          - $(SRCROOT)/Bobuy/SiteLanguage.swift
          - $(SRCROOT)/Bobuy/BobuyApp.swift
        script: |
          set -eu
          if [ "$CONFIGURATION" != Debug ] || [ "$ACTION" != build ] ||
             [ "${DEPLOYMENT_LOCATION:-NO}" != NO ] ||
             [ "$PRODUCT_BUNDLE_IDENTIFIER" != cc.bobuy.app ]; then
            echo "error: Bobuy QA supports local Debug builds only." >&2
            exit 1
          fi
          /usr/bin/python3 "$SRCROOT/verify_qa.py" "$SRCROOT"''')
    for folder in ("BobuyTests", "BobuyUITests"):
        shutil.rmtree(root / folder)
    from verify_qa import DEVICE_TEST_CONFIG, RUN_CONFIG
    if device_tests:
        (root / "ShoppingDeviceTests").mkdir()
        shutil.copyfile(Path(__file__).with_name("ShoppingDeviceTests.swift"),
                        root / "ShoppingDeviceTests/ShoppingDeviceTests.swift")
    project.write_text(text + (DEVICE_TEST_CONFIG if device_tests else RUN_CONFIG))
    shutil.copyfile(Path(__file__).with_name("verify_qa.py"), root / "verify_qa.py")
    shutil.copyfile(Path(__file__).with_name("README.md"), root / "README.md")
    import verify_qa
    verify_qa.verify(root)


SHOPPING_ARCHIVE_SHA256 = "b0658d3b09a0c18e1a31c5a5690af12400da73a76cd14260e1a98b1f26c90472"


def unpack_ios(archive, directory):
    with tarfile.open(fileobj=io.BytesIO(archive), mode="r:*") as tar:
        for member in tar:
            path = Path(member.name)
            if (path.is_absolute() or not path.parts or path.parts[0] != "ios"
                    or ".." in path.parts or not (member.isdir() or member.isfile())):
                raise ValueError("Unexpected path or entry type in iOS archive")
            target = directory / path
            if member.isdir():
                target.mkdir(parents=True, exist_ok=True)
            else:
                target.parent.mkdir(parents=True, exist_ok=True)
                with tar.extractfile(member) as source, target.open("xb") as destination:
                    shutil.copyfileobj(source, destination)


def main():
    ap = argparse.ArgumentParser(description=__doc__)
    source = ap.add_mutually_exclusive_group(required=True)
    source.add_argument("--repo", type=Path)
    source.add_argument("--ios-archive", type=Path)
    ap.add_argument("--device-tests", action="store_true")
    ap.add_argument("--host", required=True)
    ap.add_argument("--shopping", action="store_true")
    ap.add_argument("--output", type=Path, required=True)
    args = ap.parse_args()
    try:
        checked_host(args.host)
        output = args.output.resolve()
        if output.exists():
            raise ValueError("Output must be a new directory")
        if (args.ios_archive or args.device_tests) and not args.shopping:
            raise ValueError("Offline archive and device tests require --shopping")
        if args.ios_archive:
            archive = args.ios_archive.read_bytes()
            if hashlib.sha256(archive).hexdigest() != SHOPPING_ARCHIVE_SHA256:
                raise ValueError("Archive does not match the frozen shopping iOS source")
        else:
            archive = subprocess.check_output(["git", "-C", str(args.repo), "archive",
                                               SHOPPING_IOS_SHA if args.shopping else IOS_SHA, "ios"])
        with tempfile.TemporaryDirectory(dir=output.parent) as scratch:
            unpack_ios(archive, Path(scratch))
            source = Path(scratch) / "ios"
            configure(source, args.host, args.shopping, args.device_tests)
            source.rename(output)
    except (ValueError, OSError, subprocess.CalledProcessError) as error:
        ap.exit(1, f"QA preparation stopped: {error}\n")


if __name__ == "__main__":
    main()
