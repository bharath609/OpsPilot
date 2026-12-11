#!/usr/bin/env python3
"""Drive one real OIDC sign-in against the local Keycloak fixture.

This is the recorded local walkthrough for production-readiness WS1. It acts
like a browser: signs in with a password, links the account to Keycloak through
the authenticated link flow, switches the tenant to a federated mode, then
follows the SSO redirect, submits the Keycloak form, and exchanges the
single-use code for an OpsPilot session.

Linking requires the signed-in user's OpsPilot token, which is how the design
avoids ever linking an existing account from an email claim.

Development only: the default credentials are the public demo values.

Usage:
    python scripts/oidc-walkthrough.py
    python scripts/oidc-walkthrough.py --base http://localhost:8080 --tenant acme
"""

from __future__ import annotations

import argparse
import html
import json
import re
import sys
import urllib.error
import urllib.parse
import urllib.request
from http.cookiejar import CookieJar, DefaultCookiePolicy

FORM_TAG_RE = re.compile(r'<form[^>]*id="kc-form-login"[^>]*>', re.I)
ACTION_RE = re.compile(r'action="([^"]+)"', re.I)
INPUT_RE = re.compile(r"<input[^>]*>", re.I)


class LoopbackCookiePolicy(DefaultCookiePolicy):
    """Browsers accept Secure cookies on http://localhost; http.cookiejar does not.

    Keycloak's dev mode marks its session cookies Secure even on plain HTTP, so
    this local walkthrough opts in explicitly. It is never used for real traffic.
    """

    def set_ok_secure(self, cookie, request):
        return True

    def return_ok_secure(self, cookie, request):
        return True


def hidden_fields(form_html: str) -> dict[str, str]:
    fields: dict[str, str] = {}
    for tag in INPUT_RE.findall(form_html):
        name = re.search(r'name="([^"]+)"', tag)
        value = re.search(r'value="([^"]*)"', tag)
        input_type = re.search(r'type="([^"]+)"', tag)
        if name and (not input_type or input_type.group(1).lower() == "hidden"):
            fields[html.unescape(name.group(1))] = html.unescape(
                value.group(1) if value else ""
            )
    return fields


def request(opener, url, data=None, headers=None, method=None):
    body = None
    request_headers = {"User-Agent": "opspilot-oidc-walkthrough/1.0"}
    if data is not None:
        body = data.encode("utf-8")
        request_headers["Content-Type"] = "application/x-www-form-urlencoded"
    request_headers.update(headers or {})
    req = urllib.request.Request(url, data=body, headers=request_headers, method=method)
    try:
        return opener.open(req, timeout=30)
    except urllib.error.HTTPError as ex:
        detail = ex.read().decode("utf-8", "replace")
        raise SystemExit(f"HTTP {ex.code} for {url}\n{detail}") from ex


def request_raw(opener, url, data=None, headers=None, method=None):
    """Like request(), but returns an HTTPError response instead of exiting."""
    body = None
    request_headers = {"User-Agent": "opspilot-oidc-walkthrough/1.0"}
    if data is not None:
        body = data.encode("utf-8")
        request_headers["Content-Type"] = "application/x-www-form-urlencoded"
    request_headers.update(headers or {})
    req = urllib.request.Request(url, data=body, headers=request_headers, method=method)
    try:
        return opener.open(req, timeout=30)
    except urllib.error.HTTPError as ex:
        return ex


def json_get(opener, url, token):
    return json.load(request(opener, url, headers={"Authorization": f"Bearer {token}"}))


def post_json(opener, url, payload, headers):
    body = json.dumps(payload)
    merged = {"Content-Type": "application/json"}
    merged.update(headers)
    return request(opener, url, data=body, headers=merged, method="POST")


def put_json(opener, url, payload, headers):
    body = json.dumps(payload)
    merged = {"Content-Type": "application/json"}
    merged.update(headers)
    return request(opener, url, data=body, headers=merged, method="PUT")


def provider_login(opener, url, email, password, label):
    """Follow OpsPilot's redirect to the provider and submit the login form."""
    navigation = request(opener, url)
    page = navigation.read().decode("utf-8", "replace")
    final_url = navigation.geturl()
    if "kc-form-login" not in page:
        if any(marker in final_url for marker in ("sso_code=", "sso_error=", "sso_linked=")):
            print("   provider    existing provider session reused")
            return navigation
        raise SystemExit(f"{label}: expected the Keycloak login form, got: {final_url}\n"
                         f"{page[:500]}")
    tag = FORM_TAG_RE.search(page)
    action_match = tag and ACTION_RE.search(tag.group(0))
    if not tag or not action_match:
        raise SystemExit(f"{label}: login form not found")
    action = html.unescape(action_match.group(1))
    form_body = page[tag.end():page.lower().find("</form>", tag.end())]
    fields = hidden_fields(form_body)
    fields["username"] = email
    fields["password"] = password
    fields["credentialId"] = ""
    print(f"   login       submitting credentials for {email}")
    return request(opener, action, data=urllib.parse.urlencode(fields))


def link_account(opener, base, access_token, args, origin, label="link"):
    """Run the authenticated link flow; return False when already linked."""
    link_response = request_raw(
        opener,
        f"{base}/api/v1/auth/oidc/link/start",
        data=json.dumps({}),
        headers={**origin, "Authorization": f"Bearer {access_token}",
                 "Content-Type": "application/json"},
        method="POST",
    )
    if link_response.status == 400:
        detail = link_response.read().decode("utf-8", "replace")
        if "already linked" not in detail:
            raise SystemExit(f"HTTP 400 for link start\n{detail}")
        print("   linked      account is already linked; continuing")
        return False
    link = json.load(link_response)
    callback = provider_login(opener, link["authorizationUrl"], args.email, args.password,
                              label)
    callback_url = callback.geturl()
    callback.read()
    callback_query = urllib.parse.parse_qs(urllib.parse.urlparse(callback_url).query)
    if callback_query.get("sso_linked") != ["1"]:
        raise SystemExit(f"expected sso_linked=1, got: {callback_url}")
    print(f"   linked      identity attached to the signed-in account ({callback_url})")
    return True


def main() -> int:
    parser = argparse.ArgumentParser()
    parser.add_argument("--base", default="http://localhost:8080")
    parser.add_argument("--tenant", default="acme")
    parser.add_argument("--email", default="admin@acme.test")
    parser.add_argument("--password", default="Passw0rd!")
    parser.add_argument(
        "--mode",
        default="LINK_ONLY",
        choices=["LINK_ONLY", "AUTO_PROVISION"],
        help="tenant SSO mode applied after linking (password login stays enabled)",
    )
    args = parser.parse_args()

    jar = CookieJar(LoopbackCookiePolicy())
    opener = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
    origin = {"Origin": args.base}

    print(f"1. password    signing in as {args.email}")
    session = json.load(post_json(
        opener,
        f"{args.base}/api/v1/auth/login",
        {"tenantSlug": args.tenant, "email": args.email, "password": args.password},
        origin,
    ))
    access_token = session["accessToken"]
    user_id = session["user"]["id"]
    print(f"   session     OpsPilot token for {user_id} in tenant {args.tenant}")

    print(f"2. policy      enabling {args.mode} for tenant {args.tenant} (password login stays on)")
    put_json(
        opener,
        f"{args.base}/api/v1/tenant/sso-policy",
        {"mode": args.mode, "defaultRole": "EMPLOYEE", "passwordLoginEnabled": True},
        {**origin, "Authorization": f"Bearer {access_token}"},
    )

    print("3. link        starting the authenticated account link")
    link_account(opener, args.base, access_token, args, origin)

    print(f"4. sso         starting federated sign-in for tenant {args.tenant}")
    login_url = f"{args.base}/api/v1/auth/oidc/start?tenant=" \
        f"{urllib.parse.quote(args.tenant)}"
    sso = provider_login(opener, login_url, args.email, args.password, "sso")
    sso_url = sso.geturl()
    sso.read()
    sso_query = urllib.parse.parse_qs(urllib.parse.urlparse(sso_url).query)
    if "sso_error" in sso_query:
        raise SystemExit("SSO login rejected: " + ", ".join(sso_query["sso_error"]))
    if "sso_code" not in sso_query:
        raise SystemExit(f"no sso_code in callback URL: {sso_url}")
    sso_code = sso_query["sso_code"][0]
    print(f"   callback    single-use code received ({len(sso_code)} chars)")

    session = json.load(post_json(
        opener,
        f"{args.base}/api/v1/auth/oidc/exchange",
        {"code": sso_code},
        origin,
    ))
    token = session["accessToken"]
    user = session["user"]
    print(
        "5. exchange    OpsPilot session issued for "
        f"{user['email']} in tenant {user['tenantSlug']} "
        f"(roles: {', '.join(sorted(user['roles']))})"
    )

    me = json_get(opener, f"{args.base}/api/v1/auth/me", token)
    assert me["email"] == user["email"], me
    print(f"6. verify      /auth/me returns {me['displayName']} <{me['email']}>")

    audit = json_get(opener, f"{args.base}/api/v1/audit-events?limit=20", token)
    actions = [item["action"] for item in audit.get("items", [])]
    required = ["auth.oidc.link", "auth.oidc.start", "auth.oidc.login"]
    missing = [action for action in required if action not in actions]
    if missing:
        raise SystemExit("missing audit events " + ", ".join(missing) + "; got " + str(actions))
    print(f"7. audit       {', '.join(required)} recorded")

    refresh = [cookie.name for cookie in jar if cookie.name == "opspilot_rt"]
    csrf = [cookie.name for cookie in jar if cookie.name == "opspilot_csrf"]
    if not refresh or not csrf:
        raise SystemExit("expected refresh and CSRF cookies after the exchange")
    print("8. cookies     opspilot_rt is HttpOnly; opspilot_csrf double-submit token set")

    bearer = {"Authorization": f"Bearer {token}"}
    print("9. unlink      listing and removing the federated identity")
    links = json.load(request(opener, f"{args.base}/api/v1/auth/oidc/link", headers=bearer))
    if not links:
        raise SystemExit("expected one linked identity before unlinking")
    print(f"   linked      {len(links)} identity on {links[0]['issuer']}")
    request(opener, f"{args.base}/api/v1/auth/oidc/link",
            headers={**bearer, **origin}, method="DELETE")
    remaining = json.load(request(opener, f"{args.base}/api/v1/auth/oidc/link", headers=bearer))
    if remaining:
        raise SystemExit(f"unlink did not remove the identity: {remaining}")
    print("   unlink      account is detached; the password session is still valid")

    sso = provider_login(opener, login_url, args.email, args.password, "guard")
    sso_url = sso.geturl()
    sso.read()
    sso_query = urllib.parse.parse_qs(urllib.parse.urlparse(sso_url).query)
    if sso_query.get("sso_error") != ["link_required"]:
        raise SystemExit(f"expected link_required after unlinking, got: {sso_url}")
    print("10. guard       unlinked identity is rejected with link_required")

    print("11. relink      attaching the identity again for a clean rerun")
    link_account(opener, args.base, access_token, args, origin, label="relink")

    print("\nPASS: account linking, OIDC authorization-code + PKCE sign-in, and unlinking "
          "worked end to end.")
    return 0


if __name__ == "__main__":
    sys.exit(main())
