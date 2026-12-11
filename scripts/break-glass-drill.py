#!/usr/bin/env python3
"""Rehearse the break-glass path for a password-less tenant with the IdP down.

The scenario: a tenant has disabled local passwords after proving federated
sign-in works, then the identity provider becomes unavailable. Nobody can sign
in. The runbook says the operator re-enables local passwords directly in the
database. This script performs that drill end to end and prints the SQL it ran.

Prerequisites:
  * OpsPilot running against a disposable PostgreSQL database with OIDC enabled.
  * The local Keycloak fixture running from platform/keycloak/compose.yaml.
  * Python 3.10+ and Docker on the PATH.

The drill is destructive to the named tenant's SSO policy. Point it at a
throwaway database, never at the public demo.

Usage:
    python scripts/break-glass-drill.py --database breakglass
"""

from __future__ import annotations

import argparse
import importlib.util
import json
import pathlib
import subprocess
import sys
import time
import urllib.error
import urllib.parse
import urllib.request
from http.cookiejar import CookieJar

WALKTHROUGH = pathlib.Path(__file__).with_name("oidc-walkthrough.py")
spec = importlib.util.spec_from_file_location("oidc_walkthrough", WALKTHROUGH)
if spec is None or spec.loader is None:
    raise SystemExit(f"cannot load {WALKTHROUGH}")
walk = importlib.util.module_from_spec(spec)
spec.loader.exec_module(walk)


def password_status(base, tenant, email, password):
    """Return the HTTP status of a password login without failing on 401."""
    jar = CookieJar(walk.LoopbackCookiePolicy())
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
    body = json.dumps(
        {"tenantSlug": tenant, "email": email, "password": password}
    )
    response = walk.request_raw(
        opener,
        f"{base}/api/v1/auth/login",
        data=body,
        headers={"Content-Type": "application/json", "Origin": base},
        method="POST",
    )
    return response.status


def issuer_reachable(issuer):
    try:
        request = urllib.request.Request(
            f"{issuer}/.well-known/openid-configuration",
            headers={"User-Agent": "opspilot-break-glass-drill/1.0"},
        )
        with urllib.request.urlopen(request, timeout=5) as response:
            return response.status == 200
    except (OSError, TimeoutError):
        return False


def wait_for_issuer(issuer, reachable, seconds):
    deadline = time.monotonic() + seconds
    while time.monotonic() < deadline:
        if issuer_reachable(issuer) is reachable:
            return
        time.sleep(2)
    raise SystemExit(
        f"provider did not become {'reachable' if reachable else 'unreachable'} "
        f"within {seconds}s"
    )


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://localhost:8080")
    parser.add_argument("--tenant", default="acme")
    parser.add_argument("--email", default="admin@acme.test")
    parser.add_argument("--password", default="Passw0rd!")
    parser.add_argument("--issuer", default="http://127.0.0.1:8081/realms/opspilot")
    parser.add_argument("--idp-container", default="opspilot-keycloak-keycloak-1")
    parser.add_argument("--db-container", default="opspilot-local-db")
    parser.add_argument("--db-user", default="opspilot")
    parser.add_argument("--database", default="breakglass")
    args = parser.parse_args()

    if not issuer_reachable(args.issuer):
        raise SystemExit(f"provider is not running at {args.issuer}")

    jar = CookieJar(walk.LoopbackCookiePolicy())
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
    origin = {"Origin": args.base}

    print("1. baseline    password sign-in while the provider is up")
    session = json.load(walk.post_json(
        opener,
        f"{args.base}/api/v1/auth/login",
        {"tenantSlug": args.tenant, "email": args.email, "password": args.password},
        origin,
    ))
    token = session["accessToken"]
    bearer = {"Authorization": f"Bearer {token}"}

    print(f"2. policy      {args.tenant} uses LINK_ONLY; passwords still on")
    walk.put_json(
        opener,
        f"{args.base}/api/v1/tenant/sso-policy",
        {"mode": "LINK_ONLY", "defaultRole": "EMPLOYEE", "passwordLoginEnabled": True},
        {**origin, **bearer},
    )

    print("3. link        attaching the provider identity")
    walk.link_account(opener, args.base, token, args, origin)

    print("4. sso         proving one federated sign-in")
    login_url = f"{args.base}/api/v1/auth/oidc/start?tenant={args.tenant}"
    sso = walk.provider_login(opener, login_url, args.email, args.password, "sso")
    query = urllib.parse.parse_qs(urllib.parse.urlparse(sso.geturl()).query)
    sso.read()
    if "sso_code" not in query:
        raise SystemExit(f"expected an sso_code, got: {sso.geturl()}")
    exchanged = json.load(walk.post_json(
        opener, f"{args.base}/api/v1/auth/oidc/exchange", {"code": query["sso_code"][0]},
        origin,
    ))
    if not exchanged.get("accessToken"):
        raise SystemExit("federated exchange returned no access token")

    print("5. lockout     disabling local passwords now that SSO is proven")
    locked = walk.put_json(
        opener,
        f"{args.base}/api/v1/tenant/sso-policy",
        {"mode": "LINK_ONLY", "defaultRole": "EMPLOYEE", "passwordLoginEnabled": False},
        {**origin, **bearer},
    )
    if locked.status != 200:
        raise SystemExit(f"policy update failed: HTTP {locked.status}")
    assert password_status(args.base, args.tenant, args.email, args.password) == 401, \
        "password login must be refused after lockout"
    print("   verified    password login returns 401")

    print(f"6. outage      stopping the provider container {args.idp_container}")
    subprocess.run(["docker", "stop", args.idp_container], check=True,
                   stdout=subprocess.DEVNULL)
    wait_for_issuer(args.issuer, reachable=False, seconds=60)
    assert password_status(args.base, args.tenant, args.email, args.password) == 401
    print("   verified    provider is offline and password login is still refused")

    sql = (
        "UPDATE tenant SET password_login_enabled = TRUE "
        f"WHERE slug = '{args.tenant}';"
    )
    print("7. break-glass operator re-enables local passwords in the database")
    print(f"   sql         {sql}")
    result = subprocess.run(
        ["docker", "exec", args.db_container, "psql", "-U", args.db_user,
         "-d", args.database, "-c", sql],
        check=True, capture_output=True, text=True,
    )
    print("   result      " + " ".join(result.stdout.split()))

    print("8. recover     password sign-in works again without the provider")
    recovered = json.load(walk.post_json(
        opener,
        f"{args.base}/api/v1/auth/login",
        {"tenantSlug": args.tenant, "email": args.email, "password": args.password},
        origin,
    ))
    me = walk.json_get(opener, f"{args.base}/api/v1/auth/me", recovered["accessToken"])
    print(f"   session     {me['email']} in tenant {me['tenantSlug']} "
          f"(roles: {', '.join(sorted(me['roles']))})")

    print(f"9. restore     starting the provider container {args.idp_container}")
    subprocess.run(["docker", "start", args.idp_container], check=True,
                   stdout=subprocess.DEVNULL)
    wait_for_issuer(args.issuer, reachable=True, seconds=90)

    print("10. verify     SSO works again, then passwords are disabled again")
    sso = walk.provider_login(opener, login_url, args.email, args.password, "sso")
    query = urllib.parse.parse_qs(urllib.parse.urlparse(sso.geturl()).query)
    sso.read()
    if "sso_code" not in query:
        raise SystemExit(f"expected an sso_code after recovery, got: {sso.geturl()}")
    json.load(walk.post_json(
        opener, f"{args.base}/api/v1/auth/oidc/exchange", {"code": query["sso_code"][0]},
        origin,
    ))
    restored = walk.put_json(
        opener,
        f"{args.base}/api/v1/tenant/sso-policy",
        {"mode": "LINK_ONLY", "defaultRole": "EMPLOYEE", "passwordLoginEnabled": False},
        {**origin, **bearer},
    )
    if restored.status != 200:
        raise SystemExit(f"could not restore the locked-down policy: HTTP {restored.status}")
    assert password_status(args.base, args.tenant, args.email, args.password) == 401

    audit = walk.json_get(opener, f"{args.base}/api/v1/audit-events?limit=30", token)
    actions = [item["action"] for item in audit.get("items", [])]
    required = ["auth.oidc.link", "auth.oidc.login", "tenant.sso_policy"]
    missing = [action for action in required if action not in actions]
    if missing:
        raise SystemExit("missing audit events " + ", ".join(missing) + "; got " + str(actions))
    print(f"11. audit       {', '.join(required)} recorded")

    print("\nPASS: a provider outage was recovered by re-enabling local passwords, "
          "then the tenant returned to password-less SSO.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
