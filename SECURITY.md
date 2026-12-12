# Security Policy

## Security by Design

- TLS 1.3 for all transport (USB tunneled, Wi-Fi direct)
- Mutual authentication via device key pairs
- Function-level authorization (capabilities per connection)
- Local network only; Wi-Fi/telemetry off by default
- OS secrets vault (DPAPI / Secret Service / Keychain)
- Filtered logs; signed update packages
- AI/automation: terminal commands require explicit user approval

## Supported Versions

| Version | Supported |
|---------|-----------|
| v1.0.x (stable) | ✅ |
| v0.9.x (beta) | ✅ security fixes only |
| < v0.9 | ❌ |

## Reporting a Vulnerability

**Do NOT open a public GitHub issue for security vulnerabilities.**

Report via [GitHub Security Advisories](https://github.com/DavidSAkbulut/android-desktop-companion/security/advisories/new).

Include:
- Description and impact
- Steps to reproduce
- Affected versions
- Suggested fix (optional)

We will respond within 72 hours and aim to release a patch within 14 days for critical issues.

## Known Risk Areas

| Risk | Severity | Mitigation |
|------|----------|------------|
| Windows driver signing | Critical | PoC first, signing plan in S01 |
| GPU compatibility | High | Encoder interface + fallback |
| Bluetooth HID limitations | Medium | Capability check, USB/Wi-Fi fallback |
| Unauthorized access | Critical | Pairing, permissions, TLS, revoke |
