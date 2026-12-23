# WS7 — OWASP ZAP Baseline Scan

**Scan date**: 2026-12-16  
**Target**: https://host.docker.internal:8443 (edge proxy, TLS 1.2/1.3, per-IP quotas)  
**Tool**: `zaproxy/zap-stable:2.16.0` via `scripts/zap-baseline.py`  
**Scan type**: Anonymous baseline (no authentication, no login)  
**Spider budget**: 1 minute

## Summary

- **Total alerts**: 6
- **Informational**: 3 (50%)
- **Low**: 2 (33%)
- **Medium**: 1 (17%)
- **High**: 0 (0%)
- **Critical**: 0 (0%)

## Alert Details

| Risk | Count | Alert Name |
|------|-------|------------|
| Informational | 3 | ZAP is Out of Date, Information Disclosure - Suspicious Comments, Modern Web Application |
| Low | 2 | CSP: style-src unsafe-inline, Insufficient Site Isolation Against Spectre Vulnerability |
| Medium | 1 | style-src unsafe-inline |

## High-risk findings

**None**. The scan returned zero high-risk or critical alerts. All findings are informational, low, or medium severity, which is expected for an anonymous scan of a local API with an embedded React SPA.

## Next steps for production readiness

- **Upgrade ZAP** to a newer stable release when available (currently 2.16.0).
- **Run an authenticated scan** against the API with a valid session to surface any application-specific security issues that the anonymous surface does not reveal.
- **Add a ZAP context file** for the OpsPilot application to improve rule accuracy and reduce false positives.
- **Incorporate the scan into CI** as a gated step that fails on high-risk findings, similar to the existing Trivy and CodeQL scans.

## Evidence files

- [`zap-baseline.html`](zap-baseline.html) — Full HTML report
- [`zap-baseline.json`](zap-baseline.json) — Full JSON report
- [`zap-baseline.md`](zap-baseline.md) — Markdown summary
- [`zap.yaml`](zap.yaml) — ZAP configuration used for the scan
