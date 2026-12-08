"""Serve the pinned shopping candidate and a disposable, synthetic database on loopback."""
import argparse
import contextlib
import hashlib
import http.client
from http.server import BaseHTTPRequestHandler, ThreadingHTTPServer
import json
import mimetypes
import os
from pathlib import Path
import re
import runpy
import secrets
import signal
import stat
import subprocess
import tempfile
import time
from urllib.parse import urlsplit

from prepare import checked_host

CANDIDATE = "0abfeda89e7a8a783c3232bc13846984329b65ae"
ACCOUNTS = ("qa-buyer-a", "qa-buyer-b")
PRODUCT = "preview-costco-jp"
PAGES = {"/", "/products", "/account", "/account/addresses", "/login", "/cart"}
PUBLIC_API = {
    "/api/auth/capabilities", "/api/storefront/trips",
    "/api/storefront/product-browse", "/api/storefront/product-browse/overview",
    "/api/storefront/product-browse/shelf", "/api/storefront/product-browse/" + PRODUCT,
    "/api/storefront/product-sales", "/api/storefront/category-icons",
    "/api/storefront/recommendation-nodes",
}
ADDRESS = r"/api/auth/profile/addresses/[0-9a-f-]{36}"
CART_LINE = r"/api/cart/[0-9]+/lines/[0-9]+"
PRIVATE_API = {
    "GET": {"/api/auth/me", "/api/auth/profile", "/api/auth/profile/addresses", "/api/cart"},
    "POST": {"/api/auth/login", "/api/auth/refresh", "/api/auth/logout",
             "/api/cart/lines", "/api/auth/profile/addresses"},
}
HEADERS = ("Authorization", "Cookie", "Content-Type", "User-Agent", "X-BOBBUY-CSRF-TOKEN",
           "X-Bobuy-Region", "X-Bobuy-Region-Observed-At", "Accept-Language")


def admission(method, target):
    if re.search(r"[%\\\x00-\x20]", target.partition("?")[0]) or target.startswith("//"):
        return None
    url = urlsplit(target)
    if url.scheme or url.netloc or url.fragment:
        return None
    path = url.path
    if method in ("GET", "HEAD") and (path in PAGES or re.fullmatch(r"/assets/[A-Za-z0-9_.-]+", path)):
        return "static"
    if method == "GET" and path in PUBLIC_API:
        return "public"
    if path in PRIVATE_API.get(method, ()) or (
        method in ("PATCH", "DELETE") and re.fullmatch(f"(?:{ADDRESS}|{CART_LINE})", path)
    ) or (method == "PUT" and re.fullmatch(ADDRESS + "/primary", path)):
        return "private"
    return None


def read_credentials(path):
    fd = os.open(path, os.O_RDONLY | os.O_NOFOLLOW)
    with os.fdopen(fd, "rb") as source:
        info = os.fstat(source.fileno())
        if not stat.S_ISREG(info.st_mode) or info.st_uid != os.getuid() or info.st_mode & 0o077:
            raise ValueError("Credential file must be a private regular file owned by the operator")
        config = json.loads(source.read(4096))
    if set(config) != set(ACCOUNTS) or any(
        not isinstance(value, str) or not re.fullmatch(r"[A-Za-z0-9_-]{24,64}", value)
        for value in config.values()
    ) or len(set(config.values())) != len(ACCOUNTS):
        raise ValueError("Supply distinct random 24 to 64 character credentials for the two fixture accounts")
    return config


def gateway(host, backend, dist):
    class Handler(BaseHTTPRequestHandler):
        def setup(self):
            self.request.settimeout(8)
            super().setup()

        def log_message(self, *args):
            pass

        def reply(self, code, payload=b"", headers=()):
            self.send_response_only(code)
            self.send_header("Cache-Control", "no-store")
            self.send_header("X-Content-Type-Options", "nosniff")
            self.send_header("Content-Length", str(len(payload)))
            for key, value in headers:
                self.send_header(key, value)
            self.end_headers()
            if self.command != "HEAD":
                self.wfile.write(payload)

        def handle_request(self):
            if self.headers.get("Host") != host:
                return self.reply(421)
            origin = self.headers.get("Origin")
            if origin is not None and origin != "https://" + host:
                return self.reply(403)
            kind = admission(self.command, self.path)
            if not kind:
                return self.reply(403)
            if kind == "static":
                path = urlsplit(self.path).path
                file = dist / ("index.html" if path in PAGES else path.lstrip("/"))
                if not file.resolve().is_relative_to(dist) or not file.is_file():
                    return self.reply(404)
                return self.reply(200, file.read_bytes(), (
                    ("Content-Type", mimetypes.guess_type(file)[0] or "application/octet-stream"),
                    ("Content-Security-Policy", "default-src 'self'; img-src 'self' data: blob:; "
                     "style-src 'self' 'unsafe-inline'; connect-src 'self'; object-src 'none'; frame-ancestors 'none'"),
                ))
            length = self.headers.get("Content-Length", "0")
            if self.headers.get("Transfer-Encoding") or not length.isdecimal() or int(length) > 16384:
                return self.reply(413)
            body = self.rfile.read(int(length))
            path = urlsplit(self.path).path
            if path == "/api/auth/login":
                try:
                    data = json.loads(body)
                    if not isinstance(data, dict) or data.get("username") not in ACCOUNTS:
                        return self.reply(403)
                except (ValueError, UnicodeError):
                    return self.reply(400)
            headers = {name: self.headers[name] for name in HEADERS if name in self.headers}
            if kind == "public":
                headers.pop("Authorization", None)
                headers.pop("Cookie", None)
            connection = http.client.HTTPConnection("127.0.0.1", backend, timeout=5)
            try:
                connection.request(self.command, self.path, body=body, headers=headers)
                response = connection.getresponse()
                if 300 <= response.status < 400:
                    return self.reply(502)
                payload = response.read(4 * 1024 * 1024 + 1)
                if len(payload) > 4 * 1024 * 1024:
                    return self.reply(502)
                allowed = {"content-type"} if kind == "public" else {"content-type", "set-cookie"}
                self.reply(response.status, payload,
                           ((name, value) for name, value in response.getheaders() if name.lower() in allowed))
            except (OSError, http.client.HTTPException):
                self.close_connection = True
            finally:
                connection.close()

        do_GET = do_HEAD = do_POST = do_PATCH = do_DELETE = do_PUT = handle_request

    server = ThreadingHTTPServer(("127.0.0.1", 0), Handler)
    server.timeout = 0.5
    return server


def container_name(value):
    if not re.fullmatch(r"[A-Za-z0-9][A-Za-z0-9_.-]{0,127}", value):
        raise argparse.ArgumentTypeError("Use the existing node's Docker container name or ID")
    return value


def check_shared_namespace(node):
    mode = subprocess.check_output(
        ["docker", "inspect", "--type", "container", "--format", "{{.HostConfig.NetworkMode}}", node],
        text=True,
    ).strip()
    if not mode or mode in {"host", "none"} or mode.startswith("container:"):
        raise ValueError("The approved node must own an isolated Docker bridge namespace")
    node_namespace = subprocess.check_output(
        ["docker", "exec", node, "readlink", "/proc/self/ns/net"], text=True,
    ).strip()
    if node_namespace != os.readlink("/proc/self/ns/net"):
        raise ValueError("Start the runner runtime in the same approved node namespace")


def start_database(cleanup, env, password, node, local_port, backend):
    name = "bobuy-shopping-pg-" + secrets.token_hex(12)
    if node:
        check_shared_namespace(node)
        port = local_port()
        while port == backend:
            port = local_port()
        networking = ["--network", "container:" + node, "-e", f"PGPORT={port}"]
        server = ["-c", "listen_addresses=127.0.0.1", "-p", str(port)]
    else:
        networking = ["-p", "127.0.0.1::5432"]
        server = []
    cleanup.callback(subprocess.run, ["docker", "stop", name],
                     stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=False)
    db = subprocess.check_output([
        "docker", "run", "--rm", "-d", "--name", name, "--tmpfs", "/var/lib/postgresql/data",
        "-e", "POSTGRES_PASSWORD", "-e", "POSTGRES_DB=bobuy_shopping_qa",
        *networking, "postgres:16-alpine", *server,
    ], text=True, env={**env, "POSTGRES_PASSWORD": password}).strip()
    if node:
        return db, port, port
    port = int(subprocess.check_output(["docker", "port", db, "5432/tcp"], text=True).strip().split(":")[-1])
    return db, port, 5432


def main():
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--repo", required=True, type=Path)
    parser.add_argument("--jar-sha256", required=True)
    parser.add_argument("--host", required=True)
    parser.add_argument("--credentials", required=True, type=Path)
    parser.add_argument("--lease", type=int, default=1800, choices=range(60, 7201), metavar="SECONDS")
    parser.add_argument("--docker-network-container", type=container_name, metavar="NODE",
                        help="Use the approved node namespace shared by this runtime")
    options = parser.parse_args()
    root = options.repo.resolve(strict=True)
    host = checked_host(options.host)
    credentials_path = options.credentials.resolve(strict=True)
    if credentials_path.is_relative_to(root) or credentials_path.is_relative_to(Path(__file__).resolve().parents[2]):
        raise ValueError("Keep the credential file outside both repositories")
    credentials = read_credentials(options.credentials)
    git = ["git", "-C", str(root)]
    if subprocess.check_output(git + ["rev-parse", "HEAD"], text=True).strip() != CANDIDATE or subprocess.check_output(
        git + ["status", "--porcelain", "--untracked-files=no"]
    ):
        raise ValueError("An exact clean shopping integration checkout is required")
    jar = (root / "backend/target/bobbuy-backend-0.1.0.jar").resolve(strict=True)
    dist = (root / "frontend/dist").resolve(strict=True)
    with jar.open("rb") as data:
        digest = hashlib.file_digest(data, "sha256").hexdigest()
    if not jar.is_relative_to(root / "backend/target") or digest != options.jar_sha256 or (
        not dist.is_relative_to(root / "frontend") or not (dist / "index.html").is_file()
    ):
        raise ValueError("Verify the pinned JAR and build the pinned storefront into frontend/dist")
    support = runpy.run_path(str(root / "scripts/preview-regional-shelves.py"))
    stop, wait_for, request = (support[key] for key in ("stop", "wait_for", "request"))
    backend = support["local_port"]()
    password = secrets.token_urlsafe(32)
    env = {k: os.environ[k] for k in ("PATH", "LANG", "LC_ALL") if k in os.environ}

    def halt(_signum, _frame):
        raise KeyboardInterrupt

    signal.signal(signal.SIGTERM, halt)
    with tempfile.TemporaryDirectory(prefix="bobuy-shopping-qa-") as scratch, contextlib.ExitStack() as cleanup:
        db, port, pg_port = start_database(
            cleanup, env, password, options.docker_network_container, support["local_port"], backend,
        )
        wait_for(lambda: subprocess.run(
            ["docker", "exec", db, "pg_isready", "-h", "127.0.0.1", "-p", str(pg_port), "-U", "postgres"],
            stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL).returncode == 0, "QA PostgreSQL")
        java = os.environ.get("BOBUY_QA_JAVA", "java")
        child_env = {
            **env, "SERVER_ADDRESS": "127.0.0.1", "SERVER_PORT": str(backend),
            "SPRING_DATASOURCE_URL": f"jdbc:postgresql://127.0.0.1:{port}/bobuy_shopping_qa",
            "SPRING_DATASOURCE_USERNAME": "postgres", "SPRING_DATASOURCE_PASSWORD": password,
            "BOBBUY_SECURITY_JWT_SECRET": secrets.token_hex(40), "BOBBUY_SEED_ENABLED": "false",
            "BOBBUY_REGIONAL_SHELVES_ENABLED": "true", "SPRING_JPA_HIBERNATE_DDL_AUTO": "none",
            "SPRING_RABBITMQ_HOST": "127.0.0.1", "SPRING_RABBITMQ_PORT": "1",
            "SPRING_DATA_REDIS_HOST": "127.0.0.1", "SPRING_DATA_REDIS_PORT": "1",
            "SPRING_CLOUD_DISCOVERY_ENABLED": "false", "SPRING_CLOUD_NACOS_DISCOVERY_ENABLED": "false",
            "SPRING_CLOUD_NACOS_CONFIG_ENABLED": "false", "SPRING_RABBITMQ_LISTENER_SIMPLE_AUTO_STARTUP": "false",
        }
        with open(Path(scratch) / "backend.log", "w") as output:
            process = subprocess.Popen([java, f"-Duser.home={scratch}", "-jar", str(jar)],
                                       env=child_env, cwd=scratch, stdout=output, stderr=subprocess.STDOUT)
        cleanup.callback(stop, process)
        wait_for(lambda: request(backend, "/api/auth/capabilities")[0] == 200, "Shopping QA backend")
        sql = support["FIXTURE"].replace("'PREVIEW-JP'", "'589778'")
        sql += "\nCREATE EXTENSION pgcrypto;\n"
        sql += f"UPDATE bb_product SET base_price=980, order_method='PRE_ORDER' WHERE id='{PRODUCT}';\n"
        for id, (account, secret) in enumerate(credentials.items(), 201):
            sql += ("INSERT INTO bb_user(id,name,username,email,password_hash,roles) VALUES "
                    f"({id},'Synthetic QA buyer','{account}','{account}@fixture.invalid',"
                    f"crypt('{secret}',gen_salt('bf',10)),'[\"CUSTOMER\"]'::jsonb);\n")
        subprocess.run(["docker", "exec", "-i", db, "psql", "-p", str(pg_port), "-U", "postgres", "-d", "bobuy_shopping_qa",
                        "-v", "ON_ERROR_STOP=1", "-q"], input=sql, text=True,
                       stdout=subprocess.DEVNULL, stderr=subprocess.DEVNULL, check=True)
        with gateway(host, backend, dist) as server:
            print(f"candidate={CANDIDATE} jar_sha256={digest} container={db}", flush=True)
            print(f"shopping_gateway=http://127.0.0.1:{server.server_port} lease={options.lease}s", flush=True)
            deadline = time.monotonic() + options.lease
            while time.monotonic() < deadline:
                server.handle_request()


if __name__ == "__main__":
    try:
        main()
    except KeyboardInterrupt:
        pass
    except Exception:
        raise SystemExit("Shopping preview stopped. Check the pinned sources, protected configuration and local dependencies.") from None
