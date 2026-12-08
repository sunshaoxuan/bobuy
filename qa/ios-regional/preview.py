"""Run the pinned regional preview and a read-only, loopback-only phone gateway."""
import argparse
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import hashlib
import mimetypes
from pathlib import Path
import re
import signal
import subprocess
import sys
import urllib.error
import urllib.parse
import urllib.request

REGION_SHA = "fe295cc5c53dc40e142ba44e4fe0ab1dc096a6b5"
REGIONAL_HEADERS = ("X-Bobuy-Region", "X-Bobuy-Region-Observed-At")
PRODUCT_PATHS = re.compile(r"/api/storefront/(?:product-browse(?:/(?:overview|shelf|preview-costco-jp))?|product-catalog|product-sales|marked-product-catalog|product-marker-assignments|category-icons|geographic-areas|recommendation-nodes|account-capabilities|active-trips|trips|products|product-popularity(?:/[^/]+)?)\Z")
class NoRedirect(urllib.request.HTTPRedirectHandler):
    def redirect_request(self, request, response, code, message, headers, new_url):
        return None


UPSTREAM = urllib.request.build_opener(urllib.request.ProxyHandler({}), NoRedirect())


def allowed_target(target):
    parts = urllib.parse.urlsplit(target)
    path = urllib.parse.unquote(parts.path)
    if parts.scheme or parts.netloc or not path.startswith("/") or path.startswith("//") or "\\" in path:
        return False
    if any(ord(char) < 32 for char in path):
        return False
    if any(segment.startswith(".") or segment == "@fs" for segment in path.split("/")):
        return False
    return not path.startswith("/api/") or path == "/api/auth/capabilities" or bool(PRODUCT_PATHS.fullmatch(path))


def gateway(web, dist):
    class Handler(BaseHTTPRequestHandler):
        def log_message(self, *args):
            pass

        def do_GET(self):
            self.read()

        def do_HEAD(self):
            self.read()

        def read(self):
            if self.headers.get("Upgrade") or not allowed_target(self.path):
                return self.send_error(403)
            path = urllib.parse.unquote(urllib.parse.urlsplit(self.path).path)
            if not path.startswith("/api/"):
                return self.static_asset(path)
            headers = {key: self.headers[key] for key in REGIONAL_HEADERS if key in self.headers}
            request = urllib.request.Request(f"http://127.0.0.1:{web}{self.path}", headers=headers, method=self.command)
            try:
                reply = UPSTREAM.open(request, timeout=10)
            except urllib.error.HTTPError as error:
                reply = error
            except OSError:
                return self.send_error(502)
            with reply:
                payload = reply.read()
                self.send_response(reply.status)
                self.send_header("Content-Type", reply.headers.get("Content-Type", "application/octet-stream"))
                self.send_header("Cache-Control", "no-store")
                self.send_header("Referrer-Policy", "no-referrer")
                if reply.headers.get("Vary"):
                    self.send_header("Vary", reply.headers["Vary"])
                self.end_headers()
                if self.command != "HEAD":
                    self.wfile.write(payload)

        def static_asset(self, path):
            if path in ("/", "/products"):
                path = "/index.html"
            asset = (dist / path.lstrip("/")).resolve()
            if not asset.is_relative_to(dist) or not asset.is_file():
                return self.send_error(404)
            self.send_response(200)
            self.send_header("Content-Type", mimetypes.guess_type(asset.name)[0] or "application/octet-stream")
            self.send_header("Cache-Control", "no-store")
            self.send_header("Referrer-Policy", "no-referrer")
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(asset.read_bytes())

        def do_POST(self):
            self.send_error(405)

    with ThreadingHTTPServer(("127.0.0.1", 0), Handler) as server:
        print(f"Read-only QA ingress target: http://127.0.0.1:{server.server_port}/", flush=True)
        server.serve_forever()


def build_preview(source):
    source = source.replace("'PREVIEW-JP'", "'589778'").replace("query=PREVIEW-JP", "query=589778")
    source = source.replace("        port = int(subprocess.check_output",
        '        print(f"Disposable database container: {db[:12]}", flush=True)\n        port = int(subprocess.check_output')
    end = source.index("        if args.serve:")
    return source[:end] + '''        if args.serve:
            gateway(web)
'''


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", type=Path, required=True)
    parser.add_argument("--jar", type=Path, required=True)
    parser.add_argument("--jar-sha256", required=True)
    parser.add_argument("--java", default="java")
    parser.add_argument("--serve", action="store_true")
    parser.add_argument("--lease-minutes", type=int, choices=range(1,121), default=45, metavar="1..120")
    args = parser.parse_args()
    root = args.repo.resolve(strict=True)
    jar = args.jar.resolve(strict=True)
    head = subprocess.check_output(["git","-C",str(root),"rev-parse","HEAD"],text=True).strip()
    dirty = subprocess.check_output(["git","-C",str(root),"status","--porcelain","--untracked-files=no"])
    if head != REGION_SHA or dirty or not jar.is_relative_to(root / "backend" / "target"):
        parser.error("Use the clean pinned regional worktree and its locally built backend JAR")
    with jar.open("rb") as stream:
        digest = hashlib.file_digest(stream, "sha256").hexdigest()
    if digest != args.jar_sha256:
        parser.error("JAR SHA256 does not match")
    dist = (root / "frontend" / "dist").resolve()
    if args.serve and (not dist.is_relative_to(root / "frontend") or not (dist / "index.html").is_file()):
        parser.error("Build the pinned regional frontend with npm run build before serving")
    source = subprocess.check_output(["git","-C",str(root),"show",f"{REGION_SHA}:scripts/preview-regional-shelves.py"],text=True)
    print(f"Regional source: {head}\nJAR SHA256: {digest}\nLoopback lease: {args.lease_minutes} minutes", flush=True)
    sys.argv = [str(root / "scripts/preview-regional-shelves.py"),"--jar",str(jar),"--java",args.java]
    if args.serve:
        sys.argv.append("--serve")

    def stop(_signum, _frame):
        raise KeyboardInterrupt

    signal.signal(signal.SIGTERM, stop)
    signal.signal(signal.SIGALRM, stop)
    signal.alarm(args.lease_minutes*60)
    context = {"__file__":sys.argv[0],"__name__":"regional_preview","gateway":lambda web: gateway(web,dist)}
    try:
        exec(compile(build_preview(source),sys.argv[0],"exec"), context)
        context["main"]()
    except KeyboardInterrupt:
        print("Preview stopped; its resource cleanup ran.",flush=True)
    finally:
        signal.alarm(0)


if __name__ == "__main__":
    main()
