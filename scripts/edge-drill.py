#!/usr/bin/env python3
"""Exercises the local TLS edge proxy in platform/edge end to end.

The drill is deliberately dependency-free (Python standard library only) and
talks to the proxy exactly as a browser would: HTTPS on 8443, plain HTTP on
8088 for the redirect. It asserts both that oversized/burst traffic is stopped
at the edge with problem+json and that normal authenticated traffic still
works.

Usage:
    python scripts/edge-drill.py
    python scripts/edge-drill.py --host localhost --tls-port 8443 --http-port 8088

Exit code 0 means every check passed. Exit code 1 lists the failed checks.
This proves the local staging stack only; it makes no claim about a customer
deployment.
"""

from __future__ import annotations

import argparse
import json
import selectors
import socket
import ssl
import sys
import time
import urllib.parse
from concurrent.futures import ThreadPoolExecutor

DEFAULT_ORIGIN_SUFFIX = None  # set from the TLS host/port in main()

failures: list[str] = []
results: list[tuple[str, bool, str]] = []


def record(name: str, ok: bool, detail: str) -> None:
    results.append((name, ok, detail))
    print(f"{'PASS' if ok else 'FAIL'}  {name}: {detail}")
    if not ok:
        failures.append(f"{name}: {detail}")


def tls_context() -> ssl.SSLContext:
    # The edge certificate is self-signed on purpose: it is a local fixture.
    context = ssl._create_unverified_context()
    return context


def call(
    host: str,
    port: int,
    method: str,
    path: str,
    body: bytes | None = None,
    headers: dict[str, str] | None = None,
    tls: bool = True,
    timeout: float = 15.0,
) -> tuple[int, dict[str, str], bytes]:
    import http.client

    if tls:
        conn = http.client.HTTPSConnection(host, port, timeout=timeout, context=tls_context())
    else:
        conn = http.client.HTTPConnection(host, port, timeout=timeout)
    try:
        conn.request(method, path, body=body, headers=headers or {})
        response = conn.getresponse()
        data = response.read()
        header_map: dict[str, str] = {}
        for key, value in response.getheaders():
            key = key.lower()
            header_map[key] = f"{header_map[key]}\n{value}" if key in header_map else value
        return response.status, header_map, data
    finally:
        conn.close()


def header_values(headers: dict[str, str], name: str) -> list[str]:
    """Returns every value sent for a header (nginx and the API may both set one)."""
    return [value.strip() for value in headers.get(name, "").split("\n") if value.strip()]


def read_problem(data: bytes) -> dict:
    try:
        return json.loads(data.decode("utf-8"))
    except (ValueError, UnicodeDecodeError):
        return {}


def check_tls_and_headers(host: str, port: int, origin: str) -> None:
    status, headers, body = call(host, port, "GET", "/actuator/health", timeout=20)
    record("TLS health", status == 200 and b'"UP"' in body, f"status={status}")

    hsts = headers.get("strict-transport-security", "")
    record("HSTS header", "max-age=31536000" in hsts and "includeSubDomains" in hsts, hsts or "missing")

    server = headers.get("server", "")
    record("No server version", server.lower() == "nginx", f"server={server!r}")

    record(
        "Content-type nosniff",
        "nosniff" in header_values(headers, "x-content-type-options"),
        header_values(headers, "x-content-type-options"),
    )

    record(
        "Frame options",
        "DENY" in header_values(headers, "x-frame-options"),
        header_values(headers, "x-frame-options"),
    )

    for version, label in ((ssl.TLSVersion.TLSv1_2, "TLS 1.2"), (ssl.TLSVersion.TLSv1_3, "TLS 1.3")):
        context = tls_context()
        context.minimum_version = version
        context.maximum_version = version
        try:
            with socket.create_connection((host, port), timeout=10) as raw:
                with context.wrap_socket(raw, server_hostname=host):
                    record(label, True, "handshake completed")
        except (ssl.SSLError, OSError) as error:
            record(label, False, f"handshake failed: {error}")


def check_spa(host: str, port: int) -> None:
    status, headers, body = call(host, port, "GET", "/", timeout=20)
    record(
        "SPA index through edge",
        status == 200 and b"OpsPilot" in body,
        f"status={status} content-type={headers.get('content-type', '')}",
    )


def check_redirect(host: str, port: int, path: str) -> None:
    status, headers, _ = call(host, port, "GET", path, tls=False, timeout=10)
    location = headers.get("location", "")
    ok = status in (301, 302, 307, 308) and location.startswith("https://") and location.endswith(path)
    record("HTTP to HTTPS redirect", ok, f"status={status} location={location!r}")


def check_normal_flow(host: str, port: int, args: argparse.Namespace, origin: str) -> None:
    payload = json.dumps(
        {"tenantSlug": args.tenant, "email": args.email, "password": args.password}
    ).encode()
    status, headers, body = call(
        host,
        port,
        "POST",
        "/api/v1/auth/login",
        payload,
        {"Content-Type": "application/json", "Origin": origin},
    )
    if status == 429:
        # A previous drill can exhaust the application's one-minute login window.
        print("NOTE  login is rate limited; waiting 61 s for the window to reset")
        time.sleep(61)
        status, headers, body = call(
            host,
            port,
            "POST",
            "/api/v1/auth/login",
            payload,
            {"Content-Type": "application/json", "Origin": origin},
        )
    problem = read_problem(body)
    token = problem.get("accessToken")
    record("Login through edge with allowed Origin", status == 200 and bool(token), f"status={status}")

    cookies = headers.get("set-cookie", "").split("\n")
    refresh = next((cookie for cookie in cookies if cookie.startswith("opspilot_rt=")), "")
    record(
        "Refresh cookie is HttpOnly and SameSite=Strict",
        "httponly" in refresh.lower() and "samesite=strict" in refresh.lower(),
        refresh.split(";", 1)[0] if refresh else "missing",
    )
    if not token:
        return

    created_status, _, created_body = call(
        host,
        port,
        "POST",
        "/api/v1/incidents",
        json.dumps(
            {
                "kind": "INCIDENT",
                "summary": f"Edge drill {int(time.time())}",
                "description": "Created through the TLS edge proxy by scripts/edge-drill.py.",
                "impact": "LOW",
                "urgency": "LOW",
            }
        ).encode(),
        {
            "Content-Type": "application/json",
            "Origin": origin,
            "Authorization": f"Bearer {token}",
        },
    )
    record("Create incident through edge", created_status == 200, f"status={created_status}")

    list_status, _, list_body = call(
        host,
        port,
        "GET",
        "/api/v1/tickets?limit=1",
        headers={"Origin": origin, "Authorization": f"Bearer {token}"},
    )
    listed = read_problem(list_body)
    record(
        "List tickets through edge",
        list_status == 200 and isinstance(listed.get("items"), list),
        f"status={list_status}",
    )


def check_body_limit(host: str, port: int, origin: str) -> None:
    """Sends only headers plus Expect: 100-continue so the 413 can be read."""
    context = tls_context()
    path = "/api/v1/tickets"
    size = 3 * 1024 * 1024
    request = (
        f"POST {path} HTTP/1.1\r\n"
        f"Host: {host}\r\n"
        "Content-Type: application/json\r\n"
        f"Origin: {origin}\r\n"
        f"Content-Length: {size}\r\n"
        "Expect: 100-continue\r\n"
        "Connection: close\r\n\r\n"
    ).encode()
    with socket.create_connection((host, port), timeout=10) as raw:
        with context.wrap_socket(raw, server_hostname=host) as conn:
            conn.sendall(request)
            data = b""
            deadline = time.time() + 5
            while time.time() < deadline:
                chunk = conn.recv(4096)
                if not chunk:
                    break
                data += chunk
                if b"\r\n\r\n" in data and b"}" in data:
                    break
    text = data.decode("latin-1", "replace")
    status_line = text.split("\r\n", 1)[0]
    status = int(status_line.split(" ")[1]) if status_line.startswith("HTTP/") else 0
    problem = read_problem(data.split(b"\r\n\r\n", 1)[-1])
    ok = status == 413 and problem.get("code") == "payload_too_large"
    record(
        "3 MB body rejected",
        ok,
        f"status={status} code={problem.get('code')} detail={problem.get('detail')!r}",
    )


def check_header_limit(host: str, port: int, origin: str) -> None:
    status, _, body = call(
        host,
        port,
        "GET",
        "/api/v1/tickets",
        headers={"Origin": origin, "X-Oversized": "a" * 12000},
    )
    problem = read_problem(body)
    ok = status in (400, 431) and problem.get("code") == "edge_bad_request"
    record(
        "12 KB header rejected",
        ok,
        f"status={status} code={problem.get('code')}",
    )


def burst(host: str, port: int, path: str, count: int, headers: dict[str, str], body: bytes | None) -> list[tuple[int, str]]:
    def one(_: int) -> tuple[int, str]:
        try:
            status, _, data = call(host, port, "POST" if body else "GET", path, body, headers, timeout=20)
            return status, data.decode("utf-8", "replace")
        except OSError as error:
            return 0, str(error)

    with ThreadPoolExecutor(max_workers=count) as pool:
        return list(pool.map(one, range(count)))


def check_auth_burst(host: str, port: int, origin: str) -> None:
    body = json.dumps(
        {"tenantSlug": "acme", "email": "rate-limit-probe@acme.test", "password": "wrong-password"}
    ).encode()
    outcomes = burst(
        host,
        port,
        "/api/v1/auth/login",
        60,
        {"Content-Type": "application/json", "Origin": origin},
        body,
    )
    statuses = [status for status, _ in outcomes]
    edge_429 = sum(
        1
        for status, text in outcomes
        if status == 429 and "The edge rate limit was exceeded" in text
    )
    app_429 = sum(1 for status, text in outcomes if status == 429 and "edge rate limit" not in text)
    record(
        "Auth burst limited",
        edge_429 > 0,
        f"requests=60 edge_429={edge_429} app_429={app_429} other={len(statuses) - edge_429 - app_429}",
    )

    detail = next((text for status, text in outcomes if "The edge rate limit was exceeded" in text), "")
    interleaved = detail.split("\r\n\r\n", 1)[-1]
    problem = read_problem(interleaved.encode())
    record(
        "Edge 429 is problem+json",
        problem.get("status") == 429 and problem.get("code") == "rate_limited",
        json.dumps(problem)[:160],
    )


def check_api_burst(host: str, port: int, origin: str) -> None:
    outcomes = burst(host, port, "/actuator/health", 180, {"Origin": origin}, None)
    edge_429 = sum(
        1
        for status, text in outcomes
        if status == 429 and "The edge rate limit was exceeded" in text
    )
    ok_count = sum(1 for status, _ in outcomes if status == 200)
    record(
        "General API burst limited",
        edge_429 > 0 and ok_count > 0,
        f"requests=180 edge_429={edge_429} ok={ok_count}",
    )


def check_connection_limit(host: str, port: int, origin: str) -> None:
    """Holds 70 requests open with an incomplete body to exceed limit_conn 50."""
    context = tls_context()
    path = "/api/v1/tickets"
    request = (
        f"POST {path} HTTP/1.1\r\n"
        f"Host: {host}\r\n"
        "Content-Type: application/json\r\n"
        f"Origin: {origin}\r\n"
        "Content-Length: 100\r\n"
        "Connection: close\r\n\r\n"
    ).encode() + b'{"partial":'
    sockets: list[socket.socket] = []
    inline_503 = 0
    for _ in range(70):
        try:
            raw = socket.create_connection((host, port), timeout=5)
            wrapped = context.wrap_socket(raw, server_hostname=host)
            wrapped.setblocking(True)
            wrapped.sendall(request)
            sockets.append(wrapped)
        except OSError:
            break

    selector = selectors.DefaultSelector()
    for sock in sockets:
        selector.register(sock, selectors.EVENT_READ)

    responses: list[bytes] = []
    deadline = time.time() + 6
    while selector.get_map() and time.time() < deadline:
        for key, _ in selector.select(timeout=0.5):
            sock = key.fileobj
            try:
                data = sock.recv(4096)
            except OSError:
                data = b""
            if data:
                responses.append(data)
            else:
                selector.unregister(sock)

    for sock in sockets:
        try:
            sock.close()
        except OSError:
            pass

    for data in responses:
        text = data.decode("latin-1", "replace")
        if text.startswith("HTTP/") and " 503 " in text.split("\r\n", 1)[0]:
            if "connection_limited" in text:
                inline_503 += 1

    record(
        "Concurrent connection limit",
        inline_503 > 0,
        f"held=70 rejected_503={inline_503}",
    )


def parse(args: argparse.Namespace) -> None:
    parsed = urllib.parse.urlparse(args.base)
    host = parsed.hostname or "localhost"
    port = parsed.port or 8443
    plain = urllib.parse.urlparse(args.plain)
    plain_host = plain.hostname or host
    plain_port = plain.port or 8088
    origin = args.origin or f"https://{host}:{port}"

    print(f"Edge drill against https://{host}:{port} (origin {origin})")
    print(f"Plain listener http://{plain_host}:{plain_port}")
    print()

    check_redirect(plain_host, plain_port, "/actuator/health")
    check_tls_and_headers(host, port, origin)
    check_spa(host, port)
    check_body_limit(host, port, origin)
    check_header_limit(host, port, origin)
    check_normal_flow(host, port, args, origin)
    check_auth_burst(host, port, origin)
    # Allow the auth window to drain so it cannot mask the general limit.
    time.sleep(2)
    check_api_burst(host, port, origin)
    # Let the general request zone refill before measuring connection limits.
    time.sleep(5)
    check_connection_limit(host, port, origin)


def main() -> int:
    parser = argparse.ArgumentParser(description=__doc__)
    parser.add_argument("--base", default="https://localhost:8443")
    parser.add_argument("--plain", default="http://localhost:8088")
    parser.add_argument("--origin", default=None)
    parser.add_argument("--tenant", default="acme")
    parser.add_argument("--email", default="admin@acme.test")
    parser.add_argument("--password", default="Passw0rd!")
    args = parser.parse_args()

    try:
        parse(args)
    except Exception as error:  # noqa: BLE001 - a drill should report, not crash
        record("drill completed", False, f"unexpected error: {error!r}")

    print()
    passed = sum(1 for _, ok, _ in results if ok)
    print(f"Summary: {passed}/{len(results)} checks passed")
    if failures:
        print("Failed checks:")
        for failure in failures:
            print(f"  - {failure}")
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
